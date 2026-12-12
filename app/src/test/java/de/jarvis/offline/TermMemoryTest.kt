package de.jarvis.offline

import de.jarvis.offline.domain.*
import org.junit.Assert.*
import org.junit.Test

class TermMemoryTest {
    @Test fun editedFieldsRoundTripWithoutShorteningOrSplittingTheExplanation() {
        val term = StudyEntry("C++20: Concepts", "Typ-Anforderungen für Templates.\nÜbersetzung: Teil der Erklärung.", "Constraints")
        assertEquals(term,savedTerm(term.storageText()))
        assertEquals(StudyEntry("Zugriff","Lesen."),savedTerm(StudyEntry(" Zugriff "," Lesen. "," ").storageText()))
    }

    @Test fun legacyRepliesExposeOnlyTheDefinitionAndOptionalTranslation() {
        val definition = "Fähigkeit verschiedener Systeme, miteinander zu arbeiten."
        val legacy = "Interoperabilität: **Erklärung**: $definition\n**Englisch**: interoperability\nBeispiel: Eine lange Unterhaltung."
        assertEquals(StudyEntry("Interoperabilität",definition,"interoperability"),savedTerm(legacy))
        assertEquals(StudyEntry("Bildformat","PNG"),savedTerm("Bildformat: PNG"))
    }

    @Test fun definitionAndTranslationStaySeparateWhenExtractedFromAReply() {
        val definition = "Pflicht, für Entscheidungen und deren Folgen einzustehen."
        val text = "**Englisch**: accountability\n**Definition**: $definition"
        val request = StudyRequest("Verantwortlichkeit",saveTerm=true,createCard=false,translationLanguage="Englisch")
        assertEquals(StudyEntry(request.topic,definition,"accountability"),studyEntry(request,text))

        val table = "| Begriff | Erklärung | Übersetzung |\n| --- | --- | --- |\n| Verantwortlichkeit | $definition | accountability |"
        assertEquals(StudyEntry(request.topic,definition,"accountability"),savedTerm(table))
    }
}
