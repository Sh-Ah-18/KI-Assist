package de.jarvis.offline.domain

import java.time.*
import org.json.JSONObject

data class Message(val id: Long, val conversation: Long, val role: String, val text: String, val time: Long)
data class Conversation(val id: Long, val title: String)
data class Memory(val id: Long, val text: String, val source: Long?, val kind: String)
data class Task(val id: Long, val title: String, val local: String, val zone: String, val repeat: String, val done: Boolean, val category: String = "Allgemein")
data class Source(val title: String, val page: Int?, val text: String) { val citation get() = if(page == null) "[$title]" else "[$title, S. $page]" }
data class Card(val id: Long, val question: String, val answer: String, val due: Long, val stage: Int)
data class ReminderAction(val title: String, val local: LocalDateTime, val zone: ZoneId, val repeat: String) {
    fun instant(): Instant = validLocal(local, zone).toInstant()
    companion object {
        fun parse(text: String, now: Instant = Instant.now()): ReminderAction {
            val j = JSONObject(text.trim())
            require(j.keys().asSequence().all { j.get(it) is String }) { "Aktionsfelder müssen Textwerte sein" }
            require(j.keys().asSequence().toSet() == setOf("action", "title", "localDateTime", "zone", "repeat")) { "Ungültiges Aktionsschema" }
            require(j.getString("action") == "reminder") { "Unbekannte Aktion" }
            val title = j.getString("title").trim()
            require(title.isNotEmpty() && title.length <= 200) { "Titel fehlt oder ist zu lang" }
            val r = j.getString("repeat")
            require(r in setOf("none", "daily", "weekly")) { "Wiederholung ungültig" }
            val action = ReminderAction(title, LocalDateTime.parse(j.getString("localDateTime")), ZoneId.of(j.getString("zone")), r)
            require(action.instant().isAfter(now)) { "Der Termin liegt nicht in der Zukunft" }
            return action
        }
    }
}
fun validLocal(local: LocalDateTime, zone: ZoneId): ZonedDateTime {
    val offsets = zone.rules.getValidOffsets(local)
    require(offsets.size == 1) { "Diese Uhrzeit ist wegen der Zeitumstellung ungültig oder doppeldeutig. Bitte eine eindeutige Uhrzeit wählen." }
    return ZonedDateTime.ofStrict(local, offsets[0], zone)
}
fun nextOccurrence(local: LocalDateTime, zone: ZoneId, repeat: String, now: Instant): LocalDateTime? {
    if (repeat == "none") return null
    require(repeat in setOf("daily", "weekly"))
    var next = local
    do { next = if(repeat == "daily") next.plusDays(1) else next.plusWeeks(1) } while(!next.atZone(zone).toInstant().isAfter(now))
    // At DST gaps Android/Java shifts forward; autumn chooses the earlier occurrence.
    return next.atZone(zone).toLocalDateTime()
}
fun searchQuery(text: String): String = Regex("[\\p{L}\\p{N}]{3,}").findAll(text.lowercase()).map { it.value }.distinct().take(10).joinToString(" OR ") { "\"$it\"" }
fun reviewStage(stage: Int, remembered: Boolean): Pair<Int, Long> {
    val s = if(remembered) (stage + 1).coerceAtMost(5) else 0
    return s to listOf(1L, 1L, 3L, 7L, 14L, 30L)[s]
}

/** Deliberately narrow, deterministic grammar: ambiguous requests are never scheduled. */
fun germanReminder(text: String, now: ZonedDateTime): ReminderAction? {
    val intro = "(?:erinnere mich|erinnerung|termin(?: eintragen)?|aufgabe(?: hinzufügen)?|(?:erstelle|füge hinzu) (?:einen termin|eine aufgabe))"
    val days = "heute|morgen|übermorgen|montag|dienstag|mittwoch|donnerstag|freitag|samstag|sonntag|\\d{4}-\\d{2}-\\d{2}"
    val pattern = Regex("(?i)^(?:jarvis[, ]+)?$intro[: ]+($days) um (\\d{1,2})(?::(\\d{2}))?(?: uhr)?[,: ]+(?:daran[:, ]*)?(.+)$")
    val match=pattern.matchEntire(text.trim()) ?: return null
    val day=match.groupValues[1].lowercase()
    val weekdays = listOf("montag","dienstag","mittwoch","donnerstag","freitag","samstag","sonntag")
    val date = when(day) {
        "heute" -> now.toLocalDate()
        "morgen" -> now.toLocalDate().plusDays(1)
        "übermorgen" -> now.toLocalDate().plusDays(2)
        in weekdays -> now.toLocalDate().with(java.time.temporal.TemporalAdjusters.nextOrSame(DayOfWeek.of(weekdays.indexOf(day)+1)))
        else -> LocalDate.parse(day)
    }
    val local=date.atTime(match.groupValues[2].toInt(),match.groupValues[3].ifBlank { "0" }.toInt())
    val title=match.groupValues[4].trim().removePrefix("zu ").take(200)
    require(title.isNotBlank())
    val result=ReminderAction(title,local,now.zone,"none")
    require(result.instant().isAfter(now.toInstant())) { "Der Termin liegt in der Vergangenheit. Bitte Datum und Uhrzeit präzisieren." }
    return result
}
fun ReminderAction.json(): String = JSONObject().put("action","reminder").put("title",title).put("localDateTime",local.toString()).put("zone",zone.id).put("repeat",repeat).toString()
