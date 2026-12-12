package de.jarvis.offline.domain

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.temporal.TemporalAdjusters
import java.util.Locale

internal data class TaskIntent(
    val tasks: List<CapturedTask>,
    val remainingQuestion: String? = null,
    val explicit: Boolean = false,
    val timingProblem: Boolean = false,
    val unparsedExplicitDetails: Boolean = false
) {
    val task: CapturedTask? get() = tasks.firstOrNull()
}

private data class TaskDraft(val text: String, val explicit: Boolean)
private data class PlannedTask(val task: CapturedTask, val timingProblem: Boolean)

private val wake = Regex("""(?i)^(?:hey\s+)?jarvis\b[ ,:]*""")
private val naturalPrefix = Regex(
    """(?i)^(?:ich\s+)?(?:(?:muss|soll|sollte)(?:\s+noch)?|(?:will|möchte|brauche)\s+noch|darf\s+nicht\s+vergessen)\b[, :]+(?!ich\b)"""
)
private val reminderRequest = Regex(
    """(?i)^(?:(?:bitte )?erinner(?:e)? mich |vergiss nicht[, ]+|erinnerung\s*[: ]+)(.+)$"""
)
private val reminderPoliteStart = Regex(
    """(?i)^(?:kannst|könntest|würdest) du (?:bitte )?mich (?:bitte )?(.*?)erinnern[, :]+(.+)$"""
)
private val reminderPoliteEnd = Regex(
    """(?i)^(?:kannst|könntest|würdest) du (?:bitte )?mich (?:bitte )?(.+)\s+erinnern$"""
)
private val notePrefix = Regex(
    """(?i)^(?:(?:eine?|die)\s+)?(?:aufgaben?(?:liste)?(?:\s+bitte)?[: ,]+|(?:schreib(?:e)?|setz(?:e)?)\s+(?:bitte\s+)?(?:mich\s+)?auf (?:meine|die) (?:liste|aufgabenliste)[: ,]+)"""
)
private val spokenListPrefix = Regex(
    """(?i)^(?:sprich|sprech|speicher(?:e)?)\s+(?:mal\s+)?(?:paar|ein paar)?\s*(?:sachen|punkte)\s+(?:ab\s+)?unter\s+aufgaben\b[, :]*"""
)
private const val TASK_DESTINATION =
    """(?:als (?:eine )?aufgabe|unter (?:den )?aufgaben|(?:auf|in) (?:meine|die|der) aufgabenliste|auf (?:meine|die) liste)"""
