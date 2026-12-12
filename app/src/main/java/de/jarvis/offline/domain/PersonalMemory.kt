package de.jarvis.offline.domain

import java.util.Locale

private class ProfileField(
    val label: String,
    question: String,
    labels: String,
    statement: String
) {
    val question = Regex(question, RegexOption.IGNORE_CASE)
    private val structured = Regex("(?i)^(?:$labels)\\s*[:=–-]\\s*(.+)")
    private val natural = Regex(statement, RegexOption.IGNORE_CASE)

    fun value(text: String): String? {
        val normalized = cleanMemoryText(text)
        if (normalized.endsWith('?')) return null
        val statement = normalized.trimEnd('.', '!', ';')
        val match = structured.find(statement) ?: natural.find(statement) ?: return null
        val detail = match.groupValues.drop(1).firstOrNull { it.isNotBlank() }?.trim()?.trimEnd('.', '!', '?', ';').orEmpty()
        if (detail.isBlank() || detail.first() in listOf('„', '“', '"', '\'')) return null
        // Saved notes may contain an old statement, a question or a hypothetical.
        // None of those should be promoted to a current first-person fact.
        if (uncertainDetail.containsMatchIn(detail) || thirdPartyDetail.containsMatchIn(detail)) return null
        return detail.take(220)
    }
}

private val uncertainDetail = Regex(
    "(?i)\\b(?:nicht|kein(?:e|en|em|er)?|vielleicht|vermutlich|eventuell|früher|angenommen|maybe|perhaps|used to)\\b"
)

private val thirdPartyDetail = Regex("(?i)^(?:er|sie|(?:mein(?:e|en)?|unser(?:e|en)?) (?:schwester|bruder|freund(?:in)?|sohn|tochter|kolleg\\p{L}*))\\b")
private val fields = listOf(
    ProfileField(
        "Studium",
        "(?:(?:was|welches fach|welchen studiengang|welche fachrichtung) " +
            "(?:studiere? ich|ich studiere)|(?:was ist|welches ist|kennst du) mein(?:en)? " +
            "(?:studium|studiengang|studienfach)|wofür bin ich eingeschrieben|what (?:do i study|am i studying))" +
            "(?: (?:gerade|aktuell|noch mal|nochmal))?",
        "(?:mein )?(?:studium|studiengang|studienfach|fachrichtung|fach im studium)",
        "^(?:ich studiere|du studierst|(?:der )?nutzer studiert|mein (?:studiengang|studienfach|studium) ist|" +
            "i study)\\s+(.+)"
    ),
    ProfileField(
        "Semester",
        "(?:in welchem semester bin ich|welches semester habe ich|in welchem semester ich bin)",
        "(?:fach)?semester",
        "^(?:ich bin|du bist)(?: momentan| gerade| aktuell)? im (.{1,55} semester)$"
    ),
    ProfileField(
        "Name",
        "(?:wie heiße ich|wie ich heiße|was ist mein name|kennst du meinen namen|what is my name)",
        "name|mein name|vorname",
        "^(?:ich heiße|mein name ist|du heißt|my name is)\\s+(.+)"
    ),
    ProfileField(
        "Wohnort",
        "(?:wo wohne ich|wo ich wohne|wo lebe ich|wo ich lebe|was ist mein wohnort|where do i live)",
        "wohnort|wohnsitz",
        "^(?:ich (?:wohne|lebe)(?: in)?|mein wohnort ist|du (?:wohnst|lebst)(?: in)?|i live(?: in)?)\\s+(.+)"
    ),
    ProfileField(
        "Beruf",
        "(?:was arbeite ich|was ich arbeite|was mache ich beruflich|was ich beruflich mache|was ist mein beruf|what is my job)",
        "beruf|tätigkeit|job",
        "^(?:ich arbeite als|mein beruf ist|du arbeitest als|i work as)\\s+(.+)"
    ),
    ProfileField(
        "Geburtstag",
        "(?:wann habe ich geburtstag|wann ich geburtstag habe|wann ist mein geburtstag|when is my birthday)",
        "geburtstag|geburtsdatum",
        "^(?:mein geburtstag ist(?: am)?|my birthday is)\\s+(.+)$|^ich habe(?: am)?\\s+(.+?)\\s+geburtstag$"
    ),
    ProfileField(
        "Lieblingsessen",
        "(?:was ist mein lieblingsessen|was mein lieblingsessen ist|what is my favorite food)",
        "lieblingsessen",
        "^(?:mein lieblingsessen ist|my favorite food is)\\s+(.+)"
    ),
    ProfileField(
        "Alter",
        "(?:wie alt bin ich|wie alt ich bin|what is my age|how old am i)",
        "alter",
        "^(?:ich bin|du bist|i am)\\s+(\\d{1,3} (?:jahre alt|years old))"
    ),
    ProfileField(
        "Hobbys",
        "(?:was sind meine hobbys|was meine hobbys sind|welche hobbys habe ich|what are my hobbies)",
        "hobbys?",
        "^(?:mein hobby ist|meine hobbys sind|my hobby is|my hobbies are)\\s+(.+)"
    )
)

