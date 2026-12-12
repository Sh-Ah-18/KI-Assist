package de.jarvis.offline.speech

import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.RemoteException
import android.os.SystemClock
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.sync.Semaphore

private const val RECOGNIZE = 1
private const val SPEAK = 2
private const val FINISH_RECORDING = 3
private const val CANCEL = 4
private const val SUCCESS = 5
private const val FAILURE = 6
private const val ANDROID_RECOGNIZE = 7
private const val ANDROID_SPEAK = 8
private const val PLAY_PART = 9
private const val FINISH_PLAYBACK = 10
private const val PART_PLAYED = 11
private const val RECORDING_LEVEL = 12
private const val RECORDING_CHUNK = 13

internal class PlaybackInterrupted(val unplayed: List<String>,cause: Exception) :
    IllegalStateException(cause.message,cause)

/** JNI speech runs in a private process so a native abort leaves the chat and its draft intact. */
class NativeSpeechService : Service() {
    private val speech = Speech()
    private val deviceSpeech = DeviceSpeech(this)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var playback: Channel<PlaybackSegment>? = null
    private var voiceTurn: VoiceTurnInput? = null
    private val endpoint = Messenger(Handler(Looper.getMainLooper()) { message ->
        when (message.what) {
            RECOGNIZE, SPEAK, ANDROID_RECOGNIZE, ANDROID_SPEAK -> start(message)
            FINISH_RECORDING -> {
                voiceTurn?.requestFinish()
                speech.stopRecording()
                deviceSpeech.finishRecognition()
            }
            PLAY_PART -> message.data.getString("text")?.let { text ->
                val accepted = playback?.trySend(PlaybackSegment(message.arg1, text))
                if (accepted?.isFailure != false) respond(message.replyTo, FAILURE, "Die Sprachwarteschlange wurde unterbrochen.")
            }
            FINISH_PLAYBACK -> playback?.close()
            CANCEL -> stop()
            else -> return@Handler false
        }
        true
    })

    private fun start(message: Message) {
        val client = message.replyTo ?: return
        if (job?.isCompleted == false) {
            respond(client,FAILURE,"Die vorherige Audioverarbeitung läuft noch.")
            return
        }
        val operation = message.what
        val root = message.data.getString("root").orEmpty()
        val input = message.data.getString("input").orEmpty()
        val language = message.data.getString("language").orEmpty()
        val continuous = message.data.getBoolean("continuous")
        val turn = if (continuous && (operation == RECOGNIZE || operation == ANDROID_RECOGNIZE)) VoiceTurnInput() else null
        voiceTurn = turn
        if(operation==SPEAK) speech.prepareSpeaking()
        val parts = when (operation) {
            SPEAK -> Channel<PlaybackSegment>(PIPER_PARTS_IN_FLIGHT)
            ANDROID_SPEAK -> Channel<PlaybackSegment>(1)
            else -> null
        }
        playback=parts
        job = scope.launch {
            val played = { index: Int -> respond(client, PART_PLAYED, "", index = index) }
            var lastLevelAt = 0L
            val level: (Float) -> Unit = { value ->
                val now = SystemClock.elapsedRealtime()
                if (now - lastLevelAt >= 70L) {
                    lastLevelAt = now
                    respond(client, RECORDING_LEVEL, "") { putFloat("level", value) }
                }
            }
            try {
                val text = when(operation) {
                    ANDROID_RECOGNIZE -> recognizeTurn(turn, client) {
                        deviceSpeech.recognize(language, level) { isActive }
                    }
                    ANDROID_SPEAK -> { deviceSpeech.speak(checkNotNull(parts),language,root,played); "" }
                    RECOGNIZE -> recognizeTurn(turn, client) {
                        speech.prepareRecording()
                        withContext(Dispatchers.IO) { speech.recordAndRecognize(root, input, continuous, level) }
                    }
                    else -> withContext(Dispatchers.IO) { speech.speak(checkNotNull(parts),root,played); "" }
                }
                respond(client,SUCCESS,text)
            } catch (e: CancellationException) {
                throw e
            } catch (_: OutOfMemoryError) {
                respond(client,FAILURE,"Nicht genug Arbeitsspeicher für das Sprachmodell.")
            } catch (_: LinkageError) {
                respond(client,FAILURE,"Die lokale Sprachbibliothek konnte nicht geladen werden.")
            } catch (e: Exception) {
                val detail = if(operation!=RECOGNIZE) e.message
                    else "Das lokale Sprachpaket konnte nicht verarbeitet werden."
                respond(client,FAILURE,detail ?: "Lokaler Sprachfehler.")
            } finally {
                parts?.cancel()
                voiceTurn = null
            }
        }
    }

