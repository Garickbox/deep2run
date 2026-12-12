package com.garickbox.deepapk.harness

import android.content.Context
import com.garickbox.deepapk.ProjectFs

object HarnessTagRouter {
    private val TAG_PATTERNS = listOf(
        Regex("""<job_start\b[^>]*>([\s\S]*?)</job_start>""", RegexOption.IGNORE_CASE),
        Regex("""<job_list\s*/?>""", RegexOption.IGNORE_CASE),
        Regex("""<job_output\b[^>]*?/?>""", RegexOption.IGNORE_CASE),
        Regex("""<job_kill\b[^>]*?/?>""", RegexOption.IGNORE_CASE),
        Regex("""<goal_set\b[^>]*?/?>""", RegexOption.IGNORE_CASE),
        Regex("""<goal_done\b[^>]*?/?>""", RegexOption.IGNORE_CASE),
        Regex("""<plan_submit\b[^>]*>([\s\S]*?)</plan_submit>""", RegexOption.IGNORE_CASE),
        Regex("""<present\b[^>]*?/?>""", RegexOption.IGNORE_CASE),
        Regex("""<tool_calc\b[^>]*?/?>""", RegexOption.IGNORE_CASE),
        Regex("""<tool_json\b[^>]*>([\s\S]*?)</tool_json>""", RegexOption.IGNORE_CASE),
        Regex("""<tool_regex\b[^>]*>([\s\S]*?)</tool_regex>""", RegexOption.IGNORE_CASE),
        Regex("""<mcp_call\b[^>]*>([\s\S]*?)</mcp_call>""", RegexOption.IGNORE_CASE)
    )

