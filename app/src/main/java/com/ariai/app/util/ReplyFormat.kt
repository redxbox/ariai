package com.ariai.app.util

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.ParagraphStyle
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.style.TextIndent
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.sp

private data class ReplyLine(
    val text: String,
    val headingLevel: Int = 0,
    val listIndent: Int? = null,
    val isBlank: Boolean = false
)

private val boldRegex = Regex("""\*\*(.+?)\*\*|__(.+?)__""")
private val italicRegex = Regex("""(?<![\p{L}\p{N}])\*(?=\S)(.+?)(?<=\S)\*(?![\p{L}\p{N}*])|(?<![\p{L}\p{N}_])_(?=\S)(.+?)(?<=\S)_(?![\p{L}\p{N}_])""")
private val codeRegex = Regex("""`([^`]+)`""")
private val codePlaceholder = Regex("\\uE000(\\d+)\\uE001")
private val linkOrUrl = Regex("""\[([^\]]+)\]\((https?://[^)\s]+)\)|(https?://[^\s)\]]+)""")
private val tableSeparator = Regex("""^\|?[\s:|-]+\|?$""")
private val ruleLine = Regex("""^(-{3,}|\*{3,}|_{3,})$""")
private val headingPrefix = Regex("""^(#{1,6})\s*(.*)$""")
private val linkColor = Color(0xFF3A444B)
private const val URL_TRAILING_PUNCTUATION = ".,;:!?،؛؟…"

private fun normalizeReplyLine(original: String): ReplyLine? {
    var line = original.trim()
    if (line.isEmpty()) return ReplyLine(text = "", isBlank = true)
    if (ruleLine.matches(line) || (tableSeparator.matches(line) && line.contains('-'))) return null

    var headingLevel = 0
    headingPrefix.find(line)?.let { heading ->
        headingLevel = heading.groupValues[1].length
        line = heading.groupValues[2].trim()
    }
    if (line.startsWith(">")) line = line.removePrefix(">").trim()

    var listIndent: Int? = null
    val sourceIndent = original.takeWhile { it == ' ' || it == '\t' }.length / 2
    val numbered = numberedPrefix.find(line)
    val bullet = bulletPrefix.find(line)
    when {
        numbered != null -> {
            line = "${numbered.groupValues[1]}.  " + line.removeRange(numbered.range)
            listIndent = sourceIndent
        }
        bullet != null -> {
            line = "•  " + line.removeRange(bullet.range)
            listIndent = sourceIndent
        }
    }
    if (line.startsWith("|") && line.endsWith("|")) {
        line = line.trim('|').split("|").map { it.trim() }.filter { it.isNotEmpty() }.joinToString("  ·  ")
    }
    if (line.isEmpty()) return null
    return ReplyLine(line, headingLevel, listIndent)
}

/**
 * Turns Markdown into mobile-friendly rich text: section headings gain hierarchy, lists wrap with
 * a hanging indent, tables become compact rows, and links remain tappable.
 */
fun formatReply(raw: String, baseFontSizeSp: Float = 15f): AnnotatedString {
    val lines = mutableListOf<ReplyLine>()
    var pendingBlank = false
    for (original in raw.lines()) {
        val normalized = normalizeReplyLine(original) ?: continue
        if (normalized.isBlank) {
            pendingBlank = lines.isNotEmpty()
            continue
        }
        if (pendingBlank) {
            val previousContentLine = lines.lastOrNull { !it.isBlank }
            val separatesListItems = previousContentLine?.listIndent != null && normalized.listIndent != null
            if (!separatesListItems) lines.add(ReplyLine(text = "", isBlank = true))
            pendingBlank = false
        }
        lines.add(normalized)
    }

    return buildAnnotatedString {
        lines.forEachIndexed { index, line ->
            if (index > 0) append("\n")
            if (line.isBlank) return@forEachIndexed

            val paragraphStyle = line.listIndent?.let { indent ->
                val firstLine = (baseFontSizeSp * 1.15f * indent).sp
                val continuation = (baseFontSizeSp * 1.35f * (indent + 1)).sp
                ParagraphStyle(textIndent = TextIndent(firstLine = firstLine, restLine = continuation))
            } ?: ParagraphStyle()
            withStyle(paragraphStyle) {
                if (line.headingLevel > 0) {
                    val scale = when (line.headingLevel) {
                        1 -> 1.20f
                        2 -> 1.13f
                        else -> 1.06f
                    }
                    withStyle(SpanStyle(fontSize = (baseFontSizeSp * scale).sp, fontWeight = FontWeight.Bold)) {
                        appendInline(line.text)
                    }
                } else {
                    appendInline(line.text)
                }
            }
        }
    }
}

