package de.jarvis.offline.domain

import java.time.ZonedDateTime
import java.util.Locale

internal data class CapturedTask(val title: String, val reminder: ReminderAction? = null)

private val prefix = Regex("(?i)^(?:jarvis[ ,]+)?(?:ich muss(?: noch)?|ich soll(?: noch)?|ich habe vor|ich darf nicht vergessen[, :]*|i need to|i have to)\\s+")
private val uncertain = Regex("(?i)\\b(?:vielleicht|eventuell|vermutlich|angenommen|zum beispiel|hypothetisch|nur ein beispiel|nicht speichern|nicht merken|maybe|suppose|for example)\\b")
private val privateSecret = Regex("(?i)\\b(?:passwort|kennwort|password|pin|tan|api[- ]?key|zugangscode|sicherheitscode)\\b")
private val firstPerson = Regex(
    "(?i)^(?:ich (?:heiße|wohne|lebe|arbeite|studiere|lerne|spreche|mag|liebe|bevorzuge|vertrage)\\s+" +
    "|ich bin \\d{1,3} jahre alt\\b|ich bin (?:entwickler(?:in)?|student(?:in)?|schüler(?:in)?|lehrer(?:in)?)\\b" +
    "|ich bin(?: momentan| gerade| aktuell)? im \\S+ semester\\b" +
    "|mein(?:e|en)? (?:name|lieblings[\\p{L}]+|geburtstag|ziel|beruf|hobbys?) (?:ist|sind)\\s+" +
    "|my (?:name|favorite [\\p{L}]+|birthday|goal) is\\s+|i (?:live|work|study|prefer|speak)\\s+)"
)
private val sentenceBoundary = Regex("(?<=[.!?])\\s+|[\\r\\n]+")
private val datedTime = Regex(
    "(?i)\\b(?:heute|morgen|übermorgen|montag|dienstag|mittwoch|donnerstag|freitag|samstag|sonntag|\\d{4}-\\d{2}-\\d{2}) " +
    "um \\d{1,2}(?::\\d{2})?(?: uhr)?(?=\\s|[,:]|$)"
)
private val endsWithAction = Regex("(?i)\\b[\\p{L}]+(?:en|ern|eln)\\s*$")
private val taskEnglish = Regex("(?i)^(?:i need to|i have to)\\s+")

internal fun personalFacts(input: String): List<String> {
    if (uncertain.containsMatchIn(input) || privateSecret.containsMatchIn(input)) return emptyList()
    return sentenceBoundary.split(input.take(2000))
        .map { it.trim().replace(Regex("(?i)^jarvis[:, ]+"), "") }
        .flatMap(::personalClauses)
        .filter { it.length in 9..350 && !it.endsWith("?") && firstPerson.containsMatchIn(it) }
        .distinctBy(::entryKey)
        .take(3)
}

internal fun naturalTask(input: String, now: ZonedDateTime): CapturedTask? {
    val text = input.trim().trimEnd('.', '!')
    val opening = prefix.find(text) ?: return null
    if (text.length > 260 || '?' in text || uncertain.containsMatchIn(text) || privateSecret.containsMatchIn(text)) return null
    val rest = text.substring(opening.range.last+1).trim()
    val schedule = datedTime.find(rest)
    val title = if(schedule == null) rest else rest.removeRange(schedule.range).replace(Regex("\\s+")," ").trim(' ', ',', ':')
    if(title.length !in 3..200 || (!endsWithAction.containsMatchIn(title) && !taskEnglish.containsMatchIn(text))) return null
    if(title.contains(Regex("(?i)\\b(?:nicht|kein(?:e|en)?|aufhören|überlegen ob)\\b"))) return null
    val reminder = schedule?.let { germanReminder("Erinnere mich ${it.value} daran, $title",now) }
    return CapturedTask(title,reminder)
}

