package com.garickbox.deepapk

import android.content.Context
import android.widget.Toast
import com.garickbox.deepapk.ci.CiLogTrimmer
import com.garickbox.deepapk.harness.ContextCompactor
import com.garickbox.deepapk.harness.GoalAndPlanStore
import com.garickbox.deepapk.harness.HarnessPluginId
import com.garickbox.deepapk.harness.HarnessRegistry
import com.garickbox.deepapk.harness.HarnessTagRouter
import com.garickbox.deepapk.harness.OrchestratorEngine
import com.garickbox.deepapk.worker.WorkerClient
import com.garickbox.deepapk.worker.WorkerKeyPool
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class StreamPassOutcome(
    val nextFeedback: String? = null,
    val retryOps: List<FsReadOp> = emptyList(),
    val retryTargetIdx: Int = -1,
    val updatedPresets: List<PromptPreset>? = null,
    val errorMsg: String = ""
)

internal object ChatStreamRunner {
    suspend fun executeCompaction(
        ctx: Context,
        settings: AppSettings,
        messages: MutableList<Message>
    ): String {
        if (messages.size < 6) return "История пока слишком короткая для сжатия"
        val olderCount = messages.size - 4
        val summary = withContext(Dispatchers.IO) {
            ContextCompactor.summarizePrefix(settings, messages.take(olderCount), ctx)
        } ?: return "Не удалось сжать контекст (проверь ключ/сеть)"
        val recent = messages.takeLast(4)
        messages.clear()
        messages.add(Message(role = "user", content = "[Сжатый контекст предыдущих $olderCount сообщений]\n$summary"))
        messages.addAll(recent)
        return "Контекст сжат ($olderCount сообщений → сводка)"
    }

    suspend fun executeSafRetry(
        ctx: Context,
        rOps: List<FsReadOp>,
        rIdx: Int,
        messages: MutableList<Message>
    ): Pair<Boolean, String?> {
        if (messages.lastOrNull()?.let { it.role == "assistant" && ChatSafController.isSafErrorMessage(it.content) } == true) {
            messages.removeAt(messages.size - 1)
        }
        val modelMsg = messages.getOrNull(rIdx)
        return when (val res = ChatSafController.runSafRead(ctx, rOps, modelMsg?.content.orEmpty(), "> ⏱ Повторное SAF-чтение не ответило.")) {
            is SafReadResult.Success -> {
                if (modelMsg != null) messages[rIdx] = modelMsg.copy(content = res.strippedContent)
                messages.add(Message(role = "user", content = res.payload))
                true to null
            }
            is SafReadResult.Error -> {
                messages.add(Message(role = "assistant", content = res.message))
                false to res.message
            }
            is SafReadResult.Timeout -> {
                messages.add(Message(role = "assistant", content = res.message))
                false to res.message
            }
        }
    }