private val studyEnrollment = Regex("(?i)^ich bin (?:für|in) (.+?) eingeschrieben(?:[.!]|$)")
private val studyCompound = Regex("(?i)^ich bin ([\\p{L}-]+?)-?student(?:in)?(?:[.! ]|$)")
private val taskOrQuestionSuffix = Regex(
    "(?i)(?:[.;!?] +|, +)(?=(?:kannst du|kann ich|sag mir|hilf mir|erklär|finde|was |wie |warum |" +
        "ich muss|ich soll|ich möchte|ich habe vor|ich wohne|ich lebe|ich arbeite|ich studiere|mein studiengang|bitte erinnere|du sollst))"
)
private val memoryQuestionPrefix = Regex(
    "(?i)^(?:jarvis[,: ]+)?(?:(?:wei[ßs]t du(?: (?:noch|zufällig))?|erinnerst du dich(?: daran)?|sag(?:e)? mir)[,: ]+)?"
)
private val memoryQuestionSuffix = Regex("(?i)\\s+(?:laut (?:deinem )?gedächtnis|aus (?:deinem )?gedächtnis)$")
private val rememberedKindsForTerms = setOf("begriff", "begriffe")
private val saveFactSuffix = Regex(
    "(?i)(?:[.!?,]\\s*|\\s+)(?:und )?(?:bitte )?(?:speicher(?:e|s|'s)?|merk(?:e)?)\\b[^.!?]{0,100}\\b(?:gedächtnis|ab|dir)\\b[^.!?]*[.!?]?$"
)
private val fieldConjunction = Regex(
    "(?i)(?:,\\s*|\\s+und\\s+)(?=(?:ich )?(?:studiere|wohne|lebe|arbeite)\\s|(?:ich )?bin(?: aktuell| momentan| gerade)? im \\S+ semester\\b)"
)

internal fun personalClauses(text: String): List<String> =
    fieldConjunction.split(saveFactSuffix.replace(text.trim(), "")).mapIndexed { index, clause ->
        if (index == 0 || clause.startsWith("ich ",true)) clause.trim() else "Ich ${clause.trim()}"
    }

private fun cleanMemoryText(text: String): String = text
    .trim()
    .replace(Regex("(?m)^\\s*(?:[-*+]\\s+|#{1,6}\\s+)"), "")
    .replace("**", "")
    .replace("__", "")
    .split(taskOrQuestionSuffix, limit = 2).first()
    .replace(Regex("\\s+"), " ")
    .trim()

private fun profileValue(field: ProfileField, text: String): String? {
    if (field.label == "Studium") {
        val clean = cleanMemoryText(text)
        if (!uncertainDetail.containsMatchIn(clean)) {
            val enrollment = studyEnrollment.find(clean)?.groupValues?.get(1)
            val compound = studyCompound.find(clean)?.groupValues?.get(1)?.trimEnd('-')
            if (!enrollment.isNullOrBlank()) return enrollment
            if (!compound.isNullOrBlank()) return compound
        }
    }
    return field.value(text)
}

