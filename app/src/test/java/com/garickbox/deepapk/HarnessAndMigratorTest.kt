package com.garickbox.deepapk

import com.garickbox.deepapk.harness.ContextCompactor
import com.garickbox.deepapk.harness.DevToolkitAndSkills
import com.garickbox.deepapk.harness.HarnessTagRouter
import com.garickbox.deepapk.harness.McpHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HarnessAndMigratorTest {
    @Test
    fun devToolkitMathEvalWorks() {
        assertEquals("14", DevToolkitAndSkills.evalMath("2 + 3 * 4"))
        assertEquals("2.5", DevToolkitAndSkills.evalMath("(7 - 2) / 2"))
        assertEquals("8", DevToolkitAndSkills.evalMath("2^3"))
        assertTrue(DevToolkitAndSkills.evalMath("1 / )").startsWith("Ошибка"))
    }

    @Test
    fun devToolkitRegexWorks() {
        val out = DevToolkitAndSkills.testRegex("\\d+", "build 42 ok 99")
        assertTrue(out.contains("#1: 42"))
        assertTrue(out.contains("#2: 99"))
        assertEquals("Совпадений нет", DevToolkitAndSkills.testRegex("xyz", "hello"))
    }

    @Test
    fun externalSkillMarkdownParsesFrontmatter() {
        val md = """
            ---
            name: Android Audit
            ---
            Always check SAF path confinement.
        """.trimIndent()
        val preset = DevToolkitAndSkills.importExternalSkillMarkdown(md, ".cursorrules")
        assertNotNull(preset)
        assertEquals("Android Audit", preset!!.name)
        assertEquals("android_audit", preset.id)
        assertTrue(preset.prompt.contains("SAF path confinement"))
    }

    @Test
    fun contextCompactorPrunesStaleToolDumpsOnlyInOlderTurns() {
        val bigDump = "[Файл: Прочитан BigFile.kt]\n" + "x".repeat(900)
        val history = mutableListOf(
            Message(id = 1, role = "user", content = bigDump),
            Message(id = 2, role = "assistant", content = "ok")
        )
        for (i in 3..9) history.add(Message(id = i.toLong(), role = "user", content = "recent $i"))
        val pruned = ContextCompactor.pruneStaleToolOutputs(history)
        assertTrue(pruned[0].content.contains("Сжато ContextCompactor"))
        assertTrue(pruned[0].content.length < 250)
    }

    @Test
    fun harnessTagRouterStripsAllHarnessTagsCleanly() {
        val raw = """
            Начинаю сборку.
            <goal_set title="Build APK"/>
            <job_start>./gradlew assembleRelease</job_start>
            <present path="app/build.apk" desc="Release APK"/>
            Готово.
        """.trimIndent()
        val stripped = HarnessTagRouter.stripHarnessTags(raw)
        assertFalse(stripped.contains("<goal_set"))
        assertFalse(stripped.contains("<job_start"))
        assertFalse(stripped.contains("<present"))
        assertTrue(stripped.contains("Начинаю сборку."))
        assertTrue(stripped.contains("Готово."))
    }

    @Test
    fun mcpClientRejectsUnsafeSchemes() {
        assertTrue(McpHttpClient.isValidHttpUrl("https://mcp.example.com/rpc"))
        assertTrue(McpHttpClient.isValidHttpUrl("http://127.0.0.1:8080/mcp"))
        assertFalse(McpHttpClient.isValidHttpUrl("file:///etc/passwd"))
        assertFalse(McpHttpClient.isValidHttpUrl("javascript:alert(1)"))
    }

    @Test
    fun safControllerBlocksDangerousShellCommands() {
        assertTrue(ChatSafController.isBlockedTermuxCmd("rm -rf /"))
        assertTrue(ChatSafController.isBlockedTermuxCmd("sudo mkfs.ext4 /dev/sda"))
        assertFalse(ChatSafController.isBlockedTermuxCmd("./gradlew testDebugUnitTest"))
    }
}
