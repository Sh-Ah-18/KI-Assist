package de.jarvis.offline

import de.jarvis.offline.domain.*
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class ReplyCaptureTest {
    private val now=ZonedDateTime.of(2026,12,4,12,0,0,0,ZoneId.of("Europe/Berlin"))

    @Test fun capturesAnExplainedTermWithoutAnExplicitSaveRequest() {
        val visible="**Rechenschaftspflicht** bedeutet, für Entscheidungen Verantwortung zu übernehmen."
        val capture=captureReply(visible,"Warum muss eine Führungskraft Entscheidungen begründen?",visible,null,now)
        assertEquals("Rechenschaftspflicht",capture.terms.single().topic)
        assertEquals("Was bedeutet Rechenschaftspflicht?",capture.cards.single().question)
    }

    @Test fun proposesItemsOnlyWithEvidenceAndUsesTheQuotedTime() {
        val raw="""
            Das lässt sich planen.
            <ablage>
            F|Ich wohne in Köln
            F|Ich wohne in Wien
            T|Morgen um 17 Uhr rufe ich die Praxis an|Praxis anrufen
            </ablage>
        """.trimIndent()
        val input="Ich wohne in Köln. Morgen um 17 Uhr rufe ich die Praxis an. Hast du einen Tipp?"
        val capture=captureReply(raw,input,visibleReply(raw),null,now)
        assertEquals(listOf("Ich wohne in Köln"),capture.facts)
        assertEquals(LocalDateTime.of(2026,12,5,17,0),capture.tasks.single().reminder?.local)
        assertEquals("Das lässt sich planen.",visibleReply(raw))
        assertEquals("Das lässt sich planen.\n",visibleReply("Das lässt sich planen.\n<abl"))
    }

    @Test fun rejectsIncompleteNotesAndUngroundedStudyAnswers() {
        val output="Es geht um eine Einführung.\n<ablage>\nK|Was ist Blutdruck?|Der Druck hängt vom Kreislauf ab."
        assertTrue(captureReply(output,"Hilf mir",visibleReply(output),null,now).cards.isEmpty())
        assertTrue(captureReply(output+"\n</ablage>","Hilf mir",visibleReply(output),null,now).cards.isEmpty())
    }
}
