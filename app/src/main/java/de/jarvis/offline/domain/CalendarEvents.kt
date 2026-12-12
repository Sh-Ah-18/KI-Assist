package de.jarvis.offline.domain

import net.fortuna.ical4j.model.Recur
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.time.temporal.ChronoUnit
import java.time.temporal.Temporal
import java.time.temporal.TemporalAdjusters
import java.time.temporal.TemporalAmount
import java.util.Locale
import java.util.Properties
import java.util.ServiceConfigurationError
import java.util.zip.ZipInputStream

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

private const val calendarBytes = 3 * 1024 * 1024
private const val eventLimit = 20_000
private const val sourceEventLimit = 4_000
private val parsedDateTime = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmss", Locale.ROOT)
    .withResolverStyle(ResolverStyle.STRICT)
private val timedValue = Regex("(\\d{8}T\\d{4}(?:\\d{2})?)(Z|[+-]\\d{4})?", RegexOption.IGNORE_CASE)
private val timezoneAliases by lazy {
    Properties().apply {
        for (resource in listOf("model/tz.alias", "transform/compliance/msTimezoneNames", "transform/compliance/msTimezoneIds")) {
            CalendarEvent::class.java.getResourceAsStream("/net/fortuna/ical4j/$resource")?.use { load(it) }
        }
    }
}

fun readCalendar(input: InputStream, now: ZonedDateTime): CalendarImport {
    val bytes = boundedCalendarBytes(input, calendarBytes)
    val combined = CalendarAccumulator(now)
    if (bytes.size >= 4 && bytes[0] == 80.toByte() && bytes[1] == 75.toByte()) {
        var remaining = calendarBytes
        var entries = 0
        var calendars = 0
        ZipInputStream(bytes.inputStream()).use { archive ->
            while (true) {
                val entry = archive.nextEntry ?: break
                require(++entries <= 128) { "Der Kalender-ZIP enthält zu viele Dateien." }
                val data = boundedCalendarBytes(archive, remaining)
                remaining -= data.size
                val name = entry.name.substringAfterLast('/')
                if (!entry.isDirectory && name.endsWith(".ics", ignoreCase = true) && !name.startsWith("._")) {
                    combined.add(data)
                    calendars++
                }
            }
        }
        require(calendars > 0) { "Der ZIP-Export enthält keine ICS-Datei." }
    } else combined.add(bytes)
    return combined.result()
}

private fun boundedCalendarBytes(input: InputStream, limit: Int): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(8192)
    while (true) {
        val read = input.read(buffer, 0, minOf(buffer.size, limit - output.size() + 1))
        if (read < 0) return output.toByteArray()
        require(output.size() + maxOf(read,1) <= limit) { "Der Kalender enthält mehr als 3 MB Daten." }
        if (read == 0) {
            val byte = input.read()
            if (byte < 0) return output.toByteArray()
            output.write(byte)
        } else output.write(buffer,0,read)
    }
}

private data class IcsField(val name: String, val parameters: String, val value: String) {
    fun parameter(key: String): String? = Regex("(?:^|;)${key}=(?:\"([^\"]*)\"|([^;]*))", RegexOption.IGNORE_CASE)
        .find(parameters)?.groupValues?.let { it[1].ifBlank { it[2] }.trim() }
}

private fun field(line: String): IcsField? {
    var quoted = false
    val separator = line.indexOfFirst { character ->
        if (character == '"') quoted = !quoted
        character == ':' && !quoted
    }
    if (separator <= 0) return null
    val header = line.substring(0,separator)
    return IcsField(header.substringBefore(';').uppercase(Locale.ROOT), header.substringAfter(';', ""), line.substring(separator+1))
}

private class CalendarAccumulator(private val now: ZonedDateTime) {
    private val events = linkedSetOf<CalendarEvent>()
    private var sources = 0
    private var skipped = 0
    private val eventProperties = setOf("UID", "DTSTART", "DTEND", "DURATION", "SUMMARY", "STATUS", "RRULE", "EXRULE", "EXDATE", "RDATE", "RECURRENCE-ID")

