package de.jarvis.offline.inference

import de.jarvis.offline.domain.Message
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.ByteArrayOutputStream
import java.util.Locale

object NativeBridge {
    init { System.loadLibrary("jarvis") }
    external fun load(path: String, context: Int, threads: Int, loadStats: LongArray): Long
    external fun unload(handle: Long)
    external fun setThreads(handle: Long, threads: Int)
    external fun resetCancel()
    external fun cancel()
    external fun generate(
        handle: Long,
        roles: Array<String>,
        texts: Array<String>,
        temperature: Float,
        limit: Int,
        fastPrompt: Boolean,
        grammar: String?,
        promptStats: IntArray,
        callback: TokenCallback
    ): Int
}

fun interface TokenCallback { fun onBytes(bytes: ByteArray): Boolean }

enum class GenerationEnd {
    COMPLETED,
    LIMIT_REACHED,
    CANCELLED,
    REPETITION
}

data class GenerationResult(val text: String, val end: GenerationEnd)

data class ModelLoadStats(val modelMillis: Long, val setupMillis: Long)

data class PromptStats(val promptTokens: Int, val reusedTokens: Int, val elapsedMillis: Long) {
    val evaluatedTokens: Int get() = promptTokens - reusedTokens
}

class Engine {
    private val mutex = Mutex()
    private val cancelLock = Any()
    private var handle = 0L
    private data class ModelConfig(val path: String, val context: Int)
    private var config: ModelConfig? = null
    private var activeThreads = 0
    @Volatile var stopped = false

    fun cancel() = synchronized(cancelLock) {
        stopped = true
        NativeBridge.cancel()
    }

    suspend fun unload() = mutex.withLock {
        if (handle != 0L) NativeBridge.unload(handle)
        handle = 0L
        config = null
        activeThreads = 0
    }

    suspend fun generate(
        path: String,
        context: Int,
        threads: Int,
        temperature: Float,
        maxTokens: Int,
        system: String,
        messages: List<Message>,
        historyLimit: Int = 24,
        fastPrompt: Boolean = false,
        turnContext: String = "",
        inputOverride: String? = null,
        grammar: String? = null,
        onPreparing: (Boolean) -> Unit = {},
        onLoadStats: (ModelLoadStats) -> Unit = {},
        onPrompt: () -> Unit = {},
        onPromptStats: (PromptStats) -> Unit = {},
        onText: (String) -> Unit
    ): GenerationResult = mutex.withLock {
        synchronized(cancelLock) {
            if (stopped) return@withLock GenerationResult("", GenerationEnd.CANCELLED)
            NativeBridge.resetCancel()
        }
        val key = ModelConfig(path, context)
        onPreparing(config != key)
        if (config != key) {
            if (handle != 0L) NativeBridge.unload(handle)
            handle = 0L
            config = null
            activeThreads = 0
            val loadStats = LongArray(2)
            try {
                handle = NativeBridge.load(path, context, threads, loadStats)
                check(handle != 0L)
                config = key
                activeThreads = threads
            } catch (e: IllegalStateException) {
                if (stopped) return@withLock GenerationResult("", GenerationEnd.CANCELLED)
                throw e
            }
            onLoadStats(ModelLoadStats(loadStats[0], loadStats[1]))
        }
        if (stopped) return@withLock GenerationResult("", GenerationEnd.CANCELLED)
        if (activeThreads != threads) {
            NativeBridge.setThreads(handle, threads)
            activeThreads = threads
        }
        onPrompt()

        val recent = promptHistory(messages, historyLimit, turnContext, inputOverride)
        val roles = arrayOf("system") + recent.map { it.role }
        val texts = arrayOf(system) + recent.map { it.text }
        val bytes = ByteArrayOutputStream()
        var repetitionAt: Int? = null
        var lastUpdate: Long? = null
        val stats = IntArray(3)
        var statsReported = false
        fun publishStats() {
            if (!statsReported && stats[0] > 0) {
                statsReported = true
                onPromptStats(PromptStats(stats[0], stats[1], stats[2].toLong()))
            }
        }
        val nativeEnd = NativeBridge.generate(handle, roles, texts, temperature, maxTokens, fastPrompt, grammar, stats) callback@ { piece ->
            if (stopped) return@callback false
            publishStats()
            bytes.write(piece)
            val now = System.nanoTime()
            if (lastUpdate?.let { now - it >= 50_000_000L } != false) {
                lastUpdate = now
                val text = bytes.toString("UTF-8").trimEnd('\uFFFD')
                if (grammar == null) repetitionAt = repetitionStart(text)
                if (repetitionAt == null) onText(text)
            }
            repetitionAt == null
        }
        publishStats()
        val raw = bytes.toString("UTF-8").trimEnd('\uFFFD')
        val loop = if (grammar == null) repetitionAt ?: repetitionStart(raw) else null
        val end = when {
            stopped || nativeEnd == 2 -> GenerationEnd.CANCELLED
            loop != null -> GenerationEnd.REPETITION
            nativeEnd == 0 -> GenerationEnd.COMPLETED
            nativeEnd == 1 -> GenerationEnd.LIMIT_REACHED
            else -> error("Die Textausgabe wurde unterbrochen.")
        }
        val text = loop?.let { raw.substring(0, it).trimEnd() } ?: raw
        check(end != GenerationEnd.COMPLETED || text.isNotBlank()) {
            "Das Modell hat keine Antwort erzeugt. Prüfe, ob ein vollständiges Instruct-GGUF importiert wurde."
        }
        GenerationResult(text, end)
    }
}

