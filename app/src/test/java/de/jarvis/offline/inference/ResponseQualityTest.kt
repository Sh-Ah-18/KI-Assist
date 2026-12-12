package de.jarvis.offline.inference

import de.jarvis.offline.domain.Message
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ResponseQualityTest {
    @Test fun detectsReportedFragmentLoop() {
        val response = """
            Balden,
            Zehn,
            In der,
            Zehn,
            Tau,
            Hundert,
            Zehn,
            Zauf,
            Zauf,
            In der,
            Hundert,
            Tause,
            Zehn,
            Tauf,
            Hundert,
            Taus,
            Zauf,
            Haupt,
            Hundred,
            Zehn,
            Zauf,
            Zousand,
            Hundert,
            Zachen,
            Zauf,
            Zeine,
            Zause,
            Tauf,
            Zehn,
            Tauf,
            In der,
            Zachen,
            Zause,
            Zauf,
            Hundert,
            Zachen,
            Zehn,
            Tauf,
            Zachen,
            Hundert,
            Zause,
            Zhein,
            Zauf
        """.trimIndent()
        assertTrue(isDegenerateResponse(response))
    }

    @Test fun detectsLongRepeatedSuffix() {
        assertTrue(isDegenerateResponse("Einleitender Text. " + "Zehn und hundert ".repeat(20)))
    }

    @Test fun preservesValidTextBeforeARepeatedSuffix() {
        val answer = "Die Prüfung beginnt am Freitag um zehn Uhr. "
        val stream = answer + "wieder und wieder ".repeat(24)
        assertEquals(answer.length, repetitionStart(stream))
    }

    @Test fun keepsTransientContextOutOfEarlierTurns() {
        val history = listOf(
            Message(1, 1, "user", "Was mache ich heute?", 0),
            Message(2, 1, "assistant", "Du wolltest lernen.", 0),
            Message(3, 1, "user", "Benchmark als Begriff speichern", 0)
        )
        val prompt = promptHistory(history, 6, "Gerätezeit: 09:15", "Was bedeutet Benchmark?")
        assertEquals(history.take(2), prompt.take(2))
        assertEquals("Was bedeutet Benchmark?\n\nGerätezeit: 09:15", prompt.last().text)
        assertEquals("Benchmark als Begriff speichern", history.last().text)
    }

    @Test fun standalonePromptUsesOnlyTheCurrentQuestionAndItsContext() {
        val history = listOf(
            Message(1, 1, "user", "Eine alte Frage", 0),
            Message(2, 1, "assistant", "Eine alte Antwort", 0),
            Message(3, 1, "user", "Benchmark speichern", 0)
        )
        val prompt = promptHistory(history, 1, "Aktueller Kontext: Deutsch", "Was bedeutet Benchmark?")
        assertEquals(listOf(history.last().copy(text="Was bedeutet Benchmark?\n\nAktueller Kontext: Deutsch")), prompt)
    }

    @Test fun acceptsBilingualExamples() {
        val response = """
            Accountability bedeutet, Verantwortung für Entscheidungen zu übernehmen und Rechenschaft über sie abzulegen.
            Accountability means taking responsibility for your decisions and being able to explain them.
            The manager takes accountability for the decision.
            Die Teamleitung übernimmt Verantwortung für die Entscheidung.
            Clear goals make accountability easier.
            Klare Ziele erleichtern es, Rechenschaft abzulegen.
        """.trimIndent()
        assertFalse(isDegenerateResponse(response))
    }

    @Test fun acceptsUniqueVocabularyList() {
        val words = "Hund Katze Maus Fuchs Wolf Eule Adler Ente Schwan Rabe Elster Meise Spatz Taube Gans Huhn Hahn Falke Pferd Kuh Kalb Esel Schaf Ziege Lamm Reh Hirsch Wiesel Dachs Otter Igel Biber"
        assertFalse(isDegenerateResponse(words.replace(' ', '\n')))
    }
}
