package com.garickbox.deepapk

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun MarkdownMessageContent(
    content: String,
    textColor: Color,
    isDark: Boolean,
    fontSizeSp: Int = 15,
    onCopyCode: (lang: String, code: String) -> Unit,
    onCopyTermux: (lang: String, code: String) -> Unit,
    onCopyTable: (text: String, toast: String) -> Unit = { _, _ -> },
    onOpenHtml: (code: String) -> Unit = {}
) {
    val blocks = remember(content) { parseMarkdownBlocksCached(content) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        blocks.forEach { block ->
            RenderMdBlock(block, textColor, isDark, fontSizeSp, onCopyCode, onCopyTermux, onCopyTable, onOpenHtml)
        }
    }
}

@Composable
fun RenderMdBlock(
    block: MdBlock,
    textColor: Color,
    isDark: Boolean,
    fontSizeSp: Int = 15,
    onCopyCode: (lang: String, code: String) -> Unit,
    onCopyTermux: (lang: String, code: String) -> Unit,
    onCopyTable: (text: String, toast: String) -> Unit = { _, _ -> },
    onOpenHtml: (code: String) -> Unit = {}
) {
    val linkColor = if (isDark) Color(0xFF7FA2FF) else DeepSeekBlue
    val inlineCodeBg = if (isDark) Color(0xFF282C34) else Color(0xFFECEFF4)
    val quoteBarColor = if (isDark) Color(0xFF3E4554) else Color(0xFFD0D5DD)
    val codeBg = if (isDark) Color(0xFF1A1C22) else Color(0xFFF7F8FA)
    val codeBorder = if (isDark) Color(0xFF2D3139) else Color(0xFFE6E8EE)
    val codeHeaderDivider = if (isDark) Color(0xFF2A2E37) else Color(0xFFEAECF0)
    val codeHeaderText = if (isDark) Color(0xFF9AA0A6) else Color(0xFF6B7280)

    when (block) {
        is MdBlock.Divider -> {
            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp), color = textColor.copy(alpha = 0.12f))
        }
        is MdBlock.Heading -> {
            val delta = when (block.level) { 1 -> 4; 2 -> 3; 3 -> 2; else -> 1 }
            val size = (fontSizeSp + delta).sp
            val styled = remember(block.text, isDark) { buildCleanInlineString(block.text, linkColor, inlineCodeBg) }
            Text(text = styled, fontSize = size, fontWeight = FontWeight.Bold, color = textColor, lineHeight = (size.value + 5).sp)
        }
        is MdBlock.Quote -> {
            val styled = remember(block.text, isDark) { buildCleanInlineString(block.text, linkColor, inlineCodeBg) }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .drawBehind {
                        drawLine(quoteBarColor, Offset(0f, 0f), Offset(0f, size.height), 2.5.dp.toPx())
                    }
                    .padding(start = 10.dp, top = 2.dp, bottom = 2.dp)
            ) {
                Text(text = styled, fontSize = (fontSizeSp - 1).sp, color = textColor.copy(alpha = 0.8f), lineHeight = (fontSizeSp + 5).sp)
            }
        }
        is MdBlock.Bullet -> {
            val styled = remember(block.text, isDark) { buildCleanInlineString(block.text, linkColor, inlineCodeBg) }
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
                Text(block.marker, fontSize = fontSizeSp.sp, fontWeight = FontWeight.SemiBold, color = textColor.copy(alpha = 0.8f), modifier = Modifier.padding(start = 4.dp, end = 8.dp))
                Text(styled, fontSize = fontSizeSp.sp, color = textColor, lineHeight = (fontSizeSp + 7).sp, modifier = Modifier.weight(1f))
            }
        }
        is MdBlock.Paragraph -> {
            val styled = remember(block.text, isDark) { buildCleanInlineString(block.text, linkColor, inlineCodeBg) }
            Text(text = styled, fontSize = fontSizeSp.sp, color = textColor, lineHeight = (fontSizeSp + 7).sp)
        }
        is MdBlock.Table -> RenderTableBlock(block, textColor, isDark, fontSizeSp, linkColor, inlineCodeBg, codeBg, codeBorder, codeHeaderDivider, codeHeaderText, onCopyTable)
        is MdBlock.Code -> RenderCodeBlock(block, isDark, fontSizeSp, codeBg, codeBorder, codeHeaderDivider, codeHeaderText, onCopyCode, onCopyTermux, onOpenHtml)
    }
}

