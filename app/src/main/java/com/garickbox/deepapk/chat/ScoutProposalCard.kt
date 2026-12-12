package com.garickbox.deepapk

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.garickbox.deepapk.scout.ScoutProposal

@Composable
internal fun ScoutProposalCard(
    proposal: ScoutProposal,
    isDark: Boolean,
    onAcceptForProject: (ScoutProposal) -> Unit,
    onAcceptNewProject: (ScoutProposal) -> Unit,
    onReject: (ScoutProposal) -> Unit
) {
    val ctx = LocalContext.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surface,
        border = BorderStroke(1.dp, DeepSeekBlue.copy(alpha = if (isDark) 0.55f else 0.4f)),
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
    ) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "🧭 ${proposal.title}",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = DeepSeekBlue,
                    modifier = Modifier.weight(1f)
                )
                if (proposal.stars.isNotBlank()) {
                    Text("★ ${proposal.stars}", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (proposal.repo.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    proposal.repo,
                    fontSize = 11.5.sp,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(proposal.body, fontSize = 13.sp, lineHeight = 18.sp)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(
                    onClick = { onAcceptForProject(proposal) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(10.dp)
                ) { Text("✅ Взять в план", fontSize = 11.5.sp) }
                OutlinedButton(
                    onClick = { onAcceptNewProject(proposal) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(10.dp)
                ) { Text("🆕 Новый проект", fontSize = 11.5.sp) }
                TextButton(
                    onClick = { onReject(proposal) },
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 4.dp)
                ) { Text("❌", fontSize = 12.sp) }
            }
            if (proposal.url.isNotBlank()) {
                TextButton(
                    onClick = { copyPlain(ctx, proposal.url, "Ссылка GitHub скопирована") },
                    contentPadding = PaddingValues(horizontal = 0.dp, vertical = 0.dp)
                ) { Text("❐ ${proposal.url}", fontSize = 11.sp) }
            }
        }
    }
}
