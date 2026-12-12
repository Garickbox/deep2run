package com.garickbox.deepapk

sealed class FsReadOp {
    data class Tree(val path: String) : FsReadOp()
    data class Grep(val pattern: String, val path: String) : FsReadOp()
    data class Read(val path: String, val start: Int, val end: Int) : FsReadOp()
}

sealed class FsWriteOp {
    abstract val path: String
    data class Patch(override val path: String, val replacements: List<Pair<String, String>>) : FsWriteOp()
    data class Write(override val path: String, val content: String) : FsWriteOp()
}

data class FsApplyResult(
    val ok: Boolean,
    val message: String,
    val modifiedFiles: List<String> = emptyList()
)

internal data class DocEntry(
    val docId: String,
    val name: String,
    val isDir: Boolean,
    val size: Long
)

data class TermuxCmd(val cmd: String, val rangeStart: Int)

internal object ProjectFsPaths {
    val IGNORED_DIRS = setOf(".git", ".gradle", "build", ".idea", "apk", "node_modules", "__pycache__", ".cxx", ".ocr")
    val BINARY_EXTS = setOf(
        "png", "jpg", "jpeg", "webp", "gif", "ico", "jar", "apk", "aab",
        "so", "dex", "class", "zip", "ttf", "otf", "pdf", "docx", "xlsx", "pptx"
    )

    fun sanitizeRelPath(raw: String): String? {
        val clean = raw.trim().replace('\\', '/').trimStart('/')
        if (clean.isBlank()) return ""
        val segs = clean.split('/').filter { it.isNotBlank() && it != "." }
        if (segs.any { it == ".." || it.contains('\u0000') }) return null
        return segs.joinToString("/")
    }

    fun isTextFile(name: String, size: Long): Boolean {
        if (size > 350_000L) return false
        val ext = name.substringAfterLast('.', "").lowercase()
        return ext !in BINARY_EXTS
    }

    fun isPlaceholderPath(input: String): Boolean {
        val s = input.trim()
        if (s.isEmpty()) return false
        return s.all { it == '.' || it == '\u2026' || it == '*' || it == '?' || it == '_' }
    }

    fun countOccurrences(haystack: String, needle: String): Int {
        if (needle.isEmpty()) return 0
        var count = 0
        var idx = 0
        while (true) {
            val found = haystack.indexOf(needle, idx)
            if (found < 0) break
            count++
            idx = found + needle.length
        }
        return count
    }
}
