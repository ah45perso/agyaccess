package com.agyaccess.app.presentation.chat.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.agyaccess.app.domain.model.QuotaBucket
import com.agyaccess.app.domain.model.ServerHealthState
import com.agyaccess.app.domain.model.ServerStatus
import com.agyaccess.app.domain.model.SessionRuntimeState
import com.agyaccess.app.presentation.theme.StatusErrorColor
import com.agyaccess.app.presentation.theme.StatusRunningColor
import com.agyaccess.app.presentation.theme.StatusWaitingColor
import java.util.Locale

@Composable
fun PcStatusSheet(
    serverHealth: ServerHealthState,
    serverStatus: ServerStatus?,
    activeSession: SessionRuntimeState?,
    onRefresh: () -> Unit,
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Dns,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column {
                        Text(
                            text = serverStatus?.hostname?.ifBlank { "Serveur Antigravity" }
                                ?: "Serveur Antigravity",
                            style = MaterialTheme.typography.titleMedium
                        )
                        val healthLabel = when (serverHealth) {
                            is ServerHealthState.Online ->
                                "En ligne · ${serverHealth.latencyMs} ms · bridge v${serverHealth.version.ifBlank { serverStatus?.bridgeVersion ?: "?" }}"
                            is ServerHealthState.Offline -> "Hors ligne · ${serverHealth.reason}"
                            ServerHealthState.Checking -> "Vérification…"
                            ServerHealthState.Unknown -> "État inconnu"
                        }
                        Text(
                            text = healthLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = when (serverHealth) {
                                is ServerHealthState.Online -> StatusRunningColor
                                is ServerHealthState.Offline -> StatusErrorColor
                                else -> MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                    }
                }
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Actualiser")
                }
            }

            if (serverStatus != null) {
                // Carte environnement PC
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Memory,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = "Modèle par défaut : ${serverStatus.defaultModel}",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.FolderOpen,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.secondary
                            )
                            Text(
                                text = activeSession?.session?.cwd ?: serverStatus.cwd,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Speed,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                                tint = MaterialTheme.colorScheme.secondary
                            )
                            Text(
                                text = "Sessions : ${serverStatus.sessionsCount} (${serverStatus.runningSessionsCount} active(s)) · Uptime ${formatDurationShort(serverStatus.uptimeSeconds)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                // Quotas PC (identiques à agy-statusline.py)
                val quotas = serverStatus.quotas
                val hasQuotas = quotas.gemini5h != null ||
                    quotas.geminiWeekly != null ||
                    quotas.claude5h != null ||
                    quotas.claudeWeekly != null
                if (hasQuotas) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "Quotas compte Antigravity",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        quotas.gemini5h?.let { QuotaBarRow("Gemini 5h", it) }
                        quotas.geminiWeekly?.let { QuotaBarRow("Gemini 7 jours", it) }
                        quotas.claude5h?.let { QuotaBarRow("Claude 5h", it) }
                        quotas.claudeWeekly?.let { QuotaBarRow("Claude 7 jours", it) }
                    }
                }

                // Routage multi-modèles configuré sur le PC
                if (serverStatus.routerModels.isNotEmpty()) {
                    HorizontalDivider()
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Routage multi-modèles PC",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        listOf("level1" to "N1 Lite", "level2" to "N2 Standard", "level3" to "N3 Pro", "level4" to "N4 Expert")
                            .forEach { (key, label) ->
                                val model = serverStatus.routerModels[key]
                                if (!model.isNullOrBlank()) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text(
                                            text = label,
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Text(
                                            text = model,
                                            style = MaterialTheme.typography.bodySmall,
                                            fontWeight = FontWeight.Medium
                                        )
                                    }
                                }
                            }
                    }
                }
            }

            // Statistiques de la session active
            val sessionUsage = activeSession?.session?.totalUsage
            if (activeSession != null && sessionUsage != null && sessionUsage.hasAnyTokens) {
                HorizontalDivider()
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = "Consommation session active",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Text(
                        text = buildString {
                            append("Total : ${formatTokensCompact(sessionUsage.totalTokens)}")
                            append(" · Entrée : ${formatTokensCompact(sessionUsage.inputTokens)}")
                            append(" · Sortie : ${formatTokensCompact(sessionUsage.outputTokens)}")
                            if (sessionUsage.thinkingTokens > 0) {
                                append(" · Réflexion : ${formatTokensCompact(sessionUsage.thinkingTokens)}")
                            }
                            if (sessionUsage.cacheReadTokens > 0) {
                                append(" · Cache : ${formatTokensCompact(sessionUsage.cacheReadTokens)}")
                            }
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
        }
    }
}

@Composable
private fun QuotaBarRow(label: String, bucket: QuotaBucket) {
    val pct = bucket.remainingPct.coerceIn(0.0, 100.0)
    val barColor = quotaColorForRemaining(pct)
    val resetLabel = if (bucket.resetInSeconds > 0) {
        "↻ ${formatDurationShort(bucket.resetInSeconds)}"
    } else {
        ""
    }

    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(8.dp)
                        .clip(CircleShape)
                        .background(barColor)
                )
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.Medium
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (resetLabel.isNotEmpty()) {
                    Text(
                        text = resetLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    text = String.format(Locale.US, "%.0f%%", pct),
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    ),
                    color = barColor
                )
            }
        }
        LinearProgressIndicator(
            progress = { (pct / 100.0).toFloat() },
            color = barColor,
            trackColor = MaterialTheme.colorScheme.surfaceVariant,
            modifier = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(4.dp))
        )
    }
}

fun quotaColorForRemaining(remainingPct: Double): Color = when {
    remainingPct > 50.0 -> StatusRunningColor
    remainingPct > 20.0 -> StatusWaitingColor
    else -> StatusErrorColor
}

fun formatShortModelName(name: String?): String {
    if (name.isNullOrBlank()) return "Serveur"
    return name
        .replace("Gemini ", "Gem ")
        .replace("Claude ", "")
        .replace(" (Low)", " L")
        .replace(" (Medium)", " M")
        .replace(" (High)", " H")
        .replace(" (XHigh)", " XH")
}

fun formatTokensCompact(count: Int): String = when {
    count >= 1_000_000 -> String.format(Locale.US, "%.2fM", count / 1_000_000.0)
    count >= 1_000 -> String.format(Locale.US, "%.1fk", count / 1_000.0)
    else -> count.toString()
}

fun formatDurationShort(seconds: Int): String {
    if (seconds <= 0) return "0s"
    val days = seconds / 86400
    val hours = (seconds % 86400) / 3600
    val mins = (seconds % 3600) / 60
    val secs = seconds % 60
    return when {
        days > 0 -> "${days}j${hours}h"
        hours > 0 -> "${hours}h${String.format(Locale.US, "%02d", mins)}"
        mins > 0 -> "${mins}m"
        else -> "${secs}s"
    }
}

fun formatSecondsDecimal(seconds: Double): String = when {
    seconds < 1.0 -> String.format(Locale.US, "%.2fs", seconds)
    seconds < 60.0 -> String.format(Locale.US, "%.1fs", seconds)
    else -> {
        val m = (seconds / 60).toInt()
        val s = (seconds % 60).toInt()
        "${m}m${String.format(Locale.US, "%02d", s)}s"
    }
}