    fun processAssistantTags(ctx: Context, sessionId: String, raw: String): List<String> {
        val out = mutableListOf<String>()
        val enabled = HarnessRegistry.enabledIds(ctx)

        if (HarnessPluginId.ASYNC_JOBS in enabled) {
            Regex("""<job_start\b([^>]*)>([\s\S]*?)</job_start>""", RegexOption.IGNORE_CASE).findAll(raw).forEach { m ->
                val cmd = ProjectFs.parseAttrs(m.groupValues[1])["cmd"].orEmpty().ifBlank { m.groupValues[2].trim() }
                if (cmd.isNotBlank()) {
                    val rec = AsyncJobManager.start(ctx, cmd)
                    out.add("[JOB STARTED] id=${rec.id} cmd=\"${rec.cmd.take(80)}\"")
                }
            }
            if (Regex("""<job_list\s*/?>""", RegexOption.IGNORE_CASE).containsMatchIn(raw)) {
                val list = AsyncJobManager.list().take(12)
                val rows = if (list.isEmpty()) "(нет задач)"
                else list.joinToString("\n") { "${it.id}: ${it.status} (${it.elapsedSec}с, exit=${it.exitCode}) — ${it.cmd.take(50)}" }
                out.add("[JOB LIST]\n$rows")
            }
            Regex("""<job_output\b([^>]*)/?>""", RegexOption.IGNORE_CASE).findAll(raw).forEach { m ->
                val id = ProjectFs.parseAttrs(m.groupValues[1])["id"].orEmpty()
                val rec = AsyncJobManager.get(id)
                out.add(
                    if (rec == null) "[JOB $id] не найдена"
                    else "[JOB OUTPUT $id · ${rec.status}]\n${rec.tailOutput.ifBlank { "(пока пусто)" }}"
                )
            }
            Regex("""<job_kill\b([^>]*)/?>""", RegexOption.IGNORE_CASE).findAll(raw).forEach { m ->
                val id = ProjectFs.parseAttrs(m.groupValues[1])["id"].orEmpty()
                val ok = AsyncJobManager.kill(ctx, id)
                out.add(if (ok) "[JOB KILLED] $id" else "[JOB $id] уже завершена или не найдена")
            }
        }

        if (HarnessPluginId.GOAL_TRACKER in enabled) {
            Regex("""<goal_set\b([^>]*)/?>""", RegexOption.IGNORE_CASE).findAll(raw).forEach { m ->
                val title = ProjectFs.parseAttrs(m.groupValues[1])["title"].orEmpty().trim()
                if (title.isNotBlank()) {
                    GoalAndPlanStore.setGoal(ctx, sessionId, SessionGoal(title = title, status = "ACTIVE"))
                    out.add("[GOAL ACTIVE] $title")
                }
            }
            Regex("""<goal_done\b([^>]*)/?>""", RegexOption.IGNORE_CASE).findAll(raw).forEach { m ->
                val sum = ProjectFs.parseAttrs(m.groupValues[1])["summary"].orEmpty().trim()
                val cur = GoalAndPlanStore.getGoal(ctx, sessionId)
                if (cur != null) GoalAndPlanStore.setGoal(ctx, sessionId, cur.copy(status = "COMPLETED", summary = sum))
                out.add("[GOAL COMPLETED] ${sum.ifBlank { "выполнено" }}")
            }
            Regex("""<present\b([^>]*)/?>""", RegexOption.IGNORE_CASE).findAll(raw).forEach { m ->
                val attrs = ProjectFs.parseAttrs(m.groupValues[1])
                val path = attrs["path"].orEmpty().trim()
                val desc = attrs["desc"].orEmpty().trim()
                if (path.isNotBlank()) {
                    GoalAndPlanStore.addDeliverable(ctx, sessionId, DeliverableItem(path, desc))
                    out.add("[DELIVERABLE] $path" + if (desc.isNotBlank()) " — $desc" else "")
                }
            }
        }

        if (HarnessPluginId.PLAN_MODE in enabled) {
            Regex("""<plan_submit\b([^>]*)>([\s\S]*?)</plan_submit>""", RegexOption.IGNORE_CASE).findAll(raw).forEach { m ->
                val title = ProjectFs.parseAttrs(m.groupValues[1])["title"].orEmpty().ifBlank { "План действий" }
                val body = m.groupValues[2].trim()
                if (body.isNotBlank()) {
                    GoalAndPlanStore.setPlan(ctx, sessionId, SessionPlan(title, body, approved = false))
                }
            }
        }

        if (HarnessPluginId.DEV_TOOLKIT in enabled) {
            Regex("""<tool_calc\b([^>]*)/?>""", RegexOption.IGNORE_CASE).findAll(raw).forEach { m ->
                val expr = ProjectFs.parseAttrs(m.groupValues[1])["expr"].orEmpty()
                if (expr.isNotBlank()) out.add("[CALC $expr] = ${DevToolkitAndSkills.evalMath(expr)}")
            }
            Regex("""<tool_json\b[^>]*>([\s\S]*?)</tool_json>""", RegexOption.IGNORE_CASE).findAll(raw).forEach { m ->
                out.add("[JSON]\n${DevToolkitAndSkills.formatJson(m.groupValues[1])}")
            }
            Regex("""<tool_regex\b([^>]*)>([\s\S]*?)</tool_regex>""", RegexOption.IGNORE_CASE).findAll(raw).forEach { m ->
                val pat = ProjectFs.parseAttrs(m.groupValues[1])["pattern"].orEmpty()
                if (pat.isNotBlank()) out.add("[REGEX /$pat/]\n${DevToolkitAndSkills.testRegex(pat, m.groupValues[2])}")
            }
        }

        if (HarnessPluginId.MCP_HTTP in enabled) {
            Regex("""<mcp_call\b([^>]*)>([\s\S]*?)</mcp_call>""", RegexOption.IGNORE_CASE).findAll(raw).forEach { m ->
                val attrs = ProjectFs.parseAttrs(m.groupValues[1])
                val srv = attrs["server"].orEmpty()
                val tool = attrs["tool"].orEmpty()
                if (srv.isNotBlank() && tool.isNotBlank()) {
                    out.add("[MCP $srv/$tool]\n${McpHttpClient.callTool(ctx, srv, tool, m.groupValues[2].trim())}")
                }
            }
        }

        return out
    }

    fun stripHarnessTags(raw: String): String {
        var cleaned = raw
        TAG_PATTERNS.forEach { rx -> cleaned = cleaned.replace(rx, "") }
        return cleaned.replace(Regex("""\n{3,}"""), "\n\n").trim()
    }
}
