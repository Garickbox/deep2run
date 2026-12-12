package com.garickbox.deepapk

import com.garickbox.deepapk.ci.CiLogTrimmer
import com.garickbox.deepapk.harness.OrchestratorEngine
import com.garickbox.deepapk.scout.GitHubScoutParser
import com.garickbox.deepapk.worker.WorkerKeyEntry
import com.garickbox.deepapk.worker.WorkerRotationLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CiAndWorkerTest {
    @Test
    fun gitConfigRemoteParserHandlesHttpsAndSsh() {
        val httpsCfg = """
            [remote "origin"]
                url = https://github.com/Garickbox/deep2run.git
                fetch = +refs/heads/*:refs/remotes/origin/*
        """.trimIndent()
        assertEquals("Garickbox/deep2run", CiLogTrimmer.parseGitRemoteRepo(httpsCfg))

        val sshCfg = """
            [remote "origin"]
                url = git@github.com:SomeOrg/cool-apk.git
        """.trimIndent()
        assertEquals("SomeOrg/cool-apk", CiLogTrimmer.parseGitRemoteRepo(sshCfg))
        assertNull(CiLogTrimmer.parseGitRemoteRepo("[core]\n\tbare = false"))
    }

    @Test
    fun ciLogTrimmerKeepsErrorsAndDropsDownloadNoise() {
        val noise = (1..220).joinToString("\n") { "> Task :app:downloadDep$it UP-TO-DATE" }
        val log = """
            $noise
            > Task :app:compileDebugKotlin FAILED
            e: file:///repo/ChatLaunchers.kt:90:36 Type mismatch: inferred type is Boolean but Int was expected
            FAILURE: Build failed with an exception.
            * What went wrong:
            Execution failed for task ':app:compileDebugKotlin'.
        """.trimIndent()
        val trimmed = CiLogTrimmer.trimBuildLog(log, maxChars = 1500)
        assertTrue(trimmed.contains("e: file:///repo/ChatLaunchers.kt:90:36"))
        assertTrue(trimmed.contains("Execution failed for task"))
        assertFalse(trimmed.contains("downloadDep10 "))
    }

    @Test
    fun workerKeyPoolRotatesOn429CooldownAndRecoversOnReset() {
        val now = 1_000_000L
        val keys = listOf(
            WorkerKeyEntry("k1", "Gem1", "AIzaKey111111111"),
            WorkerKeyEntry("k2", "Gem2", "AIzaKey222222222"),
            WorkerKeyEntry("k3", "Gem3", "AIzaKey333333333")
        )
        val afterFail = WorkerRotationLogic.applyFailureCooldown(keys, "k1", 429, "Quota exceeded", now)
        val ordered = WorkerRotationLogic.pickOrderedCandidates(afterFail, now + 1000L)
        assertEquals(listOf("k2", "k3", "k1"), ordered.map { it.id })
        assertTrue(afterFail[0].cooldownUntilMs > now)

        val cleared = WorkerRotationLogic.clearAllCooldowns(afterFail)
        assertEquals(0L, cleared[0].cooldownUntilMs)
        assertEquals("AIzaK•••1111", WorkerRotationLogic.maskKey("AIzaKey111111111"))
    }

    @Test
    fun scoutProposalParserExtractsAndStripsCards() {
        val raw = """
            Нашёл хороший паттерн:
            <scout_proposal repo="owner/demo" title="Modular Runner" stars="420">Чистая шина плагинов.</scout_proposal>
            Что выбираешь?
        """.trimIndent()
        val props = GitHubScoutParser.parseProposals(raw)
        assertEquals(1, props.size)
        assertEquals("owner/demo", props[0].repo)
        assertEquals("Modular Runner", props[0].title)
        assertEquals("420", props[0].stars)
        assertEquals("https://github.com/owner/demo", props[0].url)

        val stripped = GitHubScoutParser.stripProposals(raw)
        assertFalse(stripped.contains("<scout_proposal"))
        assertTrue(stripped.contains("Нашёл хороший паттерн:"))
    }

    @Test
    fun orchestratorAppendsDynamicTailOnlyToLastUserMessage() {
        val msgs = listOf(
            Message(id = 1, role = "user", content = "Привет"),
            Message(id = 2, role = "assistant", content = "Ок"),
            Message(id = 3, role = "user", content = "Проверь сборку")
        )
        val out = OrchestratorEngine.appendDynamicTail(msgs, "Цель: Fix CI (2/24)")
        assertEquals("Привет", out[0].content)
        assertTrue(out[2].content.contains("Проверь сборку"))
        assertTrue(out[2].content.contains("Цель: Fix CI (2/24)"))
    }

    @Test
    fun orchestratorStripsAllNewPluginTags() {
        val raw = """
            Проверяю:
            <gh_ci_status/>
            <gh_ci_error_log run_id="123"/>
            <gh_search query="android"/>
            <worker_task goal="sum">abc</worker_task>
            Готово.
        """.trimIndent()
        val clean = OrchestratorEngine.stripAllPluginTags(raw)
        assertFalse(clean.contains("<gh_"))
        assertFalse(clean.contains("<worker_task"))
        assertTrue(clean.contains("Проверяю:"))
        assertTrue(clean.contains("Готово."))
    }
}
