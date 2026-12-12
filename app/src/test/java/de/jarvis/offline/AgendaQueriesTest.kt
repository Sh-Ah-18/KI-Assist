package de.jarvis.offline

import de.jarvis.offline.domain.*
import java.time.*
import org.junit.Assert.*
import org.junit.Test

class AgendaQueriesTest {
    private val zone=ZoneId.of("Europe/Berlin")
    private val saturday=LocalDate.of(2026,12,12)
    private val monday=saturday.plusDays(2)
    private val now=saturday.atTime(12,0).atZone(zone)

    @Test fun resolvesColloquialPreparationAndInclusiveMonday() {
        for (text in listOf("ey jo was muss ich bis Montag alles vorbereiten", "hey was ist bis Montag noch vorbereiten muss", "Was muss ich bis zum 14.12. vorbereiten?")) {
            val result=agendaRequest(text,saturday)!!
            assertEquals(AgendaRange(saturday,monday.plusDays(1)),result.range)
            assertTrue(result.preparation)
            assertTrue(result.deadline)
        }
        val forMonday=agendaRequest("Kannst du mir sagen, was ich alles für Montag vorbereiten muss?",saturday)!!
        assertEquals(AgendaRange(monday,monday.plusDays(1)),forMonday.range)
        assertTrue(forMonday.preparation)
        assertFalse(forMonday.deadline)
    }

    @Test fun preparationFollowUpRemembersRecentRangeOrUsesUpcomingWeek() {
        val followUp="Was muss ich noch vorbereiten?"
        assertEquals(AgendaRange(saturday,monday.plusDays(1)),agendaRequest(
            followUp,saturday,listOf("Okay danke", "Was muss ich bis Montag vorbereiten?")
        )?.range)
        assertEquals(AgendaRange(saturday,saturday.plusWeeks(1)),agendaRequest(followUp,saturday)?.range)
        assertNull(agendaRequest("Jarvis, was bedeutet Kalender?",saturday))
        assertNull(agendaRequest("Erinnere mich am Montag an die Abgabe",saturday))
    }

    @Test fun rendersEveryRelevantEventAndDueTaskWithoutInventingPreparationDetails() {
        val request=agendaRequest("was muss ich bis Montag vorbereiten",saturday)!!
        val events=(0..23).map { index ->
            val start=monday.atStartOfDay(zone).plusHours(index.toLong()).toInstant()
            CalendarEvent("Kurstermin $index",start,start.plusSeconds(1800),false)
        }
        val tasks=(1..7).map { index ->
            Task(index.toLong(),"Abgabe $index",monday.atTime(9,index).toString(),zone.id,"none",false)
        } + listOf(
            Task(39,"Foliensatz",monday.minusDays(1).atTime(17,30).toString(),zone.id,"none",false),
            Task(40,"Bereits erledigt",monday.atTime(9,15).toString(),zone.id,"none",true),
            Task(41,"Erst am Dienstag",monday.plusDays(1).atStartOfDay().toString(),zone.id,"none",false),
            Task(42,"Aufgabe ohne Datum","",zone.id,"none",false)
        )
        val reply=agendaReply(request,events,tasks,now)
        assertTrue(reply.startsWith("Bis Montag musst du "))
        assertFalse(reply.contains('\n'))
        for(index in 0..23) assertTrue(reply.contains("„Kurstermin $index“"))
        for(index in 1..7) assertTrue(reply.contains("„Abgabe $index“ bis 09:0$index Uhr"))
        assertTrue(reply.contains("„Foliensatz“ bis morgen um 17:30 Uhr"))
        assertFalse(reply.contains("Bereits erledigt"))
        assertFalse(reply.contains("Erst am Dienstag"))
        assertFalse(reply.contains("Aufgabe ohne Datum"))
        assertFalse(reply.contains("Lerne"))
    }

    @Test fun convertsCourseRegistrationsIntoOneNaturalSentenceAndDeduplicatesRepeats() {
        val request=agendaRequest("Was muss ich bis Montag vorbereiten?",saturday)!!
        val events=listOf("V.42.7 MX V 8ABC_X", "Ü.42.8 MX Ü 8ABC1/8ABC2_X", "P.81.3 PQ P 1ABC2_X", "V.42.7 MX V 8ABC_X")
            .mapIndexed(::event)
        assertEquals(
            "Bis Montag musst du die MX-Vorlesung, die MX-Übung und das PQ-Praktikum vorbereiten.",
            agendaReply(request,events,emptyList(),now)
        )
    }

    @Test fun ambiguousAndUnfamiliarTitlesRemainDistinctAndOrdinaryAgendaKeepsTime() {
        val raw=listOf("V.42.7 MX V 8ABC_X", "V.57.1 MX V 8BCD_X", "P.81.3 QF P 1ABC_X Zusatz", "Unterlagenbesprechung")
        val events=raw.mapIndexed(::event)
        val preparation=agendaRequest("Was muss ich für Montag vorbereiten?",saturday)!!
        val reply=agendaReply(preparation,events,emptyList(),now)
        assertEquals("Für Montag musst du „${raw[0]}“, „${raw[1]}“, „${raw[2]}“ und „${raw[3]}“ vorbereiten.",reply)

        val ordinary=agendaRequest("Was habe ich am Montag?",saturday)!!
        val detailed=agendaReply(ordinary,events,emptyList(),now)
        assertTrue(detailed.contains("09:00–09:30 · ${raw[0]}"))
        assertEquals(raw.size,detailed.lineSequence().count { it.startsWith("- ") })
    }

    @Test fun ordinaryCalendarQueriesKeepTheirDateSemantics() {
        assertEquals(AgendaRange(monday,monday.plusWeeks(1)),agendaRange("Welche Termine habe ich nächste Woche?",saturday))
        assertEquals(AgendaRange(monday,monday.plusDays(3)),agendaRange("Was steht von Montag bis Mittwoch an?",saturday))
        assertEquals(AgendaRange(monday,monday.plusDays(1)),agendaRange("Was habe ich am Montag?",saturday))
        assertEquals(AgendaRange(saturday.plusDays(1),monday),agendaRange("Was habe ich morgen?",saturday))
    }

    private fun event(index: Int, title: String): CalendarEvent {
        val start=monday.atTime(9+index,0).atZone(zone).toInstant()
        return CalendarEvent(title,start,start.plusSeconds(1800),false)
    }
}
