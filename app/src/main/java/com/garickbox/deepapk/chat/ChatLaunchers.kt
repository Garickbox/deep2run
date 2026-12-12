package com.garickbox.deepapk

import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

internal data class ChatLaunchers(
    val pickTree: () -> Unit,
    val pickFile: () -> Unit,
    val pickPhotoOcr: () -> Unit,
    val takeCameraOcr: () -> Unit,
    val pickOcrPdf: () -> Unit
)

@Composable
internal fun rememberChatLaunchers(
    scope: CoroutineScope,
    attachments: MutableList<AttachedFile>,
    ocrBusy: Boolean,
    onTreePicked: (label: String) -> Unit,
    onOcrState: (busy: Boolean, cur: Int, total: Int) -> Unit,
    onOcrJob: (Job?) -> Unit,
    onOcrRefresh: () -> Unit
): ChatLaunchers {
    val ctx = LocalContext.current
    var cameraUri by remember { mutableStateOf<Uri?>(null) }

    val treePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            runCatching {
                ctx.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            val lbl = ProjectFs.saveTree(ctx, uri)
            onTreePicked(lbl)
            Toast.makeText(ctx, "Папка подключена: $lbl", Toast.LENGTH_SHORT).show()
        }
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            val mime = ctx.contentResolver.getType(uri).orEmpty()
            if (mime.startsWith("image/") || mime.startsWith("application/pdf")) {
                scope.launch {
                    ocrImage(ctx, uri)?.let { attachments.add(it) }
                        ?: Toast.makeText(ctx, "Не удалось распознать фото", Toast.LENGTH_SHORT).show()
                }
            } else {
                readAttachment(ctx, uri)?.let { attachments.add(it) }
                    ?: Toast.makeText(ctx, "Не удалось прочитать файл", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val photoOcrPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) scope.launch {
            ocrImage(ctx, uri)?.let { attachments.add(it) }
                ?: Toast.makeText(ctx, "Не удалось распознать фото", Toast.LENGTH_SHORT).show()
        }
    }

    val cameraPicker = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        val uri = cameraUri
        if (ok && uri != null) scope.launch {
            ocrImage(ctx, uri)?.let { attachments.add(it) }
                ?: Toast.makeText(ctx, "Не удалось распознать фото", Toast.LENGTH_SHORT).show()
        }
    }

    val ocrPdfPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null && !ocrBusy) {
            onOcrJob(scope.launch {
                onOcrState(true, 0, 0)
                try {
                    ocrPdf(ctx, uri, forChat = false, onProgress = { c, t -> onOcrState(true, c, t) })
                    onOcrRefresh()
                } catch (_: CancellationException) {
                } finally {
                    onOcrState(false, 0, 0)
                }
            })
        }
    }

    return ChatLaunchers(
        pickTree = { treePicker.launch(null) },
        pickFile = { filePicker.launch(arrayOf("*/*")) },
        pickPhotoOcr = { runCatching { photoOcrPicker.launch(arrayOf("image/*", "application/pdf")) } },
        takeCameraOcr = {
            runCatching {
                val f = java.io.File(ctx.cacheDir, "ocr_${System.currentTimeMillis()}.jpg")
                val u = FileProvider.getUriForFile(ctx, "${ctx.packageName}.fileprovider", f)
                cameraUri = u
                cameraPicker.launch(u)
            }
        },
        pickOcrPdf = { ocrPdfPicker.launch(arrayOf("application/pdf")) }
    )
}
