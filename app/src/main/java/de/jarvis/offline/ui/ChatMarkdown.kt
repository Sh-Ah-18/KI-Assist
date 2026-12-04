package de.jarvis.offline.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal sealed interface MarkdownBlock {
    data class Prose(val text: String,val heading: Int=0): MarkdownBlock
    data class Code(val text: String): MarkdownBlock
    data class Table(val header: List<String>,val rows: List<List<String>>,val rightAligned: List<Boolean>): MarkdownBlock
}

private val rowSeparator=Regex(":?-{3,}:?")
private val headingLine=Regex("^(#{1,6})\\s+(.+)$")
private val listBullet=Regex("^\\s*[-+*]\\s+")

private fun cells(raw: String): List<String> {
    val line=raw.trim().removePrefix("|").let { if(it.endsWith("|") && !it.endsWith("\\|")) it.dropLast(1) else it }
    val result=mutableListOf<String>()
    val cell=StringBuilder()
    var escaped=false
    var code=false
    for(c in line) {
        if(escaped) {
            if(c!='|') cell.append('\\')
            cell.append(c)
            escaped=false
        } else when(c) {
            '\\' -> escaped=true
            '`' -> { code=!code; cell.append(c) }
            '|' -> if(code) cell.append(c) else { result+=cell.toString().trim(); cell.clear() }
            else -> cell.append(c)
        }
    }
    if(escaped) cell.append('\\')
    result+=cell.toString().trim()
    return result
}

internal fun parseChatMarkdown(text: String): List<MarkdownBlock> = buildList {
    val lines=text.lines()
    var i=0
    val paragraph=mutableListOf<String>()
    fun flush() {
        if(paragraph.isNotEmpty()) {
            add(MarkdownBlock.Prose(paragraph.joinToString("\n")))
            paragraph.clear()
        }
    }

    while(i<lines.size) {
        val line=lines[i].trimEnd()
        val trimmed=line.trimStart()
        if(trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
            flush()
            val fence=trimmed.takeWhile { it==trimmed.first() }
            val code=mutableListOf<String>()
            i++
            while(i<lines.size && !lines[i].trimStart().startsWith(fence)) code+=lines[i++]
            if(i<lines.size) i++
            add(MarkdownBlock.Code(code.joinToString("\n")))
            continue
        }
        val header=if('|' in line && i+1<lines.size) cells(line) else emptyList()
        val divider=if(header.isNotEmpty()) cells(lines[i+1]) else emptyList()
        if(header.size in 2..12 && header.size==divider.size && divider.all { rowSeparator.matches(it) }) {
            flush()
            i+=2
            val rows=mutableListOf<List<String>>()
            while(i<lines.size && '|' in lines[i] && lines[i].isNotBlank()) {
                val row=cells(lines[i])
                if(row.size<2 && !lines[i].trimStart().startsWith('|')) break
                rows+=List(header.size) { column -> row.getOrElse(column) { "" } }
                i++
            }
            add(MarkdownBlock.Table(header,rows,divider.map { it.endsWith(':') }))
            continue
        }
        val heading=headingLine.matchEntire(trimmed)
        when {
            trimmed.isBlank() -> flush()
            heading!=null -> {
                flush()
                add(MarkdownBlock.Prose(heading.groupValues[2],heading.groupValues[1].length))
            }
            else -> paragraph+=line.replace(listBullet,"• ")
        }
        i++
    }
    flush()
}

private val inlineMarkup=Regex("(`[^`\\n]+`|\\*\\*[^*\\n]+\\*\\*|__[^_\\n]+__|\\*[^*\\n]+\\*)")

@Composable
internal fun FormattedReply(text: String) {
    val blocks=remember(text) { parseChatMarkdown(text) }
    Column(verticalArrangement=Arrangement.spacedBy(9.dp)) {
        for(block in blocks) when(block) {
            is MarkdownBlock.Prose -> Text(
                inlineText(block.text),fontSize=if(block.heading>0) 17.sp else 15.sp,lineHeight=24.sp,
                fontWeight=if(block.heading>0) FontWeight.SemiBold else FontWeight.Normal
            )
            is MarkdownBlock.Code -> Text(
                block.text,fontFamily=FontFamily.Monospace,fontSize=13.sp,lineHeight=19.sp,
                modifier=Modifier.horizontalScroll(rememberScrollState()).background(
                    MaterialTheme.colorScheme.surfaceVariant,RoundedCornerShape(8.dp)).padding(10.dp)
            )
            is MarkdownBlock.Table -> ReplyTable(block)
        }
    }
}

private fun inlineText(text: String) = buildAnnotatedString {
    var from=0
    for(match in inlineMarkup.findAll(text)) {
        append(text.substring(from,match.range.first))
        val value=match.value
        when {
            value.startsWith('`') -> withStyle(SpanStyle(fontFamily=FontFamily.Monospace)) { append(value.drop(1).dropLast(1)) }
            value.startsWith("**") || value.startsWith("__") ->
                withStyle(SpanStyle(fontWeight=FontWeight.Bold)) { append(value.drop(2).dropLast(2)) }
            else -> withStyle(SpanStyle(fontStyle=FontStyle.Italic)) { append(value.drop(1).dropLast(1)) }
        }
        from=match.range.last+1
    }
    append(text.substring(from))
}

@Composable
private fun ReplyTable(table: MarkdownBlock.Table) {
    val colors=MaterialTheme.colorScheme
    val widths=remember(table) {
        table.header.indices.map { index ->
            val length=maxOf(table.header[index].length,table.rows.maxOfOrNull { it[index].length } ?: 0)
            (length*7+25).coerceIn(95,240).dp
        }
    }
    Column(Modifier.horizontalScroll(rememberScrollState())) {
        (listOf(table.header)+table.rows).forEachIndexed { index,row ->
            Row(Modifier.height(IntrinsicSize.Min)) {
                row.forEachIndexed { column,value ->
                    val background=when {
                        index==0 -> colors.primary.copy(alpha=0.22f)
                        index%2==0 -> colors.onSurface.copy(alpha=0.04f)
                        else -> colors.surfaceVariant
                    }
                    Text(
                        inlineText(value),fontSize=13.sp,lineHeight=19.sp,
                        fontWeight=if(index==0) FontWeight.SemiBold else FontWeight.Normal,
                        textAlign=if(table.rightAligned[column]) androidx.compose.ui.text.style.TextAlign.End else androidx.compose.ui.text.style.TextAlign.Start,
                        modifier=Modifier.width(widths[column]).fillMaxHeight().background(background)
                            .border(0.5.dp,colors.onSurface.copy(alpha=0.15f)).padding(horizontal=10.dp,vertical=8.dp)
                    )
                }
            }
        }
    }
}
