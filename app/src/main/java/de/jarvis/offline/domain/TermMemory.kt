package de.jarvis.offline.domain

import java.text.BreakIterator
import java.util.Locale
import org.json.JSONObject

internal data class StudyEntry(val topic: String, val explanation: String, val translation: String? = null)

private const val termFormat = "jarvis-term-1"

internal fun StudyEntry.storageText(): String = JSONObject()
    .put("format",termFormat)
    .put("topic",topic.trim())
    .put("explanation",explanation.trim())
    .apply { translation?.trim()?.takeIf(String::isNotBlank)?.let { put("translation",it) } }
    .toString()

internal fun StudyEntry.displayDefinition(): String = buildString {
    append("**$topic**\n\n$explanation")
    translation?.takeIf(String::isNotBlank)?.let { append("\n\n**Übersetzung**\n$it") }
}

private fun structuredTerm(text: String): StudyEntry? {
    if(!text.trimStart().startsWith('{')) return null
    val json = runCatching { JSONObject(text) }.getOrNull() ?: return null
    if(json.optString("format") != termFormat) return null
    val topic = (json.opt("topic") as? String)?.trim().orEmpty()
    val explanation = (json.opt("explanation") as? String)?.trim().orEmpty()
    if(topic.isBlank() || explanation.isBlank()) return null
    return StudyEntry(topic,explanation,(json.opt("translation") as? String)?.trim()?.takeIf(String::isNotBlank))
}

private val termTitle = Regex("[.\\p{L}\\p{N}][\\p{L}\\p{N} /+#.()-]{0,69}")
private val genericTopics = setOf(
    "begriff", "definition", "deutsch", "englisch", "beispiel", "beispiele", "antwort", "zusammenfassung",
    "kurz erklärt", "fazit", "gegenüberstellung", "hinweis", "aufgabe", "empfehlung", "plan", "nächste schritte",
    "translation", "übersetzung", "erklärung", "bedeutung", "hier", "wichtig", "natürlich", "gerne", "das", "es",
    "ich", "du", "der nutzer", "kurz gesagt", "anwendung", "kontext", "deine frage"
)
private val topicSentence = Regex("(?i)^(?:ich|du|wir|sie|man|dies|das|es|hier|ein beispiel)\\b")
private val label = Regex("(?i)^(?:definition|erklärung|bedeutung|deutsch|kurz erklärt)\\s*:\\s*")
private val translationLabels = setOf("übersetzung", "translation")
private val englishLabels = setOf("englisch", "english", "auf englisch")
private val germanLabels = setOf("deutsch", "german", "auf deutsch")
private val translationColumn = translationLabels + englishLabels + germanLabels
private val example = Regex("(?i)^(?:z\\.\\s*b\\.|zum beispiel|beispiel(?:e|satz)?(?:\\s|:|$)|example(?:s|:|$)|for example)")
private val preamble = Regex(
    "(?i)^(?:klar[!,.: ]|gerne[!,.: ]|natürlich[!,.: ]|hier (?:ist|sind|kommt)|ich (?:erkläre|zeige)|" +
        "möchtest du|wenn du möchtest|(?:ich kann|ich weiß).{0,30}nicht|leider|tut mir leid|zusammengefasst)"
)
private val instructionsInsteadOfDefinition = Regex(
    "(?i)^(?:du (?:musst|sollst|kannst)|bereite\\s|zuerst musst|hier (?:sind|ist)|im kalender|deine aufgaben)\\b"
)
private val definitionLine = Regex(
    """^([\p{L}\p{N}.][\p{L}\p{N} /+#.()-]{0,69}?)(?:\s*:\s*|\s+(?:bedeutet|bezeichnet|ist|steht für|refers to|means|is)[,:]?\s+)(.{8,})$""",
    RegexOption.IGNORE_CASE
)

internal fun validTermTitle(topic: String): Boolean =
    termTitle.matches(topic) && topic.count { it == ' ' } < 6 &&
        entryKey(topic) !in genericTopics && !topicSentence.containsMatchIn(topic) &&
        !example.containsMatchIn(topic) && !preamble.containsMatchIn(topic)

