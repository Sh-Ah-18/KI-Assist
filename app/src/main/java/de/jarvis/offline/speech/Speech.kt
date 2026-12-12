package de.jarvis.offline.speech

import android.media.*
import com.k2fsa.sherpa.onnx.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

class Speech {
    private val recording=AtomicBoolean(false)
    private val speaking=AtomicBoolean(false)
    fun prepareRecording() { recording.set(true) }
    fun prepareSpeaking() { speaking.set(true) }
    fun stopRecording() { recording.set(false) }
    fun stopSpeaking() { speaking.set(false) }
    @Suppress("MissingPermission")
    fun recordAndRecognize(root: String, language: String, segmentOnPause: Boolean, level: (Float) -> Unit): String {
        val base=File(root); require(base.isDirectory) { "Zuerst ein lokales Whisper-Sprachpaket importieren" }
        val encoder=base.walkTopDown().first { it.name=="encoder.int8.onnx" }
        val dir=encoder.parentFile!!
        require(File(dir,"decoder.int8.onnx").isFile && File(dir,"tokens.txt").isFile) { "Sprachpaket ist unvollständig" }
        val recognizer=OfflineRecognizer(config=OfflineRecognizerConfig(modelConfig=OfflineModelConfig(
            whisper=OfflineWhisperModelConfig(encoder=encoder.path,decoder=File(dir,"decoder.int8.onnx").path,language=language,task="transcribe"),tokens=File(dir,"tokens.txt").path,numThreads=4)))
        try {
            val min=AudioRecord.getMinBufferSize(16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT)
            check(min>0) { "Mikrofonformat nicht verfügbar" }
            val audio=AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION,16000,AudioFormat.CHANNEL_IN_MONO,AudioFormat.ENCODING_PCM_16BIT,min*2)
            try {
                check(audio.state==AudioRecord.STATE_INITIALIZED) { "Mikrofon nicht verfügbar" }
                val samples = FloatArray(16_000 * 45)
                val buffer = ShortArray(1600)
                val pause = if (segmentOnPause) VoicePauseDetector(16_000) else null
                var offset = 0
                try {
                    if (!recording.get()) return ""
                    audio.startRecording()
                    while (recording.get() && offset < samples.size) {
                        val count = audio.read(buffer, 0, minOf(buffer.size, samples.size - offset))
                        check(count >= 0) { "Audioaufnahme fehlgeschlagen" }
                        if (count == 0) continue
                        var energy = 0f
                        for (i in 0 until count) {
                            val sample = buffer[i] / 32768f
                            samples[offset++] = sample
                            energy += sample * sample
                        }
                        val rms = sqrt(energy / count)
                        level((rms * 8).coerceIn(0f, 1f))
                        if (pause?.accept(rms, count) == true) break
                    }
                    audio.stop()
                    level(0f)
                    if (offset < 1600 || (pause != null && !pause.heardSpeech)) return ""
                    val stream = recognizer.createStream()
                    try {
                        stream.acceptWaveform(samples.copyOf(offset), 16_000)
                        recognizer.decode(stream)
                        return recognizer.getResult(stream).text
                    } finally {
                        stream.release()
                    }
                } finally {
                    samples.fill(0f)
                    buffer.fill(0)
                }
            } finally { recording.set(false); audio.release() }
        } finally { recognizer.release() }
    }
    internal suspend fun speak(parts: ReceiveChannel<PlaybackSegment>, root: String, played: (Int) -> Unit) {
        val base = File(root)
        val model = base.walkTopDown().firstOrNull { it.isFile && it.name=="model.onnx" }
            ?: error("Im Piper-Paket fehlt das ONNX-Modell.")
        val dir = checkNotNull(model.parentFile)
        val tokens = File(dir,"tokens.txt")
        val espeak = File(dir,"espeak-ng-data")
        require(tokens.isFile && espeak.isDirectory) { "Im Piper-Paket fehlen Tokens oder Phonem-Daten." }
        val config = OfflineTtsConfig(model=OfflineTtsModelConfig(vits=OfflineTtsVitsModelConfig(
            model=model.path,tokens=tokens.path,dataDir=espeak.path),numThreads=2))
        val tts = OfflineTts(config=config)
        try {
            val rate = tts.sampleRate()
            val minimum = AudioTrack.getMinBufferSize(rate,AudioFormat.CHANNEL_OUT_MONO,AudioFormat.ENCODING_PCM_16BIT)
            check(minimum>0) { "Piper-Audioformat ($rate Hz) nicht verfügbar." }
            val output = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(piperPcmBufferBytes(minimum, rate))
                .setTransferMode(AudioTrack.MODE_STREAM).build()
            try {
                check(output.state==AudioTrack.STATE_INITIALIZED) { "Piper-Audioausgabe konnte nicht starten." }
                output.play()
                coroutineScope {
                    val marks = Channel<Pair<Int, Long>>(PIPER_PARTS_IN_FLIGHT)
                    val monitor = launch {
                        for ((index, frames) in marks) {
                            val deadline = System.nanoTime() + 10_000_000_000L
                            while (speaking.get() && Integer.toUnsignedLong(output.playbackHeadPosition) < frames) {
                                check(System.nanoTime() < deadline) { "Piper-Wiedergabe steht still." }
                                delay(15L)
                            }
                            if (speaking.get()) played(index)
                        }
                    }
                    var written = 0L
                    val pcm = ShortArray(2048)
                    try {
                        pipelineSpeech(
                            parts,
                            synthesize = { part ->
                                val samples = tts.generate(part.text).samples
                                check(samples.isNotEmpty()) { "Piper hat keine Audiodaten erzeugt." }
                                part.index to samples
                            },
                            write = { (index, samples) ->
                                var pos = 0
                                while (pos < samples.size && speaking.get()) {
                                    val count = minOf(pcm.size, samples.size - pos)
                                    for (i in 0 until count) {
                                        pcm[i] = (samples[pos + i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                                    }
                                    val size = output.write(pcm, 0, count, AudioTrack.WRITE_BLOCKING)
                                    check(size > 0) { "Piper-Audiowiedergabe fehlgeschlagen ($size)." }
                                    pos += size
                                    written += size
                                }
                                if (pos == samples.size) marks.send(index to written)
                            }
                        )
                    } finally {
                        marks.close()
                    }
                    monitor.join()
                }
            } finally {
                try {
                    if (output.playState == AudioTrack.PLAYSTATE_PLAYING) output.stop()
                } finally {
                    output.release()
                }
            }
        } finally { speaking.set(false); tts.release() }
    }
}
