package com.garickbox.deepapk

import android.widget.Toast
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.garickbox.deepapk.chat.CiPipelineDialog
import com.garickbox.deepapk.harness.DeliverableItem
import com.garickbox.deepapk.harness.GoalAndPlanStore
import com.garickbox.deepapk.harness.SessionGoal
import com.garickbox.deepapk.harness.SessionPlan
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

@Composable
internal fun ChatDialogsHost(
    isDark: Boolean,
    settings: AppSettings,
    streaming: Boolean,
    activeSessionId: String,
    activePresetId: String,
    presets: List<PromptPreset>,
    sessions: MutableList<ChatSession>,
    messages: MutableList<Message>,
    attachments: MutableList<AttachedFile>,
    listState: LazyListState,
    scope: CoroutineScope,
    showAnchorsDialog: Boolean,
    onDismissAnchors: () -> Unit,
    onFocusSector: (Int) -> Unit,
    onFeedPosForMsg: (Int) -> Int?,
    contextMenuMsg: Message?,
    onDismissContextMenu: () -> Unit,
    onOpenSelectText: (Message) -> Unit,
    onStartStream: (continueIdx: Int?) -> Unit,
    onOpenAddSkill: (String) -> Unit,
    onSendToTermux: (String) -> Unit,
    codePickerBlocks: List<MdBlock.Code>?,
    onDismissCodePicker: () -> Unit,
    onOpenTermuxRunner: (String, String, Boolean) -> Unit,
    selectTextMsg: Message?,
    onDismissSelectText: () -> Unit,
    termuxRunner: TermuxRunnerState?,
    onUpdateTermuxRunner: (TermuxRunnerState?) -> Unit,
    onStartTermuxRunner: (TermuxRunnerState) -> Unit,
    showPresetsDialog: Boolean,
    onDismissPresets: () -> Unit,
    onSelectPreset: (String) -> Unit,
    editingPreset: PromptPreset?,
    onSetEditingPreset: (PromptPreset?) -> Unit,
    onPresetsUpdated: (List<PromptPreset>) -> Unit,
    showProjectFsDialog: Boolean,
    onDismissProjectFs: () -> Unit,
    projectLabel: String,
    projectAutoRead: Boolean,
    projectAutoTermux: Boolean,
    onToggleAutoRead: (Boolean) -> Unit,
    onToggleAutoTermux: (Boolean) -> Unit,
    onChangeFolder: () -> Unit,
    onClearProject: () -> Unit,
    incomingSkill: SkillPackage?,
    onConsumeSkill: () -> Unit,
    onSwitchSession: (ChatSession) -> Unit,
    incomingShare: IncomingShare?,
    onConsumeShare: () -> Unit,
    onApplyShareInput: (IncomingShare) -> Unit,
    addSkillDraft: String?,
    onDismissSkillRule: () -> Unit,
    showOcrBaseDialog: Boolean,
    onDismissOcrBase: () -> Unit,
    ocrBusy: Boolean,
    ocrCur: Int,
    ocrTotal: Int,
    ocrRefreshKey: Int,
    onCancelOcr: () -> Unit,
    onPickOcrPdf: () -> Unit,
    showJobsDialog: Boolean,
    onDismissJobs: () -> Unit,
    sessionGoal: SessionGoal?,
    onClearGoal: () -> Unit,
    showPlanDialog: Boolean,
    sessionPlan: SessionPlan?,
    onDismissPlan: () -> Unit,
    onApprovePlan: (SessionPlan) -> Unit,
    onRejectPlan: (SessionPlan) -> Unit,
    showDeliverablesDialog: Boolean,
    deliverables: List<DeliverableItem>,
    onDismissDeliverables: () -> Unit,
    showCiDialog: Boolean = false,
    onDismissCi: () -> Unit = {},
    onCiPush: (String) -> Unit = {},
    onCiInsertLog: (String) -> Unit = {}
) {
    val ctx = LocalContext.current

    if (showAnchorsDialog) {
        val anchors = messages.mapIndexedNotNull { idx, msg -> if (msg.role == "user") idx to msg else null }
        AnchorsDialog(anchors, isDark, onDismissAnchors) { msgIdx ->
            onDismissAnchors(); onFocusSector(msgIdx)
            scope.launch { yield(); delay(50); onFeedPosForMsg(msgIdx)?.let { listState.animateScrollToItem(it) } }
        }
    }

    contextMenuMsg?.let { m ->
        ContextMenuDialog(
            message = m, isDark = isDark, hasCode = TermuxBridge.hasCodeBlocks(m.content), onDismiss = onDismissContextMenu,
            onCopy = { copyPlain(ctx, m.content, "Скопировано"); onDismissContextMenu() },
            onSelectText = { onOpenSelectText(m); onDismissContextMenu() },
            onRetry = {
                onDismissContextMenu()
                if (!streaming) {
                    if (m.role == "assistant") {
                        val pos = messages.indexOfFirst { it.id == m.id }
                        if (pos >= 0) { while (messages.size > pos) messages.removeAt(messages.size - 1); onStartStream(null) }
                    } else { messages.add(Message(role = "user", content = m.content)); onStartStream(null) }
                }
            },
            onContinue = {
                onDismissContextMenu()
                val pos = messages.indexOfFirst { it.id == m.id }
                if (pos >= 0 && !streaming) onStartStream(pos)
            },
            onAddToSkill = { onDismissContextMenu(); onOpenAddSkill(m.content.trim().take(600)) },
            onSendToTermux = { onDismissContextMenu(); onSendToTermux(m.content) }
        )
    }

    codePickerBlocks?.let { blocks ->
        CodeBlockPickerDialog(blocks, isDark, onDismissCodePicker) { b -> onDismissCodePicker(); onOpenTermuxRunner(b.lang, b.code, true) }
    }

    selectTextMsg?.let { m ->
        SelectTextDialog(
            m, isDark, settings.fontSizeSp.toFloat(), onDismissSelectText,
            onCopyAll = { copyPlain(ctx, m.content, "Скопировано полностью"); onDismissSelectText() },
            onSendToTermux = { sel -> onDismissSelectText(); onOpenTermuxRunner("", sel, false) },
            onEmptySelection = { Toast.makeText(ctx, "Выделите фрагмент маркером", Toast.LENGTH_SHORT).show() }
        )
    }

    termuxRunner?.let { tr ->
        TermuxRunnerDialog(tr, isDark, TermuxBridge.hasRunPermission(ctx), { onUpdateTermuxRunner(it) }, onStartTermuxRunner, { attachments.add(it) }, { onUpdateTermuxRunner(null) })
    }

    if (showPresetsDialog) {
        PresetsListDialog(
            presets, activePresetId, isDark, onDismissPresets,
            onSelect = { onSelectPreset(it); onDismissPresets() },
            onCreateNew = { onDismissPresets(); onSetEditingPreset(PromptPreset("custom_${System.currentTimeMillis()}", "Моя заготовка", "⭐", "", isBuiltIn = false)) },
            onEdit = { onDismissPresets(); onSetEditingPreset(it) }
        )
    }

    editingPreset?.let { ep ->
        PresetEditDialog(
            ep, presets, isDark, { onSetEditingPreset(null) },
            onSave = { up ->
                val list = presets.toMutableList(); val i = list.indexOfFirst { it.id == up.id }
                if (i >= 0) list[i] = up else list.add(up)
                PresetStore.save(ctx, list); onPresetsUpdated(PresetStore.load(ctx)); onSelectPreset(up.id); onSetEditingPreset(null)
            },
            onDelete = {
                PresetStore.save(ctx, presets.filterNot { it.id == ep.id }); onPresetsUpdated(PresetStore.load(ctx))
                if (activePresetId == ep.id) onSelectPreset("default"); onSetEditingPreset(null)
            }
        )
    }

    if (showProjectFsDialog) ProjectFsDialog(projectLabel, projectAutoRead, projectAutoTermux, isDark, onDismissProjectFs, onToggleAutoRead, onToggleAutoTermux, onChangeFolder, onClearProject)

    incomingSkill?.let { pkg ->
        val existing = presets.firstOrNull { it.id == pkg.id }
        IncomingSkillDialog(pkg, existing, isDark, onConsumeSkill) { keepExistingSkill, switchAndNewChat ->
            val list = presets.toMutableList()
            val merged = if (existing != null && keepExistingSkill && existing.learnedSkill.isNotBlank()) existing.learnedSkill else pkg.learnedSkill
            val updated = PromptPreset(pkg.id, pkg.name, pkg.emoji, pkg.prompt, merged, existing?.isBuiltIn ?: false)
            val idx = list.indexOfFirst { it.id == pkg.id }; if (idx >= 0) list[idx] = updated else list.add(updated)
            PresetStore.save(ctx, list); onPresetsUpdated(PresetStore.load(ctx))
            if (switchAndNewChat) {
                val s = ChatSession(System.currentTimeMillis().toString(), "Новый чат", System.currentTimeMillis(), emptyList(), updated.id)
                sessions.add(0, s); onSwitchSession(s); onSelectPreset(updated.id); ChatStore.saveSessions(ctx, sessions.toList())
            } else onSelectPreset(updated.id)
            Toast.makeText(ctx, "Скилл «${updated.name}» сохранён", Toast.LENGTH_SHORT).show(); onConsumeSkill()
        }
    }

    incomingShare?.let { share ->
        val recentFive = sessions.sortedByDescending { it.updatedAt }.take(5)
        IncomingShareDialog(
            share, presets, recentFive, isDark, onConsumeShare,
            onOpenNewChat = { pid ->
                val newSess = ChatSession(System.currentTimeMillis().toString(), "Новый чат", System.currentTimeMillis(), emptyList(), pid)
                sessions.add(0, newSess); onSwitchSession(newSess); onSelectPreset(pid); onApplyShareInput(share)
            },
            onPickExisting = { s -> onSwitchSession(s); onApplyShareInput(share) }
        )
    }

    addSkillDraft?.let { initial ->
        SkillRuleDialog(initial, isDark, presets, activePresetId, onDismissSkillRule) { targetId, text ->
            PresetStore.appendSkill(ctx, targetId, text); onPresetsUpdated(PresetStore.load(ctx))
            Toast.makeText(ctx, "Добавлено в заготовку", Toast.LENGTH_SHORT).show(); onDismissSkillRule()
        }
    }

    if (showOcrBaseDialog) OcrBaseDialog(ocrBusy, ocrCur, ocrTotal, ocrRefreshKey, onDismissOcrBase, onCancelOcr, onPickOcrPdf)
    if (showJobsDialog) HarnessJobsDialog(sessionGoal, onClearGoal, onDismissJobs)
    if (showPlanDialog && sessionPlan != null) PlanApprovalDialog(sessionPlan, { onApprovePlan(sessionPlan) }, { onRejectPlan(sessionPlan) }, onDismissPlan)
    if (showDeliverablesDialog && deliverables.isNotEmpty()) DeliverablesDialog(deliverables, onDismissDeliverables)
    if (showCiDialog) CiPipelineDialog(onCiPush, onCiInsertLog, onDismissCi)
}
