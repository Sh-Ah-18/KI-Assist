package de.jarvis.offline.domain

data class MemoryCommand(val text: String, val kind: String)

private const val WAKE = "(?:jarvis[ ,]+)?"
private val saveTerm = Regex("(?i)^${WAKE}(?:merke(?: dir)?|speichere) (?:den )?begriff(?: unter begriffe)?[: ,]+(.+)$")
private val saveMemory = Regex("(?i)^${WAKE}(?:merke dir|speichere im gedächtnis)[: ,]+(?:dass\\s+)?(.+)$")
private val otherStorageDestination = Regex("""(?i)\b(?:als|unter|in die|auf meine|auf die) (?:lernkarte[n]?|aufgabe[n]?(?:liste)?|begriff[e]?)\b""")
private val saveIdea = Regex("""(?i)^${WAKE}(?:merk(?:e)? dir|speicher(?:e)?|notier(?:e)?)(?: mir)? (?:bitte )?(?:(?:meine|diese|eine|die) )?idee(?: für später)?\s*[: ,]+(.+)$""")
private val taskPrefix = Regex("(?i)^${WAKE}(?:aufgabe hinzufügen|(?:füge|erstelle|speichere|notiere) (?:eine |die )?aufgabe(?: hinzu)?|neue aufgabe)[: ,]+(.+)$")
private val dateQuery = Regex("(?i)^${WAKE}(?:welcher (?:wochen)?tag ist (?:es|heute)|was für ein tag ist heute|welches datum haben wir(?: heute)?|wie spät ist es|wie viel uhr ist es|was ist das heutige datum)[?.! ]*$")
private val cancelTaskDraft = Regex("(?i)^${WAKE}(?:bitte )?(?:abbrechen|abbruch|stopp|doch nicht|nein danke|vergiss (?:es|die aufgabe|das)|lass (?:es|das))(?: bitte)?[.! ]*$")

fun memoryCommand(text: String): MemoryCommand? {
    val input = text.trim()
    saveIdea.matchEntire(input)?.let { return MemoryCommand(it.groupValues[1].trim(),"Idee") }
    saveTerm.matchEntire(input)?.let { return MemoryCommand(it.groupValues[1].trim(),"Begriff") }
    if(otherStorageDestination.containsMatchIn(input)) return null
    return saveMemory.matchEntire(input)?.let { MemoryCommand(it.groupValues[1].trim(),"Fakt") }
}

fun taskCommand(text: String): String? =
    taskPrefix.matchEntire(text.trim())?.groupValues?.get(1)?.trim()?.removeSuffix(" hinzu")?.trim()

fun isDateQuery(text: String): Boolean = dateQuery.matches(text.trim())

internal fun cancelsTaskClarification(text: String): Boolean = cancelTaskDraft.matches(text.trim())

fun appendDictation(draft: String, text: String): String =
    listOf(draft.trimEnd(),text.trim()).filter(String::isNotEmpty).joinToString(" ")
