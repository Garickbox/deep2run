package com.garickbox.deepapk

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle

private val HTML_BR_REGEX = Regex("<br\\s*/?>", RegexOption.IGNORE_CASE)
private val HTML_BLOCK_BREAK_REGEX = Regex("</(?:p|div|li|tr|h[1-6])>", RegexOption.IGNORE_CASE)
private val HTML_TAG_SKIP_REGEX = Regex(
    "</?(?:p|div|span|strong|b|em|i|u|s|ul|ol|li|table|thead|tbody|tr|td|th|h[1-6]|hr|section|article)\\b[^>]*>",
    RegexOption.IGNORE_CASE
)
private val HTML_ANCHOR_REGEX = Regex(
    "<a\\s+[^>]*href\\s*=\\s*[\"']([^\"']+)[\"'][^>]*>([\\s\\S]*?)</a>",
    RegexOption.IGNORE_CASE
)
private val BARE_URL_REGEX = Regex("https?://[^\\s<>\"']+")

private fun decodeEntities(s: String): String = s
    .replace("&nbsp;", " ")
    .replace("&lt;", "<")
    .replace("&gt;", ">")
    .replace("&amp;", "&")
    .replace("&quot;", "\"")
    .replace("&#39;", "'")
    .replace("&apos;", "'")

private fun cleanHtmlOutsideCode(s: String): String {
    var r = HTML_BR_REGEX.replace(s, "\n")
    r = HTML_BLOCK_BREAK_REGEX.replace(r, "\n")
    r = HTML_TAG_SKIP_REGEX.replace(r, "")
    return r
}

private fun findBalancedParenEnd(text: String, openParenIdx: Int): Int {
    var depth = 0
    var i = openParenIdx
    while (i < text.length) {
        when (text[i]) {
            '(' -> depth++
            ')' -> {
                depth--
                if (depth == 0) return i
            }
        }
        i++
    }
    return -1
}

fun buildCleanInlineString(
    raw: String,
    linkColor: Color,
    inlineCodeBg: Color
): AnnotatedString = buildAnnotatedString {
    val text = cleanHtmlOutsideCode(raw)
    val linkStyles = TextLinkStyles(
        style = SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline)
    )
    var i = 0
    while (i < text.length) {
        val ch = text[i]
        if (ch == '\\' && i + 1 < text.length && text[i + 1] in "*_`[]()~>#+-!\\") {
            append(text[i + 1]); i += 2; continue
        }
        if (ch == '`') {
            var tickLen = 0
            while (i + tickLen < text.length && text[i + tickLen] == '`') tickLen++
            val needle = "`".repeat(tickLen)
            val close = text.indexOf(needle, i + tickLen)
            if (close > i + tickLen) {
                withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = inlineCodeBg)) {
                    append(text.substring(i + tickLen, close))
                }
                i = close + tickLen; continue
            }
        }
        if (ch == '<') {
            val anchor = HTML_ANCHOR_REGEX.matchAt(text, i)
            if (anchor != null) {
                val url = decodeEntities(anchor.groupValues[1].trim())
                val label = decodeEntities(anchor.groupValues[2].replace(Regex("<[^>]+>"), "").trim()).ifBlank { url }
                withLink(LinkAnnotation.Url(url = url, styles = linkStyles)) { append(label) }
                i = anchor.range.last + 1; continue
            }
        }
        if (ch == '[') {
            val closeBracket = text.indexOf(']', i + 1)
            if (closeBracket > i + 1 && closeBracket + 1 < text.length && text[closeBracket + 1] == '(') {
                val closeParen = findBalancedParenEnd(text, closeBracket + 1)
                if (closeParen > closeBracket + 2) {
                    val urlRaw = text.substring(closeBracket + 2, closeParen).trim()
                        .removeSurrounding("<", ">").split(Regex("\\s+")).firstOrNull().orEmpty()
                    if (urlRaw.startsWith("http://") || urlRaw.startsWith("https://")) {
                        val label = decodeEntities(text.substring(i + 1, closeBracket))
                        withLink(LinkAnnotation.Url(url = urlRaw, styles = linkStyles)) {
                            append(label.ifBlank { urlRaw })
                        }
                        i = closeParen + 1; continue
                    }
                }
            }
        }
        if (ch == 'h' && (text.startsWith("https://", i) || text.startsWith("http://", i))) {
            val m = BARE_URL_REGEX.matchAt(text, i)
            if (m != null) {
                var url = m.value
                while (url.isNotEmpty() && url.last() in ".,;:!?\"'") url = url.dropLast(1)
                while (url.endsWith(")") && url.count { it == '(' } < url.count { it == ')' }) url = url.dropLast(1)
                if (url.length > 8) {
                    withLink(LinkAnnotation.Url(url = url, styles = linkStyles)) { append(url) }
                    i += url.length; continue
                }
            }
        }
        if (text.startsWith("**", i) || text.startsWith("__", i)) {
            val delim = text.substring(i, i + 2)
            val close = text.indexOf(delim, i + 2)
            if (close > i + 2) {
                withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(decodeEntities(text.substring(i + 2, close))) }
                i = close + 2; continue
            }
        }
        if (text.startsWith("~~", i)) {
            val close = text.indexOf("~~", i + 2)
            if (close > i + 2) {
                withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) {
                    append(decodeEntities(text.substring(i + 2, close)))
                }
                i = close + 2; continue
            }
        }
        if (ch == '*' && i + 1 < text.length && text[i + 1] != ' ' && text[i + 1] != '*') {
            val close = text.indexOf('*', i + 1)
            if (close > i + 1 && text[close - 1] != ' ') {
                withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(decodeEntities(text.substring(i + 1, close))) }
                i = close + 1; continue
            }
        }
        if (ch == '&') {
            val semi = text.indexOf(';', i + 1)
            if (semi in (i + 2)..(i + 8)) {
                val ent = text.substring(i, semi + 1)
                val dec = decodeEntities(ent)
                if (dec != ent) { append(dec); i = semi + 1; continue }
            }
        }
        append(ch); i++
    }
}
