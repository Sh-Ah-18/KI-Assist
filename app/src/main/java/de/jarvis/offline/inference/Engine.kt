package de.jarvis.offline.inference
import de.jarvis.offline.domain.Message
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayOutputStream
import java.util.Locale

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
    suspend fun generate(path: String, context: Int, threads: Int, temperature: Float, maxTokens: Int, system: String, messages: List<Message>, historyLimit: Int = 24, onPreparing: (Boolean) -> Unit = {}, onPrompt: () -> Unit = {}, onText: (String)->Unit) = mutex.withLock {
        check(!stopped) { "Abgebrochen" }
        NativeBridge.resetCancel()
        val key="$path/$context/$threads"
        onPreparing(config!=key)
        if(config!=key) {
            if(handle!=0L) NativeBridge.unload(handle)
            handle=0L; config=""
            handle=NativeBridge.load(path,context,threads); check(handle!=0L); config=key
        }
        if(stopped) return@withLock ""
        onPrompt()
        val recent = mutableListOf<Message>()
        for (message in messages.takeLast(historyLimit).dropWhile { it.role!="user" }) {
            if (message.role == "assistant" && isDegenerateResponse(message.text)) continue
            if (recent.lastOrNull()?.role == message.role) recent.removeAt(recent.lastIndex)
            recent += message
        }
        val roles=arrayOf("system")+recent.map { it.role }
        val texts=arrayOf(system)+recent.map { it.text }
        val out=ByteArrayOutputStream()
        var degenerate = false
        var lastUpdate = 0L
        NativeBridge.generate(handle,roles,texts,temperature,maxTokens,TokenCallback { bytes ->
            if (stopped) false else {
                out.write(bytes)
                val now = System.nanoTime()
                if (now - lastUpdate >= 50_000_000L) {
                    lastUpdate = now
                    val text = out.toString("UTF-8")
                    degenerate = isDegenerateResponse(text)
                    if (!degenerate) onText(text)
                }
                !degenerate
            }
        })
        val response = out.toString("UTF-8")
        check(!degenerate && (stopped || !isDegenerateResponse(response))) {
            "Modell gerät in eine Wiederholung. Teste in einem neuen Chat ein vollständiges Instruct-GGUF (Q4_K_M)."
        }
        check(stopped || response.isNotBlank()) {
            "Das Modell hat keine Antwort erzeugt. Prüfe, ob ein vollständiges Instruct-GGUF importiert wurde."
        }
        response
    }
}

private val words = Regex("[\\p{L}\\p{N}]+")
private val shortWordLine = Regex("[\\p{L}]{1,14}(?: +[\\p{L}]{1,14})?,?")

internal fun isDegenerateResponse(text: String): Boolean {
    val lines = text.lineSequence().map { it.trim() }.filter { it.isNotEmpty() }.lastItems(32)
    if (lines.size == 32 && lines.all { shortWordLine.matches(it) }) {
        val normalized = lines.map { it.trimEnd(',').lowercase(Locale.ROOT) }
        if (normalized.toSet().size <= 16) return true
    }

    val recentWords = words.findAll(text).map { it.value.lowercase(Locale.ROOT) }.lastItems(64)
    // Reject a repeated suffix only after enough text has been generated to distinguish it
    // from ordinary repetition in translations and examples.
    if (recentWords.size < 48) return false
    return (1..12).any { period ->
        val repetitions = maxOf(5, 24 / period)
        val suffix = recentWords.takeLast(period * repetitions)
        suffix.size == period * repetitions && suffix.indices.all { suffix[it] == suffix[it % period] }
    }
}

private fun <T> Sequence<T>.lastItems(limit: Int): List<T> {
    val result = ArrayDeque<T>(limit)
    for (item in this) {
        if (result.size == limit) result.removeFirst()
        result.addLast(item)
    }
    return result
}
