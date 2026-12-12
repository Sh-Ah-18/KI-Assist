package de.jarvis.offline

import de.jarvis.offline.domain.*
import org.junit.Assert.*
import org.junit.Test

class PersonalMemoryTest {
    @Test fun recallsOlderUnstructuredStudyEntries() {
        val entries = listOf(
            Memory(1, "Ich studiere Wirtschaftsinformatik.", null, "Fakt"),
            Memory(4, "Prüfung: Übung zum Themenbereich Studium.", null, "Begriff"),
            Memory(6, "Ich studiere nicht Medizin.", null, "Fakt"),
            Memory(8, "Meine Schwester studiert Biologie.", null, "Fakt")
        )
        val reply = memoryReply("Weißt du noch, was ich studiere?", entries)
        assertEquals("In deinem Gedächtnis steht **Studium** – Wirtschaftsinformatik.", reply)
        assertEquals(reply, memoryReply("Was studiere ich laut Gedächtnis?", entries))
        assertEquals(reply, memoryReply("Sag mir, was ich studiere.", entries))
        assertNull(memoryReply("Was könnte ich studieren?", entries))
        assertNull(memoryReply("Kannst du mir beim Studieren helfen?", entries))
    }

    @Test fun prefersNewestAndWorksWithCompactFacts() {
        val entries = listOf(
            Memory(1, "Ich studiere Informatik.", null, "Fakt"),
            Memory(9, "Studiengang: Technische Informatik", null, "Sonstige")
        )
        assertEquals(
            "In deinem Gedächtnis steht **Studium** – Technische Informatik.",
            memoryReply("Welchen Studiengang studiere ich?", entries)
        )
        assertEquals(
            listOf(9L, 1L), relevantMemories("Was studiere ich?", entries, 2).map(Memory::id)
        )
        assertTrue(relevantMemories("Was ist die Sache?", entries, 2).isEmpty())
    }

    @Test fun knownFieldsDropUnrelatedClausesAndSkipUncertainNotes() {
        assertEquals(
            "Studium: Elektrotechnik an der TU Berlin",
            compactFact("Ich studiere Elektrotechnik an der TU Berlin, kannst du mir bei TI helfen?")
        )
        assertEquals("Wohnort: Köln", compactFact("Ich wohne in Köln."))
        assertEquals("Geburtstag: 2. Januar", compactFact("Ich habe am 2. Januar Geburtstag."))
        assertEquals("Studium: Informatik", compactFact("Ich bin Informatikstudent."))
        assertEquals("Ich habe eine Katze.", compactFact("Ich habe eine Katze."))
        assertTrue(memoryReply("Was studiere ich?", listOf(
            Memory(1, "Studium: meine Schwester studiert Informatik", null, "Fakt")
        ))!!.contains("noch kein passender"))
    }
    @Test fun recallsOlderEntryThatUsesOnlyACategoryAsItsLabel() {
        val entries=listOf(Memory(2,"Technische Informatik",null,"Studium"))
        assertEquals(
            "In deinem Gedächtnis steht **Studium** – Technische Informatik.",
            memoryReply("Was studiere ich?",entries)
        )
    }

    @Test fun splitsSpokenProfileFieldsAndReadsOldCombinedEntries() {
        val spoken = "Mein Name ist Alex und studiere Mathematik und bin momentan im dritten Semester Speicher das bitte unter Gedächtnis ab"
        assertEquals(listOf("Name: Alex", "Studium: Mathematik", "Semester: dritten Semester"),
            personalFacts(spoken).map(::compactFact))
        val oldEntry = Memory(1, "Name: Alex und studiere Mathematik und bin momentan im dritten Semester", null, "Fakt")
        assertEquals("In deinem Gedächtnis steht **Studium** – Mathematik.",memoryReply("Was studiere ich?",listOf(oldEntry)))
    }

    @Test fun shortensLegacyWholeReplyWithABoldTitle() {
        val raw="**Accountability**\nVerantwortung für die eigenen Entscheidungen übernehmen.\nBeispiel: Eine lange Geschichte."
        val entry=checkNotNull(savedTerm(raw))
        assertEquals("Accountability",entry.topic)
        assertEquals("Verantwortung für die eigenen Entscheidungen übernehmen.",entry.explanation)
    }

}
