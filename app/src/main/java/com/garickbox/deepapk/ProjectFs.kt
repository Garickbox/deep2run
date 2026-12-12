package com.garickbox.deepapk

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import kotlin.coroutines.cancellation.CancellationException

object ProjectFs {
    private const val PREF = "deepapk_project_fs"
    private const val KEY_URI = "tree_uri"
    private const val KEY_LABEL = "tree_label"
    private const val KEY_ENABLED = "auto_enabled"
    private const val KEY_AUTO_TERMUX = "auto_termux"

    fun saveTree(ctx: Context, uri: Uri): String {
        val rootId = DocumentsContract.getTreeDocumentId(uri)
        val label = rootId.substringAfterLast(':').substringAfterLast('/').ifBlank { "Проект" }
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putString(KEY_URI, uri.toString())
            .putString(KEY_LABEL, label)
            .putBoolean(KEY_ENABLED, true)
            .apply()
        return label
    }

    fun clearTree(ctx: Context) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .remove(KEY_URI)
            .remove(KEY_LABEL)
            .putBoolean(KEY_ENABLED, false)
            .apply()
    }

    fun setEnabled(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun isEnabled(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    fun setAutoTermux(ctx: Context, enabled: Boolean) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putBoolean(KEY_AUTO_TERMUX, enabled).apply()
    }

    fun isAutoTermux(ctx: Context): Boolean =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getBoolean(KEY_AUTO_TERMUX, true)

    fun getLabel(ctx: Context): String =
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_LABEL, "").orEmpty()

    fun getTreeUri(ctx: Context): Uri? {
        val raw = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString(KEY_URI, null) ?: return null
        val uri = Uri.parse(raw)
        val hasPerm = ctx.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
        return if (hasPerm) uri else null
    }

    fun isReady(ctx: Context): Boolean = getTreeUri(ctx) != null

    fun termuxAddendum(): String =
        "TERMUX-АВТОЗАПУСК: можно выполнять команды самому без подтверждения (до 2 за ход, до 10 шагов подряд): " +
            "<termux_run>КОМАНДА</termux_run> или <termux_run cmd=\"КОМАНДА\"/>. Вывод и exit-код вернутся автоматически."

    fun systemPromptAddendum(ctx: Context, autoTermux: Boolean = false): String {
        val label = getLabel(ctx).ifBlank { "Проект" }
        val base = "ДОСТУП К ПРОЕКТУ (SAF, папка «$label»): подключены реальные исходники.\n" +
            "Не гадай и не гоняй чтение в Termux — сразу выводи до 4 тегов за ход (пути реальные из fs_tree/fs_grep):\n" +
            "- <fs_tree/> или <fs_tree path=\"РЕАЛЬНАЯ_ПАПКА\"/>\n" +
            "- <fs_grep pattern=\"ТЕКСТ\" path=\"РЕАЛЬНАЯ_ПАПКА\"/>\n" +
            "- <fs_read path=\"РЕАЛЬНЫЙ_ФАЙЛ\" start=\"1\" end=\"180\"/>\n" +
            "Правка в SAF применяется МГНОВЕННО (без кнопки ОК), а статус вернётся тебе в следующий ход:\n" +
            "<fs_patch path=\"РЕАЛЬНЫЙ_ФАЙЛ\"><old>ТОЧНЫЙ_ФРАГМЕНТ</old><new>НОВЫЙ_КОД</new></fs_patch> или <fs_write path=\"РЕАЛЬНЫЙ_ФАЙЛ\">КОД</fs_write>.\n" +
            "📚 КНИГИ/OCR: при вопросе про книгу/PDF сначала проверь \".ocr\" через <fs_tree path=\".ocr\"/> и <fs_grep pattern=\"СЛОВО\" path=\".ocr\"/> (внутри _name.txt и page_NNNNN.md)."
        return if (autoTermux) "$base\n${termuxAddendum()}" else base
    }

    internal fun sanitizeRelPath(raw: String): String? = ProjectFsPaths.sanitizeRelPath(raw)
    internal fun isTextFile(name: String, size: Long): Boolean = ProjectFsPaths.isTextFile(name, size)
    internal fun parseAttrs(attrStr: String): Map<String, String> = ProjectFsTagParser.parseAttrs(attrStr)
    internal fun countOccurrences(haystack: String, needle: String): Int = ProjectFsPaths.countOccurrences(haystack, needle)

    fun listTree(ctx: Context, relPath: String = "", maxEntries: Int = 180): String =
        ProjectFsSafIo.listTree(ctx, getTreeUri(ctx), relPath, maxEntries)

    fun grepProject(ctx: Context, pattern: String, relPath: String = "", maxHits: Int = 45): String =
        ProjectFsSafIo.grepProject(ctx, getTreeUri(ctx), pattern, relPath, maxHits)

    fun readFileLines(ctx: Context, relPath: String, start: Int = 1, end: Int = 150): String =
        ProjectFsSafIo.readFileLines(ctx, getTreeUri(ctx), relPath, start, end)

    fun readRawContent(ctx: Context, relPath: String): String? {
        val treeUri = getTreeUri(ctx) ?: return null
        val entry = ProjectFsSafIo.findDoc(ctx, treeUri, relPath) ?: return null
        if (entry.isDir || !isTextFile(entry.name, entry.size)) return null
        val bytes = ProjectFsSafIo.readBytesDoc(ctx, treeUri, entry.docId) ?: return null
        return String(bytes, Charsets.UTF_8).replace("\r\n", "\n")
    }

    fun writeRelFile(ctx: Context, relPath: String, text: String): Boolean {
        val treeUri = getTreeUri(ctx) ?: return false
        return try {
            val (doc, _) = ProjectFsSafIo.ensureFileDoc(ctx, treeUri, relPath) ?: return false
            ProjectFsSafIo.writeBytesDoc(ctx, treeUri, doc.docId, text.toByteArray(Charsets.UTF_8))
        } catch (ce: CancellationException) {
            throw ce
        } catch (te: Throwable) {
            Log.e("deep2run", "writeRelFile($relPath): ${te.javaClass.simpleName}: ${te.message}", te)
            false
        }
    }

    fun readRelFile(ctx: Context, relPath: String): String? {
        val treeUri = getTreeUri(ctx) ?: return null
        return try {
            val doc = ProjectFsSafIo.findDoc(ctx, treeUri, relPath) ?: return null
            if (doc.isDir) return null
            val bytes = ProjectFsSafIo.readBytesDoc(ctx, treeUri, doc.docId) ?: return null
            String(bytes, Charsets.UTF_8)
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            null
        }
    }

    fun deleteRelPath(ctx: Context, relPath: String): Boolean {
        val treeUri = getTreeUri(ctx) ?: return false
        return try {
            val doc = ProjectFsSafIo.findDoc(ctx, treeUri, relPath) ?: return false
            val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, doc.docId)
            DocumentsContract.deleteDocument(ctx.contentResolver, uri)
        } catch (ce: CancellationException) {
            throw ce
        } catch (te: Throwable) {
            Log.e("deep2run", "deleteRelPath($relPath): ${te.javaClass.simpleName}", te)
            false
        }
    }

    fun listRelChildren(ctx: Context, relPath: String): List<Triple<String, Boolean, Long>> {
        val treeUri = getTreeUri(ctx) ?: return emptyList()
        return try {
            val doc = ProjectFsSafIo.findDoc(ctx, treeUri, relPath) ?: return emptyList()
            if (!doc.isDir) return emptyList()
            ProjectFsSafIo.listChildren(ctx, treeUri, doc.docId).map { Triple(it.name, it.isDir, it.size) }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun extractReadOps(rawText: String): List<FsReadOp> = ProjectFsTagParser.extractReadOps(rawText)
    fun stripReadTags(rawText: String, summary: String): String = ProjectFsTagParser.stripReadTags(rawText, summary)
    fun extractWriteOps(rawText: String): List<FsWriteOp> = ProjectFsTagParser.extractWriteOps(rawText)

    fun executeReadOps(ctx: Context, ops: List<FsReadOp>): Pair<String, String> {
        val labels = mutableListOf<String>()
        val body = StringBuilder()
        ops.forEach { op ->
            when (op) {
                is FsReadOp.Tree -> {
                    val p = op.path.ifBlank { "/" }
                    labels.add("дерево $p")
                    body.append("=== TREE ").append(p).append(" ===\n")
                    body.append(listTree(ctx, op.path)).append("\n\n")
                }
                is FsReadOp.Grep -> {
                    labels.add("поиск «${op.pattern.take(24)}»")
                    body.append("=== GREP ").append(op.pattern).append(" ===\n")
                    body.append(grepProject(ctx, op.pattern, op.path)).append("\n\n")
                }
                is FsReadOp.Read -> {
                    val fName = op.path.substringAfterLast('/')
                    labels.add("$fName (${op.start}..${op.end})")
                    body.append(readFileLines(ctx, op.path, op.start, op.end)).append("\n\n")
                }
            }
        }
        val chipLabel = "Прочитан: " + labels.joinToString(" · ").take(64)
        val rawText = body.toString().trim()
        val fence = if (rawText.contains("```")) "````" else "```"
        val payload = "[Файл: $chipLabel]\n${fence}text\n$rawText\n$fence"
        return chipLabel to payload
    }

    fun applyDirect(ctx: Context, ops: List<FsWriteOp>): FsApplyResult = try {
        applyDirectInternal(ctx, ops)
    } catch (e: Throwable) {
        Log.e("deep2run", "applyDirect crashed: ${e.javaClass.simpleName}: ${e.message}", e)
        FsApplyResult(false, "Ошибка применения: ${e.message ?: e.javaClass.simpleName}")
    }

    private fun applyDirectInternal(ctx: Context, ops: List<FsWriteOp>): FsApplyResult {
        val treeUri = getTreeUri(ctx) ?: return FsApplyResult(false, "Папка проекта не подключена")
        if (ops.isEmpty()) return FsApplyResult(false, "Нет операций для применения")
        val newContents = mutableMapOf<String, String>()
        for (op in ops) {
            val cleanPath = sanitizeRelPath(op.path)?.takeIf { it.isNotEmpty() }
                ?: return FsApplyResult(false, "Небезопасный путь: ${op.path}")
            when (op) {
                is FsWriteOp.Patch -> {
                    val doc = ProjectFsSafIo.findDoc(ctx, treeUri, cleanPath)
                        ?: return FsApplyResult(false, "Файл не найден: $cleanPath")
                    if (doc.isDir) return FsApplyResult(false, "Это папка: $cleanPath")
                    val origBytes = ProjectFsSafIo.readBytesDoc(ctx, treeUri, doc.docId)
                        ?: return FsApplyResult(false, "Не удалось прочитать: $cleanPath")
                    val curText = newContents[cleanPath] ?: String(origBytes, Charsets.UTF_8)
                    var working = curText.replace("\r\n", "\n")
                    for ((idx, pair) in op.replacements.withIndex()) {
                        val oldNorm = pair.first.replace("\r\n", "\n")
                        val newNorm = pair.second.replace("\r\n", "\n")
                        val cnt = countOccurrences(working, oldNorm)
                        if (cnt != 1) {
                            return FsApplyResult(
                                false,
                                "Промах якоря #${idx + 1} в $cleanPath (совпадений: $cnt, нужно 1). Файлы НЕ тронуты."
                            )
                        }
                        working = working.replaceFirst(oldNorm, newNorm)
                    }
                    newContents[cleanPath] = working
                }
                is FsWriteOp.Write -> newContents[cleanPath] = op.content.replace("\r\n", "\n")
            }
        }
        val applied = mutableListOf<String>()
        for ((relPath, content) in newContents) {
            val ensured = ProjectFsSafIo.ensureFileDoc(ctx, treeUri, relPath)
                ?: return FsApplyResult(false, "Не удалось создать/открыть: $relPath")
            val ok = ProjectFsSafIo.writeBytesDoc(ctx, treeUri, ensured.first.docId, content.toByteArray(Charsets.UTF_8))
            if (!ok) return FsApplyResult(false, "Ошибка записи в SAF: $relPath")
            applied.add(relPath)
        }
        return FsApplyResult(true, "Применено (${applied.size} файл.)", applied)
    }
}
