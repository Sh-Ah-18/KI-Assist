package de.jarvis.offline

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import de.jarvis.offline.data.Repository
import de.jarvis.offline.data.executeAssistantTool
import de.jarvis.offline.domain.AssistantToolDecision
import de.jarvis.offline.domain.parseAssistantToolDecision
import de.jarvis.offline.domain.savedTerm
import java.io.File
import java.nio.file.Files
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AssistantToolInstrumentedTest {
    private val now = ZonedDateTime.parse("2026-12-12T10:00+01:00[Europe/Berlin]")

    @Test fun toolCallsPersistATimedTaskAndRecallAConciseFactAfterReopening() = inIsolatedVault { context ->
        val taskRequest = "Erinnere mich morgen um zwölf Uhr daran, dass ich das Übungsblatt hochladen muss."
        val taskCall = """{"tool":"create_task","title":"Übungsblatt hochladen","reminder":"morgen um zwölf Uhr"}"""
        val factRequest = "Ich studiere Informatik."
        val factCall = """{"tool":"remember_fact","text":"Ich studiere Informatik."}"""

        val (taskId, factSource) = Repository(context).use { repo ->
            val chat = repo.newConversation()
            val taskSource = repo.addMessage(chat, "user", taskRequest)
            val createTask = requireNotNull(parseAssistantToolDecision(taskCall, taskRequest, now))
            val created = repo.executeAssistantTool(createTask, taskSource, now)
            assertTrue(created.stored)
            assertTrue(created.reply.contains("Übungsblatt hochladen"))
            val duplicate = repo.executeAssistantTool(createTask, taskSource, now)
            assertFalse(duplicate.stored)
            assertNull(duplicate.scheduledTaskId)

            val factSource = repo.addMessage(chat, "user", factRequest)
            val rememberFact = requireNotNull(parseAssistantToolDecision(factCall, factRequest, now))
            assertTrue(repo.executeAssistantTool(rememberFact, factSource, now).stored)
            assertFalse(repo.executeAssistantTool(rememberFact, factSource, now).stored)
            requireNotNull(created.scheduledTaskId) to factSource
        }

        Repository(context).use { repo ->
            val task = repo.tasks().single()
            assertEquals(taskId, task.id)
            assertEquals("Übungsblatt hochladen", task.title)
            assertEquals("2026-12-13T12:00", task.local)
            assertEquals("Europe/Berlin", task.zone)
            assertFalse(task.done)

            val memory = repo.memories().single()
            assertEquals("Fakt", memory.kind)
            assertEquals("Studium: Informatik", memory.text)
            assertEquals(factSource, memory.source)
            val question = "Was studiere ich?"
            val lookup = requireNotNull(parseAssistantToolDecision(
                """{"tool":"find_memory","query":"Was studiere ich?"}""", question, now
            ))
            val answer = repo.executeAssistantTool(lookup, null, now)
            assertTrue(answer.reply.contains("Informatik"))
            assertFalse(answer.stored)
            assertEquals(1, repo.memories().size)
        }
    }

    @Test fun toolCallsStoreSeparateTermAndCardWithoutAcceptingInventedTasks() = inIsolatedVault { context ->
        val termRequest = "Wie sagt man Cache Miss auf Deutsch?"
        val explanation = "Die angeforderten Daten befinden sich nicht im Cache und müssen aus einer langsameren Quelle geladen werden."
        val translation = "Cache-Fehltreffer"
        val termCall = """{"tool":"save_term","topic":"Cache Miss","explanation":"$explanation","translation":"$translation"}"""
        val cardRequest = "Erstelle eine Lernkarte zu Deadlock."
        val question = "Was bedeutet Deadlock?"
        val cardAnswer = "Zwei oder mehr Prozesse warten auf Ressourcen, die sich gegenseitig blockieren."
        val cardCall = """{"tool":"add_card","question":"$question","answer":"$cardAnswer"}"""

        Repository(context).use { repo ->
            val chat = repo.newConversation()
            val termSource = repo.addMessage(chat, "user", termRequest)
            val saveTerm = requireNotNull(parseAssistantToolDecision(termCall, termRequest, now))
            val dryRun = repo.executeAssistantTool(saveTerm, termSource, now, saveStudyEntry = false)
            assertFalse(dryRun.stored)
            assertTrue(dryRun.reply.contains(translation))
            assertTrue(repo.memories().isEmpty())
            assertTrue(repo.executeAssistantTool(saveTerm, termSource, now).stored)
            assertTrue(repo.cards().isEmpty())

            val cardSource = repo.addMessage(chat, "user", cardRequest)
            val addCard = requireNotNull(parseAssistantToolDecision(cardCall, cardRequest, now))
            assertTrue(repo.executeAssistantTool(addCard, cardSource, now).stored)
            assertFalse(repo.executeAssistantTool(addCard, cardSource, now).stored)

            val inventedTask = parseAssistantToolDecision(
                """{"tool":"create_task","title":"Rechnung bezahlen"}""", termRequest, now
            )
            assertFalse(inventedTask is AssistantToolDecision.CreateTask)
            assertTrue(repo.tasks().isEmpty())
        }

        Repository(context).use { repo ->
            val memory = repo.memories().single()
            assertEquals("Begriff", memory.kind)
            val term = requireNotNull(savedTerm(memory.text))
            assertEquals("Cache Miss", term.topic)
            assertEquals(explanation, term.explanation)
            assertEquals(translation, term.translation)
            val card = repo.cards().single()
            assertEquals(question, card.question)
            assertEquals(cardAnswer, card.answer)
            assertTrue(repo.tasks().isEmpty())
        }
    }

    private fun inIsolatedVault(test: (Context) -> Unit) {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = Files.createTempDirectory(target.cacheDir.toPath(), "assistant-tool-").toFile()
        val context = object : ContextWrapper(target) {
            override fun getDatabasePath(name: String): File = File(directory, name)
            override fun getNoBackupFilesDir(): File = directory
        }
        try {
            test(context)
        } finally {
            directory.deleteRecursively()
        }
    }
}
