package de.jarvis.offline.speech

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

internal const val PIPER_PARTS_IN_FLIGHT = 3

internal data class PlaybackSegment(val index: Int, val text: String)

internal suspend fun <T, R> pipelineSpeech(
    parts: ReceiveChannel<T>,
    synthesize: suspend (T) -> R,
    write: suspend (R) -> Unit
) = coroutineScope {
    val clips = Channel<R>(1)
    launch {
        try {
            for (part in parts) clips.send(synthesize(part))
        } finally {
            clips.close()
        }
    }
    for (clip in clips) write(clip)
}

/** A recognizer endpoint finishes a chunk. Only a user action can finish the turn. */
internal class VoiceTurnInput {
    private val transcript = StringBuilder()
    var finishRequested: Boolean = false
        private set

    fun append(chunk: String) {
        val text = chunk.trim()
        if (text.isNotEmpty()) {
            if (transcript.isNotEmpty()) transcript.append(' ')
            transcript.append(text)
        }
    }

    fun requestFinish() {
        finishRequested = true
    }

    fun textToSend(): String? = if (finishRequested) transcript.toString() else null
}

/** AudioTrack requires complete PCM16 frames, even when the model rate ends in an odd value. */
internal fun piperPcmBufferBytes(minimumBytes: Int, sampleRate: Int): Int {
    val frameBytes = Short.SIZE_BYTES
    val minimumFrames = (minimumBytes + frameBytes - 1) / frameBytes
    val quarterSecondFrames = (sampleRate + 3) / 4
    return maxOf(minimumFrames, quarterSecondFrames) * frameBytes
}

/** Detects a Whisper chunk boundary using PCM samples. */
internal class VoicePauseDetector(private val sampleRate: Int) {
    private var ambient = 0.003f
    private var voiced = 0
    private var quiet = 0
    var heardSpeech = false
        private set

    fun accept(level: Float, samples: Int): Boolean {
        if (level >= maxOf(0.012f, ambient * 2.7f)) {
            voiced += samples
            quiet = 0
            if (voiced >= sampleRate / 5) heardSpeech = true
        } else {
            ambient = ambient * 0.9f + level * 0.1f
            voiced = 0
            quiet += samples
        }
        val allowedPause = if (heardSpeech) sampleRate * 18 / 10 else sampleRate * 12
        return quiet >= allowedPause
    }
}
