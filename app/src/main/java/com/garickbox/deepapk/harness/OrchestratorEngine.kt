package com.garickbox.deepapk.harness

import android.content.Context
import com.garickbox.deepapk.Message
import com.garickbox.deepapk.ci.CiPipelinePlugin
import com.garickbox.deepapk.scout.ScoutPlugin
import com.garickbox.deepapk.worker.WorkerPlugin

data class OrchestratorPromptParts(
    val stablePrefix: String,
    val dynamicTail: String
)

object OrchestratorEngine {
    val plugins: List<AgentPlugin> = listOf(
        WorkerPlugin,
        CiPipelinePlugin,
        ScoutPlugin,
        AsyncJobsPlugin,
        GoalTrackerPlugin,
        PlanModePlugin,
        DevToolkitPlugin,
        McpHttpPlugin
    )

    fun activePlugins(ctx: Context): List<AgentPlugin> {
        val enabled = HarnessRegistry.enabledIds(ctx)
        return plugins.filter { it.pluginId in enabled }
    }

    fun buildPromptParts(ctx: Context, sessionId: String): OrchestratorPromptParts {
        val active = activePlugins(ctx)
        if (active.isEmpty()) return OrchestratorPromptParts("", "")
        val stable = active.mapNotNull { p ->
            p.stableSystemPromptPrefix(ctx).takeIf { it.isNotBlank() }
        }.joinToString("\n\n")
        val dynamic = active.mapNotNull { p ->
            p.dynamicTurnTailNotice(ctx, sessionId).takeIf { it.isNotBlank() }
        }.joinToString("\n")
        return OrchestratorPromptParts(stablePrefix = stable, dynamicTail = dynamic)
    }

    fun appendDynamicTail(history: List<Message>, dynamicTail: String): List<Message> {
        if (dynamicTail.isBlank() || history.isEmpty()) return history
        val out = history.toMutableList()
        val lastUserIdx = out.indexOfLast { it.role == "user" }
        if (lastUserIdx >= 0) {
            val prev = out[lastUserIdx]
            out[lastUserIdx] = prev.copy(
                content = "${prev.content.trimEnd()}\n\n[Оркестратор · контекст хода]\n$dynamicTail"
            )
        }
        return out
    }

    suspend fun processTurnTags(ctx: Context, sessionId: String, rawAssistantText: String): List<String> {
        val out = mutableListOf<String>()
        for (p in activePlugins(ctx)) {
            val res = p.onProcessTags(ctx, sessionId, rawAssistantText)
            if (res.isNotEmpty()) out.addAll(res)
        }
        return out
    }

    fun stripAllPluginTags(raw: String): String {
        var cleaned = raw
        plugins.forEach { p ->
            p.stripPatterns.forEach { rx -> cleaned = cleaned.replace(rx, "") }
        }
        return cleaned.replace(Regex("""\n{3,}"""), "\n\n").trim()
    }
}
