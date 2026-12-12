package com.garickbox.deepapk.harness

import android.content.Context

object HarnessTagRouter {
    suspend fun processAssistantTags(ctx: Context, sessionId: String, raw: String): List<String> =
        OrchestratorEngine.processTurnTags(ctx, sessionId, raw)

    fun stripHarnessTags(raw: String): String =
        OrchestratorEngine.stripAllPluginTags(raw)
}
