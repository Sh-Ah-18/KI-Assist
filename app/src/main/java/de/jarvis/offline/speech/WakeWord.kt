package de.jarvis.offline.speech

private val wakePrefix = Regex(
    """^\s*hey[\s,–-]+(?:jarvis|jarwis|dschavis|dschawis)(?=$|[\s,.:;!?–—-])""",
    RegexOption.IGNORE_CASE
)

/** Null omits unrelated speech. An empty command means the wake phrase stood alone. */
internal fun wakeRequest(transcript: String): String? {
    val prefix = wakePrefix.find(transcript) ?: return null
    return transcript.substring(prefix.range.last + 1)
        .trimStart { it.isWhitespace() || it in ",.:;!?–—-" }
        .trimEnd()
}
