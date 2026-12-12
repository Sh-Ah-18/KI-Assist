package de.jarvis.offline.speech

/** AudioTrack requires complete PCM16 frames, even when the model rate ends in an odd value. */
internal fun piperPcmBufferBytes(minimumBytes: Int, sampleRate: Int): Int {
    val frameBytes = Short.SIZE_BYTES
    val minimumFrames = (minimumBytes + frameBytes - 1) / frameBytes
    val quarterSecondFrames = (sampleRate + 3) / 4
    return maxOf(minimumFrames, quarterSecondFrames) * frameBytes
}

/** Detects a speech pause for the hands-free Whisper path. Input is measured in PCM samples. */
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
