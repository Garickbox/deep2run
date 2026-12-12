package com.garickbox.deepapk

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle

private val CODE_KEYWORDS = setOf(
    "if", "then", "else", "elif", "fi", "for", "while", "do", "done", "case", "esac",
    "function", "return", "local", "export", "echo", "cd", "grep", "cat", "sed", "awk",
    "find", "tee", "git", "python", "python3", "bash", "sh", "true", "false",
    "fun", "val", "var", "object", "class", "data", "sealed", "import", "package",
    "when", "null", "try", "catch", "finally", "def", "from", "as", "with", "in"
)

internal fun highlightCode(code: String, isDark: Boolean): AnnotatedString = buildAnnotatedString {
    val baseColor = if (isDark) Color(0xFFE5E7EB) else Color(0xFF1F2328)
    val commentColor = if (isDark) Color(0xFF7D8590) else Color(0xFF6E7781)
    val stringColor = if (isDark) Color(0xFF7EE787) else Color(0xFF22863A)
    val kwColor = if (isDark) Color(0xFF79C0FF) else Color(0xFF005CC5)
    val varColor = if (isDark) Color(0xFFFFA657) else Color(0xFFB35900)

    var i = 0
    while (i < code.length) {
        val ch = code[i]
        if (ch == '#' || (ch == '/' && i + 1 < code.length && code[i + 1] == '/')) {
            val end = code.indexOf('\n', i).let { if (it == -1) code.length else it }
            withStyle(SpanStyle(color = commentColor)) { append(code.substring(i, end)) }
            i = end; continue
        }
        if (ch == '"' || ch == '\'') {
            var j = i + 1
            while (j < code.length) {
                if (code[j] == '\\' && ch == '"' && j + 1 < code.length) { j += 2; continue }
                if (code[j] == ch || code[j] == '\n') { if (code[j] == ch) j++; break }
                j++
            }
            withStyle(SpanStyle(color = stringColor)) { append(code.substring(i, j)) }
            i = j; continue
        }
        if (ch == '$' && i + 1 < code.length && (code[i + 1].isLetterOrDigit() || code[i + 1] == '_' || code[i + 1] == '{')) {
            var j = i + 1
            if (code[j] == '{') {
                val close = code.indexOf('}', j + 1)
                j = if (close != -1) close + 1 else j + 1
            } else {
                while (j < code.length && (code[j].isLetterOrDigit() || code[j] == '_')) j++
            }
            withStyle(SpanStyle(color = varColor)) { append(code.substring(i, j)) }
            i = j; continue
        }
        if (ch.isLetter() || ch == '_') {
            var j = i + 1
            while (j < code.length && (code[j].isLetterOrDigit() || code[j] == '_')) j++
            val word = code.substring(i, j)
            if (word in CODE_KEYWORDS) {
                withStyle(SpanStyle(color = kwColor, fontWeight = FontWeight.Medium)) { append(word) }
            } else {
                withStyle(SpanStyle(color = baseColor)) { append(word) }
            }
            i = j; continue
        }
        if (ch == '|') {
            withStyle(SpanStyle(color = varColor, fontWeight = FontWeight.Bold)) { append(ch) }
            i++; continue
        }
        withStyle(SpanStyle(color = baseColor)) { append(ch) }
        i++
    }
}
