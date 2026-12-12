package de.jarvis.offline

import de.jarvis.offline.domain.*
import java.time.*
import org.junit.Assert.*
import org.junit.Test

class AssistantCommandsTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private val now = ZonedDateTime.of(2026,12,3,14,0,0,0,zone)

    @Test fun dictationAppendsWithoutRemovingDraft() {
        assertEquals("Erste Zeile und weiter",appendDictation("Erste Zeile ","   und weiter"))
    }

    @Test fun identifiesMemoryAndTaskCommandsWithoutModel() {
        assertEquals(MemoryCommand("Accountability bedeutet Rechenschaftspflicht","Begriff"),
            memoryCommand("Jarvis, merke dir den Begriff Accountability bedeutet Rechenschaftspflicht"))
        assertEquals(MemoryCommand("ich freitags arbeite","Fakt"),memoryCommand("Merke dir, dass ich freitags arbeite"))
        assertEquals(MemoryCommand("Ein kurzes Lernquiz für den Zug","Idee"),memoryCommand("Speichere die Idee für später: Ein kurzes Lernquiz für den Zug"))
        assertEquals("Steuer abgeben",taskCommand("Aufgabe hinzufügen: Steuer abgeben"))
        assertEquals(null,taskCommand("Wie füge ich eine Aufgabe hinzu?"))
    }

    @Test fun answersDateAndAgendaUsingLocalTime() {
        assertTrue(isDateQuery("Welcher Tag ist heute?"))
        assertEquals("Donnerstag, 3. Dezember 2026, 14:00 Uhr",deviceDate(now))
        assertEquals(AgendaRange(LocalDate.of(2026,12,4),LocalDate.of(2026,12,5)),agendaRange("Was habe ich morgen?",now.toLocalDate()))
        assertEquals(LocalDateTime.of(2026,12,4,17,0),germanReminder("Aufgabe morgen um 17 Uhr: Einkauf",now)?.local)
        assertEquals("Einkauf",germanReminder("Aufgabe morgen um 17 Uhr: Einkauf",now)?.title)
        assertEquals(null,agendaRange("Was bedeutet Kalender?",now.toLocalDate()))
    }

    @Test fun importsIcsDaysTimezonesAndSeriesExceptions() {
        val source = """
            BEGIN:VCALENDAR
            VERSION:2.0
            PRODID:-//JARVIS//Test//DE
            BEGIN:VEVENT
            UID:week@example
            DTSTART;TZID=Europe/Berlin:20261124T093000
            DTEND;TZID=Europe/Berlin:20261124T103000
            RRULE:FREQ=WEEKLY;COUNT=4
            EXDATE;TZID=Europe/Berlin:20261201T093000
            SUMMARY:Wochenbesprechung
            END:VEVENT
            BEGIN:VEVENT
            UID:week@example
            RECURRENCE-ID;TZID=Europe/Berlin:20261208T093000
            DTSTART;TZID=Europe/Berlin:20261208T140000
            DTEND;TZID=Europe/Berlin:20261208T150000
            SUMMARY:Verschobene Besprechung
            END:VEVENT
            BEGIN:VEVENT
            UID:day@example
            DTSTART;VALUE=DATE:20261203
            SUMMARY:Ganztagstermin
            END:VEVENT
            BEGIN:VEVENT
            UID:utc@example
            DTSTART:20261203T100000Z
            SUMMARY:Englisch
             kurs
            END:VEVENT
            END:VCALENDAR
        """.trimIndent().replace("\n","\r\n") + "\r\n"
        val events = readCalendar(source.byteInputStream(),now).events
        assertEquals(listOf("Wochenbesprechung","Ganztagstermin","Englischkurs","Verschobene Besprechung","Wochenbesprechung"),events.map { it.title })
        assertEquals(Instant.parse("2026-12-08T13:00:00Z"),events[3].start)
        assertTrue(events[1].allDay)
        assertTrue(events[1].label(ZoneId.of("America/New_York")).contains("03.12."))
    }
}
