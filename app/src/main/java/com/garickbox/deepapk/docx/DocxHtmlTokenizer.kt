package com.garickbox.deepapk

data class ParsedDocReport(
    val title: String,
    val bodyHtml: String,
    val rawSource: String,
    val isComplete: Boolean,
    val tablesCount: Int,
    val svgCount: Int
)

private val DOC_REPORT_FULL = Regex("<doc_report\\b([^>]*)>([\\s\\S]*?)</doc_report>", RegexOption.IGNORE_CASE)
private val DOC_REPORT_OPEN = Regex("<doc_report\\b([^>]*)>([\\s\\S]*)$", RegexOption.IGNORE_CASE)
private val HTML_FENCE_DOC = Regex("```html\\s*([\\s\\S]*?<div\\s+id=[\"']doc[\"'][\\s\\S]*?)```", RegexOption.IGNORE_CASE)

fun extractDocReport(content: String): ParsedDocReport? {
    val mFull = DOC_REPORT_FULL.find(content)
    if (mFull != null) {
        val attrs = mFull.groupValues[1]
        val title = Regex("title=[\"']([^\"']+)[\"']").find(attrs)?.groupValues?.get(1)?.trim().orEmpty().ifBlank { "Отчёт" }
        val body = mFull.groupValues[2].trim()
        return ParsedDocReport(
            title = title,
            bodyHtml = body,
            rawSource = mFull.value,
            isComplete = true,
            tablesCount = Regex("<table\\b", RegexOption.IGNORE_CASE).findAll(body).count(),
            svgCount = Regex("<svg\\b", RegexOption.IGNORE_CASE).findAll(body).count()
        )
    }
    val mOpen = DOC_REPORT_OPEN.find(content)
    if (mOpen != null) {
        val attrs = mOpen.groupValues[1]
        val title = Regex("title=[\"']([^\"']+)[\"']").find(attrs)?.groupValues?.get(1)?.trim().orEmpty().ifBlank { "Отчёт" }
        return ParsedDocReport(title, mOpen.groupValues[2], mOpen.value, false, 0, 0)
    }
    val mHtml = HTML_FENCE_DOC.find(content)
    if (mHtml != null) {
        val fullHtml = mHtml.groupValues[1]
        val title = Regex("<title>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE).find(fullHtml)?.groupValues?.get(1)?.trim().orEmpty().ifBlank { "Документ" }
        val docStart = Regex("<div\\s+id=[\"']doc[\"'][^>]*>", RegexOption.IGNORE_CASE).find(fullHtml)?.range?.last
        val body = if (docStart != null) {
            val after = fullHtml.substring(docStart + 1)
            val scriptIdx = after.indexOf("<script", ignoreCase = true).let { if (it >= 0) it else after.length }
            after.substring(0, scriptIdx).replace(Regex("</div>\\s*</div>\\s*$"), "").trim()
        } else fullHtml
        return ParsedDocReport(
            title = title,
            bodyHtml = body,
            rawSource = fullHtml,
            isComplete = true,
            tablesCount = Regex("<table\\b", RegexOption.IGNORE_CASE).findAll(body).count(),
            svgCount = Regex("<svg\\b", RegexOption.IGNORE_CASE).findAll(body).count()
        )
    }
    return null
}

fun stripDocReportForMarkdown(content: String): String {
    var out = DOC_REPORT_FULL.replace(content, "").trim()
    out = DOC_REPORT_OPEN.replace(out, "").trim()
    return out
}

internal sealed class HToken {
    data class Open(val tag: String, val attrs: String) : HToken()
    data class Close(val tag: String) : HToken()
    data class Text(val text: String) : HToken()
    data class Svg(val markup: String, val caption: String) : HToken()
}

internal object DocxHtmlHelper {
    fun xmlEsc(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    fun unescapeHtml(s: String): String {
        var r = s
            .replace("&nbsp;", "\u00A0")
            .replace("&laquo;", "«")
            .replace("&raquo;", "»")
            .replace("&mdash;", "—")
            .replace("&ndash;", "–")
            .replace("&hellip;", "…")
            .replace("&times;", "×")
            .replace("&minus;", "−")
            .replace("&deg;", "°")
            .replace("&plusmn;", "±")
            .replace("&le;", "≤")
            .replace("&ge;", "≥")
            .replace("&approx;", "≈")
            .replace("&quot;", "\"")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&amp;", "&")
        r = Regex("&#(\\d+);").replace(r) { m -> m.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: m.value }
        r = Regex("&#x([0-9a-fA-F]+);").replace(r) { m -> m.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: m.value }
        return r
    }

    fun tokenizeHtml(raw: String): List<HToken> {
        val clean = raw.replace(Regex("<!--[\\s\\S]*?-->"), "")
        val out = mutableListOf<HToken>()
        var i = 0
        while (i < clean.length) {
            if (clean[i] == '<') {
                if (clean.startsWith("<svg", i, ignoreCase = true)) {
                    val end = clean.indexOf("</svg>", i, ignoreCase = true)
                    if (end > i) {
                        val svgMarkup = clean.substring(i, end + 6)
                        val title = Regex("<title>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE)
                            .find(svgMarkup)?.groupValues?.get(1)?.trim().orEmpty()
                        out.add(HToken.Svg(svgMarkup, title))
                        i = end + 6
                        continue
                    }
                }
                val gt = clean.indexOf('>', i)
                if (gt < 0) {
                    out.add(HToken.Text(clean.substring(i)))
                    break
                }
                val inner = clean.substring(i + 1, gt).trim()
                if (inner.startsWith("/")) {
                    out.add(HToken.Close(inner.drop(1).trim().lowercase().substringBefore(' ')))
                } else {
                    val selfClose = inner.endsWith("/")
                    val body = if (selfClose) inner.dropLast(1).trim() else inner
                    val sp = body.indexOfFirst { it.isWhitespace() }
                    val tag = (if (sp < 0) body else body.substring(0, sp)).lowercase()
                    val attrs = if (sp < 0) "" else body.substring(sp + 1)
                    out.add(HToken.Open(tag, attrs))
                    if (selfClose || tag == "br" || tag == "hr") out.add(HToken.Close(tag))
                }
                i = gt + 1
            } else {
                val lt = clean.indexOf('<', i)
                val seg = if (lt < 0) clean.substring(i) else clean.substring(i, lt)
                if (seg.isNotEmpty()) out.add(HToken.Text(seg))
                i = if (lt < 0) clean.length else lt
            }
        }
        return out
    }
}
