package de.jarvis.offline

import de.jarvis.offline.domain.*
import org.junit.Assert.*
import org.junit.Test

class ReplyCaptureTest {
    @Test fun hidesOldStorageBlocksAndAnglesWithoutHidingMarkdownTables() {
        val raw = "Hier ist die Antwort.\n<F| Ausgabe aus dem alten Protokoll >\n<T| Titel >|B|Text|\nDie nächste Zeile."
        assertEquals("Hier ist die Antwort.\nDie nächste Zeile.",visibleReply(raw))
        assertEquals("Das lässt sich planen.\n",visibleReply("Das lässt sich planen.\n<abl"))
        assertEquals("Hier ist die Antwort.",visibleReply("Hier ist die Antwort.\n<F"))
        assertEquals("Antwort nach Metadaten.",visibleReply("<ablage>F|Ich studiere.\n</ablage>\nAntwort nach Metadaten."))
        val table = "F | Bedeutung\n--- | ---\nT | Tatsache"
        assertEquals(table,visibleReply(table))
    }

    @Test fun parsesSpokenSaveRequestAndOnlyCreatesCardsWhenAsked() {
        val request = studyRequest("Erkläre mir den Begriff resilient und speichers mit einer kurzen Erklärung unter Begriffe ab",false)
        assertEquals(StudyRequest("resilient",saveTerm=true,createCard=false),request)
        assertEquals(StudyRequest("API",saveTerm=false,createCard=false),studyRequest("Kannst du mir erklären, was API bedeutet?",false))
        assertEquals(StudyRequest("C++",saveTerm=false,createCard=true),studyRequest("Mach mir eine Lernkarte zu C++",false))
        assertEquals(StudyRequest("Zuverlässigkeit",saveTerm=false,createCard=false,translationLanguage="Englisch"),
            studyRequest("Was heißt Zuverlässigkeit auf Englisch?",false))
        assertNull(studyRequest("Was muss ich bis Montag vorbereiten?",false))
    }

    @Test fun storesTheDefinitionWithoutExamplesOrHeadings() {
        val answer = """
            ## Polymorphie
            **Polymorphie** bedeutet, dass dieselbe Schnittstelle unterschiedlich implementiert werden kann.

            ### Beispiel
            Zwei Klassen können die gleiche Methode unterschiedlich umsetzen.
            ## Mehr zum Thema
            Weitere Absätze mit Kontext sollten nicht im Gedächtnis stehen.
        """.trimIndent()
        val definition = "dass dieselbe Schnittstelle unterschiedlich implementiert werden kann."
        assertEquals(StudyEntry("Polymorphie",definition),studyEntry(StudyRequest("Polymorphie",true,false),answer))
        assertEquals(StudyEntry("Polymorphie",definition),savedTerm("Polymorphie: $answer"))
        assertEquals(StudyEntry("Polymorphie",definition),savedTerm(answer))
    }

    @Test fun ignoresAnInstructionMasqueradingAsADefinition() {
        val request = StudyRequest("Praktikumsvorbereitung",true,false)
        assertNull(studyEntry(request,"Du musst das Praktikum vorbereiten."))
        assertNull(studyEntry(request,"Praktikumsvorbereitung bedeutet Praktikumsvorbereitung."))
        val explanation = "Unterlagen lesen und Material für ein bevorstehendes Praktikum bereitlegen."
        assertEquals(StudyEntry(request.topic,explanation),studyEntry(request,"Praktikumsvorbereitung bedeutet: $explanation"))
    }

    @Test fun compactLegacyTermsAndTablesRemainReadable() {
        assertEquals(StudyEntry("RAM","Arbeitsspeicher."),savedTerm("RAM: Arbeitsspeicher."))
        assertNull(savedTerm("Beliebiger kurzer Chat ohne Erklärung."))
        val answer = """
            | Begriff | Erklärung | Beispiel |
            | --- | --- | --- |
            | Schnittstelle | Regel, nach der Programme miteinander kommunizieren. | API einer Wetter-App |
        """.trimIndent()
        val definition = "Regel, nach der Programme miteinander kommunizieren."
        assertEquals(StudyEntry("Schnittstelle",definition),studyEntry(StudyRequest("Schnittstelle",true,false),answer))
    }
}
