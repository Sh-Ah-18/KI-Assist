package de.jarvis.offline.speech

import org.junit.Assert.assertEquals
import org.junit.Test

class StreamingSpeechTest {
    @Test fun emitsCompletedSentencesOnceAndFlushesTheLastOne() {
        val speech=StreamingSpeech()
        assertEquals(emptyList<String>(),speech.pieces("Er meint z. B. Verant"))
        assertEquals(listOf("Er meint z. B. Verantwortung."),speech.pieces("Er meint z. B. Verantwortung. Das"))
        assertEquals(listOf("Das ist wichtig."),speech.pieces("Er meint z. B. Verantwortung. Das ist wichtig",true))
    }

    @Test fun skipsCodeAndTableRows() {
        val text="Intro.\n\n| Wort | Sinn |\n| --- | --- |\n| Hallo | Gruß |\n```kotlin\nval a = 1\n```\nEnde."
        assertEquals(listOf("Intro.","Ende."),StreamingSpeech().pieces(text,true))
    }
}