    fun add(bytes: ByteArray) {
        // Read only relevant VEVENT fields. CalendarBuilder registers global timezone providers
        // and initializes desktop service loaders, even when the file contains only one event.
        val charSet = if (bytes.size >= 2 && ((bytes[0] == 0xff.toByte() && bytes[1] == 0xfe.toByte()) ||
            (bytes[0] == 0xfe.toByte() && bytes[1] == 0xff.toByte()))) Charsets.UTF_16 else Charsets.UTF_8
        val components = ArrayDeque<String>()
        val records = mutableListOf<List<IcsField>>()
        val aliases = mutableMapOf<String, String>()
        var record: MutableList<IcsField>? = null
        var zoneId: String? = null
        var zoneLocation: String? = null
        val zoneOffsets = mutableSetOf<String>()
        var complete = false
        fun consume(line: String) {
            val item = field(line) ?: return
            if (item.name == "BEGIN") {
                val component = item.value.trim().uppercase(Locale.ROOT)
                require(components.size < 12 && (components.isNotEmpty() || component == "VCALENDAR")) {
                    "Die Datei ist kein lesbarer ICS-Kalender."
                }
                components.addLast(component)
                if (components.size == 2 && component == "VEVENT") record = mutableListOf()
                return
            }
            if (item.name == "END") {
                val component = item.value.trim().uppercase(Locale.ROOT)
                require(components.lastOrNull() == component) { "Die ICS-Datei ist unvollständig oder beschädigt." }
                if (components.size == 2 && component == "VEVENT") {
                    require(++sources <= sourceEventLimit) { "Der Kalender enthält mehr als 4.000 Termine." }
                    record?.let(records::add)
                    record = null
                }
                if (components.size == 2 && component == "VTIMEZONE") {
                    val alternate = zoneLocation ?: zoneOffsets.singleOrNull()
                    if (alternate != null) zoneId?.let { aliases[it] = alternate }
                    zoneId = null
                    zoneLocation = null
                    zoneOffsets.clear()
                }
                if (component == "VCALENDAR") complete = true
                components.removeLast()
                return
            }
            if (components.size == 2 && components.last() == "VEVENT" && item.name in eventProperties) record?.add(item)
            if (components.getOrNull(1) == "VTIMEZONE") {
                if (components.size == 2 && item.name == "TZID") zoneId = item.value.trim()
                if (components.size == 2 && item.name == "X-LIC-LOCATION") zoneLocation = item.value.trim()
                if (components.size == 3 && item.name == "TZOFFSETTO") zoneOffsets += item.value.trim()
            }
        }
        bytes.inputStream().bufferedReader(charSet).useLines { lines ->
            var unfolded = StringBuilder()
            lines.forEach { raw ->
                val line = raw.removePrefix("\uFEFF")
                if (line.startsWith(' ') || line.startsWith('\t')) unfolded.append(line,1,line.length)
                else {
                    consume(unfolded.toString())
                    unfolded = StringBuilder(line)
                }
            }
            consume(unfolded.toString())
        }
        require(complete && components.isEmpty()) { "Die Datei ist kein vollständiger ICS-Kalender." }
        val overrides = records.mapNotNull { item ->
            val id = item.named("UID")?.value ?: return@mapNotNull null
            val recurrence = item.named("RECURRENCE-ID") ?: return@mapNotNull null
            try { id to date(recurrence, aliases).asInstant(now.zone) }
            catch (_: IllegalArgumentException) { null }
            catch (_: DateTimeException) { null }
        }.toSet()
        for (item in records) {
            if (item.named("STATUS")?.value.equals("CANCELLED", ignoreCase = true)) continue
            val parsed = try { occurrences(item, aliases, overrides) }
            catch (e: CalendarTooLarge) { throw e }
            catch (_: Exception) { skipped++; continue }
            catch (_: LinkageError) { skipped++; continue }
            catch (_: ServiceConfigurationError) { skipped++; continue }
            for (event in parsed) {
                events += event
                if (events.size > eventLimit) throw CalendarTooLarge()
            }
        }
    }

