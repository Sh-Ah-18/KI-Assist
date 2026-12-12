package de.jarvis.offline

import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import de.jarvis.offline.data.Repository
import java.io.File
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BackupRestoreInstrumentedTest {
    @Test fun restoresIntoExistingVaultAndDoesNotImportSameArchiveTwice() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = File(context.cacheDir, "restore-test").also { it.mkdirs() }
        val isolated = object : ContextWrapper(context) {
            override fun getDatabasePath(name: String): File = File(directory, name)
        }
        try {
            Repository(isolated).use { repo ->
                val existing = repo.newConversation("Vorhandener Chat")
                repo.addMessage(existing, "assistant", "Vorhandene Nachricht")
                val json = """
                    {
                      "format":"JARVIS-v1",
                      "conversations":[{"id":7,"title":"Alter Chat","messages":[
                        {"id":22,"role":"user","text":"Ich studiere Informatik.","time":1234567890}
                      ]}],
                      "memories":[{"text":"Studium: Informatik","kind":"Fakt","source":22}],
                      "tasks":[
                        {"title":"Datei hochladen","local":"2026-12-15T17:00","zone":"Europe/Berlin","repeat":"weekly","done":false,"category":"Hochschule"},
                        {"title":"Alte Aufgabe","local":"2026-12-01T10:00","zone":"Europe/Berlin","repeat":"none","done":false,"category":"Allgemein"}
                      ],
                      "cards":[{"question":"Was ist ein DS?","answer":"Eine Datenstruktur.","due":1797070000000,"stage":3}],
                      "calendar":[{"title":"Vorlesung","start":"2026-12-14T08:00:00Z","end":"2026-12-14T09:00:00Z","allDay":false}],
                      "chunks":[{"title":"Skript","page":2,"text":"Wissen über Datenstrukturen"}]
                    }
                """.trimIndent()
                val now = Instant.parse("2026-12-12T10:00:00Z")
                val restored = json.byteInputStream().use { repo.restoreBackup(it,now) }
                assertEquals(1,restored.conversations)
                assertEquals(1,restored.memories)
                assertEquals(2,restored.tasks)
                assertEquals(1,restored.cards)
                assertEquals(1,restored.calendarEvents)
                assertEquals(1,restored.documents)
                assertEquals("Vorhandene Nachricht",repo.messages(existing).single().text)

                val restoredChat = repo.conversations().single { it.id != existing }
                assertEquals("Alter Chat",restoredChat.title)
                val restoredMessage = repo.messages(restoredChat.id).single()
                assertEquals(1234567890L,restoredMessage.time)
                assertEquals(restoredMessage.id,repo.memories().single().source)
                assertEquals(restoredMessage.id,repo.searchArchive("Informatik").single().id)

                val future = repo.tasks().single { it.title == "Datei hochladen" }
                assertEquals(setOf(future.id),restored.reminderIds)
                val old = repo.tasks().single { it.title == "Alte Aufgabe" }
                assertEquals(old.local,repo.setting("fired.${old.id}",""))
                assertFalse(old.done)
                assertEquals(3,repo.cards().single().stage)
                assertEquals("Vorlesung",repo.calendar().single().title)
                assertEquals(2,repo.sources("Datenstrukturen").single().page)

                val repeat = json.byteInputStream().use { repo.restoreBackup(it,now) }
                assertTrue(repeat.alreadyImported)
                assertEquals(2,repo.conversations().size)
            }
        } finally {
            directory.deleteRecursively()
        }
    }
}
