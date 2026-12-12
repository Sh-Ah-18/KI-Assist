package de.jarvis.offline

import de.jarvis.offline.domain.readCalendar
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class CalendarImportTest {
    private val now = ZonedDateTime.of(2026,12,12,14,0,0,0,ZoneId.of("Europe/Berlin"))

    @Test fun googleStyleCalendarKeepsLocalSeriesExceptionsAndAllDayDates() {
        val source = calendar("""
            X-WR-CALNAME:Uni
            X-WR-TIMEZONE:Europe/Berlin
            BEGIN:VTIMEZONE
            TZID:Europe/Berlin
            X-LIC-LOCATION:Europe/Berlin
            BEGIN:STANDARD
            DTSTART:19701025T030000
            TZOFFSETFROM:+0200
            TZOFFSETTO:+0100
            RRULE:FREQ=YEARLY;BYMONTH=10;BYDAY=-1SU
            END:STANDARD
            END:VTIMEZONE
            BEGIN:VEVENT
            UID:course@google.com
            DTSTART;TZID=Europe/Berlin:20261214T153000
            DTEND;TZID=Europe/Berlin:20261214T163000
            EXDATE;TZID=Europe/Berlin:20261221T153000
            RRULE:FREQ=WEEKLY;COUNT=4;BYDAY=MO
            SUMMARY:Technische Informatik\, Labor
             gruppe
            BEGIN:VALARM
            SUMMARY:Nicht als Titel verwenden
            TRIGGER:-PT15M
            END:VALARM
            END:VEVENT
            BEGIN:VEVENT
            UID:course@google.com
            RECURRENCE-ID;TZID=Europe/Berlin:20261228T153000
            DTSTART;TZID=Europe/Berlin:20261229T124000
            DURATION:PT1H
            SUMMARY:Ersatztermin
            END:VEVENT
            BEGIN:VEVENT
            DTSTART;VALUE=DATE:20261212
            DTEND;VALUE=DATE:20261214
            SUMMARY:Abgabe\nProjekt
            END:VEVENT
        """)
        val imported = readCalendar(("\uFEFF" + source).byteInputStream(),now)
        assertEquals(0,imported.skipped)
        assertEquals(listOf("Abgabe Projekt","Technische Informatik, Laborgruppe","Ersatztermin","Technische Informatik, Laborgruppe"), imported.events.map { it.title })
        assertEquals(Instant.parse("2026-12-14T00:00:00Z"),imported.events[0].end)
        assertTrue(imported.events[0].allDay)
        assertEquals(Instant.parse("2026-12-14T14:30:00Z"),imported.events[1].start)
        assertEquals(Instant.parse("2026-12-29T11:40:00Z"),imported.events[2].start)
    }

    @Test fun googleZipCombinesIcsCalendarsAndDeduplicatesEvents() {
        val first = calendar("""
            BEGIN:VEVENT
            DTSTART;TZID="W. Europe Standard Time":20261212T100000
            SUMMARY:Erster
            END:VEVENT
        """)
        val second = calendar("""
            BEGIN:VEVENT
            DTSTART:20261213T091500Z
            SUMMARY:Zweiter
            END:VEVENT
        """)
        val input = zip("a.ics" to first.toByteArray(), "folders/B.ICS" to second.toByteArray(), "duplicate.ics" to first.toByteArray(), "readme.txt" to byteArrayOf(1))
        val imported = readCalendar(input.inputStream(),now)
        assertEquals(listOf("Erster","Zweiter"),imported.events.map { it.title })
        assertEquals(Instant.parse("2026-12-12T09:00:00Z"),imported.events[0].start)
    }

    @Test fun skipsMalformedAndOvercomplicatedEventsWithoutLosingTheirNeighbors() {
        val source = calendar("""
            BEGIN:VEVENT
            DTSTART:20261346T251000Z
            SUMMARY:Beschädigt
            END:VEVENT
            BEGIN:VEVENT
            DTSTART:20261212T090000Z
            RRULE:FREQ=DAILY;BYHOUR=1,2,3,4,5,6,7,8,9,10,11,12;BYMINUTE=1,2,3,4,5,6,7,8,9
            SUMMARY:Sehr viele Wiederholungen
            END:VEVENT
            BEGIN:VEVENT
            DTSTART;VALUE=DATE:20261212
            DURATION:P1W
            SUMMARY:Projektwoche
            END:VEVENT
        """)
        val imported = readCalendar(source.byteInputStream(Charsets.UTF_16),now)
        assertEquals(2,imported.skipped)
        assertEquals("Projektwoche",imported.events.single().title)
        assertEquals(Instant.parse("2026-12-19T00:00:00Z"),imported.events.single().end)
    }

    @Test fun rejectsIncompleteIcsAndBoundsCompressedOrUncompressedInput() {
        assertThrows(IllegalArgumentException::class.java) {
            readCalendar("BEGIN:VCALENDAR\nBEGIN:VEVENT\nEND:VEVENT".byteInputStream(),now)
        }
        val data = ByteArray(3 * 1024 * 1024 + 1)
        for (input in listOf(data,zip("huge.ics" to data))) {
            val error = assertThrows(IllegalArgumentException::class.java) { readCalendar(input.inputStream(),now) }
            assertTrue(error.message!!.contains("3 MB"))
        }
    }

    private fun calendar(events: String): String = "BEGIN:VCALENDAR\r\nVERSION:2.0\r\n" +
        events.trimIndent().replace("\n","\r\n") + "\r\nEND:VCALENDAR\r\n"

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { archive ->
            for ((name,data) in entries) {
                archive.putNextEntry(ZipEntry(name))
                archive.write(data)
                archive.closeEntry()
            }
        }
        return bytes.toByteArray()
    }
}
