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

internal class PlaybackInterrupted(val unplayed: String?,cause: Exception) :
    IllegalStateException(cause.message,cause)

/** JNI speech runs in a private process so a native abort leaves the chat and its draft intact. */
class NativeSpeechService : Service() {
    private val speech = Speech()
    private val deviceSpeech = DeviceSpeech(this)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private var playback: Channel<String>? = null
    private val endpoint = Messenger(Handler(Looper.getMainLooper()) { message ->
        when (message.what) {
            RECOGNIZE, SPEAK, ANDROID_RECOGNIZE, ANDROID_SPEAK -> start(message)
            FINISH_RECORDING -> { speech.stopRecording(); deviceSpeech.finishRecognition() }
            PLAY_PART -> message.data.getString("text")?.let { playback?.trySend(it) }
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
        val handsFree = message.data.getBoolean("handsFree")
        if(operation==RECOGNIZE) speech.prepareRecording()
        if(operation==SPEAK) speech.prepareSpeaking()
        val parts = if(operation==SPEAK || operation==ANDROID_SPEAK) Channel<String>(1) else null
        playback=parts
        job = scope.launch {
            val played = { respond(client,PART_PLAYED,"") }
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
                    ANDROID_RECOGNIZE -> deviceSpeech.recognize(language, level) { isActive }
                    ANDROID_SPEAK -> { deviceSpeech.speak(checkNotNull(parts),language,root,played); "" }
                    RECOGNIZE -> withContext(Dispatchers.IO) { speech.recordAndRecognize(root, input, handsFree, level) }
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
            }
        }
    }

    private fun respond(client: Messenger, code: Int, text: String, extra: Bundle.() -> Unit = {}) {
        try {
            client.send(Message.obtain(null, code).apply {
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
        handsFree: Boolean = false,
        level: (Float) -> Unit = {},
        active: () -> Boolean
    ): String = run(RECOGNIZE, root, language, active = active, handsFree = handsFree, level = level)

    suspend fun recognizeOnAndroid(
        language: String,
        level: (Float) -> Unit = {},
        active: () -> Boolean
    ): String = run(ANDROID_RECOGNIZE, "", "", language, active, level = level)

    suspend fun play(parts: ReceiveChannel<String>,piperRoot: String?, language: String, voice: String, first: String? = null) {
        val operation = if(piperRoot==null) ANDROID_SPEAK else SPEAK
        run(operation,piperRoot ?: voice,"",language,parts=parts,first=first)
    }

    fun finishRecording() { finish?.invoke() }
    fun cancelRecording() { recognition?.cancel() }

    private suspend fun run(operation: Int, root: String, input: String, language: String = "", active: () -> Boolean = { true },
                            parts: ReceiveChannel<String>? = null, first: String? = null,
                            handsFree: Boolean = false, level: (Float) -> Unit = {}): String =
        withContext(Dispatchers.Main.immediate) {
            val result = CompletableDeferred<String>()
            val connected = CompletableDeferred<Unit>()
            val recording = operation==RECOGNIZE || operation==ANDROID_RECOGNIZE
            var worker: Messenger? = null
            var finishedBeforeStart = false
            var producer: Job? = null
            var pending: String? = first
            var acknowledged: CompletableDeferred<Unit>? = null
            val reply = Messenger(Handler(Looper.getMainLooper()) { message ->
                val text = message.data.getString("text").orEmpty()
                when(message.what) {
                    PART_PLAYED -> { pending=null; acknowledged?.complete(Unit) }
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
                                putBoolean("handsFree", handsFree)
                            }
                        })
                        if(parts!=null) producer=launch {
                            suspend fun playPart(text: String) {
                                pending=text
                                val ack=CompletableDeferred<Unit>()
                                acknowledged=ack
                                endpoint.send(Message.obtain(null,PLAY_PART).apply {
                                    data=Bundle().apply { putString("text",text) }
                                })
                                withTimeoutOrNull(120_000L) { ack.await() }
                                    ?: error("Die Sprachausgabe hat für diesen Abschnitt nicht reagiert.")
                            }
                            try {
                                if(first!=null) playPart(first)
                                for(part in parts) playPart(part)
                                endpoint.send(Message.obtain(null,FINISH_PLAYBACK))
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
                if(parts!=null) throw PlaybackInterrupted(pending,e)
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
