package com.garickbox.deepapk.harness

import android.content.Context

enum class HarnessPluginId(
    val id: String,
    val title: String,
    val subtitle: String,
    val defaultEnabled: Boolean
) {
    CONTEXT_COMPACTOR("compaction", "Авто-компактификация", "Сжатие старых дампов и /compact через воркер", true),
    WORKER_SAVER("worker", "Субподрядчик (экономия)", "Бесплатный/дешёвый воркер + ротация 2–4+ ключей", true),
    CI_PIPELINE("ci_pipeline", "GitHub + Termux CI", "Статус билда, умный лог ошибок и релиз для любого репо", true),
    SCOUT_PLANNER("scout", "Планёрка (GitHub Scout)", "Поиск решений на GitHub с карточками согласования", true),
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
        val parts = OrchestratorEngine.buildPromptParts(ctx, sessionId)
        return listOf(parts.stablePrefix, parts.dynamicTail)
            .filter { it.isNotBlank() }
            .joinToString("\n\n")
    }
}
