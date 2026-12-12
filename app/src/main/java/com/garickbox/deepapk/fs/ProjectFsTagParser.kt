package com.garickbox.deepapk

internal object ProjectFsTagParser {
    fun parseAttrs(attrStr: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        val rx = Regex("""(\w+)\s*=\s*(?:"([^"]*)"|'([^']*)')""")
        rx.findAll(attrStr).forEach { m ->
            val k = m.groupValues[1].lowercase()
            val v = m.groupValues[2].ifEmpty { m.groupValues[3] }
            map[k] = v
        }
        return map
    }

    fun extractReadOps(rawText: String): List<FsReadOp> {
        val text = normalizeDsml(rawText)
        val ops = mutableListOf<Pair<Int, FsReadOp>>()
        Regex("""<fs_tree([^>]*?)(?:/>|>[\s\S]*?</fs_tree>)""", RegexOption.IGNORE_CASE).findAll(text).forEach { m ->
            val attrs = parseAttrs(m.groupValues[1])
            val p = attrs["path"].orEmpty()
            if (!ProjectFsPaths.isPlaceholderPath(p)) ops.add(m.range.first to FsReadOp.Tree(p))
        }
        Regex("""<fs_grep([^>]*?)(?:/>|>[\s\S]*?</fs_grep>)""", RegexOption.IGNORE_CASE).findAll(text).forEach { m ->
            val attrs = parseAttrs(m.groupValues[1])
            val pat = attrs["pattern"].orEmpty()
            val gp = attrs["path"].orEmpty()
            if (pat.isNotBlank() && !ProjectFsPaths.isPlaceholderPath(gp)) {
                ops.add(m.range.first to FsReadOp.Grep(pat, gp))
            }
        }
        Regex("""<fs_read([^>]*?)(?:/>|>[\s\S]*?</fs_read>)""", RegexOption.IGNORE_CASE).findAll(text).forEach { m ->
            val attrs = parseAttrs(m.groupValues[1])
            val p = attrs["path"].orEmpty()
            val s = attrs["start"]?.toIntOrNull() ?: 1
            val e = attrs["end"]?.toIntOrNull() ?: (s + 149)
            if (p.isNotBlank() && !ProjectFsPaths.isPlaceholderPath(p)) {
                ops.add(m.range.first to FsReadOp.Read(p, s, e))
            }
        }
        return ops.sortedBy { it.first }.map { it.second }.take(4)
    }

    fun stripReadTags(rawText: String, summary: String): String {
        var cleaned = normalizeDsml(rawText)
            .replace(Regex("""<fs_tree[^>]*?(?:/>|>[\s\S]*?</fs_tree>)""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""<fs_grep[^>]*?(?:/>|>[\s\S]*?</fs_grep>)""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""<fs_read[^>]*?(?:/>|>[\s\S]*?</fs_read>)""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""<termux_run\b[^>]*?(?:/>|>[\s\S]*?</termux_run>)""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\n{3,}"""), "\n\n")
            .trim()
        if (cleaned.isBlank() && summary.isNotBlank()) cleaned = "— прочитано: $summary"
        return cleaned
    }

    fun extractWriteOps(rawText: String): List<FsWriteOp> {
        val text = normalizeDsml(rawText)
        val out = mutableListOf<Pair<Int, FsWriteOp>>()
        Regex("""<fs_patch([^>]*)>([\s\S]*?)</fs_patch>""", RegexOption.IGNORE_CASE).findAll(text).forEach { m ->
            val path = parseAttrs(m.groupValues[1])["path"].orEmpty().trim()
            if (path.isNotBlank() && !ProjectFsPaths.isPlaceholderPath(path)) {
                val inner = m.groupValues[2]
                val pairs = Regex("""<old>([\s\S]*?)</old>\s*<new>([\s\S]*?)</new>""").findAll(inner)
                    .map { pm -> pm.groupValues[1].trim('\r', '\n') to pm.groupValues[2].trim('\r', '\n') }
                    .toList()
                if (pairs.isNotEmpty()) out.add(m.range.first to FsWriteOp.Patch(path, pairs))
            }
        }
        Regex("""<fs_write([^>]*)>([\s\S]*?)</fs_write>""", RegexOption.IGNORE_CASE).findAll(text).forEach { m ->
            val path = parseAttrs(m.groupValues[1])["path"].orEmpty().trim()
            if (path.isNotBlank() && !ProjectFsPaths.isPlaceholderPath(path)) {
                val body = m.groupValues[2].trim('\r', '\n')
                out.add(m.range.first to FsWriteOp.Write(path, body))
            }
        }
        return out.sortedBy { it.first }.map { it.second }
    }
}