internal fun compactFact(text: String): String {
    for (field in fields) {
        val value = profileValue(field, text) ?: continue
        return "${field.label}: $value"
    }
    return text.trim()
}

/** Answer recognized personal lookups from the user's saved entries. */
internal fun memoryReply(input: String, memories: List<Memory>): String? {
    val question = input.trim().replace(Regex("\\s+"), " ")
        .trimEnd('?', '.', '!').replace(memoryQuestionPrefix, "").replace(memoryQuestionSuffix, "")
    val field = fields.firstOrNull { it.question.matches(question) } ?: return null
    val value = memories.asSequence()
        .filter { it.kind.lowercase(Locale.ROOT) !in rememberedKindsForTerms }
        .sortedByDescending { it.id }
        .mapNotNull { memory ->
            memory.text.lineSequence().flatMap { personalClauses(it).asSequence() }
                .mapNotNull { profileValue(field, it) }.firstOrNull()
                ?: profileValue(field, "${memory.kind}: ${memory.text}")
        }.firstOrNull()
    return if (value == null) "Zu „${field.label}“ steht noch kein passender Eintrag in deinem Gedächtnis."
    else "In deinem Gedächtnis steht **${field.label}** – $value."
}

private val indexWords = Regex("[\\p{L}\\p{N}]{3,}")
private val ignoredWords = setOf(
    "ich", "wir", "du", "der", "die", "das", "und", "ist", "wie", "was", "wann", "welche", "welches",
    "welchen", "eine", "einen", "den", "mit", "für", "ein", "aus", "bis", "auf", "habe", "haben", "gibt", "kann",
    "kannst", "mir", "mich", "über", "mein", "meine", "meinen", "meinem", "noch", "denn", "nur", "bitte",
    "dass", "war", "bei", "zum", "oder", "hier", "jetzt", "weißt", "woher", "about", "what", "you",
    "know", "the", "can", "for", "and", "are", "with", "ans", "remember"
)

private fun memoryKeys(text: String): Set<String> = indexWords.findAll(text.lowercase(Locale.ROOT))
    .map { it.value }
    .filterNot { it in ignoredWords }
    .map { word ->
        when {
            word.startsWith("studi") || word in setOf("study", "studying", "studied") -> "studium"
            word.startsWith("wohn") || word.startsWith("leb") || word in setOf("live", "residence") -> "wohnort"
            word.startsWith("beruf") || word.startsWith("arbeit") || word in setOf("job", "work") -> "beruf"
            word.startsWith("heiß") || word in setOf("name", "namen", "vorname") -> "name"
            word.startsWith("geburt") || word == "birthday" -> "geburtstag"
            word.startsWith("hobb") || word.startsWith("interess") || word in setOf("freizeit", "interests") -> "hobbys"
            word.startsWith("vorlieb") || word.startsWith("bevorzug") || word in setOf("mag", "liebe", "prefer") -> "vorlieben"
            word.length >= 7 -> word.removeSuffix("en").removeSuffix("er").removeSuffix("e")
            else -> word
        }
    }.toSet()

/** Search normalized words and related personal fields instead of raw string substrings. */
internal fun relevantMemories(input: String, memories: List<Memory>, limit: Int): List<Memory> {
    val query = memoryKeys(input)
    if (query.isEmpty() || limit <= 0) return emptyList()
    return memories.asSequence().map { memory ->
        val term = if(memory.kind.startsWith("Begriff",true)) savedTerm(memory.text) else null
        val keys = memoryKeys(term?.displayDefinition() ?: memory.text)
        val label = memoryKeys(term?.topic ?: memory.text.substringBefore(':', ""))
        val score = keys.count { it in query } + label.count { it in query } * 2
        memory to score
    }.filter { it.second > 0 }
        .sortedWith(compareByDescending<Pair<Memory, Int>> { it.second }.thenByDescending { it.first.id })
        .take(limit)
        .map { it.first }.toList()
}
