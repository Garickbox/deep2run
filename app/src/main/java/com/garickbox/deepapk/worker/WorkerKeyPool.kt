package com.garickbox.deepapk.worker

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class WorkerKeyEntry(
    val id: String,
    val label: String,
    val apiKey: String,
    val cooldownUntilMs: Long = 0L,
    val lastError: String = ""
)

data class WorkerConfig(
    val enabled: Boolean = true,
    val provider: String = "gemini", // gemini | deepseek | custom
    val model: String = "gemini-3.1-flash-lite",
    val customBaseUrl: String = "https://api.proxyapi.ru/v1/chat/completions",
    val autoBrief: Boolean = true,
    val autoCompressLargeLogs: Boolean = true
)

object WorkerRotationLogic {
    fun pickOrderedCandidates(
        keys: List<WorkerKeyEntry>,
        nowMs: Long = System.currentTimeMillis()
    ): List<WorkerKeyEntry> {
        val clean = keys.filter { it.apiKey.isNotBlank() }
        if (clean.isEmpty()) return emptyList()
        val ready = clean.filter { it.cooldownUntilMs <= nowMs }
        val cooling = clean.filter { it.cooldownUntilMs > nowMs }.sortedBy { it.cooldownUntilMs }
        return ready + cooling
    }

    fun applyFailureCooldown(
        keys: List<WorkerKeyEntry>,
        failedId: String,
        httpCode: Int,
        reason: String,
        nowMs: Long = System.currentTimeMillis()
    ): List<WorkerKeyEntry> {
        val cooldownMs = when {
            httpCode == 429 -> 20 * 60_000L
            httpCode == 403 || httpCode == 401 -> 60 * 60_000L
            httpCode in 500..599 -> 4 * 60_000L
            else -> 2 * 60_000L
        }
        return keys.map { entry ->
            if (entry.id != failedId) entry
            else entry.copy(
                cooldownUntilMs = nowMs + cooldownMs,
                lastError = "HTTP $httpCode: ${reason.take(90)}".trim()
            )
        }
    }

    fun clearAllCooldowns(keys: List<WorkerKeyEntry>): List<WorkerKeyEntry> =
        keys.map { it.copy(cooldownUntilMs = 0L, lastError = "") }

    fun maskKey(raw: String): String {
        val k = raw.trim()
        return if (k.length <= 10) "••••" else "${k.take(5)}•••${k.takeLast(4)}"
    }
}

object WorkerKeyPool {
    private const val PREF = "deep2run_worker_pool"
    private val lock = Any()

    val PRESET_MODELS = listOf(
        Triple("gemini", "gemini-3.1-flash-lite", "Gemini 3.1 Flash-Lite · Free 500/д"),
        Triple("gemini", "gemini-4-hydrogen", "Gemini 4 Hydrogen · 1M"),
        Triple("deepseek", "deepseek-flash", "DeepSeek Flash · дёшево + кэш"),
        Triple("custom", "deepseek/deepseek-v4.1-flash-1017", "ProxyAPI Flash")
    )

    fun loadConfig(ctx: Context): WorkerConfig {
        val p = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)
        return WorkerConfig(
            enabled = p.getBoolean("enabled", true),
            provider = p.getString("provider", "gemini") ?: "gemini",
            model = p.getString("model", "gemini-3.1-flash-lite") ?: "gemini-3.1-flash-lite",
            customBaseUrl = p.getString("custom_base_url", "https://api.proxyapi.ru/v1/chat/completions")
                ?: "https://api.proxyapi.ru/v1/chat/completions",
            autoBrief = p.getBoolean("auto_brief", true),
            autoCompressLargeLogs = p.getBoolean("auto_compress_logs", true)
        )
    }

    fun saveConfig(ctx: Context, cfg: WorkerConfig) {
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putBoolean("enabled", cfg.enabled)
            .putString("provider", cfg.provider)
            .putString("model", cfg.model.trim())
            .putString("custom_base_url", cfg.customBaseUrl.trim())
            .putBoolean("auto_brief", cfg.autoBrief)
            .putBoolean("auto_compress_logs", cfg.autoCompressLargeLogs)
            .apply()
    }

    fun listKeys(ctx: Context): List<WorkerKeyEntry> = synchronized(lock) {
        val raw = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("keys_json", "[]") ?: "[]"
        runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val key = o.optString("apiKey").trim()
                if (key.isBlank()) return@mapNotNull null
                WorkerKeyEntry(
                    id = o.optString("id").ifBlank { "wk_$i" },
                    label = o.optString("label").ifBlank { "Ключ #${i + 1}" },
                    apiKey = key,
                    cooldownUntilMs = o.optLong("cooldownUntilMs", 0L),
                    lastError = o.optString("lastError", "")
                )
            }
        }.getOrDefault(emptyList())
    }

    fun saveKeys(ctx: Context, list: List<WorkerKeyEntry>) = synchronized(lock) {
        val arr = JSONArray()
        list.filter { it.apiKey.isNotBlank() }.forEachIndexed { idx, e ->
            arr.put(
                JSONObject()
                    .put("id", e.id.ifBlank { "wk_${System.currentTimeMillis()}_$idx" })
                    .put("label", e.label.trim().ifBlank { "Ключ #${idx + 1}" })
                    .put("apiKey", e.apiKey.trim())
                    .put("cooldownUntilMs", e.cooldownUntilMs)
                    .put("lastError", e.lastError)
            )
        }
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit()
            .putString("keys_json", arr.toString())
            .apply()
    }

    fun hasReadyPool(ctx: Context, fallbackGeminiKey: String = ""): Boolean {
        val cfg = loadConfig(ctx)
        if (!cfg.enabled) return false
        return listKeys(ctx).isNotEmpty() || (cfg.provider == "gemini" && fallbackGeminiKey.isNotBlank())
    }

    fun candidates(ctx: Context, fallbackGeminiKey: String = ""): List<WorkerKeyEntry> {
        val cfg = loadConfig(ctx)
        val keys = listKeys(ctx).toMutableList()
        if (keys.isEmpty() && cfg.provider == "gemini" && fallbackGeminiKey.isNotBlank()) {
            keys.add(WorkerKeyEntry(id = "fallback_gem", label = "Основной Gemini", apiKey = fallbackGeminiKey))
        }
        return WorkerRotationLogic.pickOrderedCandidates(keys)
    }

    fun markFailure(ctx: Context, keyId: String, httpCode: Int, reason: String) {
        if (keyId == "fallback_gem") return
        val next = WorkerRotationLogic.applyFailureCooldown(listKeys(ctx), keyId, httpCode, reason)
        saveKeys(ctx, next)
    }

    fun clearCooldowns(ctx: Context) {
        saveKeys(ctx, WorkerRotationLogic.clearAllCooldowns(listKeys(ctx)))
    }
}
