package de.jarvis.offline.domain

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.util.Locale

internal data class AgendaRequest(
    val range: AgendaRange,
    val preparation: Boolean,
    val deadline: Boolean = false
)

private val greetings = Regex("""^(?:(?:ey|jo|hey|hallo|jarvis|okay|ok)[!, .:]+)+""")
private val otherIntent = Regex("""^(?:was (?:heißt|bedeutet)|erklär\p{L}*|übersetz\p{L}*|wann|erinner(?:e)? mich|notier(?:e)?|trag(?:e)?|speicher(?:e)?|füg(?:e)?)\b""")
private val agendaNoun = Regex("""\b(?:kalender(?:termine)?|termine?|agenda|aufgaben|deadlines?|abgaben?|fristen?)\b""")
private val scheduleQuestion = Regex("""\bwas (?:hab(?:e)? ich|steht|liegt|ist)\b""")
private val obligation = Regex("""\b(?:was (?:muss|soll) ich|was ich\b.*\b(?:muss|soll))\b""")
private val preparationWord = Regex("""\bvorbereit\p{L}*\b""")
private val weekdays = listOf("montag", "dienstag", "mittwoch", "donnerstag", "freitag", "samstag", "sonntag")
private val weekdayArgument = "(?:(?:nächst\\p{L}*|kommend\\p{L}*)\\s+)?(?:${weekdays.joinToString("|")})"
private val dayArgument = "(?:$weekdayArgument|übermorgen|morgen|heute|\\d{4}-\\d{2}-\\d{2}|\\d{1,2}\\.\\d{1,2}(?:\\.\\d{4})?\\.?)"
private val day = Regex("""\b($dayArgument)(?![\p{L}\d])""")
private val onDay = Regex("""\b(?:am|für(?: den)?)\s+($dayArgument)(?![\p{L}\d])""")
private val byDay = Regex("""\bbis(?:\s+(?:zum|einschließlich))*\s+($dayArgument)(?![\p{L}\d])""")
private val betweenDays = Regex("""\bv(?:on|om)\s+($dayArgument)\s+bis(?:\s+(?:zum|einschließlich))*\s+($dayArgument)(?![\p{L}\d])""")
private val nextWeek = Regex("""\bnächst\p{L}* Woche\b""",RegexOption.IGNORE_CASE)
private val thisWeek = Regex("""\bdies\p{L}* Woche\b""",RegexOption.IGNORE_CASE)
private val weekend = Regex("""\b(?:am|dies\p{L}*|nächst\p{L}*) Wochenende\b""")
private val monthDay = Regex("""(\d{1,2})\.(\d{1,2})(?:\.(\d{4}))?\.?""")

private fun agendaText(input: String): String = input.trim().lowercase(Locale.GERMAN).replace(greetings, "")

private fun agendaIntent(question: String, hasDate: Boolean): Boolean {
    if(otherIntent.containsMatchIn(question) || Regex("""^was ist (?:ein|eine|der|das|die)\b""").containsMatchIn(question)) return false
    return agendaNoun.containsMatchIn(question) ||
        (hasDate && (scheduleQuestion.containsMatchIn(question) || obligation.containsMatchIn(question))) ||
        (preparationWord.containsMatchIn(question) && Regex("""\bwas\b""").containsMatchIn(question))
}

private fun parseDay(label: String, today: LocalDate, weekdayStart: LocalDate = today): LocalDate {
    val weekday = weekdays.indexOf(label.substringAfterLast(' '))
    if(weekday>=0) {
        val relative = if(label.startsWith("nächst") || label.startsWith("kommend")) TemporalAdjusters.next(DayOfWeek.of(weekday+1))
            else TemporalAdjusters.nextOrSame(DayOfWeek.of(weekday+1))
        return weekdayStart.with(relative)
    }
    when(label) {
        "heute" -> return today
        "morgen" -> return today.plusDays(1)
        "übermorgen" -> return today.plusDays(2)
    }
    val date = monthDay.matchEntire(label) ?: return LocalDate.parse(label)
    val (day,month,year) = date.destructured
    val local = LocalDate.of(year.toIntOrNull() ?: today.year,month.toInt(),day.toInt())
    return if(year.isEmpty() && local<today) local.plusYears(1) else local
}