    fun result(): CalendarImport {
        require(sources > 0) { "Der ICS-Kalender enthält keine Termine (VEVENT)." }
        return CalendarImport(events.sortedBy { it.start }, skipped)
    }

    private fun occurrences(
        item: List<IcsField>, aliases: Map<String, String>, overrides: Set<Pair<String, Instant>>
    ): List<CalendarEvent> {
        val start = date(requireNotNull(item.named("DTSTART")), aliases)
        val allDay = start is LocalDate
        val title = item.named("SUMMARY")?.value?.let(::calendarTitle) ?: "Termin ohne Titel"
        val duration = item.named("DTEND")?.let { length(start, date(it,aliases)) }
            ?: item.named("DURATION")?.value?.let { duration(it,allDay) }
            ?: if (allDay) Period.ofDays(1) else Duration.ZERO
        val override = item.named("RECURRENCE-ID") != null
        val id = item.named("UID")?.value
        val rules = item.filter { it.name == "RRULE" }
        val extra = item.filter { it.name == "RDATE" }
        val occurrences = linkedMapOf<Temporal, TemporalAmount>()
        fun add(begin: Temporal, span: TemporalAmount) {
            occurrences[begin] = span
            if (occurrences.size > eventLimit) throw CalendarTooLarge()
        }
        if (override || (rules.isEmpty() && extra.isEmpty())) add(start,duration)
        else {
            val from = boundary(start,now.minusYears(1).toLocalDate())
            val until = boundary(start,now.plusYears(2).toLocalDate())
            if (rules.isEmpty()) add(start,duration)
            else for (rule in rules) recurrence(rule.value,start,from.minus(duration),until) { add(it,duration) }
            for (property in extra) for (value in property.value.split(',')) {
                val first = date(property.copy(value = value.substringBefore('/')),aliases)
                val second = value.substringAfter('/',"")
                val span = when {
                    second.isEmpty() -> duration
                    second.startsWith('P',ignoreCase=true) -> duration(second,allDay)
                    else -> length(first,date(property.copy(value=second),aliases))
                }
                add(first,span)
            }
            val first = from.asInstant(now.zone)
            val last = until.asInstant(now.zone)
            occurrences.entries.removeAll { (begin, span) ->
                begin.asInstant(now.zone) >= last || begin.plus(span).asInstant(now.zone) < first
            }
        }
        val excluded = mutableSetOf<Instant>()
        for (property in item.filter { it.name == "EXDATE" }) for (value in property.value.split(',')) {
            excluded += date(property.copy(value=value),aliases).asInstant(now.zone)
        }
        for (rule in item.filter { it.name == "EXRULE" }) {
            recurrence(rule.value,start,boundary(start,now.minusYears(1).toLocalDate()).minus(duration),
                boundary(start,now.plusYears(2).toLocalDate())) { excluded += it.asInstant(now.zone) }
        }
        return occurrences.mapNotNull { (begin, span) ->
            val instant = begin.asInstant(now.zone)
            if (instant in excluded || (!override && id != null && (id to instant) in overrides)) return@mapNotNull null
            val minimum = if (allDay) instant.plusSeconds(86400) else instant.plusMillis(1)
            CalendarEvent(title, instant, maxOf(minimum,begin.plus(span).asInstant(now.zone)),allDay)
        }
    }

    private fun length(start: Temporal, end: Temporal): TemporalAmount = if (start is LocalDate && end is LocalDate) {
        Period.ofDays(ChronoUnit.DAYS.between(start,end).toInt().coerceAtLeast(1))
    } else Duration.between(start.asInstant(now.zone),end.asInstant(now.zone)).coerceAtLeast(Duration.ZERO)
}

private class CalendarTooLarge : IllegalArgumentException("Zu viele Kalendertermine. Bitte importiere einen kürzeren Zeitraum.")
private fun List<IcsField>.named(name: String) = firstOrNull { it.name == name }