private val politeRequest = Regex("""(?i)^(?:bitte\s+)?(?:(?:kannst|könntest|würdest) du\s+)?(?:(?:bitte|mir|mal)\s+)*""")
private val createTask = Regex(
    """(?i)^(?:(?:leg(?:e)?|erstell(?:e)?|füg(?:e)?|mach(?:e)?)\s+(?:(?:mir|bitte|mal)\s+)*(?:(?:eine?|die)\s+)?(?:neue\s+)?aufgabe(?:\s+(?:an|hinzu))?|(?:(?:eine?|die)\s+)?(?:neue\s+)?aufgabe\s+(?:bitte\s+)?(?:erstellen|anlegen|hinzufügen|eintragen|abspeichern|absprechen|notieren))(?:[, :]+(.*))?$"""
)
private val separableCreateTask = Regex("""(?i)^(?:leg(?:e)?|füg(?:e)?)\b""")
private val createTaskParticle = Regex("""(?i)\s+(?:an|hinzu)$""")
private val taskSaveVerb = Regex(
    """(?i)^(?:speicher(?:e)?|notier(?:e)?|schreib(?:e)?|trag(?:e)?|setz(?:e)?|pack(?:e)?|nimm|füg(?:e)?)\b(?:(?:\s+(?:dir|mir|bitte|mal|ab|ein|auf))\b(?=\s|[, :]|$)){0,4}[, :]*"""
)
private val taskDestinationEnd = Regex("""(?i)(?:^|[\s,:]+)${TASK_DESTINATION}\b(?:\s+(?:bitte|mal))*\s*(.*)$""")
private val taskDestinationStart = Regex("""(?i)^${TASK_DESTINATION}\b[, :]+""")
private val saveAction = Regex("""(?i)^(?:speichern|abspeichern|notieren|aufschreiben|eintragen|hinzufügen|setzen|packen|ab|ein|auf|hinzu)(?:\s+bitte)?$""")
private val recordAction = Regex(
    """(?i)^(?:trag(?:e)?(?:\s+(?:mir|dir|bitte|mal))*\s+ein|schreib(?:e)?(?:\s+(?:mir|dir|bitte|mal))*\s+auf|(?:speicher(?:e)?|notier(?:e)?)(?:\s+(?:mir|bitte|mal|ab))*|eintragen|aufschreiben)[, :]+(.+)$"""
)
private val taskTitleIntro = Regex("""(?i)^(?:(?:mit (?:dem )?titel|namens|für)\b[ ,:]*|[: ,]+)""")
private val trailingRequestFiller = Regex("""(?i)(?:^|[, :]+)(?:(?:mir|bitte|mal)\b[, :]*)+$""")
private val saveReference = Regex("""(?i)^(?:das(?: hier| da| eben| auch)?|dies(?:e|en)?|es|den punkt|diese aufgabe)$""")
private val repeatedReference = Regex("""(?i)[,;:]\s*(?:das|den punkt)$""")
private val referBack = Regex(
    """(?i)^(?:das|dies(?:e|en)?|das hier|das auch)\s+(?:muss|soll|sollte|möchte|will)\s+ich(?:\s+(?:noch|unbedingt))*\s+(?:machen|erledigen|fertig\s*machen|tun)$"""
)
private val restatedAction = Regex(
    """(?i)^(.+?)[,;:.–-]\s*das\s+(?:muss|soll|sollte|möchte|will)\s+ich(?:\s+(?:noch|unbedingt))*\s+(?:machen|erledigen|fertig\s*machen|tun)$"""
)
private val inversion = Regex("""(?i)^(?:muss|soll|sollte)\s+ich\b(?:\s+noch)?\s+""")
private val objectFirst = Regex("""(?i)^(.+?)\s+(?:muss|soll|sollte)\s+ich\b(?:\s+noch)?\s*(.*)$""")
private val subordinate = Regex("""(?i)^(?:dass\s+)?ich\s+(.+)\s+(?:muss|soll|sollte|möchte|will)$""")
private val readQuestion = Regex(
    """(?i)^(?:was\b|wie\b|warum\b|wieso\b|wo(?:her|hin)?\b|wer\b|welch\p{L}*\b|wann\b|kannst du\b|könntest du\b|erklär(?:e)?(?: mir)?\b|definier(?:e)?\b|sag mir\b|zeig(?:e)? mir\b|hilf mir\b)"""
)
private val informationRequest = Regex("""(?i)^(?:erklären|definieren|beschreiben|sagen|zeigen|beibringen|verraten)\b""")
private val uncertainty = Regex(
    """(?i)\b(?:vielleicht|wenn|angenommen|hypothetisch|als beispiel|zum beispiel|nicht mehr|nicht erinnern|nicht speichern|passwort|kennwort|zugangscode|api[- ]?key)\b"""
)
private val negatedAction = Regex("""(?i)\b(?:nicht|kein(?:e|en|em|er)?|ob ich|was ich)\b""")
private val metaAction = Regex(
    """(?i)^(?:dich fragen|wissen\b|dir sagen|mich fragen|mich informieren|verstehen[, ]+(?:was|wie|warum|ob))"""
)
private val actionEnds = Regex(
    """(?i)\b(?:[\p{L}-]*(?:laden|lernen|üben|arbeiten|schreiben|lesen|kaufen|machen|geben|reichen|stellen|prüfen|suchen|zahlen|ruf(?:en)?|buchen|räumen|bringen|holen|schicken|senden|bereiten|holen|abholen|sammeln|drucken|besuchen|waschen|putzen|anmelden|melden|nehmen|packen|messen|erledigen|umsetzen|fragen|streichen|bauen|erstellen|rechnen|schließen|öffnen|berechnen|planen|speichern|korrigieren|fertigstellen|abschließen)|[\p{L}-]+(?:ieren|eln|ern))\s*$"""
)
private val danglingReference = Regex("""(?i)\b(?:das|hier)\s+(?:muss|soll)\s+(?:alles|noch)\b""")
private val meaninglessTitle = Regex(
    """(?i)^(?:(?:das|es|alles|hier|da|dort|sachen|aufgaben?|aufgabenliste|etwas|irgendwas|so was|ähm?|noch|muss|ich|diese woche|morgen|heute)\b[ ,]*)*(?:tun|fertig\s*machen|machen|erledigen|lernen)?$"""
)
private val clarificationNonTitle = Regex(
    """(?i)^(?:ich\s|du\s|wir\s|er\s|sie\s|es\s|(?:muss|soll(?:te)?|kann|darf|will|möchte) (?:ich|man|du)\b|(?:erzähl(?:e)?|antwort(?:e)?|würdest du)\b|lass(?:en wir)? es\b|(?:ja(?: bitte)?|nein(?: danke)?|nichts|egal|abbrechen|vergiss es|alles klar|okay|ok|keine ahnung|weiß nicht)$)"""
)
private val separator = Regex(
    """(?i)(?:[\r\n]+|(?<=[.!?])\s+|(?:[,;]\s*|\s+(?:und|außerdem|übrigens|danach)\s+)(?=(?:(?:ich\s+(?:muss|soll|will noch|möchte noch)|(?:heute|morgen|übermorgen)\s+(?:muss|soll)\s+ich)|was\s+(?:bedeutet|heißt|ist|macht|sind)|wie\s+|warum\s+|(?:kannst|könntest) du\s+|erklär(?:e)? mir\s+|(?:speicher|notier|setz|schreib|trag|pack|nimm)(?:e)?\s+(?:das|es|mal|bitte|dir|mir))))"""
)
private val repeatedTaskCue = Regex("""(?i)\s+(?=ich\s+(?:muss|soll|will noch|möchte noch)\b)""")
private val simpleList = Regex("""(?i)\s+(?:und|sowie)\s+""")

