package com.garickbox.deepapk.harness

import android.content.Context

interface AgentPlugin {
    val pluginId: HarnessPluginId
    val stripPatterns: List<Regex> get() = emptyList()

    /** Static instructions kept at the top system prompt prefix so DeepSeek disk cache hits. */
    fun stableSystemPromptPrefix(ctx: Context): String = ""

    /** Dynamic turn state appended at the end (tail) so prefix caching stays intact. */
    fun dynamicTurnTailNotice(ctx: Context, sessionId: String): String = ""

    /** Process assistant output tags and return synthetic tool feedback blocks. */
    suspend fun onProcessTags(ctx: Context, sessionId: String, rawAssistantText: String): List<String> = emptyList()
}
