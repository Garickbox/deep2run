package com.garickbox.deepapk

import android.util.LruCache

sealed class MdBlock {
    data class Paragraph(val text: String) : MdBlock()
    data class Heading(val level: Int, val text: String) : MdBlock()
    data class Bullet(val marker: String, val text: String) : MdBlock()
    data class Quote(val text: String) : MdBlock()
    data class Code(val lang: String, val code: String) : MdBlock()
    data class Table(val headers: List<String>, val rows: List<List<String>>, val rawMd: String) : MdBlock()
    object Divider : MdBlock()
}

private val TABLE_SEP_REGEX = Regex("^\\s*\\|?(?:\\s*:?-{2,}:?\\s*\\|)+\\s*:?-{2,}:?\\s*\\|?\\s*$")

private fun splitTableRow(line: String): List<String> {
    var s = line.trim()
    if (s.startsWith("|")) s = s.drop(1)
    if (s.endsWith("|")) s = s.dropLast(1)
    return s.split("|").map { it.trim() }
}

private val mdBlockCache by lazy { LruCache<String, List<MdBlock>>(96) }

fun parseMarkdownBlocksCached(input: String): List<MdBlock> {
    if (input.isEmpty()) return emptyList()
    val key = "${input.length}:${input.hashCode()}"
    mdBlockCache.get(key)?.let { return it }
    val parsed = parseMarkdownBlocks(input)
    mdBlockCache.put(key, parsed)
    return parsed
}

fun parseMarkdownBlocks(input: String): List<MdBlock> {
    if (input.isEmpty()) return emptyList()
    val lines = input.replace("\r\n", "\n").replace("\r", "\n").split("\n")
    val out = mutableListOf<MdBlock>()
    val para = mutableListOf<String>()
    val quote = mutableListOf<String>()

    var inFence = false
    var fenceChar = '`'
    var fenceLen = 0
    var fenceLang = ""
    val codeLines = mutableListOf<String>()

    fun flushPara() {
        if (para.isNotEmpty()) {
            out.add(MdBlock.Paragraph(para.joinToString("\n")))
            para.clear()
        }
    }

    fun flushQuote() {
        if (quote.isNotEmpty()) {
            out.add(MdBlock.Quote(quote.joinToString("\n")))
            quote.clear()
        }
    }

    fun countLeadingSpaces(s: String): Int {
        var c = 0
        while (c < s.length && s[c] == ' ') c++
        return c
    }

    fun detectFenceOpen(line: String): Triple<Char, Int, String>? {
        val spaces = countLeadingSpaces(line)
        if (spaces > 3 || spaces >= line.length) return null
        val ch = line[spaces]
        if (ch != '`' && ch != '~') return null
        var idx = spaces
        while (idx < line.length && line[idx] == ch) idx++
        val len = idx - spaces
        if (len < 3) return null
        val info = line.substring(idx).trim()
        if (ch == '`' && info.contains('`')) return null
        return Triple(ch, len, info.split(Regex("\\s+")).firstOrNull().orEmpty())
    }

    fun isFenceClose(line: String, ch: Char, minLen: Int): Boolean {
        val spaces = countLeadingSpaces(line)
        if (spaces > 3 || spaces >= line.length) return false
        if (line[spaces] != ch) return false
        var idx = spaces
        while (idx < line.length && line[idx] == ch) idx++
        if (idx - spaces < minLen) return false
        return line.substring(idx).isBlank()
    }

    var li = 0
    while (li < lines.size) {
        val line = lines[li]
        if (inFence) {
            if (isFenceClose(line, fenceChar, fenceLen)) {
                out.add(MdBlock.Code(fenceLang, codeLines.joinToString("\n")))
                codeLines.clear()
                inFence = false
            } else {
                codeLines.add(line)
            }
            li++
            continue
        }

        val open = detectFenceOpen(line)
        if (open != null) {
            flushPara(); flushQuote()
            inFence = true; fenceChar = open.first; fenceLen = open.second; fenceLang = open.third
            li++
            continue
        }

        if (line.contains("|") && li + 1 < lines.size && TABLE_SEP_REGEX.matches(lines[li + 1])) {
            flushPara(); flushQuote()
            val rawLines = mutableListOf(line, lines[li + 1])
            val headers = splitTableRow(line)
            val rows = mutableListOf<List<String>>()
            var j = li + 2
            while (j < lines.size && lines[j].contains("|") && lines[j].isNotBlank()) {
                if (detectFenceOpen(lines[j]) != null) break
                rawLines.add(lines[j])
                rows.add(splitTableRow(lines[j]))
                j++
            }
            out.add(MdBlock.Table(headers, rows, rawLines.joinToString("\n")))
            li = j
            continue
        }

        val trimmed = line.trim()
        if (trimmed.isEmpty()) {
            flushPara(); flushQuote(); li++; continue
        }
        if (trimmed.matches(Regex("^([-*_])\\1{2,}$"))) {
            flushPara(); flushQuote(); out.add(MdBlock.Divider); li++; continue
        }
        val hMatch = Regex("^(#{1,6})\\s+(.+)$").find(trimmed)
        if (hMatch != null) {
            flushPara(); flushQuote()
            out.add(MdBlock.Heading(hMatch.groupValues[1].length, hMatch.groupValues[2].trim()))
            li++
            continue
        }
        if (trimmed.startsWith(">")) {
            flushPara(); quote.add(trimmed.removePrefix(">").trimStart()); li++; continue
        } else {
            flushQuote()
        }
        val ulMatch = Regex("^\\s*[-*+]\\s+(.+)$").find(line)
        if (ulMatch != null) {
            flushPara(); out.add(MdBlock.Bullet("•", ulMatch.groupValues[1])); li++; continue
        }
        val olMatch = Regex("^\\s*(\\d+\\.)\\s+(.+)$").find(line)
        if (olMatch != null) {
            flushPara(); out.add(MdBlock.Bullet(olMatch.groupValues[1], olMatch.groupValues[2])); li++; continue
        }
        para.add(line)
        li++
    }
    if (inFence) out.add(MdBlock.Code(fenceLang, codeLines.joinToString("\n")))
    flushPara(); flushQuote()
    return out
}