    private suspend fun recognizeTurn(
        turn: VoiceTurnInput?,
        client: Messenger,
        recognizeChunk: suspend () -> String
    ): String {
        if (turn == null) return recognizeChunk()
        while (!turn.finishRequested) {
            val chunk = recognizeChunk()
            turn.append(chunk)
            if (chunk.isNotBlank()) respond(client, RECORDING_CHUNK, chunk)
            if (!turn.finishRequested) delay(if (chunk.isBlank()) 300L else 100L)
        }
        return turn.textToSend().orEmpty()
    }

    private fun respond(client: Messenger?, code: Int, text: String, index: Int = 0, extra: Bundle.() -> Unit = {}) {
        if (client == null) return
        try {
            client.send(Message.obtain(null, code).apply {
                arg1 = index
                data = Bundle().apply {
                    putString("text", text)
                    extra()
                }
            })
        } catch (_: RemoteException) { /* The calling screen has gone away. */ }
    }

    private fun stop() {
        speech.stopRecording()
        speech.stopSpeaking()
        deviceSpeech.cancel()
        playback?.cancel()
        job?.cancel()
    }

    override fun onBind(intent: Intent?): IBinder = endpoint.binder
    override fun onUnbind(intent: Intent?): Boolean { stop(); return false }
    override fun onDestroy() { stop(); scope.cancel(); super.onDestroy() }
}

internal class NativeSpeechClient(private val context: Context) {
    private var finish: (() -> Unit)? = null
    private var recognition: CompletableDeferred<String>? = null

    suspend fun recognize(
        root: String,
        language: String,
        continuous: Boolean = false,
        level: (Float) -> Unit = {},
        chunk: (String) -> Unit = {},
        active: () -> Boolean
    ): String = run(RECOGNIZE, root, language, active = active, continuous = continuous, level = level, chunk = chunk)

    suspend fun recognizeOnAndroid(
        language: String,
        continuous: Boolean = false,
        level: (Float) -> Unit = {},
        chunk: (String) -> Unit = {},
        active: () -> Boolean
    ): String = run(ANDROID_RECOGNIZE, "", "", language, active, continuous = continuous, level = level, chunk = chunk)

    suspend fun play(
        parts: ReceiveChannel<String>,
        piperRoot: String?,
        language: String,
        voice: String,
        first: List<String> = emptyList()
    ) {
        val operation = if(piperRoot==null) ANDROID_SPEAK else SPEAK
        run(operation,piperRoot ?: voice,"",language,parts=parts,first=first)
    }

    fun finishRecording() { finish?.invoke() }
    fun cancelRecording() { recognition?.cancel() }

