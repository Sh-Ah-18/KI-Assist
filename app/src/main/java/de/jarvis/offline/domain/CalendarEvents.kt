package de.jarvis.offline.domain

import net.fortuna.ical4j.data.CalendarBuilder
import net.fortuna.ical4j.model.Period
import net.fortuna.ical4j.model.Property
import net.fortuna.ical4j.model.component.VEvent
import net.fortuna.ical4j.model.property.RecurrenceId
import net.fortuna.ical4j.model.property.DtEnd
import java.io.InputStream
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.temporal.Temporal
import java.time.temporal.TemporalAdjusters
import java.util.Locale

data class CalendarEvent(val title: String, val start: Instant, val end: Instant, val allDay: Boolean) {
    fun label(zone: ZoneId): String {
        if (allDay) {
            val first = start.atZone(ZoneOffset.UTC).toLocalDate()
            val last = end.minusMillis(1).atZone(ZoneOffset.UTC).toLocalDate()
            return "${first.format(shortDate)}${if (last != first) "–${last.format(shortDate)}" else ""} ganztägig · $title"
        }
        val from = start.atZone(zone)
        val until = end.atZone(zone)
        val through = when {
            end <= start.plusMillis(1) -> ""
            from.toLocalDate() == until.toLocalDate() -> "–${until.format(clockTime)}"
            else -> " bis ${until.format(dateTime)}"
        }
        return "${from.format(dateTime)}$through · $title"
    }
}

private val german = Locale.GERMANY
private val shortDate = DateTimeFormatter.ofPattern("EEE, dd.MM.", german)
private val clockTime = DateTimeFormatter.ofPattern("HH:mm", german)
private val dateTime = DateTimeFormatter.ofPattern("EEE, dd.MM., HH:mm", german)
private val fullDate = DateTimeFormatter.ofPattern("EEEE, d. MMMM uuuu", german)

fun deviceDate(now: ZonedDateTime): String = "${now.format(fullDate)}, ${now.format(clockTime)} Uhr"

data class CalendarImport(val events: List<CalendarEvent>, val skipped: Int)

