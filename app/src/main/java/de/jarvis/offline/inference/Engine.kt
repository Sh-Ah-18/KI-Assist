package de.jarvis.offline.inference
import de.jarvis.offline.domain.Message
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayOutputStream

object NativeBridge {
    init { System.loadLibrary("jarvis") }
    external fun load(path: String, context: Int, threads: Int): Long
    external fun unload(handle: Long)
    external fun resetCancel()
    external fun cancel()
    external fun generate(handle: Long, roles: Array<String>, texts: Array<String>, temperature: Float, limit: Int, callback: TokenCallback)
}
fun interface TokenCallback { fun onBytes(bytes: ByteArray): Boolean }
class Engine {
    private val mutex = Mutex()
    private var handle = 0L
    private var config = ""
    @Volatile var stopped = false
    fun cancel() { stopped = true; NativeBridge.cancel() }
    suspend fun unload() = mutex.withLock { if(handle!=0L) NativeBridge.unload(handle); handle=0L; config="" }
    suspend fun generate(path: String, context: Int, threads: Int, temperature: Float, maxTokens: Int, system: String, messages: List<Message>, onText: (String)->Unit) = mutex.withLock {
        check(!stopped) { "Abgebrochen" }
        NativeBridge.resetCancel()
        val key="$path/$context/$threads"
        if(config!=key) {
            if(handle!=0L) NativeBridge.unload(handle)
            handle=0L; config=""
            handle=NativeBridge.load(path,context,threads); check(handle!=0L); config=key
        }
        if(stopped) return@withLock
        val recent=messages.takeLast(24).dropWhile { it.role!="user" }
        val roles=arrayOf("system")+recent.map { it.role }
        val texts=arrayOf(system)+recent.map { it.text }
        val out=ByteArrayOutputStream()
        NativeBridge.generate(handle,roles,texts,temperature,maxTokens,TokenCallback { bytes ->
            if(stopped) false else { out.write(bytes); onText(out.toString("UTF-8")); true }
        })
    }
}
