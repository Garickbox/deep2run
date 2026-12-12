package com.garickbox.deepapk

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.core.content.ContextCompat

object TermuxBridge {
    const val PERM_RUN_COMMAND = "com.termux.permission.RUN_COMMAND"
    private val SHELL_LANGS = setOf("sh", "bash", "zsh", "shell")
    private val PYTHON_LANGS = setOf("py", "python", "python3")

    fun isShellLang(lang: String): Boolean = lang.trim().lowercase() in SHELL_LANGS
    fun isPythonLang(lang: String): Boolean = lang.trim().lowercase() in PYTHON_LANGS

    fun isRunnableCodeBlock(lang: String, code: String): Boolean {
        val l = lang.trim().lowercase()
        if (l in SHELL_LANGS || l in PYTHON_LANGS) return true
        if (l.isNotEmpty()) return false
        val first = code.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() } ?: return false
        if (first.startsWith("#!/")) return true
        if (first.startsWith("{") && code.contains("| tee")) return true
        val cmdPrefixes = listOf(
            "adb ", "git ", "bash ", "sh ", "python", "cd ", "ls ", "cat ", "grep ",
            "sed ", "awk ", "find ", "curl ", "wget ", "mkdir ", "cp ", "mv ", "rm ",
            "chmod ", "pip ", "pkg ", "apt ", "echo ", "export ", "set ", "nl ", "wc "
        )
        return cmdPrefixes.any { first.startsWith(it) }
    }

    fun detectInterpreter(lang: String, code: String): String {
        if (isPythonLang(lang)) return "python3"
        if (isShellLang(lang)) return "bash"
        val trimmed = code.trimStart()
        val firstLine = trimmed.lineSequence().firstOrNull().orEmpty()
        if (firstLine.startsWith("#!/") && firstLine.contains("python")) return "python3"
        if ((trimmed.contains("import sys") || trimmed.contains("def ")) && !trimmed.contains("| tee")) return "python3"
        return "bash"
    }

    fun hasCodeBlocks(text: String): Boolean =
        parseMarkdownBlocks(text).any { it is MdBlock.Code }

    fun extractAllCodeBlocks(text: String): List<MdBlock.Code> =
        parseMarkdownBlocks(text).filterIsInstance<MdBlock.Code>()

    fun extractRunnableCodeBlocks(text: String): List<MdBlock.Code> =
        parseMarkdownBlocks(text).filterIsInstance<MdBlock.Code>().filter { isRunnableCodeBlock(it.lang, it.code) }

    fun hasRunPermission(ctx: Context): Boolean =
        ContextCompat.checkSelfPermission(ctx, PERM_RUN_COMMAND) == PackageManager.PERMISSION_GRANTED

    fun sendCodeToTermux(ctx: Context, lang: String, code: String) {
        val cleanLang = lang.lowercase().trim()
        val isShell = cleanLang in listOf("", "sh", "bash", "zsh", "shell")
        val isPython = cleanLang in listOf("py", "python", "python3")

        val desiredName = when {
            isShell -> "deep_cmd.sh"
            isPython -> "deep_cmd.py"
            else -> "deep_code.${cleanLang.take(8).ifBlank { "txt" }}"
        }

        val savedPath = writeBytesToDownloads(
            ctx,
            desiredName,
            "text/plain",
            code.toByteArray(Charsets.UTF_8)
        )
        if (savedPath == null) {
            if ((isShell || isPython) && TermuxRunner.tryRunCommandInline(ctx, isPython, code)) {
                Toast.makeText(ctx, "Передано inline в Termux", Toast.LENGTH_SHORT).show()
                return
            }
            copyToClipboard(ctx, code)
            Toast.makeText(ctx, "Не удалось записать файл — код скопирован", Toast.LENGTH_SHORT).show()
            return
        }

        val termuxCmd = when {
            isShell -> "bash $savedPath"
            isPython -> "python $savedPath"
            else -> "cat $savedPath"
        }

        copyToClipboard(ctx, termuxCmd)

        if ((isShell || isPython) && TermuxRunner.tryRunCommandIntent(ctx, isPython, savedPath)) {
            Toast.makeText(ctx, "Передано в Termux: $savedPath", Toast.LENGTH_SHORT).show()
            return
        }

        val launch = ctx.packageManager.getLaunchIntentForPackage("com.termux")
        if (launch != null) {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { ctx.startActivity(launch) }
            Toast.makeText(ctx, "Файл $savedPath готов · команда в буфере", Toast.LENGTH_LONG).show()
        } else {
            Toast.makeText(ctx, "Сохранено: $savedPath (команда в буфере)", Toast.LENGTH_LONG).show()
        }
    }

    fun writeBytesToDownloads(ctx: Context, fileName: String, mimeType: String, bytes: ByteArray): String? =
        TermuxStorageAndLog.writeBytesToDownloads(ctx, fileName, mimeType, bytes)

    suspend fun runAndWatch(
        ctx: Context,
        cmd: String,
        stallTimeoutSec: Int = 40,
        totalTimeoutSec: Int = 180,
        onTick: (Int, String) -> Unit,
        onDone: (Int, String, Int) -> Unit
    ) = TermuxRunner.runScriptAndWatch(
        ctx = ctx,
        scriptText = cmd,
        interpreter = "bash",
        stallTimeoutSec = stallTimeoutSec,
        totalTimeoutSec = totalTimeoutSec,
        onTick = onTick,
        onDone = onDone
    )

    fun killPid(ctx: Context, pid: Int) = TermuxRunner.killPid(ctx, pid)

    suspend fun runScriptAndWatch(
        ctx: Context,
        scriptText: String,
        interpreter: String,
        stallTimeoutSec: Int = 40,
        totalTimeoutSec: Int = 180,
        jobHandle: TermuxJobHandle? = null,
        onLogTail: ((String) -> Unit)? = null,
        onTick: (Int, String) -> Unit,
        onDone: (Int, String, Int) -> Unit
    ) = TermuxRunner.runScriptAndWatch(
        ctx, scriptText, interpreter, stallTimeoutSec, totalTimeoutSec, jobHandle, onLogTail, onTick, onDone
    )

    fun escapeSingle(s: String): String = TermuxStorageAndLog.escapeSingle(s)

    fun copyToClipboard(ctx: Context, text: String) = TermuxStorageAndLog.copyToClipboard(ctx, text)
}