private fun explicitAgendaRange(question: String, today: LocalDate): Pair<AgendaRange, Boolean>? {
    betweenDays.find(question)?.let { match ->
        val first=parseDay(match.groupValues[1],today)
        val last=parseDay(match.groupValues[2],today,weekdayStart=first)
        require(last>=first) { "Das Ende des Zeitraums liegt vor seinem Beginn." }
        return AgendaRange(first,last.plusDays(1)) to false
    }
    byDay.find(question)?.let { match ->
        val last=parseDay(match.groupValues[1],today)
        require(last>=today) { "Die Frist liegt vor dem heutigen Tag." }
        return AgendaRange(today,last.plusDays(1)) to true
    }
    val monday=today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    (onDay.find(question) ?: day.find(question))?.let { match ->
        val base = if(nextWeek.containsMatchIn(question)) monday.plusWeeks(1) else today
        val date=parseDay(match.groupValues[1],today,weekdayStart=base)
        return AgendaRange(date,date.plusDays(1)) to false
    }
    if(nextWeek.containsMatchIn(question)) return AgendaRange(monday.plusWeeks(1),monday.plusWeeks(2)) to false
    if(thisWeek.containsMatchIn(question)) return AgendaRange(monday,monday.plusWeeks(1)) to false
    weekend.find(question)?.let { match ->
        val start=monday.plusDays(5).plusWeeks(if(match.value.startsWith("nächst")) 1 else 0)
        return AgendaRange(start,start.plusDays(2)) to false
    }
    return null
}

internal fun agendaRequest(input: String, today: LocalDate, previousUserInputs: List<String> = emptyList()): AgendaRequest? {
    val question=agendaText(input)
    val hasDate=day.containsMatchIn(question) || nextWeek.containsMatchIn(question) ||
        thisWeek.containsMatchIn(question) || weekend.containsMatchIn(question)
    if(!agendaIntent(question,hasDate)) return null
    val preparation=preparationWord.containsMatchIn(question) || obligation.containsMatchIn(question)
    val priorRange = if(!hasDate && preparation) previousUserInputs.asSequence().take(3)
        .map(::agendaText)
        .filter { agendaIntent(it, hasDate=true) }
        .mapNotNull { runCatching { explicitAgendaRange(it,today) }.getOrNull() }
        .firstOrNull()
    else null
    val (range,deadline) = explicitAgendaRange(question,today) ?: priorRange ?: (AgendaRange(today,today.plusWeeks(1)) to false)
    return AgendaRequest(range,preparation,deadline)
}

fun agendaRange(input: String, today: LocalDate): AgendaRange? = agendaRequest(input,today)?.range

// Match the complete registration title before removing its internal identifiers.
private val courseExportTitle = Regex(
    """(VÜ|V|Ü|P|S)\.\d+\.\d+\s+(.+?)\s+\1\s+\d[A-Z0-9]*(?:/\d[A-Z0-9]*)*_[A-Za-z0-9]+(?:/[A-Za-z0-9]+)*"""
)
private val courseCode = Regex("""\p{Lu}[\p{Lu}\d]{1,9}""")
private val spaces = Regex("""\s+""")
private val preparationDate = DateTimeFormatter.ofPattern("d. MMMM uuuu",Locale.GERMAN)
private val preparationTime = DateTimeFormatter.ofPattern("HH:mm",Locale.GERMAN)

private fun compactTitle(title: String): String = spaces.replace(title.trim(), " ")

private fun preparationName(title: String): String {
    val match = courseExportTitle.matchEntire(title) ?: return "„$title“"
    val (type,course) = match.destructured
    val activity = when(type) {
        "V" -> "Vorlesung"
        "Ü" -> "Übung"
        "P" -> "Praktikum"
        "S" -> "Seminar"
        else -> "Vorlesung mit Übung"
    }
    val article = if(type == "P" || type == "S") "das" else "die"
    val label = if(courseCode.matches(course)) "$course-$activity" else "$activity „$course“"
    return "$article $label"
}

private fun joinedItems(items: List<String>): String = if(items.size <= 1) items.firstOrNull().orEmpty()
    else items.dropLast(1).joinToString(", ") + " und " + items.last()

