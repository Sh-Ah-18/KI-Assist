package de.jarvis.offline

import de.jarvis.offline.domain.AssistantToolDecision
import de.jarvis.offline.domain.assistantToolGrammar
import de.jarvis.offline.domain.parseAssistantToolDecision
import java.time.ZonedDateTime
import org.junit.Assert.*
import org.junit.Test

class AssistantToolDecisionTest {
    private val now = ZonedDateTime.parse("2026-12-12T10:00:00+01:00[Europe/Berlin]")

    @Test fun anExplicitSaveDoesNotAcceptAnAcknowledgmentInPlaceOfAnAction() {
        val input = "Speicher ambivalent als Begriff."
        assertFalse(assistantToolGrammar(input, true, false).lineSequence().first().contains("answer"))
        assertNull(parseAssistantToolDecision("""{"tool":"answer","text":"Habe ich gespeichert."}""",input,now))
    }

    @Test fun aStructuredDefinitionHasIndependentTranslation() {
        val input = "Was heißt Zuverlässigkeit auf Englisch?"
        val raw = """{"tool":"save_term","topic":"Zuverlässigkeit","explanation":"Andere können sich auf eine Person oder Sache verlassen.","translation":"reliability"}"""
        assertEquals(AssistantToolDecision.SaveTerm("Zuverlässigkeit","Andere können sich auf eine Person oder Sache verlassen.","reliability"),
            parseAssistantToolDecision(raw,input,now,autoSave=false))
    }

    @Test fun anExplanationDoesNotCreateALearningCardUnlessRequested() {
        val card = """{"tool":"add_card","question":"Was bedeutet API?","answer":"Eine Schnittstelle für Programme."}"""
        assertNull(parseAssistantToolDecision(card,"Was bedeutet API?",now))
        assertTrue(parseAssistantToolDecision(card,"Erstelle eine Lernkarte zu API",now) is AssistantToolDecision.AddCard)
    }

    @Test fun aReminderCanOnlyUseTheTimeInTheUserMessage() {
        val input = "Erinnere mich morgen um 12 Uhr an Mathe lernen."
        val valid = """{"tool":"create_task","title":"Mathe lernen","reminder":"morgen um 12 Uhr"}"""
        assertTrue(parseAssistantToolDecision(valid,input,now) is AssistantToolDecision.CreateTask)
        assertNull(parseAssistantToolDecision(valid.replace("12 Uhr","18 Uhr"),input,now))
    }
}
