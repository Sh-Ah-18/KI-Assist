package de.jarvis.offline.speech

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

internal class DeviceSpeech(private val context: Context) {
    // Android speech services are created, controlled and released on the main thread.
    private var recognition: SpeechRecognizer? = null
    private var recognitionResult: CompletableDeferred<String>? = null
    private var recognitionFinish: CompletableDeferred<Unit>? = null

    suspend fun recognize(language: String, level: (Float) -> Unit, active: () -> Boolean): String = withContext(Dispatchers.Main.immediate) {
        if (!active()) return@withContext ""
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            error("Die lokale Android-Spracherkennung benötigt Android 12. Du kannst ein Whisper-ZIP importieren.")
        }
        check(SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            "Keine lokale Android-Spracherkennung verfügbar. Installiere ein Offline-Sprachpaket in Android oder importiere optional ein Whisper-ZIP."
        }
        val recognizer = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        val result = CompletableDeferred<String>()
        val finish = CompletableDeferred<Unit>()
        recognition = recognizer
        recognitionResult = result
        recognitionFinish = finish
        var partial = ""
        var lastActivity = SystemClock.elapsedRealtime()
        try {
            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onResults(results: Bundle?) {
                    result.complete(results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.takeIf(String::isNotBlank) ?: partial)
                }

                override fun onError(error: Int) {
                    if (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT ||
                        (finish.isCompleted && error == SpeechRecognizer.ERROR_CLIENT)
                    ) {
                        result.complete(partial)
                        return
                    }
                    val message = when (error) {
                        SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE ->
                            "Offline-Sprache ${Locale.forLanguageTag(language).displayLanguage} fehlt. Installiere sie in den Android-Spracheinstellungen."
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Android hat den Mikrofonzugriff verweigert."
                        else -> "Lokale Spracherkennung fehlgeschlagen (Android-Code $error)."
                    }
                    result.completeExceptionally(IllegalStateException(message))
                }

                override fun onReadyForSpeech(params: Bundle?) = Unit
                override fun onBeginningOfSpeech() {
                    lastActivity = SystemClock.elapsedRealtime()
                }

                override fun onRmsChanged(rmsdB: Float) {
                    if (rmsdB > 2f) lastActivity = SystemClock.elapsedRealtime()
                    level(((rmsdB + 2f) / 12f).coerceIn(0f, 1f))
                }
                override fun onBufferReceived(buffer: ByteArray?) = Unit
                override fun onEndOfSpeech() { level(0f) }
                override fun onPartialResults(partialResults: Bundle?) {
                    partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()?.takeIf(String::isNotBlank)?.let {
                            partial = it
                            lastActivity = SystemClock.elapsedRealtime()
                        }
                }
                override fun onEvent(eventType: Int, params: Bundle?) = Unit
            })
            recognizer.startListening(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, language)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2800L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1800L)
            })
            val idleLimit = 35_000L
            while (!result.isCompleted) {
                val remaining = idleLimit - (SystemClock.elapsedRealtime() - lastActivity)
                if (remaining <= 0L) {
                    recognizer.stopListening()
                    break
                }
                val transcript = withTimeoutOrNull(remaining) {
                    select<String?> {
                        result.onAwait { it }
                        finish.onAwait { null }
                    }
                }
                if (transcript != null) return@withContext transcript
                if (finish.isCompleted) break
            }
            withTimeoutOrNull(2_000L) { result.await() } ?: partial
        } finally {
            level(0f)
            recognition = null
            recognitionResult = null
            recognitionFinish = null
            recognizer.destroy()
        }
    }

    fun finishRecognition() {
        val recognizer = recognition ?: return
        recognitionFinish?.complete(Unit)
        recognizer.stopListening()
    }

    fun cancel() {
        recognitionResult?.cancel()
        recognition?.cancel()
    }

    suspend fun voices(language: String): List<String> = withTts { tts ->
        offlineVoices(tts, language).map { it.name }.sorted()
    }

    suspend fun speak(parts: kotlinx.coroutines.channels.ReceiveChannel<PlaybackSegment>, language: String, voice: String, played: (Int) -> Unit) =
        withTts { tts ->
            val voices = offlineVoices(tts, language)
            val selected = if(voice.isBlank()) {
                voices.maxWithOrNull(compareBy<Voice> { it.quality }
                    .thenBy { it.name == tts.defaultVoice?.name }.thenBy { it.name })
            } else voices.firstOrNull { it.name == voice }
            check(selected != null && tts.setVoice(selected) == TextToSpeech.SUCCESS) {
                "Offline-Stimme fehlt. Wähle unter Optionen eine installierte Stimme."
            }
            tts.setPitch(if(voice.isBlank()) 0.85f else 1f)
            tts.setSpeechRate(0.94f)
            var utterance=0
            try {
                for(part in parts) {
                    val chunks=splitForPlayback(part.text,TextToSpeech.getMaxSpeechInputLength())
                    val finished=CompletableDeferred<Boolean>()
                    val lastId=(utterance+chunks.size-1).toString()
                    tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) = Unit
                        override fun onDone(utteranceId: String?) {
                            if(utteranceId==lastId) finished.complete(true)
                        }
                        @Deprecated("Needed for older speech engines")
                        override fun onError(utteranceId: String?) { finished.complete(false) }
                        override fun onError(utteranceId: String?, errorCode: Int) { finished.complete(false) }
                    })
                    for(chunk in chunks) {
                        check(tts.speak(chunk,TextToSpeech.QUEUE_ADD,null,(utterance++).toString())==TextToSpeech.SUCCESS) {
                            "Android-Sprachausgabe konnte nicht gestartet werden."
                        }
                    }
                    if(chunks.isNotEmpty()) check(withTimeoutOrNull(120_000L) { finished.await() }==true) {
                        "Android-Sprachausgabe unterbrochen."
                    }
                    played(part.index)
                }
            } finally { tts.stop() }
        }

    private fun offlineVoices(tts: TextToSpeech, language: String): List<Voice> {
        val locale = Locale.forLanguageTag(language)
        return tts.voices.orEmpty().filter {
            it.locale.language == locale.language && !it.isNetworkConnectionRequired &&
                TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in it.features.orEmpty()
        }
    }

    private suspend fun <T> withTts(block: suspend (TextToSpeech) -> T): T = withContext(Dispatchers.Main.immediate) {
        val initialized = CompletableDeferred<Int>()
        val tts = TextToSpeech(context) { initialized.complete(it) }
        try {
            check(withTimeoutOrNull(10_000) { initialized.await() } == TextToSpeech.SUCCESS) {
                "Android-Sprachausgabe ist nicht verfügbar."
            }
            block(tts)
        } finally {
            tts.shutdown()
        }
    }

    private fun splitForPlayback(text: String, limit: Int): List<String> {
        val chunks = mutableListOf<String>()
        var remaining = text.trim()
        while (remaining.length > limit) {
            val end = remaining.lastIndexOf(' ', limit).takeIf { it > 0 }
                ?: if (remaining[limit - 1].isHighSurrogate()) limit - 1 else limit
            chunks += remaining.substring(0, end)
            remaining = remaining.substring(end).trimStart()
        }
        if (remaining.isNotEmpty()) chunks += remaining
        return chunks
    }
}