private fun AnnotatedString.Builder.appendInline(line: String) {
    val inlineCode = mutableListOf<String>()
    val cleaned = codeRegex.replace(line) { match ->
        val index = inlineCode.size
        inlineCode += match.groupValues[1]
        "\uE000${index}\uE001"
    }
    var last = 0
    for (match in linkOrUrl.findAll(cleaned)) {
        appendBold(cleaned.substring(last, match.range.first), inlineCode)
        val isMarkdownLink = match.groupValues[2].isNotEmpty()
        val rawUrl = match.groupValues[2].ifEmpty { match.groupValues[3] }
        // Punctuation inside Markdown parentheses is part of its explicit target; only detach
        // sentence punctuation that follows a bare URL.
        val (url, punctuation) = if (isMarkdownLink) rawUrl to "" else trimUrlPunctuation(rawUrl)
        val domain = domainLabel(url)
        // Markdown labels and bare URLs share the same compact domain-only presentation.
        // Keep the complete destination tappable while hiding its path and query.
        val displayLabel = domain
        pushStringAnnotation(tag = "URL", annotation = url)
        withStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)) {
            appendBold(displayLabel, inlineCode)
        }
        pop()
        append(punctuation)
        last = match.range.last + 1
    }
    appendBold(cleaned.substring(last), inlineCode)
}

private fun trimUrlPunctuation(value: String): Pair<String, String> {
    var end = value.length
    while (end > 0 && URL_TRAILING_PUNCTUATION.contains(value[end - 1])) end--
    return value.substring(0, end) to value.substring(end)
}

private fun domainLabel(url: String): String {
    val uri = runCatching { java.net.URI(url) }.getOrNull()
    if (uri != null) {
        val host = uri.host?.lowercase(java.util.Locale.ROOT)?.removePrefix("www.")
        if (!host.isNullOrBlank()) {
            val defaultPort = (uri.scheme.equals("https", ignoreCase = true) && uri.port == 443) ||
                (uri.scheme.equals("http", ignoreCase = true) && uri.port == 80)
            return host + if (uri.port >= 0 && !defaultPort) ":${uri.port}" else ""
        }
    }
    return url.substringAfter("://", url)
        .substringBefore('/')
        .substringBefore('?')
        .substringBefore('#')
        .removePrefix("www.")
}

private fun AnnotatedString.Builder.appendBold(segment: String, inlineCode: List<String>) {
    var last = 0
    for (m in boldRegex.findAll(segment)) {
        appendItalic(segment.substring(last, m.range.first), inlineCode)
        val inner = m.groupValues[1].ifEmpty { m.groupValues[2] }
        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { appendItalic(inner, inlineCode) }
        last = m.range.last + 1
    }
    appendItalic(segment.substring(last), inlineCode)
}

private fun AnnotatedString.Builder.appendItalic(segment: String, inlineCode: List<String>) {
    var last = 0
    for (code in codePlaceholder.findAll(segment)) {
        appendItalicText(segment.substring(last, code.range.first))
        val index = code.groupValues[1].toInt()
        append(inlineCode[index])
        last = code.range.last + 1
    }
    appendItalicText(segment.substring(last))
}

private fun AnnotatedString.Builder.appendItalicText(segment: String) {
    var last = 0
    for (m in italicRegex.findAll(segment)) {
        append(segment.substring(last, m.range.first))
        val inner = m.groupValues[1].ifEmpty { m.groupValues[2] }
        withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(inner) }
        last = m.range.last + 1
    }
    append(segment.substring(last))
}
