package de.jarvis.offline

import de.jarvis.offline.domain.*
import java.time.*
import org.junit.Assert.*
import org.junit.Test

class TaskIntentTest {
    private val now = ZonedDateTime.of(2026,12,12,14,30,0,0,ZoneId.of("Europe/Berlin"))

    @Test fun recognizesReminderRequestWithoutInventingTime() {
        val task=assistantTask("Kannst du mich daran erinnern, TI hochzuladen?",now)
        assertEquals("TI hochladen",task?.title)
        assertNull(task?.reminder)
        assertEquals("TI hochladen",assistantTask("Vergiss nicht noch TI hochzuladen.",now)?.title)
        assertNull(assistantTask("Ich muss vielleicht TI hochladen.",now))
    }

    @Test fun resolvesExplicitDeadlineAgainstDeviceTime() {
        val task=assistantTask("Ich muss TI morgen bis 17 Uhr hochladen",now)
        assertEquals("TI hochladen",task?.title)
        assertEquals(LocalDateTime.of(2026,12,13,17,0),task?.reminder?.local)
        assertEquals(now.zone,task?.reminder?.zone)
    }

    @Test fun prioritizesAnOpenReminderAndCanExcludeNewTasks() {
        val plain=Task(1,"TI hochladen","","Europe/Berlin","none",false)
        val due=Task(2,"Bericht abgeben","2026-12-12T18:00","Europe/Berlin","none",false)
        val closed=Task(3,"Fertig","","Europe/Berlin","none",true)
        val future=Task(4,"Später","2026-12-16T18:00","Europe/Berlin","none",false)
        assertEquals(due,asideTask(listOf(plain,due,closed,future),now))
        assertEquals(plain,asideTask(listOf(plain,due,closed,future),now,setOf(2)))
        assertNull(asideTask(listOf(future,closed),now))
        assertTrue(isOpenTasksQuery("Welche Aufgaben sind offen?"))
        assertTrue(asksDeviceTime("Welches Datum ist heute?"))
    }
    @Test fun handlesSpokenTaskCommandsAndConcreteIntentions() {
        val friday = now.minusDays(1)
        val noisy = "Aufgabe absprechen bitte ich muss morgen Samstag 12 Uhr Mathe lernen"
        val planned = taskIntent(noisy, friday)
        assertEquals("Mathe lernen", planned?.task?.title)
        assertEquals(LocalDateTime.of(2026, 12, 12, 12, 0), planned?.task?.reminder?.local)
        assertEquals(false, planned?.timingProblem)
        val conflicting = taskIntent(noisy, now)
        assertEquals("Mathe lernen", conflicting?.task?.title)
        assertNull(conflicting?.task?.reminder)
        assertEquals(true, conflicting?.timingProblem)
        assertEquals("morgen Bericht schreiben", assistantTask(
            "sprech mal Punkte ab unter Aufgaben ich muss morgen Bericht schreiben ich muss morgen noch muss ich", friday
        )?.title)
        assertEquals("Praktikumsbericht schreiben", assistantTask("Muss noch meinen Praktikumsbericht schreiben.", friday)?.title)
        assertEquals("TI hochladen", assistantTask("TI muss ich noch hochladen.", friday)?.title)
    }

    @Test fun resolvesOnlyClearBackwardReferences() {
        assertEquals(
            "Praktikum vorbereiten", taskIntent("Das als Aufgabe speichern.", now, "Praktikum vorbereiten")?.task?.title
        )
        assertEquals(
            "TI hochladen", taskIntent("Das muss ich noch machen.", now, "TI hochladen")?.task?.title
        )
        assertEquals(emptyList<CapturedTask>(), taskIntent(
            "Das als Aufgabe speichern.", now, "Was bedeutet Praktikumsvorbereitung?"
        )?.tasks)
        assertEquals(emptyList<CapturedTask>(), taskIntent("Das als Aufgabe speichern.", now)?.tasks)
        assertNull(taskIntent("Was bedeutet Praktikumsvorbereitung?", now))
        assertNull(taskIntent("Ich muss vielleicht TI hochladen.", now))
        assertNull(taskIntent("Muss ich TI lernen", now))
    }

    @Test fun preservesQuestionsAlongsideConcreteTasksAndKeepsVagueTimesUnscheduled() {
        val mixed = taskIntent(
            "Ich muss noch TI hochladen und was bedeutet Praktikumsvorbereitung?", now
        )
        assertEquals("TI hochladen",mixed?.task?.title)
        assertEquals("was bedeutet Praktikumsvorbereitung?",mixed?.remainingQuestion)
        val inverse = taskIntent(
            "Was bedeutet Praktikumsvorbereitung? Ich muss Bericht schreiben und TI hochladen.", now
        )
        assertEquals(listOf("Bericht schreiben","TI hochladen"), inverse?.tasks?.map(CapturedTask::title))
        assertEquals("Was bedeutet Praktikumsvorbereitung?", inverse?.remainingQuestion)
        val vague = taskIntent("Ich muss TI morgen gegen zwölf Uhr lernen.", now)
        assertEquals("TI lernen",vague?.task?.title)
        assertNull(vague?.task?.reminder)
        val withDate = taskIntent("Morgen muss ich TI um zwölf Uhr lernen.", now)
        assertEquals("TI lernen",withDate?.task?.title)
        assertEquals(LocalDateTime.of(2026, 12, 13, 12, 0), withDate?.task?.reminder?.local)
    }

}