internal fun normalizeDsml(input: String): String {
    if (!input.contains("DSML")) return input
    val bar = "[\uFF5C|]{2,3}"
    val invokeRe = Regex(
        "<\\s*$bar\\s*DSML\\s*$bar\\s*invoke\\s+name=\"(\\w+)\">([\\s\\S]*?)</\\s*$bar\\s*DSML\\s*$bar\\s*invoke>",
        RegexOption.IGNORE_CASE
    )
    val paramRe = Regex(
        "<\\s*$bar\\s*DSML\\s*$bar\\s*parameter\\s+name=\"(\\w+)\"[^>]*>([\\s\\S]*?)</\\s*$bar\\s*DSML\\s*$bar\\s*parameter>",
        RegexOption.IGNORE_CASE
    )
    return invokeRe.replace(input) { m ->
        val name = m.groupValues[1].lowercase()
        val ps = paramRe.findAll(m.groupValues[2]).associate { it.groupValues[1] to it.groupValues[2].trim() }
        when (name) {
            "fs_read" -> {
                val pa = ps["path"] ?: return@replace m.value
                val st = ps["start"] ?: "1"
                val en = ps["end"] ?: "150"
                "<fs_read path=\"$pa\" start=\"$st\" end=\"$en\"/>"
            }
            "fs_tree" -> {
                val pa = ps["path"] ?: ""
                if (pa.isBlank()) "<fs_tree/>" else "<fs_tree path=\"$pa\"/>"
            }
            "fs_grep" -> {
                val pat = ps["pattern"] ?: return@replace m.value
                val pa = ps["path"] ?: ""
                if (pa.isBlank()) "<fs_grep pattern=\"$pat\"/>" else "<fs_grep pattern=\"$pat\" path=\"$pa\"/>"
            }
            "fs_patch", "fs_write" -> {
                val pa = ps["path"] ?: return@replace m.value
                val body = ps["content"] ?: ps["text"] ?: ps["body"] ?: ""
                "<$name path=\"$pa\">$body</$name>"
            }
            "termux_run" -> {
                val cmd = ps["cmd"] ?: ps["command"] ?: return@replace m.value
                "<termux_run>$cmd</termux_run>"
            }
            else -> m.value
        }
    }
}

internal fun isPlaceholderPath(input: String): Boolean = ProjectFsPaths.isPlaceholderPath(input)

fun extractTermuxCmds(raw: String): List<TermuxCmd> {
    if (!raw.contains("<termux_run", ignoreCase = true) && !raw.contains("DSML")) return emptyList()
    val text = normalizeDsml(raw)
    if (!text.contains("<termux_run", ignoreCase = true)) return emptyList()
    val out = mutableListOf<TermuxCmd>()
    Regex("""<termux_run([^>]*?)(?:/>|>([\s\S]*?)</termux_run>)""", RegexOption.IGNORE_CASE)
        .findAll(text).forEach { m ->
            val attrs = ProjectFsTagParser.parseAttrs(m.groupValues[1])
            val cmdAttr = attrs["cmd"].orEmpty().trim()
            val body = m.groupValues[2].trim()
            val c = cmdAttr.ifBlank { body }.take(1200)
            if (c.isNotBlank()) out.add(TermuxCmd(c, m.range.first))
        }
    return out
}

fun stripTermuxTags(input: String): String =
    input.replace(
        Regex("""<termux_run\b[^>]*?(?:/>|>[\s\S]*?</termux_run>)""", RegexOption.IGNORE_CASE),
        ""
    )
