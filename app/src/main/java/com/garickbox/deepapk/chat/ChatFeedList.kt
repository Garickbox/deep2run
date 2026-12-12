package com.garickbox.deepapk

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ChatFeedPane(
    modifier: Modifier,
    messages: List<Message>,
    sectorStart: Int,
    sectorEnd: Int,
    onSectorChange: (Int, Int) -> Unit,
    listState: LazyListState,
    streaming: Boolean,
    safStatus: String,
    reasoningExpanded: Set<Long>,
    onToggleReasoning: (Long) -> Unit,
    settings: AppSettings,
    isDark: Boolean,
    safRetryOps: List<FsReadOp>,
    safRetryTargetIdx: Int,
    onInspectAttachment: (String, String) -> Unit,
    onLongClickMessage: (Message) -> Unit,
    onOpenTermuxRunner: (String, String) -> Unit,
    onRetryMessage: (Int) -> Unit,
    onContinueMessage: (Int) -> Unit,
    onRetrySaf: () -> Unit,
    onOpenAnchors: () -> Unit,
    onScoutAction: (String) -> Unit = {}
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val showScrollBottom by remember { derivedStateOf { listState.canScrollForward } }

    Box(modifier) {
        if (messages.isEmpty()) {
            ChatEmptyWelcome(
                providerLabel = settings.providerLabel(),
                modelLabel = settings.activeModelLabel()
            )
        } else {
            val safeStart = sectorStart.coerceIn(0, messages.size)
            val safeEnd = sectorEnd.coerceIn(safeStart, messages.size)
            val feedItems = remember(messages, safeStart, safeEnd, streaming) {
                buildChatFeedItems(messages, safeStart, safeEnd, streaming)
            }

            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp),
                contentPadding = PaddingValues(top = 10.dp, bottom = 68.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (safeStart > 0) {
                    item(key = "load_older_sector") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surface)
                                .clickable {
                                    val ns = (safeStart - SECTOR_STEP).coerceAtLeast(0)
                                    val ne = if (safeEnd - ns > 55) ns + 55 else safeEnd
                                    onSectorChange(ns, ne)
                                }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("▲ Показать предыдущие (скрыто $safeStart)", fontSize = 12.5.sp, color = DeepSeekBlue, fontWeight = FontWeight.Medium)
                        }
                    }
                }

                items(count = feedItems.size, key = { feedItems[it].key }) { fIdx ->
                    when (val item = feedItems[fIdx]) {
                        is ChatFeedItem.UserBubble -> UserBubbleCard(
                            msg = item.msg,
                            fontSizeSp = settings.fontSizeSp,
                            onInspectAttachment = onInspectAttachment,
                            onLongClick = { onLongClickMessage(item.msg) }
                        )
                        is ChatFeedItem.AssistantReasoning -> AssistantReasoningCard(
                            msg = item.msg,
                            expanded = item.msg.id in reasoningExpanded,
                            isDark = isDark,
                            onToggle = { onToggleReasoning(item.msg.id) }
                        )
                        is ChatFeedItem.AssistantPending -> Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                            CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = DeepSeekBlue)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (safStatus.isNotBlank()) "📂 $safStatus"
                                else if (item.msg.reasoning.isNotBlank()) "Думаю…" else "Отвечаю…",
                                fontSize = 13.5.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        is ChatFeedItem.AssistantBlock -> Box(
                            modifier = Modifier.fillMaxWidth().combinedClickable(onClick = {}, onLongClick = { onLongClickMessage(item.msg) })
                        ) {
                            RenderMdBlock(
                                block = item.block,
                                textColor = MaterialTheme.colorScheme.onBackground,
                                isDark = isDark,
                                fontSizeSp = settings.fontSizeSp,
                                onCopyCode = { _, code -> copyPlain(ctx, code, "Код скопирован") },
                                onCopyTermux = onOpenTermuxRunner,
                                onCopyTable = { txt, toast -> copyPlain(ctx, txt, toast) },
                                onOpenHtml = { raw ->
                                    val page = if (raw.contains("<html", true) || raw.contains("<!doctype", true)) raw
                                    else "<!DOCTYPE html><html><meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1\"><body style=\"margin:14px;background:#fff;\">$raw</body></html>"
                                    DocxEngine.openHtmlInBrowser(ctx, "work", page)
                                }
                            )
                        }
                        is ChatFeedItem.AssistantScout -> ScoutProposalCard(
                            proposal = item.proposal,
                            isDark = isDark,
                            onAcceptForProject = { p ->
                                onScoutAction("✅ Беру в план решение из ${p.repo} (${p.title}). Сделай план внедрения в наш проект через <plan_submit>.")
                            },
                            onAcceptNewProject = { p ->
                                onScoutAction("🆕 Создаём новый проект на базе ${p.repo} (${p.title}). Предложи структуру и стартовый план <plan_submit>.")
                            },
                            onReject = { p ->
                                onScoutAction("❌ Решение ${p.repo} не подходит. Найди другую альтернативу на GitHub.")
                            }
                        )
                        is ChatFeedItem.AssistantFooter -> AssistantFooterCard(
                            msg = item.msg,
                            isLast = item.msgIdx == messages.size - 1,
                            streaming = streaming,
                            hasSafRetry = safRetryOps.isNotEmpty() && safRetryTargetIdx >= 0 && item.msgIdx == messages.size - 1,
                            onCopy = { copyPlain(ctx, item.msg.content, "Ответ скопирован") },
                            onRetry = { onRetryMessage(item.msgIdx) },
                            onContinue = { onContinueMessage(item.msgIdx) },
                            onRetrySaf = onRetrySaf
                        )
                    }
                }

                if (safeEnd < messages.size) {
                    item(key = "load_newer_sector") {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.surface)
                                .clickable {
                                    val ne = (safeEnd + SECTOR_STEP).coerceAtMost(messages.size)
                                    val ns = if (ne - safeStart > 55) ne - 55 else safeStart
                                    onSectorChange(ns, ne)
                                }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text("▼ Показать новее (ещё ${messages.size - safeEnd})", fontSize = 12.5.sp, color = DeepSeekBlue, fontWeight = FontWeight.Medium)
                        }
                    }
                }
                item(key = "bottom_anchor") { Spacer(Modifier.height(4.dp)) }
            }

            val userAnchorsCount = remember(messages) { messages.count { it.role == "user" } }
            if (userAnchorsCount > 0) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    shadowElevation = 3.dp,
                    color = MaterialTheme.colorScheme.background.copy(alpha = 0.92f),
                    border = BorderStroke(1.dp, if (isDark) Color(0xFF2D3139) else Color(0xFFE5E7EB)),
                    modifier = Modifier.align(Alignment.TopEnd).padding(end = 8.dp, top = 8.dp).clip(RoundedCornerShape(16.dp)).clickable(onClick = onOpenAnchors)
                ) {
                    Text("📑 $userAnchorsCount", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp))
                }
            }
        }

        if (showScrollBottom) {
            Surface(
                shape = CircleShape,
                shadowElevation = 4.dp,
                color = MaterialTheme.colorScheme.background,
                border = BorderStroke(1.dp, if (isDark) Color(0xFF2D3139) else Color(0xFFE5E7EB)),
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 14.dp, bottom = 10.dp).size(38.dp).clip(CircleShape).clickable {
                    scope.launch {
                        val jumped = sectorEnd < messages.size
                        onSectorChange((messages.size - SECTOR_SIZE).coerceAtLeast(0), messages.size)
                        if (jumped) delay(60)
                        val lastIdx = (listState.layoutInfo.totalItemsCount - 1).coerceAtLeast(0)
                        listState.animateScrollToItem(lastIdx)
                    }
                }
            ) {
                Box(contentAlignment = Alignment.Center) { Text("⌄", fontSize = 20.sp, color = MaterialTheme.colorScheme.onBackground) }
            }
        }
    }
}
