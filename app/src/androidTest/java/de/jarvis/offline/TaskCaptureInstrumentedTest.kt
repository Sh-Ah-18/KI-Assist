package de.jarvis.offline

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import de.jarvis.offline.data.Repository
import de.jarvis.offline.data.TaskSaveStatus
import de.jarvis.offline.domain.taskIntent
import java.io.File
import java.nio.file.Files
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TaskCaptureInstrumentedTest {
    @Test fun spokenTaskAndItsReminderUseOneRecordAfterReopeningTheVault() = inIsolatedVault { context, database ->
        val zone = ZoneId.of("Europe/Berlin")
        val now = ZonedDateTime.now(zone)
        val untimed = requireNotNull(taskIntent("Ich muss noch Übungsblatt hochladen.", now)).also {
            assertFalse(it.explicit)
            assertFalse(it.timingProblem)
        }.tasks.single()
        assertEquals("Übungsblatt hochladen", untimed.title)
        assertNull(untimed.reminder)
        assertNull(taskIntent("Was bedeutet Übungsblatt?", now))

        val reminder = requireNotNull(
            taskIntent("Bitte erinnere mich morgen um zwölf Uhr daran, das Übungsblatt hochzuladen.", now)
        ).also {
            assertTrue(it.explicit)
            assertFalse(it.timingProblem)
        }.tasks.single()
        assertEquals(untimed.title, reminder.title)
        assertEquals(now.toLocalDate().plusDays(1).atTime(12, 0), reminder.reminder?.local)

        val taskId = Repository(context).use { repo ->
            val inserted = repo.saveCapturedTask(untimed)
            assertEquals(TaskSaveStatus.CREATED, inserted.status)
            assertEquals(untimed.title, repo.tasks().single { it.id == inserted.id }.title)

            val duplicate = repo.saveCapturedTask(untimed)
            assertEquals(TaskSaveStatus.ALREADY_PRESENT, duplicate.status)
            assertEquals(inserted.id, duplicate.id)

            val scheduled = repo.saveCapturedTask(reminder)
            assertEquals(TaskSaveStatus.REMINDER_ADDED, scheduled.status)
            assertEquals(inserted.id, scheduled.id)

            val repeatedReminder = repo.saveCapturedTask(reminder)
            assertEquals(TaskSaveStatus.ALREADY_PRESENT, repeatedReminder.status)
            assertEquals(inserted.id, repeatedReminder.id)
            assertEquals(1, repo.tasks().size)
            inserted.id
        }

        assertTrue(database.isFile)
        assertFalse(database.readBytes().toString(Charsets.UTF_8).contains(untimed.title))
        Repository(context).use { repo ->
            val reopened = repo.tasks().single()
            assertEquals(taskId, reopened.id)
            assertEquals("Übungsblatt hochladen", reopened.title)
            assertEquals("Allgemein", reopened.category)
            assertFalse(reopened.done)
            assertEquals(zone.id, reopened.zone)
            assertEquals(now.toLocalDate().plusDays(1).atTime(12, 0).toString(), reopened.local)
        }
    }

    @Test fun waitingForATaskTitlePersistsOnlyInItsOwnConversation() = inIsolatedVault { context, _ ->
        val (requestedTitle, otherChat) = Repository(context).use { repo ->
            val requestedTitle = repo.newConversation("Aufgabe")
            val otherChat = repo.newConversation("Anderer Chat")
            repo.setPendingTaskTitle(requestedTitle, true)
            assertTrue(repo.pendingTaskTitle(requestedTitle))
            assertFalse(repo.pendingTaskTitle(otherChat))
            requestedTitle to otherChat
        }
        Repository(context).use { repo ->
            assertTrue(repo.pendingTaskTitle(requestedTitle))
            assertFalse(repo.pendingTaskTitle(otherChat))
            repo.setPendingTaskTitle(requestedTitle, false)
            assertFalse(repo.pendingTaskTitle(requestedTitle))
        }
    }

    private fun inIsolatedVault(test: (Context, File) -> Unit) {
        val target = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = Files.createTempDirectory(target.cacheDir.toPath(), "task-capture-").toFile()
        val context = object : ContextWrapper(target) {
            override fun getDatabasePath(name: String): File = File(directory, name)
        }
        try {
            test(context, context.getDatabasePath("jarvis.db"))
        } finally {
            directory.deleteRecursively()
        }
    }
}
