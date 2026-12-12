package com.garickbox.deepapk.harness

import android.content.Context
import com.garickbox.deepapk.AppSettings
import com.garickbox.deepapk.DeepSeekApi
import com.garickbox.deepapk.Message
import com.garickbox.deepapk.StreamEvent
import com.garickbox.deepapk.worker.WorkerClient
import com.garickbox.deepapk.worker.WorkerKeyPool

object ContextCompactor {
    private const val KEEP_RECENT_TURNS = 6
    private const val MAX_STALE_TOOL_CHARS = 480
    private const val AUTO_COMPACT_CHAR_THRESHOLD = 46_000

    fun estimateTokens(messages: List<Message>): Int =
        messages.sumOf { (it.content.length + it.reasoning.length / 2) / 3 }

    fun pruneStaleToolOutputs(history: List<Message>): List<Message> {
        if (history.size <= KEEP_RECENT_TURNS) return history
        val cutoff = history.size - KEEP_RECENT_TURNS
        return history.mapIndexed { idx, msg ->
            if (idx >= cutoff || msg.role != "user") return@mapIndexed msg
            val c = msg.content
            val isToolOutput = c.startsWith("[Файл:") || c.contains("[SAF WRITE") ||
                c.contains("[JOB ") || c.contains("[CI ") || c.contains("[WORKER") ||
                c.contains("[SCOUT") || c.contains("[MCP ") || c.contains("[GOAL") ||
                c.contains("[CALC ") || c.contains("[PLAN") || c.contains("[REGEX") ||
                c.contains("[RELEASE ")
            if (!isToolOutput) return@mapIndexed msg
            if (c.length <= MAX_STALE_TOOL_CHARS) return@mapIndexed msg
            val header = c.lineSequence().firstOrNull().orEmpty().take(90)
            val lines = c.count { it == '\n' } + 1
            msg.copy(content = "$header\n[Сжато ContextCompactor: $lines строк / ${c.length} симв. — используй <fs_read> при необходимости]")
        }
    }

    fun needsCompaction(messages: List<Message>): Boolean {
        if (messages.size < 12) return false
        val totalChars = messages.sumOf { it.content.length }
        return totalChars > AUTO_COMPACT_CHAR_THRESHOLD
    }

    suspend fun summarizePrefix(
        settings: AppSettings,
        olderMessages: List<Message>,
        ctx: Context? = null
    ): String? {
        if (olderMessages.isEmpty()) return null
        val transcript = olderMessages.joinToString("\n\n") { m ->
            val role = if (m.role == "user") "USER" else "ASSISTANT"
            "$role: ${m.content.take(1200)}"
        }.take(24_000)
        val sys = "Сожми историю диалога в компактную структурированную сводку (цели, изменённые файлы, ключевые решения, ошибки). Пиши кратко на русском."
        val prompt = "Сделай сводку контекста:\n\n$transcript"

        if (ctx != null && WorkerKeyPool.hasReadyPool(ctx, settings.geminiApiKey)) {
            val wk = WorkerClient.askWorker(ctx, sys, prompt, maxTokens = 1600)
            if (wk.ok && wk.text.isNotBlank()) return wk.text
        }
        if (settings.activeKey().isBlank()) return null

        val sumSettings = settings.copy(
            thinkingEnabled = false,
            webSearchEnabled = false,
            maxTokens = 2048,
            systemPrompt = sys
        )
        val out = StringBuilder()
        var err = ""
        DeepSeekApi.chatStream(
            settings = sumSettings,
            history = listOf(Message(role = "user", content = prompt))
        ).collect { ev ->
            when (ev) {
                is StreamEvent.Content -> out.append(ev.delta)
                is StreamEvent.Error -> err = ev.msg
                else -> {}
            }
        }
        val text = out.toString().trim()
        return if (err.isBlank() && text.isNotBlank()) text else null
    }
}
