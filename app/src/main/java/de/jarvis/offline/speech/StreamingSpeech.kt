package de.jarvis.offline.speech

/** Emits only complete prose from the monotonically growing, visible model reply. */
internal class StreamingSpeech {
    private var consumed = 0
    private var fence: String? = null
    private val boundary = Regex("[.!?][\"”»)]*(?=\\s|$)")
    private val abbreviated = Regex("(?i)(?:\\b(?:z|b|u|a|ca|nr|dr|bzw|etc|d|h|e|g)\\.|\\d\\.)$")

    fun pieces(text: String, complete: Boolean = false): List<String> = buildList {
        while (consumed < text.length) {
            val endOfLine = text.indexOf('\n',consumed).let { if(it<0) text.length else it }
            val line = text.substring(consumed,endOfLine)
            val trimmed = line.trimStart()
            val marker = Regex("^(`{3,}|~{3,})").find(trimmed)?.value
            val special = fence!=null || marker!=null || trimmed.startsWith("|") || '|' in line || trimmed.startsWith("{")
            if(endOfLine==text.length && !complete && special) break
            if(special) {
                if(marker!=null && fence==null) fence=marker
                else if(marker!=null && marker.first()==fence?.first() && marker.length>=fence!!.length) fence=null
                consumed=minOf(text.length,endOfLine+1)
                continue
            }
            val sentence = boundary.findAll(line).firstOrNull {
                val end=it.range.last+1
                val prefix=line.substring(0,end)
                (end<line.length || endOfLine<text.length || complete) && !abbreviated.containsMatchIn(prefix)
            }
            val longBreak = if(line.length>280) {
                line.lastIndexOf(' ',280).takeIf { it>0 } ?: if(line[279].isHighSurrogate()) 279 else 280
            } else null
            val cut = sentence?.let { it.range.last+1 } ?: longBreak
                ?: if(endOfLine<text.length || complete) line.length else break
            spokenText(line.take(cut)).takeIf { it.any(Char::isLetterOrDigit) }?.let(::add)
            consumed += cut
            if(consumed==endOfLine && consumed<text.length) consumed++
        }
    }
}