private val days = mapOf(
    "montag" to DayOfWeek.MONDAY, "dienstag" to DayOfWeek.TUESDAY, "mittwoch" to DayOfWeek.WEDNESDAY,
    "donnerstag" to DayOfWeek.THURSDAY, "freitag" to DayOfWeek.FRIDAY, "samstag" to DayOfWeek.SATURDAY,
    "sonnabend" to DayOfWeek.SATURDAY, "sonntag" to DayOfWeek.SUNDAY
)
private val dayWord = Regex(
    """(?i)(?<![\p{L}\d])(?:(am|kommenden?|nächsten?)\s+)?(heute|morgen|übermorgen|montag|dienstag|mittwoch|donnerstag|freitag|samstag|sonnabend|sonntag|\d{4}-\d{2}-\d{2})(?![\p{L}\d])"""
)
private val dayPart = Regex("""(?i)^(?:früh|morgens?|vormittags?|mittags?|nachmittags?|abends?|nachts?)?$""")
private val leadingDays = Regex(
    """(?i)^(?:(?:(?:am|kommenden?|nächsten?)\s+)?(?:heute|morgen|übermorgen|montag|dienstag|mittwoch|donnerstag|freitag|samstag|sonnabend|sonntag|\d{4}-\d{2}-\d{2})\s+)+"""
)
private val spokenHours = listOf(
    "null", "ein", "zwei", "drei", "vier", "fünf", "sechs", "sieben", "acht", "neun", "zehn", "elf",
    "zwölf", "dreizehn", "vierzehn", "fünfzehn", "sechzehn", "siebzehn", "achtzehn", "neunzehn",
    "zwanzig", "einundzwanzig", "zweiundzwanzig", "dreiundzwanzig"
)
private val clock = Regex(
    """(?i)(?<![\p{L}\d-])(?:(um|bis|gegen)\s+)?(""" +
        (spokenHours + "eins").sortedByDescending(String::length).joinToString("|") +
        """|\d{1,2})(?::(\d{2}))?(?:\s+(uhr)\b)?(?![\p{L}\d])"""
)
private val vagueClock = Regex("""(?i)\b(?:gegen|ungefähr|circa|ca|etwa|so um|oder)\b""")
private val leadingFillers = Regex(
    """(?i)^(?:(?:dass ich|ich|daran|bitte|später|noch|hier|auch|mal|unbedingt|sofort)\b[, :]*|an (?:die|den|das)\s+)+"""
)
private val genericArticle = Regex("""(?i)^(?:d(?:ie|en|as)|meine?n?|meinen?|meiner|ein(?:en|e)?)\s+""")
private val separable = Regex(
    """(?i)\b(hoch|runter|an|ab|ein|auf|mit|weg|fertig|vor)zu(laden|rufen|geben|reichen|kaufen|holen|räumen|bringen|schicken|machen|bereiten|stellen|schreiben|nehmen)\b"""
)
private val infinitiveMarker = Regex("""(?i)\s+zu\s+(?=[\p{L}-]+(?:en|ern|eln)\s*$)""")

