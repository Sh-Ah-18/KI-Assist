package de.jarvis.offline.domain

import java.time.ZonedDateTime

private val reminderRequest = Regex(
    """(?i)^(?:jarvis[ ,]+)?(?:bitte +)?(?:kannst du mich +|könntest du mich +|erinner(?:e)? mich +|bitte erinner(?:e)? mich +|vergiss nicht[,]? +)(.+)$"""
)
private val taskPrefix = Regex("""(?i)^(?:jarvis[ ,]+)?(?:bitte )?(?:ich muss|ich will noch|ich brauche noch|ich möchte noch|ich sollte noch)\s+""")
private val uncertain = Regex("""(?i)\b(?:vielleicht|wenn|angenommen|hypothetisch|als beispiel|zum beispiel|nicht mehr|nicht erinnern|nicht speichern|kein passwort)\b""")
private val optionalDate = Regex("""(?i)\b(heute|morgen|übermorgen|montag|dienstag|mittwoch|donnerstag|freitag|samstag|sonntag|\d{4}-\d{2}-\d{2})\s+(?:um|bis)\s+(\d{1,2}(?::\d{2})?)(?:\s+uhr)?(?=\W|$)""")
private val taskQuestion = Regex("""(?i)^(?:jarvis[ ,]+)?(?:was muss ich(?: noch)? (?:tun|machen|erledigen)|welche aufgaben (?:habe ich|sind offen|stehen an)|zeig(?:e)?(?: mir)? meine aufgaben|was steht auf meiner aufgabenliste)[?.! ]*$""")
private val dateQuestion = Regex("""(?i)^(?:jarvis[ ,]+)?(?:sag(?:e)? mir (?:das )?(?:datum|die uhrzeit)(?: und (?:die uhrzeit|das datum))?|welches datum ist heute|wie lautet das datum(?: heute)?|welcher wochentag ist heute)[?.! ]*$""")

internal fun isOpenTasksQuery(text: String): Boolean = taskQuestion.matches(text.trim())
internal fun asksDeviceTime(text: String): Boolean = isDateQuery(text) || dateQuestion.matches(text.trim())

internal fun assistantTask(text: String, now: ZonedDateTime): CapturedTask? {
    val input = text.trim().trimEnd('.', '!', '?').trim()
    if(input.length !in 3..300 || uncertain.containsMatchIn(input) ||
        input.contains(Regex("""[\n\r]|[.!?]\s"""))) return null
    germanReminder(input,now)?.let { return CapturedTask(it.title,it) }
    val request = reminderRequest.matchEntire(input)
    val natural = taskPrefix.find(input)?.let { input.substring(it.range.last+1) }
    val draft = taskCommand(input) ?: request?.groupValues?.get(1) ?: natural ?: return null
    if(request == null && text.trimEnd().endsWith('?') && taskCommand(input)==null) return null
    val date = optionalDate.find(draft)
    val task = (if(date==null) draft else draft.removeRange(date.range))
        .replace(Regex("""(?i)(?:\s+erinnern|\s+hinzufügen)$"""),"")
        .replace(Regex("""(?i)^\s*(?:daran\s+)?erinnern[, :]+"""),"")
        .replace(Regex("""(?i)^\s*(?:(?:daran|bitte|später|noch)\b[, :]*|an (?:die|den|das)\s+)+"""),"")
        .replace(Regex("""(?i)\s+zu\s+(?=[\p{L}]+(?:en|ern|eln)\s*$)""")," ")
        .replace(Regex("""\s+""")," ").trim(' ', ',', ':')
    val title = task.replace(Regex("""(?i)\b(hoch|runter|an|ab|ein|auf|mit|weg)zu(laden|rufen|geben|reichen|kaufen|holen|räumen|bringen|schicken)\b""")) {
        it.groupValues[1]+it.groupValues[2]
    }
    if(natural!=null && date==null && !Regex("""(?i)\b[\p{L}]+(?:en|ern|eln)\s*$""").containsMatchIn(title)) return null
    if(title.length !in 3..200 || !title.any(Char::isLetter) ||
        Regex("""(?i)\b(?:nicht|ob ich|was ich)\b""").containsMatchIn(title)) return null
    val scheduled = date?.let { germanReminder("Erinnere mich ${it.groupValues[1]} um ${it.groupValues[2]} daran, $title",now) }
    return CapturedTask(title,scheduled)
}

internal fun taskTime(task: Task): ZonedDateTime? = runCatching {
    if(task.local.isBlank()) null else java.time.LocalDateTime.parse(task.local).atZone(java.time.ZoneId.of(task.zone))
}.getOrNull()

internal fun prioritizedTasks(tasks: List<Task>): List<Task> = tasks.filterNot(Task::done).sortedWith(
    compareBy<Task> { taskTime(it)?.toInstant() ?: java.time.Instant.MAX }.thenByDescending { it.id }
)

internal fun asideTask(tasks: List<Task>, now: ZonedDateTime, excluding: Set<Long> = emptySet()): Task? =
    prioritizedTasks(tasks).firstOrNull {
        it.id !in excluding && (taskTime(it)?.isBefore(now.plusDays(1)) ?: it.local.isBlank())
    }
