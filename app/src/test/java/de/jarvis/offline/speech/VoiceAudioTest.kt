package de.jarvis.offline.speech

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class VoiceAudioTest {
    @Test fun piperSizesBuffersInWholePcm16Frames() {
        assertEquals(11_026, piperPcmBufferBytes(4096, 22_050))
        assertEquals(12_000, piperPcmBufferBytes(4096, 24_000))
        assertEquals(16_386, piperPcmBufferBytes(16_385, 22_050))
    }

    @Test fun synthesizesTheNextPartWhileTheFirstIsPlaying() = runBlocking {
        val parts = Channel<Int>(2)
        parts.send(1)
        parts.send(2)
        parts.close()
        val writingFirst = CompletableDeferred<Unit>()
        val synthesizedSecond = CompletableDeferred<Unit>()
        val played = mutableListOf<Int>()

        withTimeout(2_000L) {
            pipelineSpeech(
                parts,
                synthesize = { part ->
                    if (part == 2) {
                        writingFirst.await()
                        synthesizedSecond.complete(Unit)
                    }
                    part
                },
                write = { clip ->
                    if (clip == 1) {
                        writingFirst.complete(Unit)
                        synthesizedSecond.await()
                    }
                    played += clip
                }
            )
        }

        assertEquals(listOf(1, 2), played)
    }

    @Test fun aRecognizerPauseKeepsAccumulatedTextUntilExplicitSend() {
        val turn = VoiceTurnInput()
        turn.append("Ich möchte")
        assertNull(turn.textToSend())
        turn.append("")
        assertNull(turn.textToSend())
        turn.append("einen Termin planen")
        assertNull(turn.textToSend())
        turn.requestFinish()
        turn.append("für morgen")
        assertEquals("Ich möchte einen Termin planen für morgen", turn.textToSend())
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
