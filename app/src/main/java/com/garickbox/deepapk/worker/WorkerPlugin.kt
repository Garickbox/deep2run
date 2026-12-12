package com.garickbox.deepapk.worker

import android.content.Context
import com.garickbox.deepapk.ProjectFs
import com.garickbox.deepapk.SettingsStore
import com.garickbox.deepapk.harness.AgentPlugin
import com.garickbox.deepapk.harness.HarnessPluginId

object WorkerPlugin : AgentPlugin {
    override val pluginId = HarnessPluginId.WORKER_SAVER
    override val stripPatterns = listOf(
        Regex("""<worker_task\b[^>]*>([\s\S]*?)</worker_task>""", RegexOption.IGNORE_CASE)
    )

    override fun stableSystemPromptPrefix(ctx: Context): String {
        val gem = SettingsStore.load(ctx).geminiApiKey
        if (!WorkerKeyPool.hasReadyPool(ctx, gem)) return ""
        val cfg = WorkerKeyPool.loadConfig(ctx)
        return "СУБПОДРЯДЧИК (${cfg.model}): для экономии токенов делегируй рутину (сжатие длинных логов, черновой разбор кода) через <worker_task goal=\"краткая задача\">данные</worker_task>."
    }

    override suspend fun onProcessTags(ctx: Context, sessionId: String, rawAssistantText: String): List<String> {
        val out = mutableListOf<String>()
        Regex("""<worker_task\b([^>]*)>([\s\S]*?)</worker_task>""", RegexOption.IGNORE_CASE).findAll(rawAssistantText).take(2).forEach { m ->
            val goal = ProjectFs.parseAttrs(m.groupValues[1])["goal"].orEmpty().ifBlank { "Выполнить подзадачу кратко" }
            val body = m.groupValues[2].trim()
            if (body.isNotBlank()) {
                val res = WorkerClient.askWorker(
                    ctx = ctx,
                    systemRole = "Ты — точный технический субподрядчик. Выполни задачу максимально сжато и без воды.",
                    prompt = "Задача: $goal\n\nМатериалы:\n$body"
                )
                out.add(
                    if (res.ok) "[WORKER · ${res.usedKeyLabel}]\n${res.text}"
                    else "[WORKER ERROR] ${res.error}"
                )
            }
        }
        return out
    }
}
