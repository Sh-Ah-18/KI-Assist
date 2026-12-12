package de.jarvis.offline.domain

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZonedDateTime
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

internal fun agendaReply(request: AgendaRequest, events: List<CalendarEvent>, tasks: List<Task>, now: ZonedDateTime): String {
    val range=request.range
    val today=now.toLocalDate()
    val due=prioritizedTasks(tasks).mapNotNull { task ->
        val at=taskTime(task)?.withZoneSameInstant(now.zone)
        val day=at?.toLocalDate()
        if(at!=null && day!=null && day>=range.start && day<range.end) "- ${task.title} · ${deviceDate(at)}"
        else if(day==null && task.local.isBlank() && !request.preparation && today>=range.start && today<range.end)
            "- ${task.title} · ohne Datum"
        else null
    }
    val header = if(request.deadline) {
        "Bis einschließlich ${AgendaRange(range.end.minusDays(1),range.end).title()}"
    } else range.title()
    return buildString {
        append(header)
        if(events.isNotEmpty()) {
            append(if(request.preparation) "\n\n**Vorbereiten für deine Termine**\n" else "\n\n**Kalendertermine**\n")
            append(events.sortedBy(CalendarEvent::start).joinToString("\n") { event ->
                if(request.preparation) "- ${event.title} vorbereiten · ${event.timeLabel(now.zone)}"
                else "- ${event.label(now.zone)}"
            })
        }
        if(due.isNotEmpty()) append("\n\n**Offene Aufgaben**\n"+due.joinToString("\n"))
        if(events.isEmpty() && due.isEmpty()) append("\n\nFür diesen Zeitraum finde ich keine Kalendertermine oder offenen Aufgaben mit passendem Datum.")
    }
}
