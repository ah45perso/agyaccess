package com.agyaccess.app.presentation.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AddComment
import androidx.compose.material.icons.rounded.ArrowDownward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.SmartToy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.agyaccess.app.domain.model.ChatMessage
import com.agyaccess.app.domain.model.ConnectionState
import com.agyaccess.app.domain.model.NasConfig
import com.agyaccess.app.domain.model.ServerHealthState
import com.agyaccess.app.domain.model.ServerStatus
import com.agyaccess.app.domain.model.Session
import com.agyaccess.app.domain.model.SessionRuntimeState
import com.agyaccess.app.presentation.chat.components.MessageBubble
import com.agyaccess.app.presentation.chat.components.PcStatusSheet
import com.agyaccess.app.presentation.chat.components.PromptInputBar
import com.agyaccess.app.presentation.chat.components.SessionDrawerContent
import com.agyaccess.app.presentation.chat.components.formatShortModelName
import com.agyaccess.app.presentation.chat.components.quotaColorForRemaining
import com.agyaccess.app.presentation.lock.BiometricLockScreen
import com.agyaccess.app.presentation.settings.SettingsDialog
import com.agyaccess.app.presentation.theme.StatusErrorColor
import com.agyaccess.app.presentation.theme.StatusRunningColor
import com.agyaccess.app.presentation.theme.StatusWaitingColor
import kotlinx.coroutines.launch
import java.util.Locale

private val QUICK_PROMPTS = listOf(
    "État du serveur et Docker",
    "Dernier rapport de maintenance",
    "Espace disque & températures"
)

