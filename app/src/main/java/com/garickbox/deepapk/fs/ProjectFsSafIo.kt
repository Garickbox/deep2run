package com.garickbox.deepapk

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log
import kotlin.coroutines.cancellation.CancellationException

internal object ProjectFsSafIo {
    fun listChildren(ctx: Context, treeUri: Uri, parentDocId: String): List<DocEntry> {
        val out = mutableListOf<DocEntry>()
        val childUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocId)
        val proj = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE
        )
        try {
            ctx.contentResolver.query(childUri, proj, null, null, null)?.use { c ->
                val iId = c.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val iName = c.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val iMime = c.getColumnIndex(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val iSize = c.getColumnIndex(DocumentsContract.Document.COLUMN_SIZE)
                while (c.moveToNext()) {
                    val id = if (iId >= 0) c.getString(iId).orEmpty() else continue
                    val name = if (iName >= 0) c.getString(iName).orEmpty() else continue
                    val mime = if (iMime >= 0) c.getString(iMime).orEmpty() else ""
                    val size = if (iSize >= 0 && !c.isNull(iSize)) c.getLong(iSize) else 0L
                    out.add(DocEntry(id, name, mime == DocumentsContract.Document.MIME_TYPE_DIR, size))
                }
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (se: SecurityException) {
            Log.e("deep2run", "listChildren($parentDocId) SecurityException", se)
        } catch (te: Throwable) {
            Log.e("deep2run", "listChildren($parentDocId) failed: ${te.javaClass.simpleName}: ${te.message}", te)
        }
        return out.sortedWith(compareBy<DocEntry> { !it.isDir }.thenBy { it.name.lowercase() })
    }

    fun findDoc(ctx: Context, treeUri: Uri, relPath: String): DocEntry? {
        val clean = ProjectFsPaths.sanitizeRelPath(relPath) ?: return null
        val rootId = DocumentsContract.getTreeDocumentId(treeUri)
        if (clean.isEmpty()) return DocEntry(rootId, ProjectFs.getLabel(ctx), true, 0L)
        var curId = rootId
        var found: DocEntry? = null
        for (seg in clean.split('/')) {
            val children = listChildren(ctx, treeUri, curId)
            val match = children.firstOrNull { it.name == seg }
                ?: children.firstOrNull { it.name.equals(seg, ignoreCase = true) }
                ?: return null
            found = match
            curId = match.docId
        }
        return found
    }

    fun ensureFileDoc(ctx: Context, treeUri: Uri, relPath: String): Pair<DocEntry, Boolean>? {
        val existing = findDoc(ctx, treeUri, relPath)
        if (existing != null) return if (existing.isDir) null else (existing to true)
        val clean = ProjectFsPaths.sanitizeRelPath(relPath)?.takeIf { it.isNotEmpty() } ?: return null
        val segs = clean.split('/')
        var curId = DocumentsContract.getTreeDocumentId(treeUri)
        for (idx in 0 until segs.lastIndex) {
            val dirName = segs[idx]
            val children = listChildren(ctx, treeUri, curId)
            val next = children.firstOrNull { it.isDir && it.name == dirName }
            curId = if (next != null) {
                next.docId
            } else {
                val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, curId)
                val created = DocumentsContract.createDocument(
                    ctx.contentResolver,
                    parentUri,
                    DocumentsContract.Document.MIME_TYPE_DIR,
                    dirName
                ) ?: return null
                DocumentsContract.getDocumentId(created)
            }
        }
        val fileName = segs.last()
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, curId)
        val createdFile = DocumentsContract.createDocument(ctx.contentResolver, parentUri, "text/plain", fileName)
            ?: return null
        return DocEntry(DocumentsContract.getDocumentId(createdFile), fileName, false, 0L) to false
    }

    fun readBytesDoc(ctx: Context, treeUri: Uri, docId: String): ByteArray? {
        val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        return try {
            ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (ce: CancellationException) {
            throw ce
        } catch (se: SecurityException) {
            Log.e("deep2run", "readBytesDoc($docId) SecurityException", se)
            null
        } catch (te: Throwable) {
            Log.e("deep2run", "readBytesDoc($docId) failed: ${te.javaClass.simpleName}: ${te.message}", te)
            null
        }
    }

    fun writeBytesDoc(ctx: Context, treeUri: Uri, docId: String, bytes: ByteArray): Boolean {
        val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        val os = try {
            ctx.contentResolver.openOutputStream(uri, "wt")
        } catch (ce1: CancellationException) {
            throw ce1
        } catch (e1: Exception) {
            try {
                ctx.contentResolver.openOutputStream(uri, "w")
            } catch (ce2: CancellationException) {
                throw ce2
            } catch (e2: Exception) {
                Log.e("deep2run", "writeBytesDoc($docId) failed: wt=${e1.message}, w=${e2.message}")
                null
            }
        } ?: return false
        os.use { it.write(bytes); it.flush() }
        return true
    }

    fun listTree(ctx: Context, treeUri: Uri?, relPath: String = "", maxEntries: Int = 180): String {
        val uri = treeUri ?: return "[SAF: папка проекта не подключена]"
        val start = findDoc(ctx, uri, relPath) ?: return "[SAF: путь не найден: $relPath]"
        if (!start.isDir) return "${ProjectFsPaths.sanitizeRelPath(relPath)} (${start.size} B)"
        val out = mutableListOf<String>()
        val basePrefix = ProjectFsPaths.sanitizeRelPath(relPath).orEmpty()

        fun walk(docId: String, prefix: String) {
            if (out.size >= maxEntries) return
            for (c in listChildren(ctx, uri, docId)) {
                if (out.size >= maxEntries) return
                if (c.isDir && c.name in ProjectFsPaths.IGNORED_DIRS) continue
                val full = if (prefix.isEmpty()) c.name else "$prefix/${c.name}"
                if (c.isDir) {
                    out.add("$full/")
                    walk(c.docId, full)
                } else {
                    out.add("$full (${c.size} B)")
                }
            }
        }
        walk(start.docId, basePrefix)
        if (out.isEmpty()) return "[Пусто]"
        val suffix = if (out.size >= maxEntries) "\n... [показано первых $maxEntries элементов]" else ""
        return out.joinToString("\n") + suffix
    }

    fun grepProject(ctx: Context, treeUri: Uri?, pattern: String, relPath: String = "", maxHits: Int = 45): String {
        val uri = treeUri ?: return "[SAF: папка проекта не подключена]"
        if (pattern.isBlank()) return "[SAF: пустой шаблон поиска]"
        val start = findDoc(ctx, uri, relPath) ?: return "[SAF: путь не найден: $relPath]"
        val rx = try { Regex(pattern) } catch (_: Exception) { null }
        val hits = mutableListOf<String>()
        val basePrefix = ProjectFsPaths.sanitizeRelPath(relPath).orEmpty()

        fun scanFile(docId: String, fullPath: String, name: String, size: Long) {
            if (hits.size >= maxHits || !ProjectFsPaths.isTextFile(name, size)) return
            val bytes = try { readBytesDoc(ctx, uri, docId) } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) { null } ?: return
            val lines = String(bytes, Charsets.UTF_8).replace("\r\n", "\n").split('\n')
            for ((idx, line) in lines.withIndex()) {
                if (hits.size >= maxHits) break
                val matched = rx?.containsMatchIn(line) ?: line.contains(pattern, ignoreCase = true)
                if (matched) hits.add("$fullPath:${idx + 1}: ${line.trimEnd().take(180)}")
            }
        }

        if (!start.isDir) {
            scanFile(start.docId, basePrefix, start.name, start.size)
        } else {
            fun walk(docId: String, prefix: String) {
                if (hits.size >= maxHits) return
                for (c in listChildren(ctx, uri, docId)) {
                    if (hits.size >= maxHits) break
                    if (c.isDir && c.name in ProjectFsPaths.IGNORED_DIRS) continue
                    val full = if (prefix.isEmpty()) c.name else "$prefix/${c.name}"
                    if (c.isDir) walk(c.docId, full) else scanFile(c.docId, full, c.name, c.size)
                }
            }
            walk(start.docId, basePrefix)
        }
        if (hits.isEmpty()) return "[Совпадений не найдено для: $pattern]"
        val suffix = if (hits.size >= maxHits) "\n... [показано первых $maxHits совпадений]" else ""
        return hits.joinToString("\n") + suffix
    }

    fun readFileLines(ctx: Context, treeUri: Uri?, relPath: String, start: Int = 1, end: Int = 150): String {
        val uri = treeUri ?: return "[SAF: папка проекта не подключена]"
        val entry = findDoc(ctx, uri, relPath) ?: return "[SAF: файл не найден: $relPath]"
        if (entry.isDir) return listTree(ctx, uri, relPath)
        if (!ProjectFsPaths.isTextFile(entry.name, entry.size)) {
            return "[SAF: бинарный или слишком большой файл: $relPath (${entry.size} B)]"
        }
        val bytes = try { readBytesDoc(ctx, uri, entry.docId) } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) { null } ?: return "[SAF: ошибка чтения $relPath]"
        val lines = String(bytes, Charsets.UTF_8).replace("\r\n", "\n").split('\n')
        if (lines.isEmpty()) return "[Пустой файл: $relPath]"
        val s = start.coerceIn(1, lines.size)
        val e = end.coerceIn(s, (s + 179).coerceAtMost(lines.size))
        val sb = StringBuilder("=== $relPath ($s..$e из ${lines.size}) ===\n")
        for (i in s..e) sb.append(i).append(": ").append(lines[i - 1]).append('\n')
        return sb.toString().trimEnd()
    }
}
