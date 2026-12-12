package de.jarvis.offline.data

import de.jarvis.offline.domain.*
import java.time.ZonedDateTime

internal data class AssistantToolExecution(
    val reply: String,
    val scheduledTaskId: Long? = null,
    val stored: Boolean = false
)

internal fun Repository.executeAssistantTool(
    decision: AssistantToolDecision,
    sourceMessageId: Long?,
    now: ZonedDateTime = ZonedDateTime.now(),
    saveStudyEntry: Boolean = true
): AssistantToolExecution = when (decision) {
    is AssistantToolDecision.Answer -> AssistantToolExecution(decision.text)
    is AssistantToolDecision.Clarify -> AssistantToolExecution(decision.question)
    is AssistantToolDecision.CreateTask -> {
        val task = decision.task
        if (task.reminder != null) require(task.reminder.instant().isAfter(now.toInstant())) {
            "Die Uhrzeit liegt in der Vergangenheit."
        }
        val result = saveCapturedTask(task)
        if (result.status == TaskSaveStatus.ALREADY_PRESENT) {
            AssistantToolExecution("„${task.title}“ steht schon unter Aufgaben.")
        } else {
            val reply = if (task.reminder == null) "Ich habe „${task.title}“ unter Aufgaben gespeichert."
                else "Ich habe „${task.title}“ für ${deviceDate(task.reminder.local.atZone(task.reminder.zone))} unter Aufgaben gespeichert."
            AssistantToolExecution(reply, result.id.takeIf { task.reminder != null }, stored = true)
        }
    }
    is AssistantToolDecision.RememberFact -> {
        val text = compactFact(decision.text)
        val stored = rememberIfNew(text, sourceMessageId, "Fakt")
        val reply = if (stored) "Ich habe „$text“ im Gedächtnis gespeichert."
            else "Das steht bereits im Gedächtnis."
        AssistantToolExecution(reply, stored = stored)
    }
    is AssistantToolDecision.SaveTerm -> {
        val entry = StudyEntry(decision.topic, decision.explanation, decision.translation)
        val stored = saveStudyEntry && saveStudyTerm(entry, sourceMessageId)
        val explanation = entry.displayDefinition()
        val reply = if (stored) "$explanation\n\nIch habe den Begriff gespeichert." else explanation
        AssistantToolExecution(reply, stored = stored)
    }
    is AssistantToolDecision.AddCard -> {
        val stored = addCardIfNew(decision.question, decision.answer)
        val reply = if (stored) "Ich habe die Lernkarte „${decision.question}“ angelegt."
            else "Diese Lernkarte steht schon unter Lernen."
        AssistantToolExecution(reply, stored = stored)
    }
    is AssistantToolDecision.FindMemory -> {
        val saved = memories().filterNot { it.kind.startsWith("Begriff", true) }
        val direct = memoryReply(decision.query, saved)
        val matches = relevantMemories(decision.query, saved, 4)
        val reply = direct ?: when (matches.size) {
            0 -> "Im Gedächtnis finde ich dazu keinen passenden Eintrag."
            1 -> "Dazu steht im Gedächtnis „${compactFact(matches.single().text)}“."
            else -> "Das steht dazu im Gedächtnis:\n" + matches.joinToString("\n") { "- ${compactFact(it.text)}" }
        }
        AssistantToolExecution(reply)
    }
    AssistantToolDecision.ListTasks -> {
        val open = prioritizedTasks(tasks()).take(10)
        val reply = if (open.isEmpty()) "Deine Aufgabenliste ist leer."
            else "Das steht noch an:\n" + open.joinToString("\n") { task ->
                val whenText = taskTime(task)?.withZoneSameInstant(now.zone)?.let(::deviceDate)
                "- ${task.title}" + (whenText?.let { " · $it" } ?: "")
            }
        AssistantToolExecution(reply)
    }
}
