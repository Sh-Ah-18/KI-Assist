package de.jarvis.offline.domain

private const val CAPTURE_START = "<ablage>"
private const val CAPTURE_END = "</ablage>"

private val unframedRow = Regex("""(?i)^\h*(?:[-*+]\h+|>\h*)?(?:`)?<?[FTBK]\h*\|""")
private val pendingRow = Regex("""(?i)^\h*(?:[-*+]\h+|>\h*)?(?:`)?(?:<[FTBK]?|[FTBK])\h*$""")
private val tableDivider = Regex("""^\h*\|?\h*:?-{2,}:?\h*(?:\|\h*:?-{2,}:?\h*)+\|?\h*$""")

internal fun visibleReply(text: String): String {
    val index = text.indexOf(CAPTURE_START, ignoreCase = true)
    val raw = if (index >= 0) {
        val end = text.indexOf(CAPTURE_END, index + CAPTURE_START.length, ignoreCase = true)
        val before = text.substring(0, index).trimEnd()
        val after = if (end < 0) "" else text.substring(end + CAPTURE_END.length).trimStart()
        listOf(before, after).filter(String::isNotBlank).joinToString("\n")
    } else {
        val partial = (1 until CAPTURE_START.length)
            .lastOrNull { text.endsWith(CAPTURE_START.take(it), ignoreCase = true) } ?: 0
        text.dropLast(partial)
    }
    val lines = raw.split('\n')
    var insideTable = false
    return lines.filterIndexed { number, line ->
        // An ordinary Markdown table can also begin with a single-letter column.
        if (line.isBlank() || '|' !in line) insideTable = false
        if (lines.getOrNull(number + 1)?.let(tableDivider::matches) == true) insideTable = true
        insideTable || (!unframedRow.containsMatchIn(line) &&
            (number != lines.lastIndex || !pendingRow.matches(line)))
    }.joinToString("\n")
}