private fun date(field: IcsField, aliases: Map<String, String>): Temporal {
    val text = field.value.trim()
    if (text.length == 8) return LocalDate.parse(text,DateTimeFormatter.BASIC_ISO_DATE)
    val match = requireNotNull(timedValue.matchEntire(text)) { "Ungültige Kalenderzeit." }
    val wall = match.groupValues[1].uppercase(Locale.ROOT)
    val local = LocalDateTime.parse(if (wall.length == 13) wall + "00" else wall,parsedDateTime)
    val offset = match.groupValues[2]
    if (offset.isNotEmpty()) return local.atZone(ZoneOffset.of(offset.uppercase(Locale.ROOT)))
    val id = field.parameter("TZID")?.takeIf(String::isNotEmpty) ?: return local
    val zone = try { ZoneId.of(timezoneAliases.getProperty(id,id),ZoneId.SHORT_IDS) }
    catch (e: DateTimeException) {
        val alternate = aliases[id] ?: throw e
        ZoneId.of(timezoneAliases.getProperty(alternate,alternate),ZoneId.SHORT_IDS)
    }
    return local.atZone(zone)
}

private fun duration(text: String, allDay: Boolean): TemporalAmount {
    val weeks = Regex("P(\\d{1,6})W", RegexOption.IGNORE_CASE).matchEntire(text)?.groupValues?.get(1)?.toLong()
    val exact = if (weeks != null) Duration.ofDays(weeks * 7) else Duration.parse(text)
    require(exact.toDays() <= 365_250) { "Der Termin dauert zu lange." }
    return if (allDay) Period.ofDays(exact.toDays().coerceAtLeast(1).toInt()) else exact.coerceAtLeast(Duration.ZERO)
}

private fun boundary(seed: Temporal, day: LocalDate): Temporal = when (seed) {
    is LocalDate -> day
    is LocalDateTime -> day.atStartOfDay()
    is ZonedDateTime -> day.atStartOfDay(seed.zone)
    else -> error("Ungültiger Kalenderzeitraum.")
}

private fun recurrence(rule: String, seed: Temporal, from: Temporal, until: Temporal, add: (Temporal) -> Unit) {
    require(rule.length <= 2048) { "Die Serienregel ist zu komplex." }
    val limits = rule.uppercase(Locale.ROOT).split(';').associate { it.substringBefore('=') to it.substringAfter('=', "") }
    require(limits["FREQ"] in setOf("DAILY","WEEKLY","MONTHLY","YEARLY")) { "Nicht unterstützte Serienregel." }
    val candidatesPerDay = listOf("BYHOUR", "BYMINUTE", "BYSECOND").fold(1) { count,key -> count * (limits[key]?.split(',')?.size ?: 1) }
    val durationDays = ChronoUnit.DAYS.between(LocalDate.from(seed),LocalDate.from(until)).coerceAtLeast(0)
    require(candidatesPerDay <= 96 && durationDays * candidatesPerDay <= 300_000 &&
        (limits["INTERVAL"]?.toIntOrNull() ?: 1) in 1..10_000) { "Die Serienregel ist zu komplex." }
    Recur<Temporal>(rule.uppercase(Locale.ROOT)).getDatesAsStream(seed,from,until,eventLimit+1).use { dates ->
        val iterator = dates.iterator()
        var count = 0
        while (iterator.hasNext()) {
            if (++count > eventLimit) throw CalendarTooLarge()
            add(iterator.next())
        }
    }
}

private fun Temporal.asInstant(zone: ZoneId): Instant = when (this) {
    is LocalDate -> atStartOfDay(ZoneOffset.UTC).toInstant()
    is LocalDateTime -> atZone(zone).toInstant()
    else -> Instant.from(this)
}

private fun calendarTitle(text: String): String = Regex("\\\\([nN,;\\\\])").replace(text) { match ->
    match.groupValues[1].let { if (it.equals("n",ignoreCase=true)) " " else it }
}.replace(Regex("\\s+")," ").trim().take(300).ifEmpty { "Termin ohne Titel" }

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
