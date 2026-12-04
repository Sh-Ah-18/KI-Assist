package de.jarvis.offline.domain

import java.util.Locale
import java.time.ZonedDateTime

internal const val CAPTURE_START = "<ablage>"
private const val CAPTURE_END = "</ablage>"

internal val captureInstruction = """
    Antworte zuerst normal. Wenn sich etwas zu behalten lohnt, hänge einen <ablage>-Block an.
    Jede Zeile hat ein Format: F|wörtliche persönliche Aussage des Nutzers
    T|wörtliche Nutzerabsicht|konkreter Aufgabentitel
    B|erklärter Begriff|kurze Definition aus deiner Antwort
    K|Lernfrage|kurze Antwort aus deiner Erklärung
    Nur neue sinnvolle Zeilen, keine Vermutungen. Beende mit </ablage>. Bei nichts Relevanten lass den Block weg.
""".trimIndent()

internal data class StudyEntry(val topic: String, val explanation: String)
internal data class CardEntry(val question: String, val answer: String)
internal data class ReplyCapture(
    val facts: List<String>,
    val tasks: List<CapturedTask>,
    val terms: List<StudyEntry>,
    val cards: List<CardEntry>
)

internal fun visibleReply(text: String): String {
    val index=text.indexOf(CAPTURE_START,ignoreCase=true)
    if(index>=0) return text.substring(0,index).trimEnd()
    val partial=(1 until CAPTURE_START.length).lastOrNull { text.endsWith(CAPTURE_START.take(it),ignoreCase=true) } ?: 0
    return text.dropLast(partial)
}

private val vocabulary=Regex("[\\p{L}\\p{N}]{3,}")
private val termTitle=Regex("[\\p{L}\\p{N}][\\p{L}\\p{N} /+.-]{0,59}")
private val genericTopics=setOf("begriff","definition","deutsch","englisch","beispiel","beispiele","antwort","zusammenfassung","kurz erklärt","fazit","gegenüberstellung","hinweis","aufgabe","empfehlung","plan","nächste schritte")
private val refusal=Regex("(?i)^(?:tut mir leid|leider (?:weiß|kann)|ich kann (?:das|dir).{0,30}nicht)\\b")
private val definitionLine=Regex(
    """(?im)^\s*(?:[-*] +)?(?:\*\*([\p{L}][^*\n]{0,57})\*\*|([\p{L}][^:\n]{0,57}?))(?:\s*:\s*|\s+(?:bedeutet|bezeichnet|ist|refers to|means)[,:]?\s+)(.{23,})$"""
)

private fun normalize(text: String): String = text.trim().replace(Regex("\\s+")," ").lowercase(Locale.ROOT)
private fun titleIsValid(topic: String) = termTitle.matches(topic) && topic.count { it==' ' }<5 && normalize(topic) !in genericTopics
private fun validAnswer(answer: String) = answer.count(Char::isLetter)>=18 && !refusal.containsMatchIn(answer.trim())
private fun words(text: String) = vocabulary.findAll(normalize(text)).map { it.value }.toSet()

internal fun savedTerm(text: String): StudyEntry? {
    val topic=text.substringBefore(':').trim()
    val detail=text.substringAfter(':',"").trim()
    return if(titleIsValid(topic) && validAnswer(detail)) StudyEntry(topic,detail) else null
}

internal fun captureReply(raw: String, input: String, visible: String, requestedTopic: String?, now: ZonedDateTime): ReplyCapture {
    val source=normalize(input)
    val visibleWords=words(visible)
    val facts=mutableListOf<String>()
    val tasks=mutableListOf<CapturedTask>()
    val terms=linkedMapOf<String,StudyEntry>()
    val cards=linkedMapOf<String,CardEntry>()
    val notesStart=raw.indexOf(CAPTURE_START,ignoreCase=true)
    val notesEnd=if(notesStart>=0) raw.indexOf(CAPTURE_END,notesStart+CAPTURE_START.length,ignoreCase=true) else -1
    val unsafe=Regex("(?i)\\b(?:passwort|kennwort|password|pin|tan|api[- ]?key|nicht speichern|nicht merken|vielleicht|wenn|maybe|hypothetisch|nur ein beispiel)\\b")
    val ownStatement=Regex("(?i)^(?:ich|mein\\p{L}*|mir|i|my)\\b")
    fun userQuote(quote: String): Boolean =
        quote.length in 9..350 && normalize(quote) in source && '?' !in quote &&
            !unsafe.containsMatchIn(input) && ownStatement.containsMatchIn(quote)
    fun grounded(answer: String): Boolean {
        val candidate=words(answer)
        return validAnswer(answer) && candidate.isNotEmpty() && candidate.count { it in visibleWords }*2>=candidate.size
    }
    fun addTerm(topic: String,detail: String) {
        if(titleIsValid(topic) && validAnswer(detail)) terms.putIfAbsent(entryKey(topic),StudyEntry(topic,detail))
    }
    fun addCard(question: String,answer: String) {
        if(question.length in 6..180 && validAnswer(answer)) {
            cards.putIfAbsent(entryKey(question),CardEntry(question,answer))
        }
    }
    if(notesEnd>=0) for(line in raw.substring(notesStart+CAPTURE_START.length,notesEnd).lineSequence().take(12)) {
        val fields=line.trim().split('|',limit=3).map(String::trim)
        val a=fields.getOrNull(1).orEmpty()
        val b=fields.getOrNull(2).orEmpty()
        when(fields.firstOrNull()) {
            "F" -> if(userQuote(a)) facts+=a
            "T" -> if((userQuote(a) || (a.length in 9..350 && normalize(a) in source && '?' !in a &&
                !unsafe.containsMatchIn(input) && Regex("(?i)\\b(?:ich|wir|i|we)\\b").containsMatchIn(a))) && b.length in 3..180 &&
                !Regex("(?i)\\b(?:nicht|kein(?:e|en)?|\u2026)\\b").containsMatchIn(a) &&
                words(b).any { it in words(a) }) tasks+=CapturedTask(b,runCatching { statedReminder(a,b,now) }.getOrNull())
            "B" -> if(grounded(b) && words(a).all { it in visibleWords || it in words(input) }) addTerm(a,b)
            "K" -> if(grounded(b)) addCard(a,b)
        }
    }

    if(validAnswer(visible) && !visible.trimStart().startsWith("{") && !visible.trimStart().startsWith("```json")) {
        requestedTopic?.let { addTerm(it,visible) }
        for(match in definitionLine.findAll(visible).take(4)) {
            val topic=match.groupValues[1].ifBlank { match.groupValues[2] }.trim()
            addTerm(topic,match.groupValues[3].trim())
        }
    }
    for(term in terms.values) {
        // Keep cards short enough to review, while the full explanation is retained under Begriffe.
        val answer=term.explanation.lineSequence().map(String::trim)
            .firstOrNull { validAnswer(it) && !it.startsWith("#") && !it.startsWith("|") }
            ?: term.explanation
        addCard("Was bedeutet ${term.topic}?",answer.take(650))
    }
    return ReplyCapture(facts.distinctBy(::entryKey).take(3),tasks.distinctBy { entryKey(it.title) }.take(3),
        terms.values.take(4),cards.values.take(6))
}