fun readCalendar(input: InputStream, now: ZonedDateTime): CalendarImport {
    // An imported VTIMEZONE can declare a URL. Use only its local definition.
    System.setProperty("net.fortuna.ical4j.timezone.update.enabled", "false")
    val calendar = CalendarBuilder().build(input)
    val entries = calendar.getComponents<VEvent>("VEVENT")
    require(entries.isNotEmpty()) { "Die ICS-Datei enthält keine Termine (VEVENT)." }
    require(entries.size <= 4000) { "Die ICS-Datei enthält mehr als 4.000 Termine." }

    val overrides = entries.mapNotNull { event ->
        val uid = event.value(Property.UID) ?: return@mapNotNull null
        val recurrence = event.getProperty<RecurrenceId<Temporal>>(Property.RECURRENCE_ID).orElse(null)
            ?: return@mapNotNull null
        uid to recurrence.date.asInstant(now.zone)
    }.toSet()
    val events = linkedSetOf<CalendarEvent>()
    var skipped = 0
    for (event in entries) {
        if (event.value(Property.STATUS).equals("CANCELLED", ignoreCase = true)) continue
        val start = event.getDateTimeStart<Temporal>()?.date
        if (start == null) { skipped++; continue }
        val allDay = start is LocalDate
        val title = event.value(Property.SUMMARY)?.replace(Regex("\\s+"), " ")?.trim()?.take(300)
            ?.takeIf { it.isNotEmpty() } ?: "Termin ohne Titel"
        val uid = event.value(Property.UID)
        val isOverride = event.value(Property.RECURRENCE_ID) != null
        val rules = event.getProperties<Property>(Property.RRULE) + event.getProperties<Property>(Property.EXRULE)
        if (rules.any { !Regex("(?:^|;)FREQ=(DAILY|WEEKLY|MONTHLY|YEARLY)(?:;|$)").containsMatchIn(it.value) }) {
            skipped++
            continue
        }
        val recurring = !isOverride && (rules.isNotEmpty() || event.getProperties<Property>(Property.RDATE).isNotEmpty())
        val explicitEnd = event.getProperty<DtEnd<Temporal>>(Property.DTEND).orElse(null)?.date
        val duration = event.duration?.duration
        val end = explicitEnd ?: when {
            start is LocalDate && duration is Duration -> start.plusDays(maxOf(1,duration.toDays()))
            duration != null -> start.plus(duration)
            start is LocalDate -> start.plusDays(1)
            else -> start
        }
        val periods = if (recurring) {
            if (allDay && explicitEnd == null) {
                event.removeAll<VEvent>(Property.DURATION)
                event.add<VEvent>(DtEnd(end))
            }
            val from = now.minusYears(1).toLocalDate()
            val to = now.plusYears(2).toLocalDate()
            val zone = when (start) {
                is ZonedDateTime -> start.zone
                is OffsetDateTime -> start.offset
                is Instant -> ZoneOffset.UTC
                else -> now.zone
            }
            val range = when (start) {
                is LocalDate -> Period(from, to)
                is LocalDateTime -> Period(from.atStartOfDay(), to.atStartOfDay())
                else -> Period(from.atStartOfDay(zone), to.atStartOfDay(zone))
            }
            event.calculateRecurrenceSet<Temporal>(range)
        } else setOf(Period(start, end))
        for (period in periods) {
            val startInstant = period.start.asInstant(now.zone)
            if (!isOverride && (uid to startInstant) in overrides) continue
            val minimumEnd = if (allDay) startInstant.plusSeconds(86400) else startInstant.plusMillis(1)
            events += CalendarEvent(title, startInstant, maxOf(minimumEnd, period.end.asInstant(now.zone)), allDay)
            require(events.size <= 20_000) { "Zu viele Kalendertermine. Bitte importiere einen kürzeren Zeitraum." }
        }
    }
    return CalendarImport(events.sortedBy { it.start }, skipped)
}

private fun VEvent.value(name: String): String? = getProperty<Property>(name).orElse(null)?.value

private fun Temporal.asInstant(zone: ZoneId): Instant = when (this) {
    is LocalDate -> atStartOfDay(ZoneOffset.UTC).toInstant()
    is LocalDateTime -> atZone(zone).toInstant()
    else -> Instant.from(this)
}

data class AgendaRange(val start: LocalDate, val end: LocalDate) {
    fun title(): String = if (start.plusDays(1) == end) start.format(fullDate)
        else "${start.format(shortDate)} bis ${end.minusDays(1).format(shortDate)}"
}

fun agendaRange(input: String, today: LocalDate): AgendaRange? {
    val question = input.lowercase(german)
    if (Regex("^\\s*(was (heißt|bedeutet|ist)|erkläre|übersetze|wann)\\b").containsMatchIn(question)) return null
    if (!Regex("\\b(kalender|termine?|agenda)\\b|was (habe ich|steht).*\\b(an|heute|morgen|übermorgen|woche)\\b").containsMatchIn(question)) return null
    val date = Regex("\\b\\d{4}-\\d{2}-\\d{2}\\b").find(question)?.value?.let(LocalDate::parse)
        ?: when {
            Regex("\\bübermorgen\\b").containsMatchIn(question) -> today.plusDays(2)
            Regex("\\bmorgen\\b").containsMatchIn(question) -> today.plusDays(1)
            Regex("\\bheute\\b").containsMatchIn(question) -> today
            else -> null
        }
    if (date != null) return AgendaRange(date, date.plusDays(1))
    val monday = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    if ("nächste woche" in question) return AgendaRange(monday.plusWeeks(1), monday.plusWeeks(2))
    if ("diese woche" in question) return AgendaRange(monday, monday.plusWeeks(1))
    return AgendaRange(today, today.plusWeeks(1))
}
