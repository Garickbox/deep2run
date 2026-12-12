package com.garickbox.deepapk.scout

import android.content.Context
import com.garickbox.deepapk.ProjectFs
import com.garickbox.deepapk.ci.CiConfigStore
import com.garickbox.deepapk.harness.AgentPlugin
import com.garickbox.deepapk.harness.HarnessPluginId
import com.garickbox.deepapk.worker.WorkerClient
import com.garickbox.deepapk.worker.WorkerKeyPool

object ScoutPlugin : AgentPlugin {
    override val pluginId = HarnessPluginId.SCOUT_PLANNER
    override val stripPatterns = listOf(
        Regex("""<gh_search\b[^>]*?/?>""", RegexOption.IGNORE_CASE),
        Regex("""<gh_repo_read\b[^>]*?/?>""", RegexOption.IGNORE_CASE)
    )

    override fun stableSystemPromptPrefix(ctx: Context): String =
        "ПЛАНЁРКА (GitHub Scout): ищи проверенные open-source решения через <gh_search query=\"...\" lang=\"Kotlin\"/>, " +
            "читай файлы/README через <gh_repo_read repo=\"owner/repo\" path=\"...\"/> и возвращай карточку согласования " +
            "<scout_proposal repo=\"owner/repo\" title=\"Идея\" stars=\"120\">суть, плюсы и план внедрения</scout_proposal>."

    override suspend fun onProcessTags(ctx: Context, sessionId: String, rawAssistantText: String): List<String> {
        val out = mutableListOf<String>()
        val token = CiConfigStore.load(ctx).githubToken

        Regex("""<gh_search\b([^>]*)/?>""", RegexOption.IGNORE_CASE).findAll(rawAssistantText).take(2).forEach { m ->
            val attrs = ProjectFs.parseAttrs(m.groupValues[1])
            val q = attrs["query"].orEmpty()
            val lang = attrs["lang"].orEmpty()
            if (q.isNotBlank()) {
                val res = GitHubScoutClient.searchRepositories(q, lang, token, limit = 5)
                out.add(
                    res.fold(
                        onSuccess = { hits ->
                            if (hits.isEmpty()) "[SCOUT] Ничего не найдено по «$q»"
                            else "[SCOUT SEARCH: $q]\n" + hits.joinToString("\n") { h ->
                                "• ${h.fullName} (★${h.stars}, ${h.language}) — ${h.description}"
                            }
                        },
                        onFailure = { "[SCOUT ERROR] ${it.message}" }
                    )
                )
            }
        }

        Regex("""<gh_repo_read\b([^>]*)/?>""", RegexOption.IGNORE_CASE).findAll(rawAssistantText).take(2).forEach { m ->
            val attrs = ProjectFs.parseAttrs(m.groupValues[1])
            val repo = attrs["repo"].orEmpty()
            val path = attrs["path"].orEmpty()
            if (repo.isNotBlank()) {
                val res = GitHubScoutClient.readRepoPath(repo, path, token)
                out.add(
                    res.fold(
                        onSuccess = { content ->
                            val cfg = WorkerKeyPool.loadConfig(ctx)
                            val body = if (cfg.autoCompressLargeLogs && content.length > 3200) {
                                val wk = WorkerClient.summarizeLargePayload(ctx, "$repo/$path", content, "Выделить ключевые архитектурные паттерны и классы")
                                if (wk.ok) "[Сжато воркером ${wk.usedKeyLabel}]\n${wk.text}" else content
                            } else content
                            "[SCOUT READ $repo/${path.ifBlank { "README" }}]\n$body"
                        },
                        onFailure = { "[SCOUT READ ERROR] ${it.message}" }
                    )
                )
            }
        }
        return out
    }
}
