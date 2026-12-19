package com.agyaccess.app.presentation.chat.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Build
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material.icons.rounded.Terminal
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.agyaccess.app.domain.model.ChatMessage
import com.agyaccess.app.domain.model.ToolCallStatus
import com.agyaccess.app.presentation.theme.CodeBorderColor
import com.agyaccess.app.presentation.theme.CodeSurfaceColor
import com.agyaccess.app.presentation.theme.StatusErrorColor
import com.agyaccess.app.presentation.theme.StatusRunningColor
import kotlinx.coroutines.delay

@Composable
fun MessageBubble(
    message: ChatMessage,
    onRetryError: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    when (message) {
        is ChatMessage.User -> UserMessageBubble(message, modifier)
        is ChatMessage.Assistant -> AssistantMessageBubble(message, modifier)
        is ChatMessage.ToolCall -> ToolCallBubble(message, modifier)
        is ChatMessage.SystemError -> SystemErrorBubble(message, onRetryError, modifier)
    }
}

@Composable
private fun UserMessageBubble(
    message: ChatMessage.User,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.CenterEnd
    ) {
        Surface(
            modifier = Modifier.widthIn(max = 330.dp),
            shape = RoundedCornerShape(
                topStart = 18.dp,
                topEnd = 18.dp,
                bottomStart = 18.dp,
                bottomEnd = 4.dp
            ),
            color = MaterialTheme.colorScheme.primaryContainer
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                Text(
                    text = message.content,
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
                val badgeParts = buildList {
                    message.mode?.takeIf { it.isNotBlank() && it != "auto" }?.let { add("Mode : $it") }
                    message.modelOverride?.takeIf { it.isNotBlank() }?.let { add(formatShortModelName(it)) }
                }
                if (badgeParts.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = badgeParts.joinToString(" · "),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.72f)
                    )
                }
            }
        }
    }
}

