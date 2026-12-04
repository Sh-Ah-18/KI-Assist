package de.jarvis.offline.ui

import org.junit.Assert.*
import org.junit.Test

class ChatMarkdownTest {
    @Test fun recognizesTablesAndPreservesEscapedPipes() {
        val blocks=parseChatMarkdown("""
            ## Vergleich
            | Modell | Tempo |
            | --- | ---: |
            | **Klein** | 1\|2 |
            | `a|b` | 3 |
        """.trimIndent())
        assertEquals(MarkdownBlock.Prose("Vergleich",2),blocks[0])
        val table=blocks[1] as MarkdownBlock.Table
        assertEquals(listOf("Modell","Tempo"),table.header)
        assertEquals(listOf("**Klein**","1|2"),table.rows[0])
        assertEquals(listOf("`a|b`","3"),table.rows[1])
        assertEquals(listOf(false,true),table.rightAligned)
    }

    @Test fun leavesUnfinishedTablesReadableAndPreservesCode() {
        assertTrue(parseChatMarkdown("| a | b |").single() is MarkdownBlock.Prose)
        val example="```md\na | b\n--- | ---\n```"
        assertEquals(MarkdownBlock.Code("a | b\n--- | ---"),parseChatMarkdown(example).single())
    }
}
