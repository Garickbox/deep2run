package com.garickbox.deepapk

import android.content.Context
import android.graphics.BitmapFactory
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Log
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.googlecode.tesseract.android.TessBaseAPI
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private suspend fun ensureTessdata(ctx: Context): File = withContext(Dispatchers.IO) {
    val root = File(ctx.filesDir, "tess").apply { mkdirs() }
    val dir = File(root, "tessdata").apply { mkdirs() }
    for (name in listOf("rus.traineddata", "eng.traineddata")) {
        val f = File(dir, name)
        if (!f.exists() || f.length() < 100_000L) {
            try {
                ctx.assets.open("tessdata/$name").use { inp ->
                    f.outputStream().use { out -> inp.copyTo(out) }
                }
            } catch (e: Exception) {
                Log.e("OCR", "copy $name failed: ${e.message}", e)
            }
        }
    }
    root
}

private suspend fun tesseractOcr(ctx: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
    var tess: TessBaseAPI? = null
    var bmp: android.graphics.Bitmap? = null
    try {
        val root = ensureTessdata(ctx)
        val opts = BitmapFactory.Options().apply { inSampleSize = 1 }
        bmp = ctx.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        } ?: return@withContext null
        tess = TessBaseAPI()
        if (!tess.init(root.absolutePath, "rus+eng", TessBaseAPI.OEM_LSTM_ONLY)) {
            Log.e("OCR", "tess.init failed")
            return@withContext null
        }
        tess.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SPARSE_TEXT)
        tess.setVariable("user_defined_dpi", "300")
        tess.setVariable("preserve_interword_spaces", "1")
        tess.setVariable("textord_heavy_nr", "1")
        tess.setImage(bmp)
        val text = tess.getUTF8Text() ?: ""
        Log.d("OCR", "tess5 dim=${bmp.width}x${bmp.height} len=${text.length}")
        if (text.isBlank()) null else text
    } catch (e: Throwable) {
        Log.e("OCR", "tesseract: ${e.message}", e)
        null
    } finally {
        try { tess?.recycle() } catch (_: Throwable) {}
        try { bmp?.recycle() } catch (_: Throwable) {}
    }
}

private suspend fun runOcrOn(recognizer: TextRecognizer, image: InputImage): Text? {
    return try {
        suspendCancellableCoroutine<Text> { cont ->
            recognizer.process(image)
                .addOnSuccessListener { v: Text -> if (cont.isActive) cont.resume(v) }
                .addOnFailureListener { e -> if (cont.isActive) cont.resumeWithException(e) }
        }
    } catch (_: Exception) {
        null
    }
}

