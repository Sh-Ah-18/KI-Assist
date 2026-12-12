package de.jarvis.offline.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WakeWordTest {
    @Test fun wakePhraseAloneStartsListening() {
        assertEquals("", wakeRequest("  Hey, JARVIS! "))
    }

    @Test fun sameUtterancePreservesTheRequest() {
        assertEquals("Was steht morgen an?", wakeRequest("Hey Jarvis, was steht morgen an?" )?.replaceFirstChar(Char::uppercaseChar))
    }

    @Test fun acceptsCommonGermanTranscriptions() {
        assertEquals("Was ist heute?", wakeRequest("hey dschawis: Was ist heute?"))
        assertEquals("", wakeRequest("Hey Jarwis."))
    }

    @Test fun ignoresMentionsAndLongerWords() {
        assertNull(wakeRequest("Wenn ich Hey Jarvis sage"))
        assertNull(wakeRequest("Hey Jarvison, hörst du mich?"))
        assertNull(wakeRequest("Jarvis, was steht an?"))
    }
}