private fun plainLine(line: String): String = line.trim()
    .replace(Regex("^(?:#{1,6}\\s+|[-*+]\\s+|>\\s*)"), "")
    .replace(Regex("""\[([^]]+)]\([^)]*\)"""), "$1")
    .replace("**", "")
    .replace("__", "")
    .replace("`", "")
    .trim()

private fun proseLines(text: String): Sequence<String> = sequence {
    var fenced = false
    for (line in text.lineSequence().take(180)) {
        val trimmed = line.trim()
        if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
            fenced = !fenced
            continue
        }
        if (!fenced && trimmed.isNotBlank() && !trimmed.startsWith('|') && !trimmed.startsWith('#')) {
            yield(plainLine(trimmed))
        }
    }
}

private fun sentences(text: String): List<String> {
    val iterator = BreakIterator.getSentenceInstance(Locale.GERMAN).apply { setText(text) }
    val result = mutableListOf<String>()
    var start = iterator.first()
    var end = iterator.next()
    while (end != BreakIterator.DONE) {
        result.add(text.substring(start, end).trim())
        start = end
        end = iterator.next()
    }
    return result
}

private fun shortDefinition(text: String): String? {
    val sentences = sentences(label.replaceFirst(text.trim(), ""))
        .filter { it.count(Char::isLetter) >= 8 && !example.containsMatchIn(it) && !preamble.containsMatchIn(it) }
    val first = sentences.firstOrNull() ?: return null
    // Keep a second sentence only when the first is too short to explain the concept by itself.
    val detail = if (first.length < 65 && sentences.size > 1) "$first ${sentences[1]}" else first
    if (detail.length <= 280) return detail
    val cut = detail.lastIndexOf(' ', 276).takeIf { it >= 170 } ?: 276
    return detail.take(cut).trimEnd(',', ':', ';', ' ') + "…"
}

private fun termLine(text: String): StudyEntry? {
    val match = definitionLine.matchEntire(text) ?: return null
    val topic = match.groupValues[1].trim()
    if (!validTermTitle(topic)) return null
    return shortDefinition(match.groupValues[2])?.let { StudyEntry(topic, it) }
}

private fun translationText(text: String, topic: String, explanation: String): String? {
    val value = text.trim().trim('„', '“', '”', '"', '`').trim()
    return value.takeIf { it.length in 1..160 && it.any(Char::isLetter) &&
        entryKey(it) != entryKey(topic) && entryKey(it) != entryKey(explanation) }
}

private fun labeledTranslation(text: String, topic: String, explanation: String, language: String? = null): String? {
    val preferredLabels = when(language?.lowercase(Locale.ROOT)) {
        "englisch", "english" -> englishLabels
        "deutsch", "german" -> germanLabels
        else -> englishLabels + germanLabels
    }
    return proseLines(visibleReply(text)).mapNotNull { line ->
        val name = entryKey(line.substringBefore(':'))
        if(name !in translationLabels && name !in preferredLabels) null
        else translationText(line.substringAfter(':', ""),topic,explanation)
    }.firstOrNull()
}

private val termColumn = setOf("begriff", "wort", "term", "concept")
private val meaningColumn = setOf("definition", "bedeutung", "erklärung", "meaning", "description", "beschreibung")
private val tableCellBreak = Regex("""(?<!\\)\|""")
private val dividerCell = Regex(""":?-{2,}:?""")

private fun tableCells(line: String): List<String> = line.trim()
    .removePrefix("|").removeSuffix("|").split(tableCellBreak).map {
        plainLine(it).replace("\\|", "|")
    }

private fun tabularTerms(text: String): Sequence<StudyEntry> = sequence {
    val lines = text.lines().take(180)
    var insideCode = false
    var i = 0
    while (i < lines.lastIndex) {
        val line = lines[i].trim()
        if (line.startsWith("```") || line.startsWith("~~~")) insideCode = !insideCode
        if (insideCode || '|' !in line) {
            i++
            continue
        }
        val header = tableCells(line).map(::entryKey)
        val divider = tableCells(lines[i + 1])
        val termIndex = header.indexOfFirst { it in termColumn }
        val meaningIndex = header.indexOfFirst { it in meaningColumn }
        val translationIndex = header.indexOfFirst { it in translationColumn }
        if (termIndex < 0 || meaningIndex < 0 || header.size != divider.size || !divider.all(dividerCell::matches)) {
            i++
            continue
        }
        i += 2
        while (i < lines.size && '|' in lines[i]) {
            val row = tableCells(lines[i++])
            val topic = row.getOrNull(termIndex) ?: continue
            val explanation = row.getOrNull(meaningIndex)?.let(::shortDefinition) ?: continue
            val translation = row.getOrNull(translationIndex)?.let { translationText(it,topic,explanation) }
            if (validTermTitle(topic)) yield(StudyEntry(topic, explanation,translation))
        }
    }
}

