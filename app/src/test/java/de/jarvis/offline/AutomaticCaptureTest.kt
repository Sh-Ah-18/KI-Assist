package de.jarvis.offline

import de.jarvis.offline.domain.*
import java.time.*
import org.junit.Assert.*
import org.junit.Test

class AutomaticCaptureTest {
    private val now = ZonedDateTime.of(2026,12,3,14,0,0,0,ZoneId.of("Europe/Berlin"))

    @Test fun recognizesPersonalStatementsAndIgnoresQuestionsAndSecrets() {
        assertEquals(listOf("Ich wohne in Köln.","Mein Lieblingsessen ist Ramen."),
            personalFacts("Ich wohne in Köln. Mein Lieblingsessen ist Ramen. Kannst du mir ein Rezept geben?"))
        assertTrue(personalFacts("Ich bin müde.").isEmpty())
        assertTrue(personalFacts("Ich arbeite vielleicht nächste Woche in Köln.").isEmpty())
        assertTrue(personalFacts("Ich heiße Alex, bitte nicht speichern.").isEmpty())
        assertTrue(personalFacts("Ich benutze das Passwort Beispiel123.").isEmpty())
        assertTrue(personalFacts("„Ich wohne in Köln.“ ist ein Test.").isEmpty())
        assertTrue(isProfileQuery("JARVIS, was weißt du über mich?"))
    }

    @Test fun createsOnlyConcreteTasksAndUsesTheGivenTime() {
        val task = naturalTask("Ich muss morgen um 17 Uhr die Rechnung bezahlen.",now)
        assertEquals("die Rechnung bezahlen",task?.title)
        assertEquals(LocalDateTime.of(2026,12,4,17,0),task?.reminder?.local)
        assertEquals(now.zone,task?.reminder?.zone)
        assertEquals(CapturedTask("morgen Brot kaufen"),naturalTask("Ich muss morgen Brot kaufen",now))
        assertEquals(CapturedTask("Milch kaufen"),naturalTask("Ich darf nicht vergessen, Milch kaufen",now))
        assertNull(naturalTask("Ich muss vielleicht morgen arbeiten",now))
        assertNull(naturalTask("Ich muss die Rechnung nicht bezahlen",now))
        assertNull(naturalTask("Ich muss nach Hause gehen?",now))
    }

    @Test fun identifiesStudyTopicsWithoutStoringCasualChat() {
        assertEquals("Accountability",studyTopic("Accountability",true))
        assertEquals("Photosynthese",studyTopic("Was ist Photosynthese?",false))
        assertEquals("Data Governance",studyTopic("Erstelle mir eine Lernkarte zu Data Governance",false))
        assertNull(studyTopic("Danke dir!",true))
        assertNull(studyTopic("Was ist los?",true))
        assertNull(studyTopic("Gib mir ein weiteres Beispiel",true))
        assertNull(studyTopic("Hallo",false))
    }

    @Test fun deduplicationKeyIgnoresCaseAndPunctuation() {
        assertEquals(entryKey("Milch kaufen!"),entryKey("  MILCH   kaufen "))
        assertEquals(entryKey("Was bedeutet Accountability?"),entryKey("was bedeutet accountability"))
    }
}
