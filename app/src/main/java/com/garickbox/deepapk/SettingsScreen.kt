package com.garickbox.deepapk

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.garickbox.deepapk.api.LocalAppApiConfig
import com.garickbox.deepapk.api.LocalAppApiServer
import com.garickbox.deepapk.harness.HarnessRegistry
import com.garickbox.deepapk.harness.McpHttpClient
import com.garickbox.deepapk.settings.WorkerPoolDialog
import com.garickbox.deepapk.worker.WorkerKeyPool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SettingsScreen(
    isDark: Boolean,
    onThemeChange: (String) -> Unit,
    onBack: () -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var draft by remember { mutableStateOf(SettingsStore.load(ctx)) }
    var termuxPermGranted by remember { mutableStateOf(TermuxBridge.hasRunPermission(ctx)) }
    var balance by remember { mutableStateOf("…") }
    var checking by remember { mutableStateOf(false) }
    var downloading by remember { mutableStateOf(false) }
    var downloadPct by remember { mutableStateOf(0) }
    var statusMsg by remember { mutableStateOf("") }
    var update by remember { mutableStateOf<UpdateInfo?>(null) }

    var showProviderDialog by remember { mutableStateOf(false) }
    var showDeepSeekKeyDialog by remember { mutableStateOf(false) }
    var showModelDialog by remember { mutableStateOf(false) }
    var showThemeDialog by remember { mutableStateOf(false) }
    var showFontDialog by remember { mutableStateOf(false) }
    var showParamsDialog by remember { mutableStateOf(false) }
    var showTermuxTest by remember { mutableStateOf(false) }
    var showPromptDialog by remember { mutableStateOf(false) }
    var showProxyDialog by remember { mutableStateOf(false) }
    var showHarnessDialog by remember { mutableStateOf(false) }
    var showMcpDialog by remember { mutableStateOf(false) }
    var showApiDialog by remember { mutableStateOf(false) }
    var showMigrationDialog by remember { mutableStateOf(false) }
    var showWorkerDialog by remember { mutableStateOf(false) }
    var apiRefreshKey by remember { mutableStateOf(0) }
    var keyLinkMeta by remember { mutableStateOf<ProviderMeta?>(null) }

    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        termuxPermGranted = granted || TermuxBridge.hasRunPermission(ctx)
        statusMsg = if (termuxPermGranted) "Разрешение Termux выдано" else "Разрешение не выдано"
    }

    LaunchedEffect(draft.apiKey) {
        balance = if (draft.apiKey.isBlank()) "Нет ключа"
        else withContext(Dispatchers.IO) { DeepSeekApi.fetchBalance(draft.apiKey)?.text ?: "Ошибка" }
    }

    val pageBg = if (isDark) Color(0xFF111215) else Color(0xFFF5F6F8)
    val cardBg = if (isDark) Color(0xFF1A1C22) else Color.White
    val dividerCol = if (isDark) Color(0xFF282C35) else Color(0xFFF0F1F4)

    fun saveNow(updated: AppSettings) {
        draft = updated
        SettingsStore.save(ctx, updated)
    }

    val themeLabel = when (draft.themeMode) { "dark" -> "Тёмная"; "light" -> "Светлая"; else -> "Система" }
    val fontLabel = when {
        draft.fontSizeSp <= 13 -> "Мелкий (${draft.fontSizeSp})"
        draft.fontSizeSp >= 17 -> "Крупный (${draft.fontSizeSp})"
        else -> "Обычный (${draft.fontSizeSp})"
    }

    Column(Modifier.fillMaxSize().background(pageBg)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier.size(36.dp).clip(CircleShape).background(cardBg).clickable(onClick = onBack),
                contentAlignment = Alignment.Center
            ) { Text("<", fontSize = 18.sp, fontWeight = FontWeight.Medium) }
            Text(
                "Настройки",
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f).padding(end = 36.dp),
                textAlign = TextAlign.Center
            )
        }

        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp)) {
            val pMeta = ModelCatalog.findProvider(draft.provider)
            val mMeta = ModelCatalog.findModel(draft.provider, draft.activeModelLabel())
            val activeK = draft.activeKey()
            SectionLabel("Выбор ИИ")
            SettingsCard(cardBg) {
                SettingsRow("⚡", "Активный ИИ", draft.providerLabel()) { showProviderDialog = true }
                HorizontalDivider(color = dividerCol)
                SettingsRow("💎", "Модель (нажми)", draft.activeModelLabel()) { showModelDialog = true }
                if (mMeta != null) Text("${mMeta.tag} · ${mMeta.fitsFor}", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 44.dp, end = 14.dp, bottom = 10.dp))
            }
            Spacer(Modifier.height(14.dp))
            SectionLabel("Ключ: ${pMeta.title}")
            SettingsCard(cardBg) {
                if (draft.provider == "deepseek") {
                    SettingsRow("💰", "Баланс DeepSeek", balance) {
                        if (draft.apiKey.isNotBlank()) {
                            balance = "Обновление…"
                            scope.launch { balance = withContext(Dispatchers.IO) { DeepSeekApi.fetchBalance(draft.apiKey)?.text ?: "Ошибка" } }
                        }
                    }
                    HorizontalDivider(color = dividerCol)
                }
                if (draft.provider == "custom") {
                    SettingsRow("🔗", "Base URL", draft.customBaseUrl.removePrefix("https://")) { showProxyDialog = true }
                    HorizontalDivider(color = dividerCol)
                }
                SettingsRow("🔑", "API-ключ", if (activeK.isBlank()) "Не задан" else "${activeK.take(4)}•••${activeK.takeLast(4)}") { showDeepSeekKeyDialog = true }
                HorizontalDivider(color = dividerCol)
                SettingsRow("🌐", "Получить ключ", pMeta.keyUrl.removePrefix("https://")) { keyLinkMeta = pMeta }
            }

            Spacer(Modifier.height(14.dp))
            SectionLabel("Приложение")
            SettingsCard(cardBg) {
                SettingsRow("☀", "Внешний вид", themeLabel) { showThemeDialog = true }
                HorizontalDivider(color = dividerCol)
                SettingsRow("AA", "Размер шрифта", fontLabel) { showFontDialog = true }
                HorizontalDivider(color = dividerCol)
                SettingsRow("🎛", "Параметры (код / текст)", (if (draft.thinkingEnabled) "Think" else "T=${"%.1f".format(draft.temperature)}") + " · ${draft.maxTokens / 1024}K") { showParamsDialog = true }
                HorizontalDivider(color = dividerCol)
                SettingsRow("✎", "Персонализация", if (draft.systemPrompt.trim() == AppSettings.DEFAULT_SYSTEM_PROMPT.trim()) "По умолчанию" else draft.systemPrompt.take(18) + "…") { showPromptDialog = true }
            }

            Spacer(Modifier.height(14.dp))
            SectionLabel("DeepSeek Harness и API")
            val activePluginsCount = remember(showHarnessDialog) { HarnessRegistry.enabledIds(ctx).size }
            val mcpCount = remember(showMcpDialog) { McpHttpClient.listServers(ctx).size }
            val wkCount = remember(showWorkerDialog) { WorkerKeyPool.listKeys(ctx).size }
            val apiStatus = remember(apiRefreshKey, showApiDialog) {
                if (LocalAppApiServer.isRunning()) "127.0.0.1:${LocalAppApiServer.currentPort()}"
                else if (LocalAppApiConfig.isEnabled(ctx)) "Перезапуск…" else "Выкл"
            }
            SettingsCard(cardBg) {
                SettingsRow("🧩", "Плагины Harness / Оркестратор", "$activePluginsCount вкл.") { showHarnessDialog = true }
                HorizontalDivider(color = dividerCol)
                SettingsRow("🤖", "Субподрядчик (ключи)", if (wkCount == 0) "Авто (Gem)" else "$wkCount ключ.") { showWorkerDialog = true }
                HorizontalDivider(color = dividerCol)
                SettingsRow("🔌", "MCP HTTP-серверы", if (mcpCount == 0) "Нет" else "$mcpCount шт.") { showMcpDialog = true }
                HorizontalDivider(color = dividerCol)
                SettingsRow("🌐", "Локальный API (127.0.0.1)", apiStatus) { showApiDialog = true }
                HorizontalDivider(color = dividerCol)
                SettingsRow("📦", "Миграция DeepApk / Скиллы", "Импорт / Экспорт") { showMigrationDialog = true }
            }

            Spacer(Modifier.height(14.dp))
            SectionLabel("Termux")
            SettingsCard(cardBg) {
                SettingsRow("▶", "Прямой запуск команд", if (termuxPermGranted) "Разрешено" else "Запросить") {
                    permLauncher.launch(TermuxBridge.PERM_RUN_COMMAND)
                }
                HorizontalDivider(color = dividerCol)
                SettingsRow("🧪", "Тест Termux (runAndWatch)", if (termuxPermGranted) "▶ Проверить" else "Нужно разрешение") {
                    if (termuxPermGranted) showTermuxTest = true else permLauncher.launch(TermuxBridge.PERM_RUN_COMMAND)
                }
            }

            Spacer(Modifier.height(14.dp))
            SectionLabel("О программе")
            SettingsCard(cardBg) {
                SettingsRow("ⓘ", if (checking) "Проверяю обновления…" else "Проверить обновления", "${BuildConfig.VERSION_NAME}(${BuildConfig.VERSION_CODE})") {
                    if (!checking) {
                        checking = true; statusMsg = ""; update = null
                        scope.launch {
                            val info = withContext(Dispatchers.IO) { UpdateChecker.check() }
                            checking = false
                            when {
                                info == null -> statusMsg = "Не удалось проверить обновления"
                                info.latestBuild <= BuildConfig.VERSION_CODE -> statusMsg = "Установлена актуальная версия (${BuildConfig.VERSION_CODE})"
                                else -> update = info
                            }
                        }
                    }
                }
            }

            if (statusMsg.isNotBlank()) Text(statusMsg, color = DeepSeekBlue, fontSize = 12.5.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp))

            update?.let { u ->
                Spacer(Modifier.height(12.dp))
                Surface(shape = RoundedCornerShape(16.dp), color = cardBg, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Text("Доступна версия ${u.latestVersion} (${u.latestBuild})", fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
                        if (u.notes.isNotBlank()) { Spacer(Modifier.height(4.dp)); Text(u.notes, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        if (downloading) {
                            Spacer(Modifier.height(10.dp))
                            LinearProgressIndicator(progress = { downloadPct / 100f }, modifier = Modifier.fillMaxWidth())
                            Text("Скачивание: $downloadPct%", fontSize = 11.5.sp, modifier = Modifier.padding(top = 4.dp))
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(enabled = !downloading, onClick = {
                                downloading = true; downloadPct = 0
                                scope.launch {
                                    val file = withContext(Dispatchers.IO) { UpdateChecker.downloadApk(ctx, u) { downloadPct = it } }
                                    downloading = false
                                    if (file != null) { Toast.makeText(ctx, "Сохранено в Download/${u.fileName}", Toast.LENGTH_SHORT).show(); UpdateChecker.installApk(ctx, file) }
                                    else Toast.makeText(ctx, "Ошибка скачивания APK", Toast.LENGTH_SHORT).show()
                                }
                            }) { Text(if (downloading) "Загрузка…" else "Установить") }
                            OutlinedButton(onClick = { TermuxBridge.copyToClipboard(ctx, u.apkUrl); Toast.makeText(ctx, "Ссылка скопирована", Toast.LENGTH_SHORT).show() }) { Text("Копировать ссылку") }
                        }
                    }
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (showProviderDialog) ProviderGuideDialog(draft.provider, { saveNow(draft.copy(provider = it)); showProviderDialog = false }, { keyLinkMeta = it }, { showProviderDialog = false })
    if (showDeepSeekKeyDialog) {
        val pm = ModelCatalog.findProvider(draft.provider)
        KeyInputDialog("Ключ: ${pm.title}", draft.activeKey(), pm.keyHint, { saveNow(draft.withActiveKey(it)); showDeepSeekKeyDialog = false }, { showDeepSeekKeyDialog = false })
    }
    if (showModelDialog) RichModelDialog(draft.provider, draft.activeModelLabel(), { saveNow(draft.withActiveModel(it)); showModelDialog = false }, { keyLinkMeta = ModelCatalog.findProvider(draft.provider) }, { showModelDialog = false })
    if (showProxyDialog) CustomProxyDialog(draft.customBaseUrl, { saveNow(draft.copy(customBaseUrl = it)); showProxyDialog = false }, { showProxyDialog = false })
    keyLinkMeta?.let { KeyLinkDialog(it) { keyLinkMeta = null } }
    if (showParamsDialog) ParamsCodeDialog(draft.temperature, draft.maxTokens, { tp, mt -> saveNow(draft.copy(temperature = tp, maxTokens = mt)); showParamsDialog = false }, { showParamsDialog = false })
    if (showTermuxTest) TermuxTestDialog { showTermuxTest = false }
    if (showPromptDialog) SystemPromptDialog(draft.systemPrompt, { saveNow(draft.copy(systemPrompt = it)); showPromptDialog = false }, { showPromptDialog = false })
    if (showHarnessDialog) HarnessPluginsDialog { showHarnessDialog = false }
    if (showWorkerDialog) WorkerPoolDialog { showWorkerDialog = false }
    if (showMcpDialog) McpServersDialog { showMcpDialog = false }
    if (showApiDialog) LocalApiDialog(onStatusChanged = { apiRefreshKey++ }) { showApiDialog = false }
    if (showMigrationDialog) MigrationDialog(onImportedSettings = { draft = SettingsStore.load(ctx); onThemeChange(draft.themeMode) }) { showMigrationDialog = false }
    if (showThemeDialog) ChoiceDialog("Внешний вид", listOf("system" to "Система", "dark" to "Тёмная", "light" to "Светлая"), draft.themeMode, { mode -> saveNow(draft.copy(themeMode = mode)); onThemeChange(mode); showThemeDialog = false }, { showThemeDialog = false })
    if (showFontDialog) ChoiceDialog("Размер шрифта", listOf("12" to "Очень мелкий (12)", "13" to "Мелкий (13)", "15" to "Обычный (15)", "17" to "Крупный (17)", "19" to "Очень крупный (19)", "21" to "Гигантский (21)"), draft.fontSizeSp.toString(), { s -> s.toIntOrNull()?.let { saveNow(draft.copy(fontSizeSp = it)); showFontDialog = false } }, { showFontDialog = false })
}
