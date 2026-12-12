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
    @Test fun hidesMarkupFromUnframedAndPartiallyStreamedRows() {
        val raw = "Was ich dazu weiß.\nF| Was studierst du?\n- T | Den Nutzer fragen\nDie eigentliche Antwort."
        assertEquals("Was ich dazu weiß.\nDie eigentliche Antwort.",visibleReply(raw))
        assertEquals("Was ich dazu weiß.",visibleReply("Was ich dazu weiß.\nF"))
        assertEquals("Antwort nach Metadaten.",visibleReply("<ablage>F|Ich studiere.\n</ablage>\nAntwort nach Metadaten."))
        val table = "F | Bedeutung\n--- | ---\nT | Tatsache"
        assertEquals(table,visibleReply(table))
        assertTrue(captureReply(raw,"Hast du eine Erinnerung?",visibleReply(raw),null,now).facts.isEmpty())
    }

    @Test fun storesDefinitionWithoutCopyingExamplesAndHeadings() {
        val answer = """
            ## Polymorphie
            **Polymorphie** bedeutet, dass dieselbe Schnittstelle unterschiedlich implementiert werden kann.

            ### Beispiel
            Zum Beispiel hat ein Auto vier Räder.
            ## Mehr zum Thema
            Weitere Absätze mit Kontext sollten nicht im Gedächtnis stehen.
        """.trimIndent()
        val capture = captureReply(answer,"Was bedeutet Polymorphie?",answer,"Polymorphie",now)
        val definition = "dass dieselbe Schnittstelle unterschiedlich implementiert werden kann."
        assertEquals(StudyEntry("Polymorphie",definition),capture.terms.single())
        assertEquals(CardEntry("Was bedeutet Polymorphie?",definition),capture.cards.single())
        assertEquals(StudyEntry("Polymorphie",definition),savedTerm("Polymorphie: $answer"))
        assertEquals(StudyEntry("Polymorphie",definition),savedTerm(answer))
        assertEquals("API",studyTopic("Kannst du mir erklären, was API bedeutet?",false))
        assertEquals("C++",studyTopic("Was ist C++?",false))
    }

    @Test fun shortDefinitionsForExistingTermsRemainReadable() {
        assertEquals(StudyEntry("RAM","Arbeitsspeicher."),savedTerm("RAM: Arbeitsspeicher."))
        assertNull(savedTerm("Beliebiger kurzer Chat ohne Erklärung."))
    }

    @Test fun recognizesTermDefinitionsInMarkdownTables() {
        val answer = """
            | Begriff | Erklärung | Beispiel |
            | --- | --- | --- |
            | Schnittstelle | Regel, nach der Programme miteinander kommunizieren. | API einer Wetter-App |
        """.trimIndent()
        val capture = captureReply(answer,"Was ist eine Schnittstelle?",answer,"Schnittstelle",now)
        val definition = "Regel, nach der Programme miteinander kommunizieren."
        assertEquals(StudyEntry("Schnittstelle",definition),capture.terms.single())
        assertEquals(CardEntry("Was bedeutet Schnittstelle?",definition),capture.cards.single())
        assertEquals(StudyEntry("Schnittstelle",definition),savedTerm("Schnittstelle: $answer"))
    }

}
