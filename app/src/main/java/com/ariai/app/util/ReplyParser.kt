package com.ariai.app.util

/** A reply is a list of normal text paragraphs and code blocks. */
sealed class ReplyPart {
    data class Text(val raw: String) : ReplyPart()
    data class Code(val language: String, val code: String, val complete: Boolean = true) : ReplyPart()
}

internal val bulletPrefix = Regex("""^[-*+]\s+""")
internal val numberedPrefix = Regex("""^([\p{Nd}]+)[.)]\s+""")

private val localMathDelimiter = Regex(
    """\$\$[\s\S]+?\$\$|(?<!\\)\$(?!\s)[^$\n]+?(?<!\\)\$(?!\$)|\\\[[\s\S]+?\\\]|\\\([\s\S]+?\\\)"""
)

/** True when a completed reply needs the bundled offline KaTeX/Mermaid renderer. */
internal fun hasLocalRichMarkdown(raw: String): Boolean {
    val parts = splitReply(raw)
    if (parts.filterIsInstance<ReplyPart.Code>().any { part ->
        part.language.trim().lowercase() in setOf("mermaid", "math", "latex", "tex")
    }) return true
    return parts.filterIsInstance<ReplyPart.Text>().any { localMathDelimiter.containsMatchIn(it.raw) }
}

internal fun isListItemLine(line: String): Boolean {
    val trimmed = line.trimStart()
    return bulletPrefix.containsMatchIn(trimmed) || numberedPrefix.containsMatchIn(trimmed)
}

/** Returns the following nonblank line at each index, without retaining index-based sentinels. */
private fun <T> nextNonBlankLines(lines: List<T>, text: (T) -> String): List<T?> {
    val result = MutableList<T?>(lines.size) { null }
    var nextNonBlank: T? = null
    for (index in lines.indices.reversed()) {
        result[index] = nextNonBlank
        if (text(lines[index]).isNotBlank()) nextNonBlank = lines[index]
    }
    return result
}

/** Splits a reply into text paragraphs and fenced code blocks. */
fun splitReply(raw: String): List<ReplyPart> {
    val parts = mutableListOf<ReplyPart>()
    val text = StringBuilder()
    val code = StringBuilder()
    val sourceLines = raw.lines()
    val nextNonBlankLines = nextNonBlankLines(sourceLines) { it }
    var lastTextLine = ""
    var inCode = false
    var language = ""
    fun flushText() {
        if (text.isNotBlank()) parts.add(ReplyPart.Text(text.toString()))
        text.clear()
        lastTextLine = ""
    }
    for ((index, line) in sourceLines.withIndex()) {
        val trimmed = line.trim()
        if (trimmed.startsWith("```")) {
            if (inCode) {
                parts.add(ReplyPart.Code(language, code.toString().trimEnd('\n'), complete = true))
                code.clear()
                inCode = false
            } else {
                flushText()
                inCode = true
                language = trimmed.removePrefix("```").trim()
            }
        } else if (inCode) {
            code.append(line).append('\n')
        } else if (trimmed.isEmpty()) {
            val nextLine = nextNonBlankLines[index].orEmpty()
            if (!(isListItemLine(lastTextLine) && isListItemLine(nextLine))) {
                // Keep separate list items in one tight block, but split real paragraphs into
                // compact blocks so a Markdown blank line never becomes a blank text line.
                flushText()
            }
        } else {
            text.append(line).append('\n')
            lastTextLine = line
        }
    }
    if (inCode) parts.add(ReplyPart.Code(language, code.toString().trimEnd('\n'), complete = false)) else flushText()
    return parts
}

/** Caches completed Markdown blocks while reparsing only the trailing streaming block. */
class ReplyBlockCache {
    private var committedRaw = ""
    private var committedParts = emptyList<ReplyPart>()

    fun parse(raw: String, streaming: Boolean): List<ReplyPart> {
        if (!streaming) {
            reset()
            return splitReply(raw)
        }
        if (!raw.startsWith(committedRaw)) reset()

        val stableBoundary = stableReplyBoundary(raw, committedRaw.length)
        if (stableBoundary > committedRaw.length) {
            val addition = raw.substring(committedRaw.length, stableBoundary)
            committedParts = committedParts + splitReply(addition)
            committedRaw = raw.substring(0, stableBoundary)
        }
        return committedParts + splitReply(raw.substring(committedRaw.length))
    }

    private fun reset() {
        committedRaw = ""
        committedParts = emptyList()
    }

    private fun stableReplyBoundary(raw: String, startOffset: Int): Int {
        data class Line(val start: Int, val end: Int, val text: String, val terminated: Boolean)
        val lines = mutableListOf<Line>()
        var cursor = startOffset
        while (cursor < raw.length) {
            val newline = raw.indexOf('\n', cursor)
            val end = if (newline >= 0) newline + 1 else raw.length
            val contentEnd = if (newline >= 0 && newline > cursor && raw[newline - 1] == '\r') newline - 1
                else if (newline >= 0) newline else raw.length
            lines += Line(cursor, end, raw.substring(cursor, contentEnd), newline >= 0)
            cursor = end
        }

        val nextNonBlankLines = nextNonBlankLines(lines) { it.text }
        var inCode = false
        var previousNonBlank: String? = null
        var stableBoundary = startOffset
        for (index in lines.indices) {
            val line = lines[index]
            // The final unterminated line may still grow into a fence or list marker.
            if (!line.terminated) break
            val trimmed = line.text.trim()
            if (trimmed.startsWith("```")) {
                if (inCode) {
                    inCode = false
                    stableBoundary = line.end
                } else {
                    // Everything before a complete opening-fence line is now immutable.
                    stableBoundary = maxOf(stableBoundary, line.start)
                    inCode = true
                }
                previousNonBlank = null
                continue
            }
            if (inCode) continue
            if (trimmed.isBlank()) {
                val nextLine = nextNonBlankLines[index]
                val previous = previousNonBlank
                if (previous != null && nextLine != null && !(isListItemLine(previous) && isListItemLine(nextLine.text))) {
                    stableBoundary = maxOf(stableBoundary, nextLine.start)
                }
            } else {
                previousNonBlank = line.text
            }
        }
        return stableBoundary.coerceAtMost(raw.length)
    }
}