@Composable
fun ChatScreen(
    uiState: ChatUiState,
    snackbarHostState: SnackbarHostState,
    onIntent: (ChatIntent) -> Unit
) {
    if (uiState.isAppLocked) {
        BiometricLockScreen(
            onRequestUnlock = { onIntent(ChatIntent.RequestAppUnlock) }
        )
        return
    }

    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val coroutineScope = rememberCoroutineScope()
    val activeSession = uiState.activeSession
    var sessionToDelete by remember { mutableStateOf<String?>(null) }
    var sessionToRename by remember { mutableStateOf<Session?>(null) }
    var renameInput by remember { mutableStateOf("") }

    if (sessionToDelete != null) {
        AlertDialog(
            onDismissRequest = { sessionToDelete = null },
            title = { Text("Supprimer la conversation") },
            text = { Text("Voulez-vous vraiment supprimer définitivement cette conversation du serveur ?") },
            confirmButton = {
                TextButton(
                    onClick = {
                        val id = sessionToDelete ?: return@TextButton
                        onIntent(ChatIntent.DeleteSession(id))
                        sessionToDelete = null
                    }
                ) {
                    Text("Supprimer", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { sessionToDelete = null }) {
                    Text("Annuler")
                }
            }
        )
    }

    if (sessionToRename != null) {
        AlertDialog(
            onDismissRequest = { sessionToRename = null },
            title = { Text("Renommer la conversation") },
            text = {
                OutlinedTextField(
                    value = renameInput,
                    onValueChange = { renameInput = it },
                    label = { Text("Titre") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(
                    enabled = renameInput.isNotBlank(),
                    onClick = {
                        val target = sessionToRename ?: return@TextButton
                        onIntent(ChatIntent.RenameSession(target.sessionId, renameInput))
                        sessionToRename = null
                    }
                ) {
                    Text("Enregistrer")
                }
            },
            dismissButton = {
                TextButton(onClick = { sessionToRename = null }) {
                    Text("Annuler")
                }
            }
        )
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            SessionDrawerContent(
                activeSessions = uiState.activeSessions,
                archivedSessions = uiState.archivedSessions,
                selectedSessionId = uiState.selectedSessionId,
                nasHostDisplay = uiState.nasConfig.extractHost().orEmpty(),
                serverHealth = uiState.serverHealth,
                serverStatus = uiState.serverStatus,
                isRefreshing = uiState.isRefreshingSessions,
                isCreatingSession = uiState.isCreatingSession,
                onCreateSession = {
                    onIntent(ChatIntent.CreateNewSession)
                    coroutineScope.launch { drawerState.close() }
                },
                onSelectSession = { sessionId ->
                    onIntent(ChatIntent.SelectSession(sessionId))
                    coroutineScope.launch { drawerState.close() }
                },
                onRenameSession = { session ->
                    renameInput = session.title
                    sessionToRename = session
                    coroutineScope.launch { drawerState.close() }
                },
                onToggleArchive = { onIntent(ChatIntent.ToggleArchiveSession(it)) },
                onDeleteSession = { sessionId ->
                    sessionToDelete = sessionId
                    coroutineScope.launch { drawerState.close() }
                },
                onRefresh = { onIntent(ChatIntent.RefreshAll) },
                onOpenStatusSheet = {
                    coroutineScope.launch { drawerState.close() }
                    onIntent(ChatIntent.OpenStatusSheet)
                },
                onOpenSettings = {
                    coroutineScope.launch { drawerState.close() }
                    onIntent(ChatIntent.OpenSettings)
                },
                onLockApp = {
                    coroutineScope.launch { drawerState.close() }
                    onIntent(ChatIntent.LockAppNow)
                }
            )
        }
    ) {
        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            topBar = {
                ChatTopBar(
                    activeSession = activeSession,
                    serverHealth = uiState.serverHealth,
                    serverStatus = uiState.serverStatus,
                    effectiveModelLabel = uiState.effectiveModelLabel,
                    runningBackgroundCount = uiState.runningBackgroundCount,
                    onOpenDrawer = { coroutineScope.launch { drawerState.open() } },
                    onOpenStatusSheet = { onIntent(ChatIntent.OpenStatusSheet) },
                    onCreateSession = { onIntent(ChatIntent.CreateNewSession) },
                    onOpenSettings = { onIntent(ChatIntent.OpenSettings) }
                )
            },
            bottomBar = {
                PromptInputBar(
                    draft = uiState.currentDraft,
                    isRunning = activeSession?.isRunning == true,
                    selectedMode = uiState.selectedMode,
                    selectedModel = uiState.selectedModel,
                    defaultServerModel = uiState.serverStatus?.defaultModel,
                    availableModels = uiState.serverStatus?.availableModels.orEmpty(),
                    biometricSensitiveGuardEnabled = uiState.nasConfig.requireBiometricForSensitivePrompts,
                    onDraftChange = { onIntent(ChatIntent.UpdateDraft(it)) },
                    onModeSelect = { onIntent(ChatIntent.SelectMode(it)) },
                    onModelSelect = { onIntent(ChatIntent.SelectModel(it)) },
                    onSend = { onIntent(ChatIntent.SubmitPrompt) },
                    onCancel = { onIntent(ChatIntent.CancelActiveSession) }
                )
            }
        ) { innerPadding ->
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                // Bandeau de statut temps réel (réflexion, appel d'outil, reconnexion SSE)
                LiveStatusStrip(activeSession = activeSession)

                // Bandeau d'erreur global (réseau / serveur / TLS) avec action Reconnecter
                AnimatedVisibility(visible = !uiState.errorBanner.isNullOrBlank()) {
                    ErrorBanner(
                        message = uiState.errorBanner.orEmpty(),
                        onReconnect = { onIntent(ChatIntent.RefreshAll) },
                        onDismiss = { onIntent(ChatIntent.DismissError) }
                    )
                }

                // Corps de conversation ou écran d'accueil chat direct
                if (!uiState.nasConfig.isConfigured) {
                    UnconfiguredNasPlaceholder(
                        onQuickConnect = {
                            onIntent(ChatIntent.SaveSettings(NasConfig()))
                            onIntent(ChatIntent.RefreshAll)
                        },
                        onOpenSettings = { onIntent(ChatIntent.OpenSettings) }
                    )
                } else if (activeSession != null && activeSession.isLoadingHistory && activeSession.messages.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(28.dp))
                            Text(
                                text = "Chargement de l'historique…",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else if (activeSession == null || activeSession.messages.isEmpty()) {
                    EmptyConversationPlaceholder(
                        sessionTitle = activeSession?.session?.title,
                        serverStatus = uiState.serverStatus,
                        serverHealth = uiState.serverHealth,
                        backgroundRunningCount = uiState.runningBackgroundCount,
                        onQuickPrompt = { onIntent(ChatIntent.SubmitQuickPrompt(it)) },
                        modifier = Modifier.weight(1f)
                    )
                } else {
                    MessagesList(
                        sessionState = activeSession,
                        onRetryError = { onIntent(ChatIntent.RetryLastPrompt) },
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }
    }

    if (uiState.isStatusSheetOpen) {
        PcStatusSheet(
            serverHealth = uiState.serverHealth,
            serverStatus = uiState.serverStatus,
            activeSession = activeSession,
            onRefresh = { onIntent(ChatIntent.RefreshAll) },
            onDismiss = { onIntent(ChatIntent.CloseStatusSheet) }
        )
    }

    if (uiState.isSettingsOpen) {
        SettingsDialog(
            initialConfig = uiState.nasConfig,
            isTestingConnection = uiState.isTestingConnection,
            connectionTestMessage = uiState.connectionTestMessage,
            onTestConnection = { onIntent(ChatIntent.TestConnection) },
            onDismiss = { onIntent(ChatIntent.CloseSettings) },
            onSave = { onIntent(ChatIntent.SaveSettings(it)) },
            onClearSecrets = { onIntent(ChatIntent.ClearSecrets) }
        )
    }
}

@Composable
private fun ChatTopBar(
    activeSession: SessionRuntimeState?,
    serverHealth: ServerHealthState,
    serverStatus: ServerStatus?,
    effectiveModelLabel: String,
    runningBackgroundCount: Int,
    onOpenDrawer: () -> Unit,
    onOpenStatusSheet: () -> Unit,
    onCreateSession: () -> Unit,
    onOpenSettings: () -> Unit
) {
    val gem5h = serverStatus?.quotas?.gemini5h

    TopAppBar(
        navigationIcon = {
            IconButton(onClick = onOpenDrawer) {
                if (runningBackgroundCount > 0) {
                    BadgedBox(
                        badge = {
                            Badge { Text(runningBackgroundCount.toString()) }
                        }
                    ) {
                        Icon(Icons.Rounded.Menu, contentDescription = "Ouvrir les conversations")
                    }
                } else {
                    Icon(Icons.Rounded.Menu, contentDescription = "Ouvrir les conversations")
                }
            }
        },
        title = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenStatusSheet)
            ) {
                Text(
                    text = activeSession?.session?.title ?: "Antigravity",
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.titleMedium
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val dotColor = when {
                        activeSession?.connectionState == ConnectionState.RECONNECTING -> StatusWaitingColor
                        serverHealth is ServerHealthState.Offline -> StatusErrorColor
                        activeSession?.isRunning == true || serverHealth is ServerHealthState.Online -> StatusRunningColor
                        else -> StatusWaitingColor
                    }
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(dotColor)
                    )
                    val subtitle = when {
                        activeSession?.connectionState == ConnectionState.RECONNECTING ->
                            "Reconnexion (${activeSession.reconnectAttempt})…"
                        activeSession?.connectionState == ConnectionState.CONNECTING ->
                            "Connexion SSE…"
                        serverHealth is ServerHealthState.Offline ->
                            "Hors ligne"
                        activeSession?.isRunning == true ->
                            "En direct · ${formatShortModelName(effectiveModelLabel)}"
                        else -> buildString {
                            append(formatShortModelName(effectiveModelLabel))
                            if (serverHealth is ServerHealthState.Online) {
                                append(" · ${serverHealth.latencyMs}ms")
                            }
                        }
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        },
        actions = {
            if (gem5h != null) {
                val color = quotaColorForRemaining(gem5h.remainingPct)
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = color.copy(alpha = 0.16f),
                    modifier = Modifier
                        .padding(end = 2.dp)
                        .clickable(onClick = onOpenStatusSheet)
                ) {
                    Text(
                        text = String.format(Locale.US, "%.0f%%", gem5h.remainingPct),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        ),
                        color = color,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
            }
            IconButton(onClick = onCreateSession) {
                Icon(Icons.Rounded.AddComment, contentDescription = "Nouveau chat")
            }
            IconButton(onClick = onOpenSettings) {
                Icon(Icons.Rounded.Settings, contentDescription = "Paramètres")
            }
        }
    )
}

@Composable
private fun LiveStatusStrip(activeSession: SessionRuntimeState?) {
    val bannerText = activeSession?.liveStatusBanner
    val isRunning = activeSession?.isRunning == true
    val isReconnecting = activeSession?.connectionState == ConnectionState.RECONNECTING

    AnimatedVisibility(visible = isRunning || isReconnecting || !bannerText.isNullOrBlank()) {
        Column(modifier = Modifier.fillMaxWidth()) {
            if (isRunning || isReconnecting) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = if (isReconnecting) StatusWaitingColor else MaterialTheme.colorScheme.primary
                )
            }
            if (!bannerText.isNullOrBlank()) {
                Surface(
                    color = if (isReconnecting) {
                        StatusWaitingColor.copy(alpha = 0.18f)
                    } else {
                        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = bannerText,
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun ErrorBanner(
    message: String,
    onReconnect: () -> Unit,
    onDismiss: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.errorContainer)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onErrorContainer,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        TextButton(onClick = onReconnect) {
            Icon(
                imageVector = Icons.Rounded.Refresh,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = "Reconnecter",
                color = MaterialTheme.colorScheme.onErrorContainer,
                style = MaterialTheme.typography.labelMedium
            )
        }
        IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
            Icon(
                imageVector = Icons.Rounded.Close,
                contentDescription = "Fermer l'alerte",
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(16.dp)
            )
        }
    }
}

@Composable
private fun MessagesList(
    sessionState: SessionRuntimeState,
    onRetryError: () -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    val coroutineScope = rememberCoroutineScope()
    val lastMessageLength = (sessionState.messages.lastOrNull() as? ChatMessage.Assistant)
        ?.content?.length ?: 0

    val isNearBottom by remember {
        derivedStateOf {
            val info = listState.layoutInfo
            val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            info.totalItemsCount == 0 || lastVisible >= info.totalItemsCount - 2
        }
    }

    // Suit automatiquement le streaming tant que l'utilisateur n'a pas scrollé vers le haut
    LaunchedEffect(sessionState.session.sessionId, sessionState.messages.size, lastMessageLength) {
        if (sessionState.messages.isNotEmpty() && isNearBottom) {
            listState.scrollToItem(sessionState.messages.lastIndex)
        }
    }

    Box(modifier = modifier.fillMaxWidth()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            items(
                items = sessionState.messages,
                key = { it.id }
            ) { message ->
                MessageBubble(
                    message = message,
                    onRetryError = if (!sessionState.isRunning) onRetryError else null
                )
            }
        }

        if (!isNearBottom && sessionState.messages.isNotEmpty()) {
            SmallFloatingActionButton(
                onClick = {
                    coroutineScope.launch {
                        listState.animateScrollToItem(sessionState.messages.lastIndex)
                    }
                },
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp)
            ) {
                Icon(
                    imageVector = Icons.Rounded.ArrowDownward,
                    contentDescription = "Aller en bas"
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EmptyConversationPlaceholder(
    sessionTitle: String?,
    serverStatus: ServerStatus?,
    serverHealth: ServerHealthState,
    backgroundRunningCount: Int,
    onQuickPrompt: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(24.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.SmartToy,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(52.dp)
            )
            Text(
                text = sessionTitle?.takeUnless { it.startsWith("Nouvelle") }
                    ?: "Chat direct avec Antigravity",
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center
            )
            val envInfo = buildString {
                if (serverStatus != null) {
                    append(serverStatus.hostname.ifBlank { serverStatus.host })
                    append(" · ")
                    append(serverStatus.cwd)
                } else if (serverHealth is ServerHealthState.Offline) {
                    append("Serveur hors ligne — vérifiez Tailscale")
                } else {
                    append("Streaming temps réel · Outils & télémétrie PC")
                }
            }
            Text(
                text = envInfo,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(4.dp))

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                QUICK_PROMPTS.forEach { suggestion ->
                    AssistChip(
                        onClick = { onQuickPrompt(suggestion) },
                        label = {
                            Text(
                                text = suggestion,
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                    )
                }
            }

            if (backgroundRunningCount > 0) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "$backgroundRunningCount session(s) active(s) en tâche de fond",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.secondary
                )
            }
        }
    }
}

@Composable
private fun UnconfiguredNasPlaceholder(
    onQuickConnect: () -> Unit,
    onOpenSettings: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(32.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Icon(
                imageVector = Icons.Rounded.Security,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(56.dp)
            )
            Text(
                text = "Connexion Tailscale au serveur agy",
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center
            )
            Text(
                text = "Connectez-vous automatiquement en 1 clic grâce à votre réseau privé sécurisé Tailscale.",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Button(
                onClick = onQuickConnect,
                modifier = Modifier.fillMaxWidth(0.85f),
                shape = RoundedCornerShape(12.dp)
            ) {
                Text("Se connecter au serveur")
            }
            TextButton(onClick = onOpenSettings) {
                Text("Options de configuration manuelles")
            }
        }
    }
}
