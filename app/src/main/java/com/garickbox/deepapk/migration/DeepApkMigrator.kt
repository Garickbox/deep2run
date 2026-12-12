package com.garickbox.deepapk.migration

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.garickbox.deepapk.AppSettings
import com.garickbox.deepapk.ChatSession
import com.garickbox.deepapk.ChatStore
import com.garickbox.deepapk.Message
import com.garickbox.deepapk.PresetStore
import com.garickbox.deepapk.PromptPreset
import com.garickbox.deepapk.SettingsStore
import com.garickbox.deepapk.TermuxBridge
import com.garickbox.deepapk.harness.HarnessRegistry
import org.json.JSONArray
import org.json.JSONObject

data class MigrationReport(
    val ok: Boolean,
    val message: String,
    val importedSettings: Boolean = false,
    val importedPresets: Int = 0,
    val importedChats: Int = 0
)

object DeepApkMigrator {
    private const val FORMAT = "deep2run-backup-v1"

    fun exportBundleJson(ctx: Context, includeChats: Boolean = true): String {
        val st = SettingsStore.load(ctx)
        val presets = PresetStore.load(ctx)
        val root = JSONObject()
            .put("format", FORMAT)
            .put("exportedAt", System.currentTimeMillis())

        val sObj = JSONObject()
            .put("provider", st.provider)
            .put("apiKey", st.apiKey)
            .put("geminiApiKey", st.geminiApiKey)
            .put("customApiKey", st.customApiKey)
            .put("model", st.model)
            .put("geminiModel", st.geminiModel)
            .put("customBaseUrl", st.customBaseUrl)
            .put("customModel", st.customModel)
            .put("thinkingEnabled", st.thinkingEnabled)
            .put("webSearchEnabled", st.webSearchEnabled)
            .put("temperature", st.temperature.toDouble())
            .put("maxTokens", st.maxTokens)
            .put("systemPrompt", st.systemPrompt)
            .put("themeMode", st.themeMode)
            .put("fontSizeSp", st.fontSizeSp)
        root.put("settings", sObj)

        val pArr = JSONArray()
        presets.forEach { p ->
            pArr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("emoji", p.emoji)
                    .put("prompt", p.prompt)
                    .put("learnedSkill", p.learnedSkill)
                    .put("isBuiltIn", p.isBuiltIn)
            )
        }
        root.put("presets", pArr)
        root.put("harnessPlugins", JSONArray(HarnessRegistry.enabledIds(ctx).map { it.id }))

