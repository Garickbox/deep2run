package com.garickbox.deepapk.ci

object CiLogTrimmer {
    private val ERROR_LINE_RX = Regex(
        """(?i)(\be:\s+file://|^FAILURE:|Execution failed for task|BUILD FAILED|Caused by:|AssertionError|ComparisonFailure|Unresolved reference|Type mismatch|Cannot find symbol|\bFAILED\b|fatal error:)"""
    )

    fun parseGitRemoteRepo(gitConfigText: String): String? {
        if (gitConfigText.isBlank()) return null
        val normalized = gitConfigText.replace("\r\n", "\n")
        val urlLines = normalized.lineSequence()
            .map { it.trim() }
            .filter { it.startsWith("url", ignoreCase = true) && it.contains("=") }
            .map { it.substringAfter('=').trim() }
            .toList()
        for (url in urlLines) {
            extractOwnerRepo(url)?.let { return it }
        }
        return null
    }

    fun extractOwnerRepo(rawUrl: String): String? {
        val clean = rawUrl.trim().removeSuffix(".git").trimEnd('/')
        if (clean.isBlank()) return null
        val ghHttp = Regex("""https?://(?:[^/@]+@)?github\.com/([A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+)""").find(clean)
        if (ghHttp != null) return ghHttp.groupValues[1]
        val ghSsh = Regex("""git@github\.com:([A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+)""").find(clean)
        if (ghSsh != null) return ghSsh.groupValues[1]
        val plain = Regex("""^([A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+)$""").find(clean)
        return plain?.groupValues?.get(1)
    }

    fun sanitizeTermuxDir(raw: String): String {
        val clean = raw.trim().replace("\n", "").replace(";", "").replace("&", "").replace("|", "")
        return clean.ifBlank { "~/deep2run" }
    }

    fun trimBuildLog(rawLog: String, maxChars: Int = 5500): String {
        val lines = rawLog.replace("\r\n", "\n").lines()
        if (lines.isEmpty()) return "(пустой лог)"
        if (rawLog.length <= maxChars) return rawLog.trim()

        val keepIdx = sortedSetOf<Int>()
        for (i in lines.indices) {
            val l = lines[i]
            if (ERROR_LINE_RX.containsMatchIn(l)) {
                val from = (i - 2).coerceAtLeast(0)
                val to = (i + 5).coerceAtMost(lines.lastIndex)
                for (k in from..to) keepIdx.add(k)
            }
        }
        val tailStart = (lines.size - 25).coerceAtLeast(0)
        for (k in tailStart..lines.lastIndex) keepIdx.add(k)

        if (keepIdx.isEmpty()) {
            return lines.takeLast(80).joinToString("\n").takeLast(maxChars)
        }

        val sb = StringBuilder()
        var prev = -2
        for (idx in keepIdx) {
            if (idx > prev + 1 && sb.isNotEmpty()) sb.append("\n...\n")
            sb.append(lines[idx]).append('\n')
            prev = idx
            if (sb.length >= maxChars) break
        }
        return sb.toString().trim().take(maxChars)
    }
}
