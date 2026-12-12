package de.jarvis.offline.data

import de.jarvis.offline.domain.CalendarEvent
import de.jarvis.offline.domain.Card
import de.jarvis.offline.domain.Memory
import de.jarvis.offline.domain.Task
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.security.MessageDigest
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

data class BackupRestoreResult(
    val conversations: Int = 0,
    val memories: Int = 0,
    val tasks: Int = 0,
    val cards: Int = 0,
    val calendarEvents: Int = 0,
    val documents: Int = 0,
    val alreadyImported: Boolean = false,
    val reminderIds: Set<Long> = emptySet()
)

internal data class BackupMessage(val id: Long, val role: String, val text: String, val time: Long)
internal data class BackupConversation(val title: String, val messages: List<BackupMessage>)
internal data class BackupChunk(val document: Long?, val title: String, val page: Int?, val text: String)
internal data class BackupData(
    val fingerprint: String,
    val conversations: List<BackupConversation>,
    val memories: List<Memory>,
    val tasks: List<Task>,
    val cards: List<Card>,
    val calendar: List<CalendarEvent>,
    val chunks: List<BackupChunk>
)

private const val MAX_BACKUP_BYTES = 16 * 1024 * 1024
private const val MAX_ROWS = 30_000
private const val MAX_TEXT = 256_000

/** Parse the legacy export in full before opening any write transaction. */
internal fun readBackup(input: InputStream): BackupData {
    val digest = MessageDigest.getInstance("SHA-256")
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(16_384)
    while (true) {
        val n = input.read(buffer)
        if (n < 0) break
        require(output.size() + n <= MAX_BACKUP_BYTES) { "Die Sicherung ist größer als 16 MiB." }
        digest.update(buffer, 0, n)
        output.write(buffer, 0, n)
    }
    val fingerprint = digest.digest().joinToString("") { "%02x".format(it) }
    return try {
        val content = output.toString("UTF-8").removePrefix("\uFEFF")
        validateNesting(content)
        val json = JSONTokener(content)
        val root = json.nextValue() as? JSONObject
        require(root != null && json.nextClean() == '\u0000' && root.optString("format") == "JARVIS-v1") {
            "Wähle einen JSON-Export im Format JARVIS-v1."
        }
        parseBackup(root, fingerprint)
    } catch (e: JSONException) {
        throw IllegalArgumentException("Die JARVIS-Sicherung ist unvollständig oder ungültig.", e)
    } catch (e: DateTimeException) {
        throw IllegalArgumentException("Die Sicherung enthält ein ungültiges Datum oder eine ungültige Zeitzone.", e)
    } catch (e: ArithmeticException) {
        throw IllegalArgumentException("Die Sicherung enthält ein Datum außerhalb des unterstützten Bereichs.", e)
    }
}

private fun validateNesting(content: String) {
    var depth = 0
    var quoted = false
    var escaped = false
    for(character in content) {
        if(quoted) {
            when {
                escaped -> escaped = false
                character == '\\' -> escaped = true
                character == '"' -> quoted = false
            }
        } else when(character) {
            '"' -> quoted = true
            '{', '[' -> require(++depth <= 16) { "Die Sicherung ist zu tief verschachtelt." }
            '}', ']' -> require(--depth >= 0) { "Die Sicherung ist kein gültiger JSON-Export." }
            '\'', '/', '#' -> throw IllegalArgumentException("Die Sicherung ist kein gültiger JSON-Export.")
        }
    }
}

private fun parseBackup(root: JSONObject, fingerprint: String): BackupData {
    var visited = 0
    fun <T> rows(parent: JSONObject, key: String, decode: (JSONObject) -> T): List<T> {
        if (!parent.has(key)) return emptyList()
        val array: JSONArray = parent.getJSONArray(key)
        require(array.length() <= MAX_ROWS - visited) { "Die Sicherung enthält mehr als 30.000 Einträge." }
        visited += array.length()
        return List(array.length()) { decode(array.getJSONObject(it)) }
    }

    val messageIds = hashSetOf<Long>()
    val conversations = rows(root, "conversations") { conversation ->
        BackupConversation(conversation.text("title", 300), rows(conversation, "messages") { message ->
            val id = message.number("id")
            require(id > 0 && messageIds.add(id)) { "Die Sicherung enthält ungültige oder doppelte Nachrichtennummern." }
            val role = message.getString("role")
            require(role in setOf("user", "assistant")) { "Die Sicherung enthält eine unbekannte Nachrichtenrolle." }
            BackupMessage(id, role, message.text("text"), message.number("time"))
        })
    }
    val memories = rows(root, "memories") {
        Memory(0, it.text("text"), it.optionalNumber("source"), it.text("kind", 300, allowBlank = true))
    }
    val tasks = rows(root, "tasks") {
        val zone = ZoneId.of(it.getString("zone"))
        val local = it.getString("local")
        if (local.isNotEmpty()) LocalDateTime.parse(local).atZone(zone).toInstant().toEpochMilli()
        val repeat = it.getString("repeat")
        require(repeat in setOf("none", "daily", "weekly")) { "Die Sicherung enthält eine unbekannte Wiederholung." }
        Task(0, it.text("title", 200), local, zone.id, repeat, it.getBoolean("done"),
            it.text("category", 80, allowBlank = true))
    }
    val cards = rows(root, "cards") {
        val stage = it.number("stage")
        require(stage in 0..5) { "Die Sicherung enthält eine ungültige Lernstufe." }
        Card(0, it.text("question"), it.text("answer"), it.number("due"), stage.toInt())
    }
    val calendar = rows(root, "calendar") {
        val start = Instant.ofEpochMilli(Instant.parse(it.getString("start")).toEpochMilli())
        val end = Instant.ofEpochMilli(Instant.parse(it.getString("end")).toEpochMilli())
        require(end >= start) { "Die Sicherung enthält einen Termin mit ungültiger Dauer." }
        CalendarEvent(it.text("title", 500), start, end, it.getBoolean("allDay"))
    }
    val chunks = rows(root, "chunks") {
        val page = it.optionalNumber("page")
        require(page == null || page in 0..Int.MAX_VALUE.toLong()) { "Die Sicherung enthält eine ungültige Seitenzahl." }
        BackupChunk(it.optionalNumber("document"), it.text("title", 300), page?.toInt(), it.text("text"))
    }
    return BackupData(fingerprint, conversations, memories, tasks, cards, calendar, chunks)
}

private fun JSONObject.text(key: String, limit: Int = MAX_TEXT, allowBlank: Boolean = false): String =
    getString(key).also {
        require(it.length <= limit && (allowBlank || it.isNotBlank())) {
            "Die Sicherung enthält ein leeres oder zu langes Textfeld."
        }
    }

private fun JSONObject.number(key: String): Long {
    val value = get(key) as? Number
    return value?.toString()?.toLongOrNull() ?: throw IllegalArgumentException("Ungültige Zahl in der Sicherung.")
}

private fun JSONObject.optionalNumber(key: String): Long? = if (isNull(key)) null else number(key)