        if (includeChats) {
            val sessions = ChatStore.loadSessions(ctx)
            val cArr = JSONArray()
            sessions.forEach { s ->
                val msgs = if (s.messages.isNotEmpty()) s.messages else ChatStore.loadSessionMessages(ctx, s.id)
                val mArr = JSONArray()
                msgs.forEach { m ->
                    mArr.put(
                        JSONObject()
                            .put("id", m.id)
                            .put("role", m.role)
                            .put("content", m.content)
                            .put("reasoning", m.reasoning)
                            .put("usage", m.usage)
                            .put("truncated", m.truncated)
                    )
                }
                cArr.put(
                    JSONObject()
                        .put("id", s.id)
                        .put("title", s.title)
                        .put("updatedAt", s.updatedAt)
                        .put("presetId", s.presetId)
                        .put("messages", mArr)
                )
            }
            root.put("sessions", cArr)
        }
        return root.toString(2)
    }

    fun exportToDownloads(ctx: Context, includeChats: Boolean = true): String? {
        val json = exportBundleJson(ctx, includeChats)
        return TermuxBridge.writeBytesToDownloads(
            ctx,
            "deep2run_backup_${System.currentTimeMillis() / 1000}.deep2run.json",
            "application/json",
            json.toByteArray(Charsets.UTF_8)
        )
    }

    fun importFromUri(ctx: Context, uri: Uri): MigrationReport {
        return try {
            var name = ""
            ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) name = c.getString(0).orEmpty()
            }
            val raw = ctx.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                ?: return MigrationReport(false, "Не удалось прочитать файл")
            importBundleText(ctx, raw, name)
        } catch (e: Exception) {
            MigrationReport(false, "Ошибка импорта: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    fun importBundleText(ctx: Context, rawText: String, fileName: String = ""): MigrationReport {
        val trimmed = rawText.trim()
        if (trimmed.isBlank()) return MigrationReport(false, "Файл пустой")
        return try {
            if (trimmed.startsWith("[")) {
                val count = importPresetsArray(ctx, JSONArray(trimmed))
                return MigrationReport(true, "Импортировано пресетов: $count", importedPresets = count)
            }
            val obj = JSONObject(trimmed)
            var didSettings = false
            obj.optJSONObject("settings")?.let { sObj ->
                val cur = SettingsStore.load(ctx)
                val updated = AppSettings(
                    provider = sObj.optString("provider", cur.provider).takeIf { it in AppSettings.ALL_PROVIDERS } ?: cur.provider,
                    apiKey = sObj.optString("apiKey", cur.apiKey),
                    geminiApiKey = sObj.optString("geminiApiKey", cur.geminiApiKey),
                    customApiKey = sObj.optString("customApiKey", cur.customApiKey),
                    model = sObj.optString("model", cur.model),
                    geminiModel = sObj.optString("geminiModel", cur.geminiModel),
                    customBaseUrl = sObj.optString("customBaseUrl", cur.customBaseUrl),
                    customModel = sObj.optString("customModel", cur.customModel),
                    thinkingEnabled = sObj.optBoolean("thinkingEnabled", cur.thinkingEnabled),
                    webSearchEnabled = sObj.optBoolean("webSearchEnabled", cur.webSearchEnabled),
                    temperature = sObj.optDouble("temperature", cur.temperature.toDouble()).toFloat(),
                    maxTokens = sObj.optInt("maxTokens", cur.maxTokens),
                    systemPrompt = sObj.optString("systemPrompt", cur.systemPrompt),
                    themeMode = sObj.optString("themeMode", cur.themeMode),
                    fontSizeSp = sObj.optInt("fontSizeSp", cur.fontSizeSp).coerceIn(12, 21)
                )
                SettingsStore.save(ctx, updated)
                didSettings = true
            }
            val presetCount = obj.optJSONArray("presets")?.let { importPresetsArray(ctx, it) } ?: 0
            obj.optJSONArray("harnessPlugins")?.let { hArr ->
                val ids = (0 until hArr.length()).mapNotNull { hArr.optString(it).takeIf { s -> s.isNotBlank() } }.toSet()
                HarnessRegistry.setEnabledIds(ctx, ids)
            }
            var chatCount = 0
            obj.optJSONArray("sessions")?.let { sArr ->
                val existing = ChatStore.loadSessions(ctx).toMutableList()
                val existingIds = existing.map { it.id }.toMutableSet()
                for (i in 0 until sArr.length()) {
                    val so = sArr.optJSONObject(i) ?: continue
                    val id = so.optString("id")
                    if (id.isBlank()) continue
                    val mArr = so.optJSONArray("messages") ?: JSONArray()
                    val msgs = (0 until mArr.length()).mapNotNull { mi ->
                        val mo = mArr.optJSONObject(mi) ?: return@mapNotNull null
                        Message(
                            id = mo.optLong("id", System.nanoTime()),
                            role = mo.optString("role", "user"),
                            content = mo.optString("content", ""),
                            reasoning = mo.optString("reasoning", ""),
                            usage = mo.optString("usage", ""),
                            truncated = mo.optBoolean("truncated", false)
                        )
                    }
                    val sess = ChatSession(
                        id = id,
                        title = so.optString("title", "Импорт"),
                        updatedAt = so.optLong("updatedAt", System.currentTimeMillis()),
                        messages = msgs,
                        presetId = so.optString("presetId", "default")
                    )
                    if (id !in existingIds) {
                        existing.add(sess)
                        existingIds.add(id)
                    }
                    ChatStore.saveSessionAndIndexAsync(ctx, sess, existing)
                    chatCount++
                }
            }
            val summary = buildList {
                if (didSettings) add("настройки и ключи")
                if (presetCount > 0) add("агенты/скиллы: $presetCount")
                if (chatCount > 0) add("чаты: $chatCount")
            }.joinToString(", ").ifBlank { fileName.ifBlank { "данные" } }
            MigrationReport(true, "Миграция завершена ($summary)", didSettings, presetCount, chatCount)
        } catch (e: Exception) {
            MigrationReport(false, "Неверный формат JSON: ${e.message ?: "parse error"}")
        }
    }

    private fun importPresetsArray(ctx: Context, arr: JSONArray): Int {
        val existing = PresetStore.load(ctx).toMutableList()
        var imported = 0
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id").trim()
            if (id.isBlank()) continue
            val incoming = PromptPreset(
                id = id,
                name = o.optString("name", id),
                emoji = o.optString("emoji", "⭐"),
                prompt = o.optString("prompt", ""),
                learnedSkill = o.optString("learnedSkill", ""),
                isBuiltIn = o.optBoolean("isBuiltIn", false)
            )
            val idx = existing.indexOfFirst { it.id == id }
            if (idx >= 0) {
                val cur = existing[idx]
                val mergedLearned = listOf(cur.learnedSkill, incoming.learnedSkill)
                    .filter { it.isNotBlank() }.distinct().joinToString("\n")
                existing[idx] = cur.copy(
                    prompt = if (cur.isBuiltIn) cur.prompt else incoming.prompt.ifBlank { cur.prompt },
                    learnedSkill = mergedLearned
                )
            } else {
                existing.add(incoming)
            }
            imported++
        }
        PresetStore.save(ctx, existing)
        return imported
    }
}