private val explicitTerm = Regex("(?i)^(?:was (?:bedeutet|heißt|ist)|erklär(?:e)?(?: mir)?(?: den begriff)?|übersetz(?:e)?(?: mir)?|what (?:does|is))\\s+(.+)$")
private val explicitCard = Regex("(?i)^(?:(?:mach(?:e)?|erstell(?:e)?|generier(?:e)?)(?: mir)? (?:eine )?lernkarte (?:zu|über|für)|lernkarte (?:zu|über|für)|make (?:a )?flashcard (?:for|about))\\s+(.+)$")
private val termSaveSuffix = Regex(
    """(?i)(?:[,.]\s*|\s+(?:und|dann)\s+)(?:speicher(?:e|s|'s)?|merk(?:e)?)\b[^.!?]{0,100}\b(?:begriff(?:e|en)?|gedächtnis)\b[^.!?]*$"""
)
private val termSavePrefix = Regex("""(?i)^(?:merk(?:e)? dir|speicher(?:e)?) (?:bitte )?(?:den )?begriff\s+(.+)$""")
private val conversationalStart = Regex("""(?i)^(?:(?:ey|jo|hey|jarvis|bitte)[, ]+)+""")
private val subordinateDefinition = Regex(
    """(?i)^(?:(?:kannst|könntest) du mir (?:bitte )?erklären|erkläre mir)[, :]+was (.+?) (?:bedeutet|heißt|ist)$"""
)
private val namedDefinition = Regex("""(?i)^(?:gib mir )?(?:eine )?(?:kurze )?definition (?:von|für) (.+)$""")
private val translationTerm = Regex("""(?i)^(?:was heißt|wie sagt man|übersetz(?:e)?(?: mir)?)\s+(.+?)\s+(?:auf|ins)\s+(deutsch|englisch)$""")
private val termWords = Regex("""[.\p{L}\p{N}][\p{L}\p{N} /+#.()-]{0,69}""")
private val casual = setOf("hallo","hi","hey","danke","danke dir","guten morgen","guten abend","gute nacht","okay","ok","ja","nein","moin","servus","mach weiter","wie geht es dir","und du","bitte","weiter","stopp","los","neu","passiert","heute")
private val followUp = Regex("(?i)\\b(?:ich|wir|du|das|noch|erkläre|erzähle|gib|was|wie|wann|wo|wer|warum|kannst|could|meine?)\\b")

internal data class StudyRequest(val topic: String, val saveTerm: Boolean, val createCard: Boolean, val translationLanguage: String? = null)

internal fun studyRequest(input: String, termMode: Boolean): StudyRequest? {
    val message = input.trim().replace(Regex("\\s+"), " ").trimEnd('?', '.', '!').trim()
        .replace(conversationalStart, "")
    val text = message.replace(termSaveSuffix, "").trim()
    val card = explicitCard.matchEntire(text)?.groupValues?.get(1)
    val save = termSavePrefix.matchEntire(text)?.groupValues?.get(1)
    val translation = translationTerm.matchEntire(text)
    val explicit = card ?: save ?: translation?.groupValues?.get(1) ?: explicitTerm.matchEntire(text)?.groupValues?.get(1)
        ?: subordinateDefinition.matchEntire(text)?.groupValues?.get(1)
        ?: namedDefinition.matchEntire(text)?.groupValues?.get(1)
    val topic = (explicit ?: text).trim(' ', '"', '\'', '„', '“', '”', '«', '»')
    if(!termWords.matches(topic) || !validTermTitle(topic) || topic.lowercase(Locale.ROOT) in casual) return null
    if(topic.split(Regex("\\s+")).size > 5 || followUp.containsMatchIn(topic)) return null
    if(explicit == null && (!termMode || input.trimEnd().endsWith('?') || topic.count { it == ' ' } > 2)) return null
    return StudyRequest(topic,save != null || text != message,card != null,translation?.groupValues?.get(2))
}

internal fun studyTopic(input: String, termMode: Boolean): String? = studyRequest(input,termMode)?.topic

internal fun entryKey(value: String): String =
    value.trim().trimEnd('.',':','!','?').trim().replace(Regex("\\s+")," ").lowercase(Locale.ROOT)

internal fun isProfileQuery(input: String): Boolean =
    Regex("(?i)^(?:jarvis[ ,]+)?(?:was weißt du über mich|was hast du dir über mich gemerkt|was steht über mich im gedächtnis)[?.! ]*$")
        .matches(input.trim())
