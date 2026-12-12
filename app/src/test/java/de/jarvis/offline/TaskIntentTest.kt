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
}
