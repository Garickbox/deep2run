package com.garickbox.deepapk.settings

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.garickbox.deepapk.DeepSeekBlue
import com.garickbox.deepapk.worker.WorkerClient
import com.garickbox.deepapk.worker.WorkerKeyEntry
import com.garickbox.deepapk.worker.WorkerKeyPool
import com.garickbox.deepapk.worker.WorkerRotationLogic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun WorkerPoolDialog(onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var cfg by remember { mutableStateOf(WorkerKeyPool.loadConfig(ctx)) }
    var keys by remember { mutableStateOf(WorkerKeyPool.listKeys(ctx)) }
    var newLabel by remember { mutableStateOf("") }
    var newKey by remember { mutableStateOf("") }
    var testStatus by remember { mutableStateOf("") }
    var testing by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("🤖 Субподрядчик и пул ключей", fontSize = 16.5.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(
                Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text("Включить Субподрядчика", fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text("Ротация 2–4+ ключей при 429/лимите", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = cfg.enabled, onCheckedChange = { v ->
                        cfg = cfg.copy(enabled = v)
                        WorkerKeyPool.saveConfig(ctx, cfg)
                    })
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text("Сжимать крупные логи (>3.2К)", fontSize = 13.sp)
                        Text("Экономит токены старшего DeepSeek", fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Switch(checked = cfg.autoCompressLargeLogs, onCheckedChange = { v ->
                        cfg = cfg.copy(autoCompressLargeLogs = v)
                        WorkerKeyPool.saveConfig(ctx, cfg)
                    })
                }

                Text("Модель воркера:", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    WorkerKeyPool.PRESET_MODELS.forEach { (prov, mdl, title) ->
                        FilterChip(
                            selected = cfg.provider == prov && cfg.model == mdl,
                            onClick = {
                                cfg = cfg.copy(provider = prov, model = mdl)
                                WorkerKeyPool.saveConfig(ctx, cfg)
                            },
                            label = { Text(mdl, fontSize = 11.5.sp) }
                        )
                    }
                }
                OutlinedTextField(
                    value = cfg.model,
                    onValueChange = {
                        cfg = cfg.copy(model = it)
                        WorkerKeyPool.saveConfig(ctx, cfg)
                    },
                    label = { Text("Модель (${cfg.provider})") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                HorizontalDivider()
                Text("Ключи в пуле (${keys.size}):", fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                if (keys.isEmpty()) {
                    Text(
                        "Добавь 2–4 ключа (например бесплатный AI Studio для gemini-3.1-flash-lite). Если пул пуст, используется основной Gemini-ключ.",
                        fontSize = 11.5.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else {
                    val now = System.currentTimeMillis()
                    keys.forEachIndexed { idx, entry ->
                        val cooldownMin = ((entry.cooldownUntilMs - now) / 60_000L).coerceAtLeast(0L)
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        "${entry.label} · ${WorkerRotationLogic.maskKey(entry.apiKey)}",
                                        fontSize = 12.5.sp,
                                        fontFamily = FontFamily.Monospace,
                                        fontWeight = FontWeight.Medium
                                    )
                                    val st = if (cooldownMin > 0) "⏳ Кулдаун ${cooldownMin}м (${entry.lastError.take(36)})"
                                    else "✅ Готов к работе"
                                    Text(st, fontSize = 11.sp, color = if (cooldownMin > 0) MaterialTheme.colorScheme.error else DeepSeekBlue)
                                }
                                Text(
                                    "✕",
                                    fontSize = 14.sp,
                                    color = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.clickable {
                                        val next = keys.filterIndexed { i, _ -> i != idx }
                                        WorkerKeyPool.saveKeys(ctx, next)
                                        keys = next
                                    }.padding(6.dp)
                                )
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = newLabel,
                    onValueChange = { newLabel = it },
                    label = { Text("Метка (напр. Gem #${keys.size + 1})") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = newKey,
                    onValueChange = { newKey = it },
                    label = { Text("API-ключ воркера") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = {
                            val clean = newKey.trim()
                            if (clean.length < 10) {
                                Toast.makeText(ctx, "Вставь корректный API-ключ", Toast.LENGTH_SHORT).show()
                            } else {
                                val next = keys + WorkerKeyEntry(
                                    id = "wk_${System.currentTimeMillis()}",
                                    label = newLabel.trim().ifBlank { "Ключ #${keys.size + 1}" },
                                    apiKey = clean
                                )
                                WorkerKeyPool.saveKeys(ctx, next)
                                keys = next
                                newLabel = ""; newKey = ""
                            }
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) { Text("+ Добавить ключ", fontSize = 12.sp) }
                    OutlinedButton(
                        onClick = {
                            WorkerKeyPool.clearCooldowns(ctx)
                            keys = WorkerKeyPool.listKeys(ctx)
                            testStatus = "Кулдауны сброшены"
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp)
                    ) { Text("↻ Сброс", fontSize = 12.sp) }
                }

                OutlinedButton(
                    enabled = !testing,
                    onClick = {
                        testing = true; testStatus = "Проверяю пул…"
                        scope.launch {
                            val res = withContext(Dispatchers.IO) {
                                WorkerClient.askWorker(ctx, "Ответь ровно одним словом: OK", "Проверка связи", 32)
                            }
                            keys = WorkerKeyPool.listKeys(ctx)
                            testing = false
                            testStatus = if (res.ok) "✅ Ответил (${res.usedKeyLabel}): ${res.text}"
                            else "❌ ${res.error}"
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp)
                ) { Text(if (testing) "Тест…" else "🧪 Тест воркера") }

                if (testStatus.isNotBlank()) {
                    Text(testStatus, fontSize = 11.5.sp, color = DeepSeekBlue)
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Закрыть") } }
    )
}
