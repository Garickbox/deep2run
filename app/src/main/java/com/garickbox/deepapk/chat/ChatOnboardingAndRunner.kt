package com.garickbox.deepapk

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

@Composable
internal fun ChatKeyOnboarding(
    settings: AppSettings,
    input: String,
    onInputChange: (String) -> Unit,
    onSaveKey: (AppSettings) -> Unit,
    onOpenSettings: () -> Unit
) {
    val pm = ModelCatalog.findProvider(settings.provider)
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            Modifier.size(56.dp).clip(RoundedCornerShape(16.dp)).background(DeepSeekBlue),
            contentAlignment = Alignment.Center
        ) {
            Text(settings.providerShort().take(2).trim(), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(14.dp))
        Text(pm.title, fontSize = 21.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        Text("Ключ: ${pm.keyUrl.removePrefix("https://")}", fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(14.dp))
        OutlinedTextField(
            value = input,
            onValueChange = onInputChange,
            modifier = Modifier.fillMaxWidth(),
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            placeholder = { Text(pm.keyHint) }
        )
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = { if (input.isNotBlank()) onSaveKey(settings.withActiveKey(input)) },
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(14.dp)
        ) { Text("Начать работу") }
        Spacer(Modifier.height(10.dp))
        TextButton(onClick = onOpenSettings) { Text("Выбрать ИИ / Настройки") }
    }
}

internal fun launchTermuxRunnerJob(
    ctx: Context,
    scope: CoroutineScope,
    cur: TermuxRunnerState,
    getCurrent: () -> TermuxRunnerState?,
    setCurrent: (TermuxRunnerState) -> Unit
) {
    val code = cur.script.trim()
    if (cur.running || code.isBlank()) {
        if (code.isBlank()) Toast.makeText(ctx, "Пустой скрипт", Toast.LENGTH_SHORT).show()
        return
    }
    val handle = TermuxJobHandle()
    setCurrent(
        cur.copy(
            running = true,
            elapsedSec = 0,
            statusLine = "Запуск ${cur.interpreter}…",
            liveTail = "",
            exitCode = null,
            resultBody = "",
            jobHandle = handle
        )
    )
    scope.launch {
        TermuxBridge.runScriptAndWatch(
            ctx = ctx,
            scriptText = code,
            interpreter = cur.interpreter,
            jobHandle = handle,
            onLogTail = { t -> getCurrent()?.takeIf { it.jobHandle == handle }?.let { setCurrent(it.copy(liveTail = t)) } },
            onTick = { el, t -> getCurrent()?.takeIf { it.jobHandle == handle }?.let { setCurrent(it.copy(elapsedSec = el, statusLine = "⏳ ${el}с · ${t.take(80)}")) } },
            onDone = { rc, b, d ->
                getCurrent()?.takeIf { it.jobHandle == handle }?.let {
                    val txt = b.trim().ifBlank { "(пусто)" }
                    setCurrent(
                        it.copy(
                            running = false,
                            elapsedSec = d,
                            exitCode = rc,
                            durationSec = d,
                            resultBody = txt,
                            liveTail = txt,
                            statusLine = if (rc == 0) "✅ Готово · ${d}с" else "⚠️ exit=$rc · ${d}с",
                            jobHandle = null
                        )
                    )
                }
            }
        )
    }
}

internal fun persistSessionHelper(
    ctx: Context,
    sessions: MutableList<ChatSession>,
    activeSessionId: String,
    messages: List<Message>,
    customTitle: String?
) {
    val idx = sessions.indexOfFirst { it.id == activeSessionId }
    if (idx >= 0) {
        val cur = sessions[idx]
        val updated = cur.copy(
            title = customTitle ?: cur.title,
            updatedAt = System.currentTimeMillis(),
            messages = messages.toList()
        )
        sessions[idx] = updated
        ChatStore.saveSessionAndIndexAsync(ctx, updated, sessions.toList())
    } else {
        ChatStore.saveSessions(ctx, sessions.toList())
    }
    ChatStore.setActiveSessionId(ctx, activeSessionId)
}

internal fun deleteSessionHelper(
    ctx: Context,
    sessions: MutableList<ChatSession>,
    activeSessionId: String,
    id: String,
    onSwitch: (ChatSession) -> Unit
) {
    sessions.removeAll { it.id == id }
    ChatStore.deleteSessionFiles(ctx, id)
    if (sessions.isEmpty()) {
        sessions.add(ChatSession(System.currentTimeMillis().toString(), "Новый чат", System.currentTimeMillis(), emptyList()))
    }
    if (activeSessionId == id || sessions.none { it.id == activeSessionId }) {
        onSwitch(sessions.first())
    }
    ChatStore.saveSessions(ctx, sessions.toList())
}

internal fun loadSessionForSwitchHelper(
    ctx: Context,
    sessions: MutableList<ChatSession>,
    s: ChatSession,
    messages: MutableList<Message>
) {
    val loaded = if (s.messages.isNotEmpty()) s.messages else ChatStore.loadSessionMessages(ctx, s.id)
    val idx = sessions.indexOfFirst { it.id == s.id }
    if (idx >= 0 && sessions[idx].messages.isEmpty() && loaded.isNotEmpty()) {
        sessions[idx] = sessions[idx].copy(messages = loaded)
    }
    messages.clear()
    messages.addAll(loaded)
    ChatStore.setActiveSessionId(ctx, s.id)
}

internal fun initChatSessionsList(ctx: Context): List<ChatSession> {
    val loaded = ChatStore.loadSessions(ctx)
    return if (loaded.isNotEmpty()) loaded
    else listOf(ChatSession(System.currentTimeMillis().toString(), "Новый чат", System.currentTimeMillis(), emptyList()))
}

internal fun launchWorkerBriefHelper(
    ctx: Context,
    scope: CoroutineScope,
    rawThought: String,
    projectHint: String,
    onBusy: (Boolean) -> Unit,
    onResult: (String) -> Unit
) {
    onBusy(true)
    scope.launch {
        val res = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            com.garickbox.deepapk.worker.WorkerClient.expandUserThoughtToBrief(ctx, rawThought, projectHint)
        }
        onBusy(false)
        if (res.ok) {
            onResult(res.text)
            Toast.makeText(ctx, "✨ ТЗ готово (${res.usedKeyLabel})", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(ctx, "Воркер: ${res.error}", Toast.LENGTH_SHORT).show()
        }
    }
}
