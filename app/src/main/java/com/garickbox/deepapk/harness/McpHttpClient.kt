package com.garickbox.deepapk.harness

import android.content.Context
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.util.concurrent.TimeUnit

data class McpServerConfig(
    val name: String,
    val url: String,
    val bearerToken: String = ""
)

object McpHttpClient {
    private const val PREF = "deep2run_mcp_servers"
    private val client = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    fun listServers(ctx: Context): List<McpServerConfig> {
        val raw = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).getString("servers_json", "[]") ?: "[]"
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val name = o.optString("name").trim()
                val url = o.optString("url").trim()
                if (name.isBlank() || !isValidHttpUrl(url)) return@mapNotNull null
                McpServerConfig(name, url, o.optString("token", ""))
            }
        }.getOrDefault(emptyList())
    }

    fun saveServers(ctx: Context, list: List<McpServerConfig>) {
        val arr = JSONArray()
        list.filter { it.name.isNotBlank() && isValidHttpUrl(it.url) }.forEach { s ->
            arr.put(JSONObject().put("name", s.name.trim()).put("url", s.url.trim()).put("token", s.bearerToken.trim()))
        }
        ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE).edit().putString("servers_json", arr.toString()).apply()
    }

    fun isValidHttpUrl(raw: String): Boolean {
        val u = runCatching { URI(raw.trim()) }.getOrNull() ?: return false
        val scheme = u.scheme?.lowercase() ?: return false
        return (scheme == "http" || scheme == "https") && !u.host.isNullOrBlank()
    }

    fun listTools(ctx: Context, serverName: String): String {
        val srv = listServers(ctx).firstOrNull { it.name.equals(serverName, ignoreCase = true) }
            ?: return "[MCP: сервер «$serverName» не найден]"
        return rpc(srv, "tools/list", JSONObject())
    }

    fun callTool(ctx: Context, serverName: String, toolName: String, argsJson: String): String {
        val srv = listServers(ctx).firstOrNull { it.name.equals(serverName, ignoreCase = true) }
            ?: return "[MCP: сервер «$serverName» не найден]"
        val argsObj = runCatching {
            if (argsJson.isBlank()) JSONObject() else JSONObject(argsJson)
        }.getOrElse { return "[MCP ERROR] Невалидный JSON аргументов: ${it.message}" }
        val params = JSONObject().put("name", toolName).put("arguments", argsObj)
        return rpc(srv, "tools/call", params)
    }

    private fun rpc(srv: McpServerConfig, method: String, params: JSONObject): String {
        if (!isValidHttpUrl(srv.url)) return "[MCP ERROR] Некорректный URL сервера"
        val payload = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", System.currentTimeMillis())
            .put("method", method)
            .put("params", params)
        val reqBuilder = Request.Builder()
            .url(srv.url)
            .header("Content-Type", "application/json")
            .header("Accept", "application/json, text/event-stream")
            .post(payload.toString().toRequestBody("application/json".toMediaType()))
        if (srv.bearerToken.isNotBlank()) {
            reqBuilder.header("Authorization", "Bearer ${srv.bearerToken}")
        }
        return try {
            client.newCall(reqBuilder.build()).execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) "[MCP HTTP ${resp.code}] ${body.take(500)}"
                else body.take(8000).ifBlank { "[MCP пустой ответ]" }
            }
        } catch (e: Exception) {
            "[MCP ERROR] ${e.message ?: e.javaClass.simpleName}"
        }
    }
}
