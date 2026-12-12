package com.garickbox.deepapk

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.garickbox.deepapk.harness.AsyncJobManager
import com.garickbox.deepapk.harness.DeliverableItem
import com.garickbox.deepapk.harness.SessionGoal
import com.garickbox.deepapk.harness.SessionPlan

@Composable
internal fun ChatHarnessBanner(
    goal: SessionGoal?,
    plan: SessionPlan?,
    deliverablesCount: Int,
    showCompactHint: Boolean,
    isDark: Boolean,
    onOpenJobs: () -> Unit,
    onOpenPlan: () -> Unit,
    onOpenDeliverables: () -> Unit,
    onCompactClick: () -> Unit
) {
    val jobs by AsyncJobManager.jobsFlow.collectAsState()
    val runningCount = jobs.count { it.status == "RUNNING" }
    val hasPlanPending = plan != null && !plan.approved
    val hasGoal = goal != null && goal.status == "ACTIVE"
    if (runningCount == 0 && !hasPlanPending && !hasGoal && deliverablesCount == 0 && !showCompactHint) return

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (hasGoal && goal != null) {
            HarnessChip("🎯 ${goal.title.take(22)} (${goal.roundCount}/${goal.maxRounds})", isDark, onClick = onOpenJobs)
        }
        if (hasPlanPending && plan != null) {
            HarnessChip("📋 План: ${plan.title.take(18)}", isDark, accent = true, onClick = onOpenPlan)
        }
        if (runningCount > 0) {
            HarnessChip("⚡ Задач: $runningCount", isDark, accent = true, onClick = onOpenJobs)
        }
        if (deliverablesCount > 0) {
            HarnessChip("📦 Итоги ($deliverablesCount)", isDark, onClick = onOpenDeliverables)
        }
        if (showCompactHint) {
            HarnessChip("🗜 /compact", isDark, onClick = onCompactClick)
        }
    }
}

@Composable
private fun HarnessChip(text: String, isDark: Boolean, accent: Boolean = false, onClick: () -> Unit) {
    val bg = when {
        accent && isDark -> Color(0xFF1F2A48)
        accent -> Color(0xFFE8F0FE)
        else -> MaterialTheme.colorScheme.surface
    }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = bg,
        border = BorderStroke(1.dp, if (accent) DeepSeekBlue.copy(alpha = 0.55f) else MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text = text,
            fontSize = 11.5.sp,
            fontWeight = if (accent) FontWeight.SemiBold else FontWeight.Normal,
            color = if (accent) DeepSeekBlue else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
        )
    }
}

@Composable
internal fun HarnessJobsDialog(goal: SessionGoal?, onClearGoal: () -> Unit, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val jobs by AsyncJobManager.jobsFlow.collectAsState()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("⚡ Фоновые задачи и цель", fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (goal != null) {
                    Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surfaceVariant, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(10.dp)) {
                            Text("🎯 ${goal.title}", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            Text("Статус: ${goal.status} · раунд ${goal.roundCount}/${goal.maxRounds}", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (goal.summary.isNotBlank()) Text(goal.summary, fontSize = 11.5.sp)
                            TextButton(onClick = onClearGoal) { Text("Сбросить цель", fontSize = 11.5.sp) }
                        }
                    }
                }
                if (jobs.isEmpty()) {
                    Text("Активных и прошлых фоновых задач нет. Используй тег <job_start>команда</job_start> в чате или API /api/v1/jobs.", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else {
                    jobs.forEach { j ->
                        Surface(shape = RoundedCornerShape(10.dp), color = MaterialTheme.colorScheme.surface, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.padding(10.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text("${j.id} · ${j.status} (${j.elapsedSec}с)", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = DeepSeekBlue, modifier = Modifier.weight(1f))
                                    if (j.status == "RUNNING") {
                                        TextButton(onClick = { AsyncJobManager.kill(ctx, j.id) }) { Text("Стоп", color = MaterialTheme.colorScheme.error, fontSize = 11.5.sp) }
                                    }
                                }
                                Text(j.cmd.take(90), fontSize = 11.5.sp, fontFamily = FontFamily.Monospace)
                                if (j.tailOutput.isNotBlank()) {
                                    Spacer(Modifier.height(4.dp))
                                    Text(j.tailOutput.takeLast(450), fontSize = 10.5.sp, fontFamily = FontFamily.Monospace, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } }
    )
}

@Composable
internal fun PlanApprovalDialog(plan: SessionPlan, onApprove: () -> Unit, onReject: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("📋 ${plan.title}", fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                Text(plan.body, fontSize = 13.sp, lineHeight = 18.sp)
            }
        },
        confirmButton = { Button(onClick = onApprove) { Text("✅ Одобрить") } },
        dismissButton = { OutlinedButton(onClick = onReject) { Text("Отклонить") } }
    )
}

@Composable
internal fun DeliverablesDialog(items: List<DeliverableItem>, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("📦 Итоги работы (${items.size})", fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items.forEachIndexed { idx, it ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().clickable {
                        copyPlain(ctx, it.path, "Путь скопирован")
                    }.padding(vertical = 4.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(it.path, fontSize = 13.sp, fontFamily = FontFamily.Monospace, color = DeepSeekBlue)
                            if (it.desc.isNotBlank()) Text(it.desc, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (idx < items.lastIndex) HorizontalDivider()
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } }
    )
}