internal fun explainedTerms(text: String): Sequence<StudyEntry> {
    val visible = visibleReply(text)
    return (proseLines(visible).mapNotNull(::termLine) + tabularTerms(visible)).distinctBy { entryKey(it.topic) }
}

internal fun conciseTermDefinition(topic: String, text: String): String? {
    val lines = proseLines(visibleReply(text)).toList()
    val key = entryKey(topic)
    val direct = explainedTerms(text).firstOrNull { entryKey(it.topic) == key }
    if (direct != null) return direct.explanation
    val labeled = lines.asSequence().filter { label.containsMatchIn(it) }.mapNotNull(::shortDefinition).firstOrNull()
    if (labeled != null) return labeled
    return lines.asSequence().filterNot { entryKey(it.substringBefore(':')) in translationColumn }
        .mapNotNull(::shortDefinition).firstOrNull()
}

/** Use the explanation of the requested concept, never action lists or an entire chat reply. */
internal fun studyEntry(request: StudyRequest, text: String): StudyEntry? {
    val detail = conciseTermDefinition(request.topic, text) ?: return null
    val description = detail.trim().trimEnd('.', '!', '?')
    if (instructionsInsteadOfDefinition.containsMatchIn(description)) return null
    val normalizedTopic = entryKey(request.topic)
    val definition = entryKey(description).removePrefix("das ").removePrefix("die ").removePrefix("der ")
    if (definition == normalizedTopic || definition.startsWith("$normalizedTopic bedeutet $normalizedTopic")) return null
    val translation = explainedTerms(text).firstOrNull { entryKey(it.topic) == normalizedTopic }?.translation
        ?: labeledTranslation(text,request.topic,detail,request.translationLanguage)
    return StudyEntry(request.topic,detail,translation)
}

private fun legacyTerm(topic: String, text: String): StudyEntry? {
    val definition = conciseTermDefinition(topic,text) ?: proseLines(text).singleOrNull()?.let { line ->
        label.replaceFirst(line, "").takeIf { it.any(Char::isLetterOrDigit) &&
            !example.containsMatchIn(it) && !preamble.containsMatchIn(it) &&
            entryKey(it.substringBefore(':')) !in translationColumn }
    } ?: return null
    return StudyEntry(topic,definition,labeledTranslation(text,topic,definition))
}

/** Read both compact entries and older records that prefixed a whole Markdown message with the term. */
internal fun savedTerm(text: String): StudyEntry? {
    structuredTerm(text)?.let { return it }
    val firstLine = visibleReply(text).lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
    val heading = plainLine(firstLine)
    val topic = plainLine(heading.substringBefore(':')).trim()
    if (':' in heading && validTermTitle(topic)) {
        val detail = visibleReply(text).substringAfter(':').trim()
        return legacyTerm(topic,detail)
    }
    val decorated = firstLine.trim()
    val separateTitle = decorated.startsWith('#') ||
        (decorated.startsWith("**") && decorated.endsWith("**")) ||
        (decorated.startsWith("__") && decorated.endsWith("__"))
    val firstTopic = topic.substringBefore(" – ").substringBefore(" — ").trim()
    if (separateTitle && validTermTitle(firstTopic)) {
        val body = visibleReply(text).substringAfter('\n', "").trim()
        return legacyTerm(firstTopic,body)
    }
    return explainedTerms(text).firstOrNull()?.let { entry ->
        if(entry.translation != null) entry
        else entry.copy(translation=labeledTranslation(text,entry.topic,entry.explanation))
    }
}
