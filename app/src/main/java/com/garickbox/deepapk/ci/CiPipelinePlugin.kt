package com.garickbox.deepapk.ci

import android.content.Context
import com.garickbox.deepapk.ProjectFs
import com.garickbox.deepapk.UpdateChecker
import com.garickbox.deepapk.harness.AgentPlugin
import com.garickbox.deepapk.harness.HarnessPluginId

object CiPipelinePlugin : AgentPlugin {
    override val pluginId = HarnessPluginId.CI_PIPELINE
    override val stripPatterns = listOf(
        Regex("""<gh_ci_status\b[^>]*?/?>""", RegexOption.IGNORE_CASE),
        Regex("""<gh_ci_error_log\b[^>]*?/?>""", RegexOption.IGNORE_CASE),
        Regex("""<self_update_check\b[^>]*?/?>""", RegexOption.IGNORE_CASE)
    )

    override fun stableSystemPromptPrefix(ctx: Context): String {
        val (repo, src) = CiConfigStore.resolveActiveRepo(ctx)
        return "GITHUB CI КОНВЕЙЕР ($repo [$src]): проверяй статус билда <gh_ci_status/> (или repo=\"owner/repo\"), " +
            "вытаскивай сжатый лог ошибки <gh_ci_error_log run_id=\"ID\"/>, проверяй релиз APK <self_update_check/>."
    }

    override suspend fun onProcessTags(ctx: Context, sessionId: String, rawAssistantText: String): List<String> {
        val out = mutableListOf<String>()
        val cfg = CiConfigStore.load(ctx)

        Regex("""<gh_ci_status\b([^>]*)/?>""", RegexOption.IGNORE_CASE).findAll(rawAssistantText).take(2).forEach { m ->
            val attrRepo = ProjectFs.parseAttrs(m.groupValues[1])["repo"].orEmpty()
            val (repo, _) = CiConfigStore.resolveActiveRepo(ctx, attrRepo)
            val runsRes = GitHubCiClient.fetchLatestRuns(repo, cfg.githubToken, limit = 4)
            out.add(
                runsRes.fold(
                    onSuccess = { list ->
                        if (list.isEmpty()) "[CI $repo] Запусков GitHub Actions нет"
                        else "[CI $repo]\n" + list.joinToString("\n") { r ->
                            "• run_id=${r.id} #${r.runNumber} [${r.status}/${r.conclusion.ifBlank { "..." }}] ${r.shortSha} · ${r.commitTitle}"
                        }
                    },
                    onFailure = { "[CI $repo ERROR] ${it.message}" }
                )
            )
        }

        Regex("""<gh_ci_error_log\b([^>]*)/?>""", RegexOption.IGNORE_CASE).findAll(rawAssistantText).take(2).forEach { m ->
            val attrs = ProjectFs.parseAttrs(m.groupValues[1])
            val (repo, _) = CiConfigStore.resolveActiveRepo(ctx, attrs["repo"].orEmpty())
            val runId = attrs["run_id"]?.toLongOrNull() ?: GitHubCiClient.fetchLatestRuns(repo, cfg.githubToken, 5)
                .getOrNull()?.firstOrNull { it.conclusion == "failure" }?.id
            if (runId == null) {
                out.add("[CI $repo] Упавших сборок не найдено")
            } else {
                val logRes = GitHubCiClient.fetchFailureLog(ctx, repo, runId, cfg.githubToken)
                out.add(logRes.getOrElse { "[CI LOG ERROR] ${it.message}" })
            }
        }

        Regex("""<self_update_check\b([^>]*)/?>""", RegexOption.IGNORE_CASE).findAll(rawAssistantText).take(1).forEach { m ->
            val (repo, _) = CiConfigStore.resolveActiveRepo(ctx, ProjectFs.parseAttrs(m.groupValues[1])["repo"].orEmpty())
            val info = UpdateChecker.check(repo)
            out.add(
                if (info == null) "[RELEASE $repo] Опубликованных APK-релизов не найдено"
                else "[RELEASE $repo] build-${info.latestBuild} (${info.latestVersion}) · ${info.fileName}\n${info.apkUrl}"
            )
        }
        return out
    }
}
