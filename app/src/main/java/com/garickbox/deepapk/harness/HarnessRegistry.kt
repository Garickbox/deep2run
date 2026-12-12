package com.garickbox.deepapk.harness

import android.content.Context
import com.garickbox.deepapk.TermuxBridge

enum class HarnessPluginId(
    val id: String,
    val title: String,
    val subtitle: String,
    val defaultEnabled: Boolean
) {
    CONTEXT_COMPACTOR("compaction", "Авто-компактификация", "Сжатие старых дампов и /compact", true),
    ASYNC_JOBS("jobs", "Фоновые задачи Termux", "<job_start>, <job_output>, <job_kill>", true),
    GOAL_TRACKER("goal", "Цели и результаты", "<goal_set>, <goal_done>, <present>", true),
    PLAN_MODE("plan", "Режим плана", "Утверждение плана перед правками (<plan_submit>)", true),
    DEV_TOOLKIT("toolkit", "Локальный DevToolkit", "Калькулятор, JSON, Regex без токенов + импорт .cursorrules/SKILL.md", true),
    MCP_HTTP("mcp", "MCP HTTP-клиент", "Подключение внешних MCP-серверов через HTTP JSON-RPC", false)
}

object HarnessRegistry {
    private const val PREF = "deep2run_harness_plugins"

    fun isEnabled(ctx: Context, plugin: HarnessPluginId): Boolean {
        val prefs = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        return prefs.getBoolean("plg_${plugin.id}", plugin.defaultEnabled)
    }

    fun setEnabled(ctx: Context, plugin: HarnessPluginId, enabled: Boolean) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putBoolean("plg_${plugin.id}", enabled)
            .apply()
    }

    fun enabledIds(ctx: Context): Set<HarnessPluginId> =
        HarnessPluginId.values().filter { isEnabled(ctx, it) }.toSet()

    fun setEnabledIds(ctx: Context, ids: Set<String>) {
        val ed = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
        HarnessPluginId.values().forEach { p ->
            ed.putBoolean("plg_${p.id}", p.id in ids)
        }
        ed.apply()
    }

    fun buildPromptAddendum(ctx: Context, sessionId: String): String {
        val enabled = enabledIds(ctx)
        if (enabled.isEmpty()) return ""
        val parts = mutableListOf<String>()

        if (HarnessPluginId.ASYNC_JOBS in enabled && TermuxBridge.hasRunPermission(ctx)) {
            parts.add(
                "ФОНОВЫЕ ЗАДАЧИ (dsh-jobs): для долгих сборок/логов можно запускать асинхронно:\n" +
                    "- <job_start>команда</job_start> — вернёт id (например j1)\n" +
                    "- <job_list/>, <job_output id=\"j1\"/>, <job_kill id=\"j1\"/>"
            )
            val notices = AsyncJobManager.drainCompletionNotices()
            if (notices.isNotBlank()) parts.add("ЗАВЕРШЁННЫЕ ФОНОВЫЕ ЗАДАЧИ:\n$notices")
        }

        if (HarnessPluginId.GOAL_TRACKER in enabled) {
            val activeGoal = GoalAndPlanStore.getGoal(ctx, sessionId)
            val goalLine = if (activeGoal != null && activeGoal.status == "ACTIVE") {
                "Активная цель сессии: «${activeGoal.title}» (раунд ${activeGoal.roundCount}/${activeGoal.maxRounds}). "
            } else ""
            parts.add(
                "${goalLine}ЦЕЛИ И ФАЙЛЫ: <goal_set title=\"цель\"/>, <goal_done summary=\"итог\"/>, " +
                    "<present path=\"путь\" desc=\"описание\"/> для фиксации итоговых артефактов."
            )
        }

        if (HarnessPluginId.PLAN_MODE in enabled) {
            val plan = GoalAndPlanStore.getPlan(ctx, sessionId)
            if (plan != null && !plan.approved) {
                parts.add("ОЖИДАЕТСЯ ОДОБРЕНИЕ ПЛАНА «${plan.title}». Не меняй файлы, пока пользователь не одобрит.")
            } else {
                parts.add("РЕЖИМ ПЛАНА: для сложных задач сначала предложи план через <plan_submit title=\"Название\">шаги</plan_submit>.")
            }
        }

        if (HarnessPluginId.DEV_TOOLKIT in enabled) {
            parts.add("ЛОКАЛЬНЫЕ ИНСТРУМЕНТЫ (0 токенов): <tool_calc expr=\"...\"/>, <tool_json>{...}</tool_json>, <tool_regex pattern=\"...\">текст</tool_regex>.")
        }

        if (HarnessPluginId.MCP_HTTP in enabled) {
            val servers = McpHttpClient.listServers(ctx)
            if (servers.isNotEmpty()) {
                val names = servers.joinToString(", ") { it.name }
                parts.add("MCP-СЕРВЕРЫ ($names): вызывай <mcp_call server=\"имя\" tool=\"инструмент\">{\"arg\":1}</mcp_call>.")
            }
        }

        return parts.joinToString("\n\n")
    }
}