private val taskQuestion = Regex(
    """(?i)^(?:was muss ich(?: noch)? (?:tun|machen|erledigen)|welche (?:offenen )?aufgaben (?:habe ich|sind offen|stehen an)|zeig(?:e)?(?: mir)? meine (?:offenen )?aufgaben|was steht auf meiner aufgabenliste|(?:(?:kannst|könntest|würdest) du (?:(?:bitte|mir) )*)?(?:meine (?:offenen )?)?aufgaben(?:liste)? (?:zeigen|vorlesen|auflisten|anzeigen|öffnen|aufrufen|lesen))[?.! ]*$"""
)
private val dateQuestion = Regex("""(?i)^(?:jarvis[ ,]+)?(?:sag(?:e)? mir (?:das )?(?:datum|die uhrzeit)(?: und (?:die uhrzeit|das datum))?|welches datum ist heute|wie lautet das datum(?: heute)?|welcher wochentag ist heute)[?.! ]*$""")

internal fun isOpenTasksQuery(text: String): Boolean = taskQuestion.matches(wake.replaceFirst(text.trim(), ""))
internal fun asksDeviceTime(text: String): Boolean = isDateQuery(text) || dateQuestion.matches(text.trim())

/** Parse explicit and concrete spoken intentions. No notification gets an inferred date or time. */
internal fun taskIntent(text: String, now: ZonedDateTime, previousUserMessage: String? = null): TaskIntent? {
    val input = wake.replaceFirst(text.trim(), "").trim()
    if (input.length !in 3..1200 || isOpenTasksQuery(input)) return null

    val tasks = mutableListOf<CapturedTask>()
    val questions = mutableListOf<String>()
    var explicit = false
    var timingProblem = false
    var unparsedExplicitDetails = false
    for (segment in separator.split(input).take(12)) {
        val clause = segment.trim().trimEnd('.', '!', '?', ',').trim()
        if (clause.isEmpty()) continue
        val draft = taskDraft(clause, segment.trimEnd().endsWith('?'))
        val explicitReference = draft?.explicit == true && saveReference.matches(draft.text)
        if (explicitReference || referBack.matches(clause)) {
            explicit = explicit || explicitReference
            if (tasks.isNotEmpty()) continue
            val previous = previousUserMessage?.let { referencedTasks(it, now) }.orEmpty()
            tasks += previous.map(PlannedTask::task)
            timingProblem = timingProblem || previous.any(PlannedTask::timingProblem)
            if (previous.isEmpty()) explicit = true
            continue
        }
        if (draft == null) {
            if (readQuestion.containsMatchIn(clause)) questions += segment.trim()
            continue
        }
        explicit = explicit || draft.explicit
        val planned = plannedTasks(draft, now)
        unparsedExplicitDetails = unparsedExplicitDetails || (draft.explicit && draft.text.isNotBlank() && planned.isEmpty())
        tasks += planned.map(PlannedTask::task)
        timingProblem = timingProblem || planned.any(PlannedTask::timingProblem)
    }
    if (tasks.isEmpty() && !explicit) return null
    return TaskIntent(
        tasks.distinctBy { entryKey(it.title) to it.reminder?.local }.take(5),
        questions.joinToString(" ").ifBlank { null },
        explicit,
        timingProblem,
        tasks.isEmpty() && unparsedExplicitDetails
    )
}

internal fun assistantTask(text: String, now: ZonedDateTime): CapturedTask? = taskIntent(text, now)?.task

internal fun taskFromClarification(input: String, now: ZonedDateTime): CapturedTask? {
    taskIntent(input, now)?.let { return it.tasks.singleOrNull() }
    val title = wake.replaceFirst(input.trim(), "").trimEnd('.', '!', ',').trim()
    if ('?' in title || isOpenTasksQuery(title) || asksDeviceTime(title) || saveReference.matches(title) ||
        clarificationNonTitle.containsMatchIn(title) || dayPart.matches(dayWord.replace(title, "").trim()) ||
        title.split(Regex("""\s+""")).size > 14
    ) return null
    return planTask(title, true, now)?.task
}

