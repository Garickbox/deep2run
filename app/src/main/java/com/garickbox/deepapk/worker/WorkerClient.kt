package com.garickbox.deepapk.worker

import android.content.Context
import com.garickbox.deepapk.SettingsStore
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class WorkerCallResult(
    val ok: Boolean,
    val text: String,
    val usedKeyLabel: String = "",
    val error: String = ""
)

object WorkerClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    fun askWorker(ctx: Context, systemRole: String, prompt: String, maxTokens: Int = 1800): WorkerCallResult {
        val cfg = WorkerKeyPool.loadConfig(ctx)
        if (!cfg.enabled) return WorkerCallResult(false, "", error = "Субподрядчик отключён в настройках")
        val settings = SettingsStore.load(ctx)
        val candidates = WorkerKeyPool.candidates(ctx, settings.geminiApiKey)
        if (candidates.isEmpty()) {
            return WorkerCallResult(false, "", error = "Нет ключей в пуле Субподрядчика")
        }

        var lastErr = "Все ключи Субподрядчика недоступны"
        for (entry in candidates) {
            val (code, text, err) = when (cfg.provider) {
                "gemini" -> callGemini(entry.apiKey, cfg.model, systemRole, prompt, maxTokens)
                "custom" -> callOpenAiCompat(
                    endpoint = normalizeEndpoint(cfg.customBaseUrl),
                    apiKey = entry.apiKey,
                    model = cfg.model,
                    systemRole = systemRole,
                    prompt = prompt,
                    maxTokens = maxTokens
                )
                else -> callOpenAiCompat(
                    endpoint = "https://api.deepseek.com/chat/completions",
                    apiKey = entry.apiKey,
                    model = cfg.model.ifBlank { "deepseek-flash" },
                    systemRole = systemRole,
                    prompt = prompt,
                    maxTokens = maxTokens
                )
            }
            if (code in 200..299 && text.isNotBlank()) {
                return WorkerCallResult(ok = true, text = text.trim(), usedKeyLabel = entry.label)
            }
            lastErr = "${entry.label}: HTTP $code $err".trim()
            if (code == 429 || code == 401 || code == 403 || code in 500..599) {
                WorkerKeyPool.markFailure(ctx, entry.id, code, err)
            }
        }
        return WorkerCallResult(false, "", error = lastErr)
    }

    fun expandUserThoughtToBrief(ctx: Context, rawThought: String, projectHint: String): WorkerCallResult {
        val sys = "Ты — технический субподрядчик для старшего Android/Kotlin-архитектора. " +
            "Преврати короткую мысль пользователя в чёткое, компактное ТЗ на русском (макс. 8 строк): " +
            "1) Цель, 2) Какие файлы/модули проверить, 3) Критерии готовности. Без лишней воды."
        val body = buildString {
            if (projectHint.isNotBlank()) append("Проект: $projectHint\n")
            append("Мысль пользователя:\n").append(rawThought.trim())
        }
        return askWorker(ctx, sys, body, maxTokens = 900)
    }

    fun summarizeLargePayload(ctx: Context, label: String, rawText: String, focusGoal: String = ""): WorkerCallResult {
        if (rawText.length <= 3200) return WorkerCallResult(true, rawText)
        val sys = "Ты — сжимающий воркер-аналитик. Выжми из лога/файла ТОЛЬКО ключевые факты, пути, ошибки, " +
            "номера строк и сигнатуры (макс. 1800 символов), чтобы старшая модель не тратила лишние токены."
        val prompt = buildString {
            append("Источник: $label\n")
            if (focusGoal.isNotBlank()) append("Фокус: $focusGoal\n")
            append("\n").append(rawText.take(28_000))
        }
        return askWorker(ctx, sys, prompt, maxTokens = 1200)
    }

    private fun normalizeEndpoint(raw: String): String {
        val b = raw.trim().trimEnd('/')
        return if (b.endsWith("/chat/completions")) b else "$b/chat/completions"
    }

    private fun callGemini(
        apiKey: String,
        model: String,
        systemRole: String,
        prompt: String,
        maxTokens: Int
    ): Triple<Int, String, String> {
        val mdl = model.trim().ifBlank { "gemini-3.1-flash-lite" }
        val url = "https://generativelanguage.googleapis.com/v1beta/models/${URLEncoder.encode(mdl, "UTF-8")}:generateContent"
        val contents = JSONArray().put(
            JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", prompt)))
        )
        val root = JSONObject()
            .put("contents", contents)
            .put("generationConfig", JSONObject().put("maxOutputTokens", maxTokens).put("temperature", 0.2))
        if (systemRole.isNotBlank()) {
            root.put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemRole))))
        }
        val req = Request.Builder()
            .url(url)
            .header("x-goog-api-key", apiKey.trim())
            .header("Content-Type", "application/json")
            .post(root.toString().toRequestBody("application/json".toMediaType()))
            .build()
        return executeAndParse(req) { bodyStr ->
            val o = JSONObject(bodyStr)
            val parts = o.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
            val sb = StringBuilder()
            if (parts != null) {
                for (i in 0 until parts.length()) {
                    val pt = parts.optJSONObject(i) ?: continue
                    if (!pt.optBoolean("thought", false)) sb.append(pt.optString("text", ""))
                }
            }
            sb.toString()
        }
    }

    private fun callOpenAiCompat(
        endpoint: String,
        apiKey: String,
        model: String,
        systemRole: String,
        prompt: String,
        maxTokens: Int
    ): Triple<Int, String, String> {
        if (!endpoint.startsWith("http")) return Triple(400, "", "Неверный URL")
        val msgs = JSONArray()
        if (systemRole.isNotBlank()) msgs.put(JSONObject().put("role", "system").put("content", systemRole))
        msgs.put(JSONObject().put("role", "user").put("content", prompt))
        val root = JSONObject()
            .put("model", model.ifBlank { "deepseek-flash" })
            .put("messages", msgs)
            .put("max_tokens", maxTokens)
            .put("temperature", 0.2)
            .put("stream", false)
        val req = Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer ${apiKey.trim()}")
            .header("Content-Type", "application/json")
            .post(root.toString().toRequestBody("application/json".toMediaType()))
            .build()
        return executeAndParse(req) { bodyStr ->
            val o = JSONObject(bodyStr)
            o.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content", "").orEmpty()
        }
    }

    private inline fun executeAndParse(req: Request, extract: (String) -> String): Triple<Int, String, String> {
        return try {
            client.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    val err = runCatching {
                        JSONObject(raw).optJSONObject("error")?.optString("message").orEmpty()
                    }.getOrDefault("").ifBlank { raw.take(180) }
                    Triple(resp.code, "", err)
                } else {
                    val text = runCatching { extract(raw) }.getOrDefault("")
                    if (text.isBlank()) Triple(502, "", "Пустой ответ воркера")
                    else Triple(resp.code, text, "")
                }
            }
        } catch (e: Exception) {
            Triple(0, "", e.message ?: e.javaClass.simpleName)
        }
    }
}
