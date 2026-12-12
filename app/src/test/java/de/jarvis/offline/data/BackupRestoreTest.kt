package de.jarvis.offline.data

import java.io.InputStream
import java.time.Instant
import org.junit.Assert.*
import org.junit.Test

class BackupRestoreTest {
    @Test fun readsLegacyExportWithIdentityAndSchedule() {
        val json = """
            {
              "format":"JARVIS-v1",
              "conversations":[{"id":7,"title":"Studium","messages":[
                {"id":22,"role":"user","text":"Ich studiere Informatik.","time":1234567890}
              ]}],
              "memories":[{"text":"Studium: Informatik","kind":"Fakt","source":22},{"text":"Begriff: Definition","kind":"Begriff"}],
              "tasks":[
                {"title":"Datei hochladen","local":"2026-12-15T17:00","zone":"Europe/Berlin","repeat":"weekly","done":false,"category":"Hochschule"},
                {"title":"Drucken","local":"","zone":"Europe/Berlin","repeat":"none","done":true,"category":"Allgemein"}
              ],
              "cards":[{"question":"Was ist ein DS?","answer":"Eine Datenstruktur.","due":1797070000000,"stage":3}],
              "calendar":[{"title":"Vorlesung","start":"2026-12-14T08:00:00Z","end":"2026-12-14T09:00:00Z","allDay":false}],
              "chunks":[{"title":"Skript","page":null,"text":"Einleitung"},{"title":"Skript","page":2,"text":"Kapitel eins"}]
            }
        """.trimIndent()
        val backup = json.byteInputStream().use(::readBackup)
        assertEquals(22L, backup.conversations.single().messages.single().id)
        assertEquals("Studium", backup.conversations.single().title)
        assertEquals(22L, backup.memories.first().source)
        assertNull(backup.memories.last().source)
        assertEquals("2026-12-15T17:00", backup.tasks.first().local)
        assertEquals("Europe/Berlin", backup.tasks.first().zone)
        assertEquals("weekly", backup.tasks.first().repeat)
        assertTrue(backup.tasks.last().done)
        assertEquals(3, backup.cards.single().stage)
        assertEquals(1797070000000, backup.cards.single().due)
        assertEquals(Instant.parse("2026-12-14T08:00:00Z"), backup.calendar.single().start)
        assertEquals(listOf(null, 2), backup.chunks.map { it.page })
        assertEquals(backup.fingerprint, json.byteInputStream().use(::readBackup).fingerprint)
    }

    @Test fun rejectsUnknownAndMalformedExports() {
        assertThrows(IllegalArgumentException::class.java) {
            """{"format":"unrelated"}""".byteInputStream().use(::readBackup)
        }
        assertThrows(IllegalArgumentException::class.java) {
            """{"format":"JARVIS-v1"}["garbage"]""".byteInputStream().use(::readBackup)
        }
        assertThrows(IllegalArgumentException::class.java) {
            """{"format":"JARVIS-v1","cards":[{"question":"q","answer":"a","due":1,"stage":6}]}"""
                .byteInputStream().use(::readBackup)
        }
        assertThrows(IllegalArgumentException::class.java) {
            """{"format":"JARVIS-v1","tasks":[{"title":"Aufgabe","local":"falsch","zone":"UTC","repeat":"none","done":false,"category":"Allgemein"}]}"""
                .byteInputStream().use(::readBackup)
        }
    }

    @Test fun rejectsExcessiveNestingBeforeParsing() {
        val content = """{"format":"JARVIS-v1","unknown":""" +
            "[".repeat(1_000) + "0" + "]".repeat(1_000) + "}"
        assertThrows(IllegalArgumentException::class.java) {
            content.byteInputStream().use(::readBackup)
        }
    }

    @Test fun limitsBytesBeforeJsonParsing() {
        val stream = object : InputStream() {
            override fun read(): Int = 0
            override fun read(b: ByteArray, off: Int, len: Int): Int = len
        }
        val error=assertThrows(IllegalArgumentException::class.java) { readBackup(stream) }
        assertTrue(error.message.orEmpty().contains("16 MiB"))
    }
}