internal suspend fun ocrPdf(
    ctx: Context,
    uri: Uri,
    maxPages: Int = 500,
    onProgress: ((Int, Int) -> Unit)? = null,
    forChat: Boolean = true
): String? = withContext(Dispatchers.IO) {
    var renderer: PdfRenderer? = null
    var pfd2: ParcelFileDescriptor? = null
    var tess: TessBaseAPI? = null
    var tmp: File? = null
    try {
        val root = ensureTessdata(ctx)
        tess = TessBaseAPI()
        if (!tess.init(root.absolutePath, "rus+eng", TessBaseAPI.OEM_LSTM_ONLY)) {
            Log.e("OCR", "ocrPdf: tess.init failed")
            return@withContext null
        }
        val tmpFile = File(ctx.cacheDir, "ocr_pdf_${System.currentTimeMillis()}.pdf")
        tmp = tmpFile
        ctx.contentResolver.openFileDescriptor(uri, "r")?.use { pfd ->
            FileInputStream(pfd.fileDescriptor).use { fis ->
                tmpFile.outputStream().use { out -> fis.copyTo(out) }
            }
        } ?: return@withContext null

        val p = ParcelFileDescriptor.open(tmpFile, ParcelFileDescriptor.MODE_READ_ONLY)
        pfd2 = p
        renderer = PdfRenderer(p)
        val total = renderer.pageCount
        val pages = total.coerceAtMost(maxPages)
        val sb = StringBuilder()
        val fileHash = OcrCache.fileHash(ctx, uri)
        val origName = runCatching {
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
            ?: "pdf"
        tess.setPageSegMode(TessBaseAPI.PageSegMode.PSM_SINGLE_BLOCK)
        tess.setVariable("user_defined_dpi", "300")
        tess.setVariable("preserve_interword_spaces", "1")
        tess.setVariable("textord_tabfind_find_tables", "1")
        tess.setVariable("textord_heavy_nr", "1")
        tess.setVariable("tessedit_preserve_min_wd_len", "2")
        val scale = 3.0f
        for (i in 0 until pages) {
            kotlinx.coroutines.yield()
            onProgress?.invoke(i + 1, pages)
            val cached = if (fileHash != null) OcrCache.get(ctx, fileHash, i) else null
            if (cached != null) {
                sb.append("=== Страница ").append(i + 1).append(" / ").append(total).append(" ===\n")
                sb.append(cached.trim()).append('\n').append('\n')
                continue
            }
            val page = renderer.openPage(i)
            try {
                val w = (page.width * scale).toInt().coerceAtLeast(1)
                val h = (page.height * scale).toInt().coerceAtLeast(1)
                val bmp = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888)
                bmp.eraseColor(android.graphics.Color.WHITE)
                page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                tess.setImage(bmp)
                val pageText = tess.getUTF8Text() ?: ""
                bmp.recycle()
                if (fileHash != null && pageText.isNotBlank()) {
                    OcrCache.put(ctx, fileHash, i, pageText, origName)
                }
                sb.append("=== Страница ").append(i + 1).append(" / ").append(total).append(" ===\n")
                if (pageText.isBlank()) sb.append("[нет текста]\n")
                else sb.append(pageText.trim()).append('\n')
                sb.append('\n')
            } finally {
                try { page.close() } catch (_: Throwable) {}
            }
        }
        if (total > maxPages) {
            sb.append("[... PDF ").append(total).append(" стр., обработано первых ").append(maxPages).append("]")
        }
        val fullText = sb.toString().trim()
        if (fullText.isBlank()) return@withContext null
        if (!forChat) return@withContext "OK: $pages стр. сохранено в .ocr/${fileHash ?: "?"}/"
        if (pages > 30) {
            val marker = "=== Страница "
            val i1 = fullText.indexOf(marker)
            val i2 = if (i1 >= 0) fullText.indexOf(marker, i1 + marker.length) else -1
            val i3 = if (i2 >= 0) fullText.indexOf(marker, i2 + marker.length) else -1
            val head = if (i3 > 0) fullText.substring(0, i3).trimEnd() else fullText
            val safDir = if (fileHash != null && ProjectFs.isReady(ctx)) ".ocr/$fileHash/" else "filesDir/ocr_base/${fileHash ?: "?"}/"
            "📄 OCR готов: $pages стр. → $safDir\n📖 Начало для контекста:\n\n$head\n\n[…остальные ${pages - 2} стр. — используй <fs_grep> / <fs_read> в $safDir]"
        } else fullText
    } catch (e: Throwable) {
        Log.e("OCR", "ocrPdf: ${e.message}", e)
        null
    } finally {
        try { tess?.recycle() } catch (_: Throwable) {}
        try { renderer?.close() } catch (_: Throwable) {}
        try { pfd2?.close() } catch (_: Throwable) {}
        try { tmp?.delete() } catch (_: Throwable) {}
    }
}

suspend fun ocrImage(ctx: Context, uri: Uri): AttachedFile? {
    return try {
        var finalText: String? = null
        var label = ""
        var emoji = "\uD83D\uDCF7"
        val mime = ctx.contentResolver.getType(uri).orEmpty()
        val isPdf = mime.startsWith("application/pdf")
        if (isPdf) {
            emoji = "\uD83D\uDCC4"
            val pdfText = ocrPdf(ctx, uri)
            if (!pdfText.isNullOrBlank()) {
                finalText = pdfText.trim()
                label = "PDF OCR"
            }
        } else {
            val tessText = tesseractOcr(ctx, uri)
            if (!tessText.isNullOrBlank() && tessText.length > 3) {
                finalText = tessText.trim()
                label = "${tessText.count { it == '\n' } + 1} строк (tess)"
            } else {
                val image = InputImage.fromFilePath(ctx, uri)
                val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                try {
                    val pick = runOcrOn(recognizer, image)
                    if (pick != null && pick.text.isNotBlank()) {
                        val sb = StringBuilder()
                        for (block in pick.textBlocks) {
                            for (line in block.lines) sb.append(line.text).append('\n')
                            sb.append('\n')
                        }
                        finalText = sb.toString().trim()
                        label = "${pick.textBlocks.size} блоков (mlkit)"
                    }
                } finally {
                    recognizer.close()
                }
            }
        }
        if (finalText.isNullOrBlank()) return null
        var name = if (isPdf) "ocr_doc.pdf" else "ocr_photo.jpg"
        ctx.contentResolver.query(uri, null, null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val nIdx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nIdx >= 0) name = c.getString(nIdx) ?: name
            }
        }
        val trimmed = if (finalText.length > 50000) finalText.take(50000) + "\n... [обрезано]" else finalText
        AttachedFile(name = "$emoji $name", sizeLabel = label, content = trimmed)
    } catch (e: Throwable) {
        Log.e("OCR", "ocrImage: ${e.message}", e)
        null
    }
}
