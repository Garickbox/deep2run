package com.garickbox.deepapk

import com.garickbox.deepapk.harness.HarnessTagRouter
import com.garickbox.deepapk.scout.GitHubScoutParser
import com.garickbox.deepapk.scout.ScoutProposal

internal sealed class ChatFeedItem(val key: String) {
    data class UserBubble(val msgIdx: Int, val msg: Message) : ChatFeedItem("u_${msg.id}")
    data class AssistantReasoning(val msgIdx: Int, val msg: Message) : ChatFeedItem("r_${msg.id}")
    data class AssistantPending(val msgIdx: Int, val msg: Message) : ChatFeedItem("p_${msg.id}")
    data class AssistantBlock(val msgIdx: Int, val msg: Message, val blockIdx: Int, val block: MdBlock) :
        ChatFeedItem("b_${msg.id}_$blockIdx")
    data class AssistantScout(val msgIdx: Int, val msg: Message, val idx: Int, val proposal: ScoutProposal) :
        ChatFeedItem("s_${msg.id}_$idx")
    data class AssistantFooter(val msgIdx: Int, val msg: Message) : ChatFeedItem("f_${msg.id}")
}

internal data class TermuxRunnerState(
    val script: String,
    val interpreter: String,
    val running: Boolean = false,
    val elapsedSec: Int = 0,
    val statusLine: String = "",
    val liveTail: String = "",
    val exitCode: Int? = null,
    val durationSec: Int = 0,
    val resultBody: String = "",
    val jobHandle: TermuxJobHandle? = null
)

internal const val SECTOR_SIZE = 28
internal const val SECTOR_STEP = 20

internal fun buildChatFeedItems(
    messages: List<Message>,
    safeStart: Int,
    safeEnd: Int,
    streaming: Boolean
): List<ChatFeedItem> = buildList {
    for (i in safeStart until safeEnd) {
        val msg = messages[i]
        if (msg.role == "user") {
            add(ChatFeedItem.UserBubble(i, msg))
        } else {
            if (msg.reasoning.isNotBlank()) add(ChatFeedItem.AssistantReasoning(i, msg))
            val proposals = GitHubScoutParser.parseProposals(msg.content)
            val clean = GitHubScoutParser.stripProposals(
                HarnessTagRouter.stripHarnessTags(
                    stripTermuxTags(stripDocReportForMarkdown(msg.content))
                )
            )
            val docRep = extractDocReport(msg.content)
            if (msg.content.isBlank() && streaming && i == messages.size - 1) {
                add(ChatFeedItem.AssistantPending(i, msg))
            } else {
                if (clean.isNotBlank()) {
                    parseMarkdownBlocksCached(clean).forEachIndexed { bIdx, b ->
                        add(ChatFeedItem.AssistantBlock(i, msg, bIdx, b))
                    }
                }
                proposals.forEachIndexed { sIdx, prop ->
                    add(ChatFeedItem.AssistantScout(i, msg, sIdx, prop))
                }
                if (docRep != null && !docRep.isComplete) {
                    add(
                        ChatFeedItem.AssistantBlock(
                            i,
                            msg,
                            9000,
                            MdBlock.Paragraph("📄 Генерирую документ «${docRep.title}» (${msg.content.length} симв.)…")
                        )
                    )
                }
            }
            if ((msg.content.isNotBlank() || msg.reasoning.isNotBlank()) && !(streaming && i == messages.size - 1)) {
                add(ChatFeedItem.AssistantFooter(i, msg))
            }
        }
    }
}

internal fun computeFeedPosForMsg(
    messages: List<Message>,
    sectorStart: Int,
    sectorEnd: Int,
    streaming: Boolean,
    msgIdx: Int
): Int? {
    val s0 = sectorStart.coerceIn(0, messages.size)
    val s1 = sectorEnd.coerceIn(s0, messages.size)
    if (msgIdx !in s0 until s1) return null
    var off = if (s0 > 0) 1 else 0
    for (k in s0 until msgIdx) {
        val pm = messages[k]
        if (pm.role == "user") {
            off += 1
        } else {
            if (pm.reasoning.isNotBlank()) off += 1
            val props = GitHubScoutParser.parseProposals(pm.content)
            val st = GitHubScoutParser.stripProposals(
                HarnessTagRouter.stripHarnessTags(stripTermuxTags(stripDocReportForMarkdown(pm.content)))
            )
            val dr = extractDocReport(pm.content)
            if (pm.content.isBlank() && streaming && k == messages.size - 1) {
                off += 1
            } else {
                if (st.isNotBlank()) off += parseMarkdownBlocksCached(st).size
                off += props.size
                if (dr != null && !dr.isComplete) off += 1
            }
            if (pm.content.isNotBlank() && !(streaming && k == messages.size - 1)) off += 1
        }
    }
    return off
}

internal fun buildUserSendPayload(typed: String, attachments: List<AttachedFile>): String = buildString {
    if (typed.isNotEmpty()) append(typed)
    attachments.forEach { f ->
        if (isNotEmpty()) append("\n\n")
        val ext = if (f.name.startsWith("\uD83D\uDCBB ")) "text" else f.name.substringAfterLast('.', "").lowercase()
        val fence = if (f.content.contains("```")) "````" else "```"
        append("[Файл: ${f.name}]\n$fence$ext\n${f.content}\n$fence")
    }
}