@Composable
private fun AssistantMessageBubble(
    message: ChatMessage.Assistant,
    modifier: Modifier = Modifier
) {
    val clipboard = LocalClipboardManager.current
    var copied by remember(message.id) { mutableStateOf(false) }

    LaunchedEffect(copied) {
        if (copied) {
            delay(1_800L)
            copied = false
        }
    }

    val infiniteTransition = rememberInfiniteTransition(label = "streamCursor")
    val cursorAlpha by infiniteTransition.animateFloat(
        initialValue = 0.2f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 550),
            repeatMode = RepeatMode.Reverse
        ),
        label = "cursorAlpha"
    )

    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 4.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = Icons.Rounded.SmartToy,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(16.dp)
                )
                Text(
                    text = "Antigravity",
                    style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.primary
                )
                if (!message.modelName.isNullOrBlank()) {
                    Text(
                        text = "· ${formatShortModelName(message.modelName)}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                if (message.isStreaming) {
                    Text(
                        text = "● live",
                        style = MaterialTheme.typography.labelSmall,
                        color = StatusRunningColor,
                        modifier = Modifier.alpha(cursorAlpha)
                    )
                } else if (message.wasCancelled) {
                    Text(
                        text = "· interrompu",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (!message.isStreaming && message.content.isNotBlank()) {
                IconButton(
                    onClick = {
                        clipboard.setText(AnnotatedString(message.content))
                        copied = true
                    },
                    modifier = Modifier.size(26.dp)
                ) {
                    Icon(
                        imageVector = if (copied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                        contentDescription = "Copier la réponse",
                        tint = if (copied) StatusRunningColor else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(15.dp)
                    )
                }
            }
        }

        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(
                topStart = 6.dp,
                topEnd = 18.dp,
                bottomStart = 18.dp,
                bottomEnd = 18.dp
            ),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
        ) {
            Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)) {
                if (message.content.isEmpty() && message.isStreaming) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp
                        )
                        Text(
                            text = "Antigravity réfléchit…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                } else {
                    MarkdownText(
                        markdown = message.content,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                // Pied de carte PC : durée, tokens totaux, thinking, cache
                if (!message.isStreaming) {
                    val footerParts = buildList {
                        message.durationSeconds?.takeIf { it > 0.0 }?.let {
                            add(formatSecondsDecimal(it))
                        }
                        message.usage?.takeIf { it.hasAnyTokens }?.let { u ->
                            val total = if (u.totalTokens > 0) u.totalTokens else u.inputTokens + u.outputTokens
                            add("${formatTokensCompact(total)} tok")
                            if (u.thinkingTokens > 0) {
                                add("think ${formatTokensCompact(u.thinkingTokens)}")
                            }
                            if (u.cacheReadTokens > 0) {
                                add("cache ${formatTokensCompact(u.cacheReadTokens)}")
                            }
                        }
                    }
                    if (footerParts.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = footerParts.joinToString(" · "),
                            style = MaterialTheme.typography.labelSmall.copy(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 11.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolCallBubble(
    message: ChatMessage.ToolCall,
    modifier: Modifier = Modifier
) {
    val clipboard = LocalClipboardManager.current
    var expanded by remember(message.id) { mutableStateOf(false) }
    var copiedOutput by remember(message.id) { mutableStateOf(false) }
    val hasDetails = !message.argumentsPreview.isNullOrBlank() || !message.outputPreview.isNullOrBlank()

    LaunchedEffect(copiedOutput) {
        if (copiedOutput) {
            delay(1_800L)
            copiedOutput = false
        }
    }

    val borderColor = when (message.status) {
        ToolCallStatus.RUNNING -> MaterialTheme.colorScheme.secondary.copy(alpha = 0.65f)
        ToolCallStatus.FAILED -> StatusErrorColor.copy(alpha = 0.6f)
        ToolCallStatus.SUCCESS -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
    }

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clickable(enabled = hasDetails) { expanded = !expanded },
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
        border = BorderStroke(width = 1.dp, color = borderColor)
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                when (message.status) {
                    ToolCallStatus.RUNNING -> CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.secondary
                    )

                    ToolCallStatus.SUCCESS -> Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = "Succès",
                        tint = StatusRunningColor,
                        modifier = Modifier.size(17.dp)
                    )

                    ToolCallStatus.FAILED -> Icon(
                        imageVector = Icons.Rounded.ErrorOutline,
                        contentDescription = "Échec",
                        tint = StatusErrorColor,
                        modifier = Modifier.size(17.dp)
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                Icon(
                    imageVector = toolIconFor(message.toolName),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(16.dp)
                )

                Spacer(modifier = Modifier.width(6.dp))

                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = message.toolName,
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        message.durationSeconds?.takeIf { it > 0.0 }?.let { dur ->
                            Text(
                                text = formatSecondsDecimal(dur),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 10.sp
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Text(
                        text = message.summary,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = if (expanded) 4 else 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (hasDetails) {
                    Icon(
                        imageVector = if (expanded) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                        contentDescription = "Détails outil",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            AnimatedVisibility(visible = expanded && hasDetails) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (!message.argumentsPreview.isNullOrBlank()) {
                        Text(
                            text = "Paramètres",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = CodeSurfaceColor,
                            border = BorderStroke(1.dp, CodeBorderColor),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = message.argumentsPreview,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .horizontalScroll(rememberScrollState())
                                    .padding(8.dp)
                            )
                        }
                    }
                    if (!message.outputPreview.isNullOrBlank()) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Sortie",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.secondary
                            )
                            IconButton(
                                onClick = {
                                    clipboard.setText(AnnotatedString(message.outputPreview))
                                    copiedOutput = true
                                },
                                modifier = Modifier.size(24.dp)
                            ) {
                                Icon(
                                    imageVector = if (copiedOutput) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                                    contentDescription = "Copier la sortie",
                                    tint = if (copiedOutput) StatusRunningColor else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(14.dp)
                                )
                            }
                        }
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = CodeSurfaceColor,
                            border = BorderStroke(1.dp, CodeBorderColor),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text(
                                text = message.outputPreview,
                                style = MaterialTheme.typography.bodySmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontSize = 12.sp
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier
                                    .horizontalScroll(rememberScrollState())
                                    .padding(8.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun toolIconFor(toolName: String): ImageVector = when {
    toolName.contains("command", ignoreCase = true) ||
        toolName.contains("bash", ignoreCase = true) ||
        toolName.contains("shell", ignoreCase = true) -> Icons.Rounded.Terminal
    toolName.contains("read", ignoreCase = true) ||
        toolName.contains("view", ignoreCase = true) ||
        toolName.contains("list", ignoreCase = true) -> Icons.Rounded.Description
    toolName.contains("write", ignoreCase = true) ||
        toolName.contains("edit", ignoreCase = true) ||
        toolName.contains("replace", ignoreCase = true) -> Icons.Rounded.EditNote
    toolName.contains("search", ignoreCase = true) ||
        toolName.contains("grep", ignoreCase = true) ||
        toolName.contains("find", ignoreCase = true) -> Icons.Rounded.Search
    toolName.contains("subagent", ignoreCase = true) ||
        toolName.contains("workflow", ignoreCase = true) -> Icons.Rounded.Hub
    else -> Icons.Rounded.Build
}

@Composable
private fun SystemErrorBubble(
    message: ChatMessage.SystemError,
    onRetryError: (() -> Unit)?,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.5f))
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.ErrorOutline,
                    contentDescription = "Erreur",
                    tint = MaterialTheme.colorScheme.error
                )
                Column(modifier = Modifier.weight(1f)) {
                    if (!message.code.isNullOrBlank()) {
                        Text(
                            text = message.code,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    Text(
                        text = message.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                }
            }
            if (message.recoverable && onRetryError != null) {
                OutlinedButton(
                    onClick = onRetryError,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Refresh,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Réessayer")
                }
            }
        }
    }
}