private fun referencedTasks(text: String, now: ZonedDateTime): List<PlannedTask> {
    val clean = wake.replaceFirst(text.trim(), "").trimEnd('.', '!', ',')
    if (clean.length !in 3..300 || '?' in clean || uncertainty.containsMatchIn(clean) ||
        readQuestion.containsMatchIn(clean) || referBack.matches(clean)) return emptyList()
    val draft = taskDraft(clean, false) ?: TaskDraft(clean, false)
    if (saveReference.matches(draft.text)) return emptyList()
    return plannedTasks(draft, now)
}

private fun taskDraft(clause: String, question: Boolean): TaskDraft? {
    if (uncertainty.containsMatchIn(clause)) return null
    taskCommand(clause)?.let { return TaskDraft(cleanTaskRequest(it), true) }
    reminderPoliteStart.matchEntire(clause)?.let {
        val prelude = it.groupValues[1].trim().replace(Regex("""(?i)\bdaran$"""), "").trim()
        return TaskDraft(listOf(prelude,it.groupValues[2]).filter(String::isNotBlank).joinToString(" "), true)
    }
    reminderPoliteEnd.matchEntire(clause)?.let { return TaskDraft(it.groupValues[1].removePrefix("an "), true) }
    reminderRequest.matchEntire(clause)?.let { return TaskDraft(it.groupValues[1], true) }
    explicitTaskDraft(clause)?.let { return it }
    if (readQuestion.containsMatchIn(clause) || question) return null
    restatedAction.matchEntire(clause)?.let { return TaskDraft(it.groupValues[1], true) }
    val prefix = spokenListPrefix.find(clause) ?: notePrefix.find(clause)
    if (prefix != null) {
        val detail = clause.substring(prefix.range.last + 1).trim()
        val action = withoutIntent(detail)
        if (':' in prefix.value || action != detail || actionEnds.containsMatchIn(action)) return TaskDraft(action, true)
    }
    val natural = withoutIntent(clause)
    return if (natural == clause) null else TaskDraft(natural, false)
}

private fun explicitTaskDraft(clause: String): TaskDraft? {
    val request = politeRequest.replaceFirst(clause, "")
    if (readQuestion.containsMatchIn(request) || informationRequest.containsMatchIn(request)) return null
    createTask.matchEntire(request)?.let { match ->
        val detail = match.groupValues[1]
        val title = if (separableCreateTask.containsMatchIn(request)) detail.replace(createTaskParticle, "") else detail
        return TaskDraft(cleanTaskRequest(title), true)
    }
    val verb = taskSaveVerb.find(request)
    val detail = request.substring((verb?.range?.last ?: -1) + 1)
    val destination = taskDestinationEnd.find(detail)
    val suffix = destination?.groupValues?.get(1).orEmpty().trim()
    if (destination != null && (suffix.isBlank() || saveAction.matches(suffix))) {
        val title = cleanTaskRequest(detail.substring(0, destination.range.first)).replace(repeatedReference, "")
        val taskAction = withoutIntent(title)
        if (verb != null || suffix.isNotBlank() || saveReference.matches(title) || actionEnds.containsMatchIn(taskAction)) {
            return TaskDraft(taskAction, true)
        }
    }
    if (verb != null) {
        taskDestinationStart.find(detail)?.let {
            return TaskDraft(withoutIntent(cleanTaskRequest(detail.substring(it.range.last + 1))), true)
        }
    }
    recordAction.matchEntire(request)?.let {
        val title = cleanTaskRequest(it.groupValues[1])
        val action = withoutIntent(title)
        if (action != title || actionEnds.containsMatchIn(action)) return TaskDraft(action, true)
    }
    return null
}

private fun cleanTaskRequest(text: String): String =
    taskTitleIntro.replaceFirst(text.trim(' ', ',', ':', ';'), "")
        .replace(trailingRequestFiller, "").trim(' ', ',', ':', ';')

private fun withoutIntent(text: String): String {
    val clean = text.removePrefix("bitte ").trim()
    val leading = leadingDays.find(clean)?.value.orEmpty()
    val subject = clean.removePrefix(leading).trimStart()
    naturalPrefix.find(subject)?.let { match -> return leading + subject.substring(match.range.last + 1) }
    if (leading.isNotEmpty()) inversion.find(subject)?.let { match -> return leading + subject.substring(match.range.last + 1) }
    subordinate.matchEntire(subject)?.let { return leading + it.groupValues[1] }
    objectFirst.matchEntire(subject)?.let { return leading + it.groupValues[1] + " " + it.groupValues[2] }
    return clean
}