    suspend fun runStreamPass(
        ctx: Context,
        sessionId: String,
        activePresetId: String,
        presets: List<PromptPreset>,
        settings: AppSettings,
        messages: MutableList<Message>,
        targetIdx: Int,
        continueTargetIdx: Int?,
        projectAutoRead: Boolean,
        projectAutoTermux: Boolean,
        toolDepth: Int,
        isCancelled: () -> Boolean,
        onClearSafStatus: () -> Unit,
        onSafStatus: (String) -> Unit,
        onSearchInfo: (String) -> Unit,
        onAutoTermuxHandle: (TermuxJobHandle?) -> Unit,
        onError: (String) -> Unit
    ): StreamPassOutcome {
        val rawHistory = if (continueTargetIdx != null) messages.subList(0, continueTargetIdx + 1).toList() else messages.dropLast(1)
        val prunedHistory = if (HarnessRegistry.isEnabled(ctx, HarnessPluginId.CONTEXT_COMPACTOR)) {
            ContextCompactor.pruneStaleToolOutputs(rawHistory)
        } else rawHistory

        val activePreset = presets.firstOrNull { it.id == activePresetId } ?: presets.first()
        val extraGlobal = if (settings.systemPrompt.trim() == AppSettings.DEFAULT_SYSTEM_PROMPT.trim()) "" else settings.systemPrompt.trim()
        val canAutoTermux = projectAutoTermux && TermuxBridge.hasRunPermission(ctx)
        val fsAdd = when {
            projectAutoRead && ProjectFs.isReady(ctx) -> ProjectFs.systemPromptAddendum(ctx, autoTermux = canAutoTermux)
            canAutoTermux -> ProjectFs.termuxAddendum()
            else -> ""
        }
        val promptParts = OrchestratorEngine.buildPromptParts(ctx, sessionId)
        val combinedExtra = listOf(extraGlobal, fsAdd, promptParts.stablePrefix)
            .filter { it.isNotBlank() }.joinToString("\n\n")
        val effectiveSettings = settings.copy(systemPrompt = activePreset.buildSystemPrompt(combinedExtra))
        val historySlice = capHistory(OrchestratorEngine.appendDynamicTail(prunedHistory, promptParts.dynamicTail))

        val pendingContent = StringBuilder()
        val pendingReasoning = StringBuilder()
        var lastFlush = 0L

        fun flushDeltas(force: Boolean) {
            if (pendingContent.isEmpty() && pendingReasoning.isEmpty()) return
            val now = System.currentTimeMillis()
            if (!force && now - lastFlush < 75L) return
            val cur = messages.getOrNull(targetIdx) ?: return
            messages[targetIdx] = cur.copy(
                reasoning = cur.reasoning + pendingReasoning.toString(),
                content = cur.content + pendingContent.toString()
            )
            pendingReasoning.clear(); pendingContent.clear(); lastFlush = now
        }

        var wasCancelled = false
        var outPresets: List<PromptPreset>? = null
        var errStr = ""
        try {
            DeepSeekApi.chatStream(effectiveSettings, historySlice, continueTargetIdx != null).collect { ev ->
                when (ev) {
                    is StreamEvent.Reasoning -> { onClearSafStatus(); pendingReasoning.append(ev.delta); flushDeltas(false) }
                    is StreamEvent.Content -> { onClearSafStatus(); pendingContent.append(ev.delta); flushDeltas(false) }
                    is StreamEvent.SearchInfo -> onSearchInfo("поиск ×${ev.queries}")
                    is StreamEvent.Error -> { flushDeltas(true); errStr = ev.msg; onError(ev.msg) }
                    is StreamEvent.Done -> {
                        flushDeltas(true)
                        messages.getOrNull(targetIdx)?.let { cur ->
                            messages[targetIdx] = cur.copy(usage = if (ev.usage.isNotBlank()) ev.usage else cur.usage, truncated = ev.truncated)
                        }
                    }
                }
            }
        } catch (_: CancellationException) {
            wasCancelled = true; flushDeltas(true)
        } catch (e: Exception) {
            flushDeltas(true); errStr = e.message ?: "unknown"; onError(errStr)
        }

        flushDeltas(true)
        val doneMsg = messages.getOrNull(targetIdx)
        if (doneMsg != null && doneMsg.content.contains("<skill_save>")) {
            val rx = Regex("<skill_save>([\\s\\S]*?)</skill_save>")
            val rules = rx.findAll(doneMsg.content).map { it.groupValues[1].trim() }.filter { it.isNotBlank() }.toList()
            if (rules.isNotEmpty()) {
                val targetPid = if (activePresetId == "default") "termux" else activePresetId
                rules.forEach { PresetStore.appendSkill(ctx, targetPid, it) }
                outPresets = PresetStore.load(ctx)
                val tName = outPresets.firstOrNull { it.id == targetPid }?.name ?: targetPid
                messages[targetIdx] = doneMsg.copy(content = rx.replace(doneMsg.content, "").trimEnd() + "\n\n> 🧠 Правило сохранено в заготовку «$tName»")
            }
        }

        val last = messages.getOrNull(targetIdx)
        if (continueTargetIdx == null && last != null && last.content.isBlank() && last.reasoning.isBlank()) {
            messages.removeAt(targetIdx)
            return StreamPassOutcome(updatedPresets = outPresets, errorMsg = errStr)
        }
        if (last == null || last.content.isBlank()) return StreamPassOutcome(updatedPresets = outPresets, errorMsg = errStr)

        val docRep = extractDocReport(last.content)
        if (docRep != null && docRep.isComplete) {
            withContext(Dispatchers.IO) { DocxEngine.saveHtmlSilently(ctx, docRep.title, DocxEngine.buildPreviewHtml(docRep)) }
        } else {
            DocxEngine.extractStandaloneHtmlPage(last.content)?.let { (t, h) ->
                withContext(Dispatchers.IO) { DocxEngine.saveHtmlSilently(ctx, t, h) }
            }
        }

        val feedbackParts = mutableListOf<String>()
        var retryOps = emptyList<FsReadOp>()
        var retryTargetIdx = -1
        var writeFailed = false
        val canContinueTool = !wasCancelled && !isCancelled() && continueTargetIdx == null && toolDepth < ChatSafController.SAF_MAX_TOOL_DEPTH

        val writeOps = ProjectFs.extractWriteOps(last.content)
        if (writeOps.isNotEmpty()) {
            if (ProjectFs.isReady(ctx)) {
                val wRes = runCatching { withContext(Dispatchers.IO) { ProjectFs.applyDirect(ctx, writeOps) } }
                    .getOrElse { FsApplyResult(false, "Ошибка применения: ${it.message ?: it.javaClass.simpleName}") }
                if (wRes.ok) {
                    Toast.makeText(ctx, wRes.message, Toast.LENGTH_SHORT).show()
                    if (canContinueTool) feedbackParts.add("[SAF WRITE OK] ${wRes.message} (${wRes.modifiedFiles.joinToString(", ")})")
                } else {
                    writeFailed = true; errStr = wRes.message; onError(wRes.message)
                    if (canContinueTool) feedbackParts.add("[SAF WRITE ERROR] ${wRes.message}")
                }
            } else if (canContinueTool) {
                writeFailed = true
                feedbackParts.add("[SAF WRITE ERROR] Папка SAF не подключена — <fs_patch>/<fs_write> не применён.")
            }
        }

        if (canContinueTool && projectAutoRead && ProjectFs.isReady(ctx)) {
            val readOps = ProjectFs.extractReadOps(last.content)
            if (readOps.isNotEmpty()) {
                onSafStatus(ChatSafController.buildStatusText(readOps.first()))
                val res = ChatSafController.runSafRead(ctx, readOps, messages.getOrNull(targetIdx)?.content ?: last.content, "> ⏱ SAF-чтение не ответило за 180 с.")
                if (!isCancelled()) when (res) {
                    is SafReadResult.Success -> {
                        messages.getOrNull(targetIdx)?.let { cur -> messages[targetIdx] = cur.copy(content = res.strippedContent) }
                        feedbackParts.add(res.payload)
                    }
                    is SafReadResult.Error -> { messages.add(Message(role = "assistant", content = res.message)); retryTargetIdx = targetIdx; retryOps = readOps }
                    is SafReadResult.Timeout -> { messages.add(Message(role = "assistant", content = res.message)); retryTargetIdx = targetIdx; retryOps = readOps }
                }
            }
        }

        val termuxCmds = if (canContinueTool) extractTermuxCmds(last.content).take(2) else emptyList()
        if (termuxCmds.isNotEmpty()) {
            if (writeFailed) feedbackParts.add("[TERMUX SKIPPED] Патч SAF не применился — исправь патч.")
            else if (projectAutoTermux && TermuxBridge.hasRunPermission(ctx)) {
                val wkCfg = WorkerKeyPool.loadConfig(ctx)
                for (tc in termuxCmds) {
                    if (isCancelled()) break
                    val handle = TermuxJobHandle(); onAutoTermuxHandle(handle)
                    onSafStatus("Termux: ${tc.cmd.take(36)}…")
                    val (rc, body, dur) = ChatSafController.runTermuxCmd(ctx, tc.cmd, handle) { el, tail ->
                        onSafStatus("⏳ Termux ${el}с" + if (tail.isNotBlank()) " · ${tail.take(40)}" else "")
                    }
                    onAutoTermuxHandle(null)
                    if (isCancelled()) break
                    val icon = if (rc == 0) "\u2705" else "\u26A0\uFE0F"
                    var cleanBody = body.trim().ifBlank { "(пусто)" }
                    if (cleanBody.length > 3800) {
                        val preTrim = CiLogTrimmer.trimBuildLog(cleanBody, 4500)
                        cleanBody = if (wkCfg.autoCompressLargeLogs && WorkerKeyPool.hasReadyPool(ctx, settings.geminiApiKey)) {
                            val wk = withContext(Dispatchers.IO) {
                                WorkerClient.summarizeLargePayload(ctx, "Termux (${tc.cmd.take(40)})", preTrim, "Ошибки/итоги команды")
                            }
                            if (wk.ok) "[Сжато воркером ${wk.usedKeyLabel}]\n${wk.text}" else preTrim
                        } else preTrim
                    }
                    val fence = if (cleanBody.contains("```")) "````" else "```"
                    feedbackParts.add("[Файл: \uD83D\uDCBB termux $icon exit=$rc \u00B7 ${dur}с]\n${fence}text\n$cleanBody\n$fence")
                    if (rc != 0) break
                }
                if (!isCancelled()) {
                    messages.getOrNull(targetIdx)?.let { cur ->
                        val st = stripTermuxTags(cur.content).replace(Regex("""\n{3,}"""), "\n\n").trim()
                        messages[targetIdx] = cur.copy(content = if (st.isBlank()) "— выполнено в Termux: ${termuxCmds.first().cmd.take(60)}" else st)
                    }
                }
            } else if (projectAutoTermux) onError("Нет разрешения Termux RUN_COMMAND для авто-запуска")
        }

        if (canContinueTool) {
            val harnessResults = withContext(Dispatchers.IO) { HarnessTagRouter.processAssistantTags(ctx, sessionId, last.content) }
            if (harnessResults.isNotEmpty()) {
                feedbackParts.addAll(harnessResults)
                messages.getOrNull(targetIdx)?.let { cur ->
                    if (HarnessTagRouter.stripHarnessTags(cur.content).isBlank()) {
                        messages[targetIdx] = cur.copy(content = "— " + harnessResults.first().lineSequence().first().take(72))
                    }
                }
            }
        }
        GoalAndPlanStore.incrementGoalRound(ctx, sessionId)

        return StreamPassOutcome(
            nextFeedback = feedbackParts.takeIf { it.isNotEmpty() && !isCancelled() }?.joinToString("\n\n"),
            retryOps = retryOps,
            retryTargetIdx = retryTargetIdx,
            updatedPresets = outPresets,
            errorMsg = errStr
        )
    }
}
