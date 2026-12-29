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

private class ReplySplitLine(val text: String)

private data class ReplyLineContext<T>(
    val line: T,
    val nextLine: T?
)

private class ReplySplitState {
    private val parts = mutableListOf<ReplyPart>()
    private val text = StringBuilder()
    private val code = StringBuilder()
    private var lastTextLine = ""
    private var inCode = false
    private var language = ""

    fun consume(context: ReplyLineContext<ReplySplitLine>) {
        val line = context.line
        val trimmed = line.text.trim()
        when {
            trimmed.startsWith("```") -> consumeFence(line)
            inCode -> code.append(line.text).append('\n')
            trimmed.isEmpty() -> consumeBlankLine(context.nextLine)
            else -> appendTextLine(line)
        }
    }

    fun finish(): List<ReplyPart> {
        if (inCode) {
            parts.add(ReplyPart.Code(language, code.toString().trimEnd('\n'), complete = false))
        } else {
            flushText()
        }
        return parts
    }

    private fun consumeFence(line: ReplySplitLine) {
        val trimmed = line.text.trim()
        if (inCode) {
            parts.add(ReplyPart.Code(language, code.toString().trimEnd('\n'), complete = true))
            code.clear()
            inCode = false
        } else {
            flushText()
            inCode = true
            language = trimmed.removePrefix("```").trim()
        }
    }

    private fun consumeBlankLine(nextLine: ReplySplitLine?) {
        if (!(isListItemLine(lastTextLine) && isListItemLine(nextLine?.text.orEmpty()))) {
            // Keep separate list items in one tight block, but split real paragraphs into
            // compact blocks so a Markdown blank line never becomes a blank text line.
            flushText()
        }
    }

    private fun appendTextLine(line: ReplySplitLine) {
        text.append(line.text).append('\n')
        lastTextLine = line.text
    }

    private fun flushText() {
        if (text.isNotBlank()) parts.add(ReplyPart.Text(text.toString()))
        text.clear()
        lastTextLine = ""
    }
}

/** Splits a reply into text paragraphs and fenced code blocks. */
fun splitReply(raw: String): List<ReplyPart> {
    val state = ReplySplitState()
    val sourceLines = raw.lines().map(::ReplySplitLine)
    val nextNonBlankLines = nextNonBlankLines(sourceLines) { it.text }
    for (index in sourceLines.indices) {
        state.consume(ReplyLineContext(sourceLines[index], nextNonBlankLines[index]))
    }
    return state.finish()
}

private data class ReplySourceLine(
    val start: Int,
    val end: Int,
    val text: String,
    val terminated: Boolean
)

private class ReplySource(
    val raw: String,
    val startOffset: Int
) {
    fun contentEnd(start: Int, newline: Int): Int = when {
        newline < 0 -> raw.length
        newline > start && raw[newline - 1] == '\r' -> newline - 1
        else -> newline
    }
}

private class ReplyBoundaryState(source: ReplySource) {
    var inCode = false
    var previousNonBlank: String? = null
    var stableBoundary = source.startOffset
}

private fun replySourceLines(source: ReplySource): List<ReplySourceLine> {
    val lines = mutableListOf<ReplySourceLine>()
    var cursor = source.startOffset
    while (cursor < source.raw.length) {
        val newline = source.raw.indexOf('\n', cursor)
        val end = if (newline >= 0) newline + 1 else source.raw.length
        val contentEnd = source.contentEnd(cursor, newline)
        lines += ReplySourceLine(
            cursor,
            end,
            source.raw.substring(cursor, contentEnd),
            newline >= 0
        )
        cursor = end
    }
    return lines
}

private fun consumeReplyBoundaryLine(
    state: ReplyBoundaryState,
    context: ReplyLineContext<ReplySourceLine>
) {
    val line = context.line
    val trimmed = line.text.trim()
    if (trimmed.startsWith("```")) {
        consumeReplyFence(state, line)
        return
    }
    if (state.inCode) return
    if (trimmed.isNotBlank()) {
        state.previousNonBlank = line.text
        return
    }
    consumeBlankReplyLine(state, context.nextLine)
}

private fun consumeReplyFence(state: ReplyBoundaryState, line: ReplySourceLine) {
    if (state.inCode) {
        state.inCode = false
        state.stableBoundary = line.end
    } else {
        // Everything before a complete opening-fence line is now immutable.
        state.stableBoundary = maxOf(state.stableBoundary, line.start)
        state.inCode = true
    }
    state.previousNonBlank = null
}

private fun consumeBlankReplyLine(state: ReplyBoundaryState, nextLine: ReplySourceLine?) {
    val previous = state.previousNonBlank ?: return
    if (nextLine == null) return
    if (isListItemLine(previous) && isListItemLine(nextLine.text)) return
    state.stableBoundary = maxOf(state.stableBoundary, nextLine.start)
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

        val stableBoundary = stableReplyBoundary(ReplySource(raw, committedRaw.length))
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

    private fun stableReplyBoundary(source: ReplySource): Int {
        val lines = replySourceLines(source)
        val nextNonBlankLines = nextNonBlankLines(lines) { it.text }
        val state = ReplyBoundaryState(source)
        for (index in lines.indices) {
            val line = lines[index]
            // The final unterminated line may still grow into a fence or list marker.
            if (!line.terminated) break
            consumeReplyBoundaryLine(state, ReplyLineContext(line, nextNonBlankLines[index]))
        }
        return state.stableBoundary.coerceAtMost(source.raw.length)
    }
}