private fun nearbyDay(date: LocalDate, today: LocalDate): String? = when(date) {
    today -> "heute"
    today.plusDays(1) -> "morgen"
    in today.plusDays(2)..today.plusDays(6) -> date.dayOfWeek.getDisplayName(TextStyle.FULL,Locale.GERMAN)
    else -> null
}

private fun preparationPeriod(request: AgendaRequest, today: LocalDate): String {
    val first = request.range.start
    val last = request.range.end.minusDays(1)
    val day = nearbyDay(last,today)
    return when {
        request.deadline && last == today -> "Heute"
        request.deadline -> day?.let { "Bis $it" } ?: "Bis zum ${last.format(preparationDate)}"
        first == last -> day?.let { "Für $it" } ?: "Für den ${last.format(preparationDate)}"
        first == today && request.range.end == today.plusWeeks(1) -> "In den nächsten sieben Tagen"
        else -> "Vom ${first.format(preparationDate)} bis zum ${last.format(preparationDate)}"
    }
}

private fun preparationReply(
    request: AgendaRequest,
    events: List<CalendarEvent>,
    due: List<Pair<Task,ZonedDateTime>>,
    today: LocalDate
): String {
    val rawTitles = events.sortedBy(CalendarEvent::start).map { compactTitle(it.title) }
        .distinct()
    val names = rawTitles.map(::preparationName)
    val counts = names.groupingBy { it.lowercase(Locale.GERMAN) }.eachCount()
    val items = names.mapIndexed { index,name ->
        if(counts.getValue(name.lowercase(Locale.GERMAN)) == 1) name else "„${rawTitles[index]}“"
    }
    val end = request.range.end.minusDays(1)
    val tasks = due.map { (task,at) ->
        val date = at.toLocalDate()
        val target = if(date == end && (request.deadline || request.range.start == end)) ""
            else nearbyDay(date,today)?.let { "$it um " } ?: "zum ${date.format(preparationDate)} um "
        "„${compactTitle(task.title)}“ bis $target${at.format(preparationTime)} Uhr"
    }
    val actions = buildList {
        if(items.isNotEmpty()) add("${joinedItems(items)} vorbereiten")
        if(tasks.isNotEmpty()) add("die ${if(tasks.size == 1) "Aufgabe" else "Aufgaben"} ${joinedItems(tasks)} erledigen")
    }
    val period = preparationPeriod(request,today)
    return if(actions.isEmpty()) "$period finde ich keine Termine zum Vorbereiten oder fälligen Aufgaben."
        else "$period musst du ${joinedItems(actions)}."
}

internal fun agendaReply(request: AgendaRequest, events: List<CalendarEvent>, tasks: List<Task>, now: ZonedDateTime): String {
    val range=request.range
    val today=now.toLocalDate()
    val open=prioritizedTasks(tasks)
    val due=open.mapNotNull { task ->
        val at=taskTime(task)?.withZoneSameInstant(now.zone) ?: return@mapNotNull null
        if(at.toLocalDate() in range.start..<range.end) task to at else null
    }
    if(request.preparation) return preparationReply(request,events,due,today)
    val dueLines=due.map { (task,at) -> "- ${task.title} · ${deviceDate(at)}" } +
        if(today in range.start..<range.end) open.filter { it.local.isBlank() }.map { "- ${it.title} · ohne Datum" }
        else emptyList()
    val header = if(request.deadline) {
        "Bis einschließlich ${AgendaRange(range.end.minusDays(1),range.end).title()}"
    } else range.title()
    return buildString {
        append(header)
        if(events.isNotEmpty()) {
            append("\n\n**Kalendertermine**\n")
            append(events.sortedBy(CalendarEvent::start).joinToString("\n") { "- ${it.label(now.zone)}" })
        }
        if(dueLines.isNotEmpty()) append("\n\n**Offene Aufgaben**\n"+dueLines.joinToString("\n"))
        if(events.isEmpty() && dueLines.isEmpty()) append("\n\nFür diesen Zeitraum finde ich keine Kalendertermine oder offenen Aufgaben mit passendem Datum.")
    }
}