private fun plannedTasks(draft: TaskDraft, now: ZonedDateTime): List<PlannedTask> = buildList {
    for ((index, fragment) in repeatedTaskCue.split(draft.text).withIndex()) {
        val cleaned = withoutIntent(fragment).trim()
        // Only split an "und" list when both pieces are concrete actions.
        val parts = simpleList.split(cleaned)
        val titles = if (parts.size > 1 && parts.all { actionEnds.containsMatchIn(it.trim()) }) parts else listOf(cleaned)
        for (title in titles) {
            planTask(title, draft.explicit && index == 0, now)?.let(::add)
        }
    }
}

private fun planTask(input: String, explicit: Boolean, now: ZonedDateTime): PlannedTask? {
    if (input.length !in 3..280 || uncertainty.containsMatchIn(input) || danglingReference.containsMatchIn(input) ||
        readQuestion.containsMatchIn(input) || metaAction.containsMatchIn(input)) return null
    val times = clock.findAll(input).filter { mark ->
        mark.groupValues[1].isNotBlank() || mark.groupValues[3].isNotBlank() || mark.groupValues[4].isNotBlank()
    }.toList()
    val dates = dayWord.findAll(input).toList()
    val preciseDate = dates.map { day -> resolveDay(day.groupValues[2], day.groupValues[1], now.toLocalDate()) }
    val timing = if (times.size == 1 && !vagueClock.containsMatchIn(input) && preciseDate.isNotEmpty() &&
        preciseDate.distinct().size == 1) preciseDate.first() else null
    val textWithoutTime = if (times.isEmpty()) input else {
        (times + dates).sortedByDescending { it.range.first }.fold(input) { text, match ->
            text.removeRange(match.range)
        }
    }
    val title = compactTaskTitle(textWithoutTime)
    if (title.length !in 3..150 || !title.any(Char::isLetter) || meaninglessTitle.matches(title) ||
        negatedAction.containsMatchIn(title) || readQuestion.containsMatchIn(title) || (!explicit && !actionEnds.containsMatchIn(title))) return null
    if (times.isEmpty()) return PlannedTask(CapturedTask(title), false)
    val reminder = timing?.let { date ->
        val mark = times.single()
        val hourText = mark.groupValues[2].lowercase(Locale.ROOT)
        val hour = hourText.toIntOrNull() ?: spokenHours.indexOf(if (hourText == "eins") "ein" else hourText)
        val minute = mark.groupValues[3].ifBlank { "00" }
        runCatching { germanReminder("Erinnere mich " + date + " um " + hour + ":" + minute + " daran, " + title, now) }.getOrNull()
    }
    return PlannedTask(CapturedTask(title, reminder), reminder == null)
}

private fun resolveDay(word: String, modifier: String, today: LocalDate): LocalDate? =
    when (val name = word.lowercase(Locale.ROOT)) {
        "heute" -> today
        "morgen" -> today.plusDays(1)
        "übermorgen" -> today.plusDays(2)
        else -> {
            val day = days[name]
            if (day == null) runCatching { LocalDate.parse(word) }.getOrNull()
            else today.with(if (modifier.isEmpty() || modifier.equals("am", true))
                TemporalAdjusters.nextOrSame(day) else TemporalAdjusters.next(day))
        }
    }

private fun compactTaskTitle(text: String): String {
    var title = text.trim().trim(' ', ':', ';', ',', '.', '!', '?')
        .replace(leadingFillers, "").replace(Regex("""(?i)^\s*(?:daran\s+)?erinnern[, :]+"""), "")
        .replace(leadingFillers, "")
        .replace(Regex("""(?i)(?:[, ]+bitte|[, ]+erinnern|[, ]+hinzufügen)$"""), "")
    title = title.replace(Regex("""(?i)^muss\s+"""), "")
    title = genericArticle.replaceFirst(title, "")
    title = separable.replace(title) { it.groupValues[1] + it.groupValues[2] }
    title = infinitiveMarker.replace(title, " ")
        .replace(Regex("""(?i)\bfertig\s+machen\b"""), "fertigstellen")
        .replace(Regex("""(?i)\bvorbereiten muss$"""), "vorbereiten")
        .replace(Regex("""(?i)\b(?:ti|ki|pdf)\b""")) { it.value.uppercase(Locale.ROOT) }
        .replace(Regex("""\s+"""), " ")
        .trim(' ', ':', ';', ',', '.', '!', '?')
    return title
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
