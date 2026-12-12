package de.jarvis.offline.speech

import org.junit.Assert.*
import org.junit.Test

class VoiceAudioTest {
    @Test fun piperSizesBuffersInWholePcm16Frames() {
        assertEquals(11_026, piperPcmBufferBytes(4096, 22_050))
        assertEquals(12_000, piperPcmBufferBytes(4096, 24_000))
        assertEquals(16_386, piperPcmBufferBytes(16_385, 22_050))
    }

    @Test fun aPauseAfterSpeechEndsRecognition() {
        val detector = VoicePauseDetector(16_000)
        repeat(5) { assertFalse(detector.accept(0.06f, 1600)) }
        assertTrue(detector.heardSpeech)
        repeat(17) { assertFalse(detector.accept(0.003f, 1600)) }
        assertTrue(detector.accept(0.003f, 1600))
    }

    @Test fun silenceDoesNotCountAsAnUtterance() {
        val detector = VoicePauseDetector(16_000)
        repeat(119) { assertFalse(detector.accept(0.002f, 1600)) }
        assertTrue(detector.accept(0.002f, 1600))
        assertFalse(detector.heardSpeech)
    }
}