    private suspend fun run(operation: Int, root: String, input: String, language: String = "", active: () -> Boolean = { true },
                            parts: ReceiveChannel<String>? = null, first: List<String> = emptyList(),
                            continuous: Boolean = false, level: (Float) -> Unit = {}, chunk: (String) -> Unit = {}): String =
        withContext(Dispatchers.Main.immediate) {
            val result = CompletableDeferred<String>()
            val connected = CompletableDeferred<Unit>()
            val recording = operation==RECOGNIZE || operation==ANDROID_RECOGNIZE
            var worker: Messenger? = null
            var finishedBeforeStart = false
            var producer: Job? = null
            val pending = linkedMapOf<Int, String>()
            val free = Semaphore(if (operation == SPEAK) PIPER_PARTS_IN_FLIGHT else 1)
            var nextFirst = 0
            var nextIndex = 0
            val reply = Messenger(Handler(Looper.getMainLooper()) { message ->
                val text = message.data.getString("text").orEmpty()
                when(message.what) {
                    PART_PLAYED -> if (pending.remove(message.arg1) != null) free.release()
                    RECORDING_CHUNK -> if (!result.isCompleted) chunk(text)
                    RECORDING_LEVEL -> if (!result.isCompleted) {
                        val value = message.data.getFloat("level")
                        if (value.isFinite()) level(value.coerceIn(0f, 1f))
                    }
                    SUCCESS -> result.complete(text)
                    FAILURE -> result.completeExceptionally(IllegalStateException(text.ifBlank { "Audiofehler." }))
                }
                true
            })
            fun disconnected() {
                result.completeExceptionally(IllegalStateException("Der lokale Sprachprozess wurde beendet."))
                connected.complete(Unit)
            }
            val connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName, binder: IBinder) {
                    connected.complete(Unit)
                    if(result.isCompleted) return
                    if(finishedBeforeStart || !active()) {
                        result.complete("")
                        return
                    }
                    val endpoint = Messenger(binder)
                    worker = endpoint
                    try {
                        endpoint.send(Message.obtain(null,operation).apply {
                            replyTo = reply
                            data = Bundle().apply {
                                putString("root", root)
                                putString("input", input)
                                putString("language", language)
                                putBoolean("continuous", continuous)
                            }
                        })
                        if(parts!=null) producer=launch {
                            try {
                                while (true) {
                                    withTimeoutOrNull(120_000L) { free.acquire() }
                                        ?: error("Die Sprachausgabe hat für diesen Abschnitt nicht reagiert.")
                                    val text = if (nextFirst < first.size) first[nextFirst++]
                                        else parts.receiveCatching().getOrNull()
                                    if (text == null) break
                                    val index = nextIndex++
                                    pending[index] = text
                                    endpoint.send(Message.obtain(null, PLAY_PART).apply {
                                        arg1 = index
                                        replyTo = reply
                                        data = Bundle().apply { putString("text", text) }
                                    })
                                }
                                endpoint.send(Message.obtain(null, FINISH_PLAYBACK))
                                withTimeoutOrNull(120_000L) { result.join() }
                                    ?: error("Die Sprachausgabe wurde nicht beendet.")
                            } catch (_: RemoteException) {
                                disconnected()
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: IllegalStateException) {
                                result.completeExceptionally(e)
                            }
                        }
                    } catch (_: RemoteException) { disconnected() }
                }
                override fun onServiceDisconnected(name: ComponentName) = disconnected()
                override fun onBindingDied(name: ComponentName) = disconnected()
                override fun onNullBinding(name: ComponentName) = disconnected()
            }
            if(recording) recognition=result
            if(recording) finish = {
                val endpoint = worker
                if(endpoint==null) finishedBeforeStart=true
                else try { endpoint.send(Message.obtain(null,FINISH_RECORDING)) }
                    catch (_: RemoteException) { disconnected() }
            }
            var bound = false
            var completed = false
            try {
                bound = context.bindService(Intent(context,NativeSpeechService::class.java),connection,Context.BIND_AUTO_CREATE)
                check(bound) { "Die lokale Audioverarbeitung konnte nicht gestartet werden." }
                withTimeoutOrNull(12_000L) { connected.await() }
                    ?: error("Der lokale Sprachprozess konnte nicht verbunden werden.")
                result.await().also { completed = true }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if(parts!=null) throw PlaybackInterrupted(pending.values.toList() + first.drop(nextFirst), e)
                throw e
            } finally {
                producer?.cancel()
                result.cancel()
                if(recording) { finish=null; recognition=null }
                if(!completed) try { worker?.send(Message.obtain(null,CANCEL)) } catch (_: RemoteException) { }
                if(bound) context.unbindService(connection)
            }
        }
}
