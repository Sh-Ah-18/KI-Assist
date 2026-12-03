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
import kotlinx.coroutines.*

private const val RECOGNIZE = 1
private const val SPEAK = 2
private const val FINISH_RECORDING = 3
private const val CANCEL = 4
private const val SUCCESS = 5
private const val FAILURE = 6
private const val ANDROID_RECOGNIZE = 7
private const val ANDROID_SPEAK = 8

/** JNI speech runs in a private process so a native abort leaves the chat and its draft intact. */
class NativeSpeechService : Service() {
    private val speech = Speech()
    private val deviceSpeech = DeviceSpeech(this)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var job: Job? = null
    private val endpoint = Messenger(Handler(Looper.getMainLooper()) { message ->
        when (message.what) {
            RECOGNIZE, SPEAK, ANDROID_RECOGNIZE, ANDROID_SPEAK -> start(message)
            FINISH_RECORDING -> { speech.stopRecording(); deviceSpeech.finishRecognition() }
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
        if(operation==RECOGNIZE) speech.prepareRecording()
        if(operation==SPEAK) speech.prepareSpeaking()
        job = scope.launch {
            try {
                val text = when(operation) {
                    ANDROID_RECOGNIZE -> deviceSpeech.recognize(language) { isActive }
                    ANDROID_SPEAK -> { deviceSpeech.speak(input,language,root) { isActive }; "" }
                    RECOGNIZE -> withContext(Dispatchers.IO) { speech.recordAndRecognize(root,input) }
                    else -> withContext(Dispatchers.IO) { speech.speak(input,root); "" }
                }
                respond(client,SUCCESS,text)
            } catch (e: CancellationException) {
                throw e
            } catch (_: OutOfMemoryError) {
                respond(client,FAILURE,"Nicht genug Arbeitsspeicher für das Sprachmodell.")
            } catch (_: LinkageError) {
                respond(client,FAILURE,"Die lokale Sprachbibliothek konnte nicht geladen werden.")
            } catch (e: Exception) {
                val detail = if(operation==ANDROID_RECOGNIZE || operation==ANDROID_SPEAK) e.message
                    else "Das lokale Sprachpaket konnte nicht verarbeitet werden."
                respond(client,FAILURE,detail ?: "Lokaler Sprachfehler.")
            }
        }
    }

    private fun respond(client: Messenger, code: Int, text: String) {
        try {
            client.send(Message.obtain(null,code).apply { data = Bundle().apply { putString("text",text) } })
        } catch (_: RemoteException) { /* The calling screen has gone away. */ }
    }

    private fun stop() {
        speech.stopRecording()
        speech.stopSpeaking()
        deviceSpeech.cancel()
        job?.cancel()
    }

    override fun onBind(intent: Intent?): IBinder = endpoint.binder
    override fun onUnbind(intent: Intent?): Boolean { stop(); return false }
    override fun onDestroy() { stop(); scope.cancel(); super.onDestroy() }
}

internal class NativeSpeechClient(private val context: Context) {
    private var finish: (() -> Unit)? = null
    private var recognition: CompletableDeferred<String>? = null

    suspend fun recognize(root: String, language: String, active: () -> Boolean): String =
        run(RECOGNIZE,root,language,active=active)

    suspend fun recognizeOnAndroid(language: String, active: () -> Boolean): String =
        run(ANDROID_RECOGNIZE,"","",language,active)

    suspend fun speakOnAndroid(text: String, language: String, voice: String) {
        run(ANDROID_SPEAK,voice,text.take(8000),language)
    }

    suspend fun speak(root: String, text: String) { run(SPEAK,root,text.take(8000)) }

    fun finishRecording() { finish?.invoke() }
    fun cancelRecording() { recognition?.cancel() }

    private suspend fun run(operation: Int, root: String, input: String, language: String = "", active: () -> Boolean = { true }): String =
        withContext(Dispatchers.Main.immediate) {
            val result = CompletableDeferred<String>()
            val recording = operation==RECOGNIZE || operation==ANDROID_RECOGNIZE
            var worker: Messenger? = null
            var finishedBeforeStart = false
            val reply = Messenger(Handler(Looper.getMainLooper()) { message ->
                val text = message.data.getString("text").orEmpty()
                if(message.what == SUCCESS) result.complete(text)
                else result.completeExceptionally(IllegalStateException(text.ifBlank { "Audiofehler." }))
                true
            })
            fun disconnected() {
                result.completeExceptionally(IllegalStateException("Der lokale Sprachprozess wurde beendet."))
            }
            val connection = object : ServiceConnection {
                override fun onServiceConnected(name: ComponentName, binder: IBinder) {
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
                            data = Bundle().apply { putString("root",root); putString("input",input); putString("language",language) }
                        })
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
            try {
                bound = context.bindService(Intent(context,NativeSpeechService::class.java),connection,Context.BIND_AUTO_CREATE)
                check(bound) { "Die lokale Audioverarbeitung konnte nicht gestartet werden." }
                withTimeoutOrNull(if(recording) 120_000L else 610_000L) { result.await() }
                    ?: error("Zeitlimit der lokalen Audioverarbeitung erreicht.")
            } finally {
                val wasPending = !result.isCompleted || result.isCancelled
                result.cancel()
                if(recording) { finish=null; recognition=null }
                if(wasPending) try { worker?.send(Message.obtain(null,CANCEL)) } catch (_: RemoteException) { }
                if(bound) context.unbindService(connection)
            }
        }
}