@Composable
private fun RenderTableBlock(
    block: MdBlock.Table,
    textColor: Color,
    isDark: Boolean,
    fontSizeSp: Int,
    linkColor: Color,
    inlineCodeBg: Color,
    codeBg: Color,
    codeBorder: Color,
    codeHeaderDivider: Color,
    codeHeaderText: Color,
    onCopyTable: (text: String, toast: String) -> Unit
) {
    val cols = maxOf(block.headers.size, block.rows.maxOfOrNull { it.size } ?: 0).coerceAtLeast(1)
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .border(1.dp, codeBorder, RoundedCornerShape(12.dp))
            .background(codeBg)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Таблица", fontSize = 11.5.sp, color = codeHeaderText, modifier = Modifier.weight(1f))
            Text(
                "❐ Excel (TSV)", fontSize = 11.5.sp, color = DeepSeekBlue,
                modifier = Modifier.clickable {
                    val tsv = (listOf(block.headers) + block.rows).joinToString("\n") { it.joinToString("\t") }
                    onCopyTable(tsv, "Таблица скопирована (TSV)")
                }.padding(horizontal = 8.dp, vertical = 2.dp)
            )
            Text(
                "❐ MD", fontSize = 11.5.sp, color = codeHeaderText,
                modifier = Modifier.clickable { onCopyTable(block.rawMd, "Таблица скопирована (MD)") }
                    .padding(start = 4.dp, top = 2.dp, bottom = 2.dp)
            )
        }
        HorizontalDivider(color = codeHeaderDivider)
        Column(Modifier.horizontalScroll(rememberScrollState())) {
            Row(Modifier.background(if (isDark) Color(0xFF23262E) else Color(0xFFECEEF3))) {
                for (c in 0 until cols) {
                    Text(
                        text = buildCleanInlineString(block.headers.getOrElse(c) { "" }, linkColor, inlineCodeBg),
                        fontSize = (fontSizeSp - 2).coerceAtLeast(11).sp,
                        fontWeight = FontWeight.SemiBold,
                        color = textColor,
                        modifier = Modifier.width(140.dp).padding(horizontal = 10.dp, vertical = 8.dp)
                    )
                }
            }
            block.rows.forEachIndexed { rIdx, row ->
                HorizontalDivider(color = codeHeaderDivider)
                Row(
                    Modifier.background(
                        if (rIdx % 2 == 1) (if (isDark) Color(0xFF1F2229) else Color(0xFFF3F4F7)) else Color.Transparent
                    )
                ) {
                    for (c in 0 until cols) {
                        Text(
                            text = buildCleanInlineString(row.getOrElse(c) { "" }, linkColor, inlineCodeBg),
                            fontSize = (fontSizeSp - 2).coerceAtLeast(11).sp,
                            color = textColor,
                            modifier = Modifier.width(140.dp).padding(horizontal = 10.dp, vertical = 7.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun RenderCodeBlock(
    block: MdBlock.Code,
    isDark: Boolean,
    fontSizeSp: Int,
    codeBg: Color,
    codeBorder: Color,
    codeHeaderDivider: Color,
    codeHeaderText: Color,
    onCopyCode: (lang: String, code: String) -> Unit,
    onCopyTermux: (lang: String, code: String) -> Unit,
    onOpenHtml: (code: String) -> Unit
) {
    val totalLines = remember(block.code) { block.code.count { it == '\n' } + 1 }
    val isHuge = totalLines > 28 || block.code.length > 3500
    var codeExpanded by remember(block.code.hashCode(), block.code.length) { mutableStateOf(false) }
    val shownCode = remember(block.code, isHuge, codeExpanded) {
        if (!isHuge || codeExpanded) block.code else block.code.lineSequence().take(24).joinToString("\n")
    }
    val highlighted = remember(shownCode, isDark) {
        if (shownCode.length > 12000) AnnotatedString(shownCode) else highlightCode(shownCode, isDark)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .border(1.dp, codeBorder, RoundedCornerShape(14.dp))
            .background(codeBg)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(block.lang.ifBlank { "code" }, fontSize = 12.sp, color = codeHeaderText, modifier = Modifier.weight(1f))
            val langLow = block.lang.trim().lowercase()
            if (langLow in setOf("html", "htm", "svg")) {
                Text(
                    "🌐 Открыть", fontSize = 12.sp, color = DeepSeekBlue, fontWeight = FontWeight.Medium,
                    modifier = Modifier.clickable { onOpenHtml(block.code) }.padding(horizontal = 8.dp, vertical = 2.dp)
                )
            } else if (TermuxBridge.isRunnableCodeBlock(block.lang, block.code)) {
                Text(
                    "▶ Termux", fontSize = 12.sp, color = DeepSeekBlue, fontWeight = FontWeight.Medium,
                    modifier = Modifier.clickable { onCopyTermux(block.lang, block.code) }.padding(horizontal = 8.dp, vertical = 2.dp)
                )
            }
            Text(
                "❐ Копировать", fontSize = 12.sp, color = codeHeaderText,
                modifier = Modifier.clickable { onCopyCode(block.lang, block.code) }.padding(start = 6.dp, top = 2.dp, bottom = 2.dp)
            )
        }
        HorizontalDivider(color = codeHeaderDivider, thickness = 1.dp)
        Text(
            text = highlighted,
            fontSize = (fontSizeSp - 2.5f).coerceAtLeast(11f).sp,
            lineHeight = (fontSizeSp + 3.5f).sp,
            fontFamily = FontFamily.Monospace,
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(12.dp)
        )
        if (isHuge) {
            HorizontalDivider(color = codeHeaderDivider)
            Text(
                text = if (codeExpanded) "▲ Свернуть ($totalLines стр.)" else "▼ Показать весь код (ещё ${(totalLines - 24).coerceAtLeast(1)} стр.)",
                fontSize = 12.sp, fontWeight = FontWeight.Medium, color = DeepSeekBlue,
                modifier = Modifier.fillMaxWidth().clickable { codeExpanded = !codeExpanded }.padding(horizontal = 12.dp, vertical = 8.dp)
            )
        }
    }
}