internal fun promptHistory(
    messages: List<Message>,
    limit: Int,
    turnContext: String,
    inputOverride: String?
): List<Message> {
    val recent = mutableListOf<Message>()
    for (message in messages.takeLast(limit).dropWhile { it.role != "user" }) {
        if (message.role == "assistant" && isDegenerateResponse(message.text)) continue
        if (recent.lastOrNull()?.role == message.role) recent.removeAt(recent.lastIndex)
        recent += message
    }
    val latest = recent.lastOrNull()?.takeIf { it.role == "user" } ?: return recent
    val current = inputOverride?.takeIf { it.isNotBlank() } ?: latest.text
    val text = if (turnContext.isBlank()) current else "$current\n\n$turnContext"
    recent[recent.lastIndex] = latest.copy(text = text)
    return recent
}

private val words = Regex("[\\p{L}\\p{N}]+")
private val lines = Regex("[^\\r\\n]+")
private val shortWordLine = Regex("[\\p{L}]{1,14}(?: +[\\p{L}]{1,14})?,?")

internal fun isDegenerateResponse(text: String): Boolean = repetitionStart(text) != null

internal fun repetitionStart(text: String): Int? {
    val recentLines = lines.findAll(text).filter { it.value.isNotBlank() }.lastItems(32)
    if (recentLines.size == 32 && recentLines.all { shortWordLine.matches(it.value.trim()) }) {
        val normalized = recentLines.map { it.value.trim().trimEnd(',').lowercase(Locale.ROOT) }
        if (normalized.toSet().size <= 16) return recentLines.first().range.first
    }

    val matches = words.findAll(text).lastItems(64)
    if (matches.size < 48) return null
    val recentWords = matches.map { it.value.lowercase(Locale.ROOT) }
    // Reject a repeated suffix only after enough text distinguishes it from
    // ordinary repetition in translations and examples.
    for (period in 1..12) {
        val count = period * maxOf(5, 24 / period)
        var start = recentWords.size - count
        if (start < 0 || (start + period until recentWords.size).any {
                recentWords[it] != recentWords[it - period]
            }) continue
        while (start > 0 && recentWords[start - 1] == recentWords[start - 1 + period]) start--
        if (start > 0) return matches[start].range.first
        // Detection needs only the last few words. If the loop extends beyond
        // that window, find its actual start before saving the visible answer.
        val allMatches = words.findAll(text).toList()
        var first = allMatches.size - matches.size
        while (first > 0 && allMatches[first - 1].value.equals(allMatches[first - 1 + period].value, ignoreCase = true)) first--
        return allMatches[first].range.first
    }
    return null
}

private fun <T> Sequence<T>.lastItems(limit: Int): List<T> {
    val result = ArrayDeque<T>(limit)
    for (item in this) {
        if (result.size == limit) result.removeFirst()
        result.addLast(item)
    }
    return result
}
