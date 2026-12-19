package com.agyaccess.app.presentation.chat

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.agyaccess.app.domain.model.ChatMessage
import com.agyaccess.app.domain.model.NasConfig
import com.agyaccess.app.domain.model.ServerHealthState
import com.agyaccess.app.domain.model.SessionStatus
import com.agyaccess.app.domain.repository.AgyRepository
import com.agyaccess.app.domain.repository.SecurityConfigRepository
import com.agyaccess.app.domain.usecase.CancelSessionUseCase
import com.agyaccess.app.domain.usecase.CheckHealthUseCase
import com.agyaccess.app.domain.usecase.CreateSessionUseCase
import com.agyaccess.app.domain.usecase.FetchServerStatusUseCase
import com.agyaccess.app.domain.usecase.LoadSessionDetailUseCase
import com.agyaccess.app.domain.usecase.ObserveSessionsRuntimeUseCase
import com.agyaccess.app.domain.usecase.RefreshSessionsUseCase
import com.agyaccess.app.domain.usecase.RenameSessionUseCase
import com.agyaccess.app.domain.usecase.SendPromptUseCase
import com.agyaccess.app.domain.usecase.ValidatePromptUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class ChatViewModel @Inject constructor(
    private val agyRepository: AgyRepository,
    private val securityConfigRepository: SecurityConfigRepository,
    observeSessionsRuntime: ObserveSessionsRuntimeUseCase,
    private val checkHealthUseCase: CheckHealthUseCase,
    private val fetchServerStatusUseCase: FetchServerStatusUseCase,
    private val refreshSessionsUseCase: RefreshSessionsUseCase,
    private val loadSessionDetailUseCase: LoadSessionDetailUseCase,
    private val createSessionUseCase: CreateSessionUseCase,
    private val renameSessionUseCase: RenameSessionUseCase,
    private val sendPromptUseCase: SendPromptUseCase,
    private val cancelSessionUseCase: CancelSessionUseCase,
    private val validatePromptUseCase: ValidatePromptUseCase
) : ViewModel() {

    private val _uiState = MutableStateFlow(ChatUiState())
    val uiState: StateFlow<ChatUiState> = _uiState.asStateFlow()

    private val _effects = Channel<ChatEffect>(Channel.BUFFERED)
    val effects: Flow<ChatEffect> = _effects.receiveAsFlow()

    private var initialLockEvaluated = false
    private var previousStatuses: Map<String, SessionStatus> = emptyMap()

    init {
        viewModelScope.launch {
            combine(
                observeSessionsRuntime(),
                securityConfigRepository.nasConfigFlow
            ) { runtimeMap, nasConfig ->
                runtimeMap to nasConfig
            }.collect { (runtimeMap, nasConfig) ->
                val sessionsList = runtimeMap.values.toList()
                val shouldLockOnFirstLoad = !initialLockEvaluated &&
                    nasConfig.isConfigured &&
                    nasConfig.requireBiometricOnLaunch

                if (!initialLockEvaluated) {
                    initialLockEvaluated = true
                    if (shouldLockOnFirstLoad) {
                        _effects.trySend(ChatEffect.TriggerAppUnlockBiometric)
                    } else if (nasConfig.isConfigured) {
                        syncEverything(hydrateActive = true)
                    }
                }

                // Détecte la fin d'un tour pour actualiser les quotas PC automatiquement
                val anyTurnJustFinished = sessionsList.any { rt ->
                    val prev = previousStatuses[rt.session.sessionId]
                    (prev == SessionStatus.RUNNING || prev == SessionStatus.WAITING) &&
                        (rt.session.status == SessionStatus.COMPLETED || rt.session.status == SessionStatus.ERROR)
                }
                previousStatuses = sessionsList.associate { it.session.sessionId to it.session.status }
                if (anyTurnJustFinished) {
                    refreshServerStatusOnly()
                }

                var autoSelectedToHydrate: String? = null
                _uiState.update { current ->
                    val resolvedSelectedId = current.selectedSessionId
                        ?.takeIf { runtimeMap.containsKey(it) }
                        ?: sessionsList
                            .filter { !it.session.isArchived }
                            .maxByOrNull { it.session.updatedAtEpochMs }
                            ?.session?.sessionId

                    if (resolvedSelectedId != null && resolvedSelectedId != current.selectedSessionId) {
                        agyRepository.setViewedSession(resolvedSelectedId)
                        val selectedState = runtimeMap[resolvedSelectedId]
                        if (selectedState != null && !selectedState.isHydrated && !selectedState.isLoadingHistory) {
                            autoSelectedToHydrate = resolvedSelectedId
                        }
                    }

                    current.copy(
                        nasConfig = nasConfig,
                        sessions = sessionsList,
                        selectedSessionId = resolvedSelectedId,
                        isAppLocked = if (shouldLockOnFirstLoad) true else current.isAppLocked,
                        isSettingsOpen = current.isSettingsOpen || (!nasConfig.isConfigured && !shouldLockOnFirstLoad)
                    )
                }

                autoSelectedToHydrate?.let { sid ->
                    hydrateSession(sid)
                }
            }
        }
    }

    fun onIntent(intent: ChatIntent) {
        when (intent) {
            is ChatIntent.OnAppForegrounded -> onAppForegrounded()
            is ChatIntent.RefreshAll -> syncEverything(hydrateActive = true)
            is ChatIntent.RefreshSessions -> syncEverything(hydrateActive = true)
            is ChatIntent.CreateNewSession -> createNewSession()
            is ChatIntent.SelectSession -> selectSession(intent.sessionId)
            is ChatIntent.RenameSession -> renameSession(intent.sessionId, intent.newTitle)
            is ChatIntent.ToggleArchiveSession -> agyRepository.toggleArchiveLocal(intent.sessionId)
            is ChatIntent.DeleteSession -> deleteSession(intent.sessionId)
            is ChatIntent.UpdateDraft -> updateDraft(intent.text)
            is ChatIntent.SelectMode -> {
                _uiState.update { it.copy(selectedMode = intent.mode) }
            }
            is ChatIntent.SelectModel -> {
                _uiState.update { it.copy(selectedModel = intent.model) }
            }
            is ChatIntent.SubmitPrompt -> submitPrompt(_uiState.value.currentDraft)
            is ChatIntent.SubmitQuickPrompt -> submitPrompt(intent.prompt)
            is ChatIntent.RetryLastPrompt -> retryLastPrompt()
            is ChatIntent.ConfirmSensitivePrompt -> dispatchValidatedPrompt(
                sessionId = intent.pending.sessionId,
                prompt = intent.pending.prompt,
                mode = intent.pending.mode,
                modelOverride = intent.pending.modelOverride
            )
            is ChatIntent.CancelActiveSession -> cancelCurrentSession()
            is ChatIntent.OpenSettings -> _uiState.update {
                it.copy(isSettingsOpen = true, connectionTestMessage = null)
            }
            is ChatIntent.CloseSettings -> _uiState.update {
                it.copy(isSettingsOpen = false, connectionTestMessage = null)
            }
            is ChatIntent.TestConnection -> testConnection()
            is ChatIntent.OpenStatusSheet -> {
                _uiState.update { it.copy(isStatusSheetOpen = true) }
                refreshServerStatusOnly()
            }
            is ChatIntent.CloseStatusSheet -> _uiState.update { it.copy(isStatusSheetOpen = false) }
            is ChatIntent.SaveSettings -> saveSettings(intent.config)
            is ChatIntent.ClearSecrets -> clearSecrets()
            is ChatIntent.RequestAppUnlock -> _effects.trySend(ChatEffect.TriggerAppUnlockBiometric)
            is ChatIntent.OnAppUnlocked -> {
                _uiState.update { it.copy(isAppLocked = false) }
                if (_uiState.value.nasConfig.isConfigured) {
                    syncEverything(hydrateActive = true)
                }
            }
            is ChatIntent.LockAppNow -> _uiState.update { it.copy(isAppLocked = true) }
            is ChatIntent.DismissError -> _uiState.update { it.copy(errorBanner = null) }
        }
    }

    private fun onAppForegrounded() {
        val state = _uiState.value
        if (state.isAppLocked || !state.nasConfig.isConfigured) return
        agyRepository.reconnectActiveStreams()
        syncEverything(hydrateActive = true)
    }

    private fun syncEverything(hydrateActive: Boolean) {
        if (!_uiState.value.nasConfig.isConfigured) {
            _uiState.update { it.copy(isSettingsOpen = true) }
            return
        }
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isRefreshingSessions = true,
                    serverHealth = if (it.serverHealth is ServerHealthState.Unknown) {
                        ServerHealthState.Checking
                    } else {
                        it.serverHealth
                    },
                    errorBanner = null
                )
            }

            val healthDeferred = async { checkHealthUseCase() }
            val statusDeferred = async { fetchServerStatusUseCase() }
            val sessionsDeferred = async { refreshSessionsUseCase() }

            val healthRes = healthDeferred.await()
            val statusRes = statusDeferred.await()
            val sessionsRes = sessionsDeferred.await()

            val newHealth = healthRes.fold(
                onSuccess = { it },
                onFailure = { err ->
                    ServerHealthState.Offline(
                        err.localizedMessage ?: "Serveur injoignable (vérifiez Tailscale)"
                    )
                }
            )

            val newError = when {
                healthRes.isFailure -> healthRes.exceptionOrNull()?.localizedMessage
                    ?: "Impossible de joindre le serveur agy (vérifiez que Tailscale est actif)."
                sessionsRes.isFailure -> sessionsRes.exceptionOrNull()?.localizedMessage
                    ?: "Impossible de synchroniser les sessions."
                else -> null
            }

            _uiState.update { current ->
                current.copy(
                    isRefreshingSessions = false,
                    serverHealth = newHealth,
                    serverStatus = statusRes.getOrNull() ?: current.serverStatus,
                    errorBanner = newError
                )
            }

            if (hydrateActive && sessionsRes.isSuccess) {
                val activeId = _uiState.value.selectedSessionId
                if (activeId != null) {
                    hydrateSession(activeId)
                }
            }
        }
    }

    private fun refreshServerStatusOnly() {
        if (!_uiState.value.nasConfig.isConfigured) return
        viewModelScope.launch {
            val healthRes = checkHealthUseCase()
            val statusRes = fetchServerStatusUseCase()
            _uiState.update { current ->
                current.copy(
                    serverHealth = healthRes.getOrElse {
                        ServerHealthState.Offline(it.localizedMessage ?: "Hors ligne")
                    },
                    serverStatus = statusRes.getOrNull() ?: current.serverStatus
                )
            }
        }
    }

    private fun hydrateSession(sessionId: String) {
        viewModelScope.launch {
            loadSessionDetailUseCase(sessionId)
        }
    }

    private fun testConnection() {
        viewModelScope.launch {
            _uiState.update {
                it.copy(isTestingConnection = true, connectionTestMessage = null)
            }
            val health = checkHealthUseCase()
            val status = fetchServerStatusUseCase()
            val message = when {
                health.isSuccess && status.isSuccess -> {
                    val h = health.getOrThrow()
                    val s = status.getOrThrow()
                    "Connecté à ${s.hostname.ifBlank { s.host }} (bridge v${h.version.ifBlank { s.bridgeVersion }}, ${h.latencyMs} ms) · ${s.defaultModel}"
                }
                health.isSuccess -> {
                    val h = health.getOrThrow()
                    "Serveur joignable (${h.latencyMs} ms), mais authentification requise : ${status.exceptionOrNull()?.localizedMessage ?: "HTTP 401"}"
                }
                else -> {
                    "Échec de connexion : ${health.exceptionOrNull()?.localizedMessage ?: "Serveur injoignable"}"
                }
            }
            _uiState.update { current ->
                current.copy(
                    isTestingConnection = false,
                    connectionTestMessage = message,
                    serverHealth = health.getOrElse {
                        ServerHealthState.Offline(it.localizedMessage ?: "Hors ligne")
                    },
                    serverStatus = status.getOrNull() ?: current.serverStatus
                )
            }
        }
    }

    private fun createNewSession() {
        if (!_uiState.value.nasConfig.isConfigured) {
            _uiState.update { it.copy(isSettingsOpen = true) }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isCreatingSession = true, errorBanner = null) }
            createSessionUseCase()
                .onSuccess { session ->
                    agyRepository.setViewedSession(session.sessionId)
                    _uiState.update {
                        it.copy(
                            selectedSessionId = session.sessionId,
                            isCreatingSession = false
                        )
                    }
                }
                .onFailure { error ->
                    _uiState.update {
                        it.copy(
                            isCreatingSession = false,
                            errorBanner = error.localizedMessage
                                ?: "Échec de création de session."
                        )
                    }
                }
        }
    }

    private fun selectSession(sessionId: String) {
        agyRepository.setViewedSession(sessionId)
        _uiState.update { it.copy(selectedSessionId = sessionId) }
        hydrateSession(sessionId)
    }

    private fun renameSession(sessionId: String, newTitle: String) {
        viewModelScope.launch {
            renameSessionUseCase(sessionId, newTitle)
                .onSuccess {
                    _effects.trySend(ChatEffect.ShowSnackbar("Conversation renommée."))
                }
                .onFailure { err ->
                    _effects.trySend(
                        ChatEffect.ShowSnackbar(err.localizedMessage ?: "Échec du renommage.")
                    )
                }
        }
    }

    private fun deleteSession(sessionId: String) {
        viewModelScope.launch {
            if (_uiState.value.selectedSessionId == sessionId) {
                val remaining = _uiState.value.sessions
                    .map { it.session.sessionId }
                    .filter { it != sessionId }
                val nextId = remaining.firstOrNull()
                agyRepository.setViewedSession(nextId)
                _uiState.update { it.copy(selectedSessionId = nextId) }
            }
            agyRepository.deleteSession(sessionId)
                .onFailure { err ->
                    _effects.trySend(
                        ChatEffect.ShowSnackbar(
                            err.localizedMessage ?: "Suppression distante impossible."
                        )
                    )
                }
        }
    }

    private fun updateDraft(text: String) {
        val key = _uiState.value.selectedSessionId.orEmpty()
        _uiState.update { state ->
            state.copy(promptDrafts = state.promptDrafts + (key to text))
        }
    }

    private fun retryLastPrompt() {
        val active = _uiState.value.activeSession ?: return
        if (active.isRunning) return
        val lastUserPrompt = active.messages.lastOrNull { it is ChatMessage.User } as? ChatMessage.User
            ?: return
        submitPrompt(lastUserPrompt.content)
    }

    private fun submitPrompt(rawText: String) {
        val state = _uiState.value
        if (!state.nasConfig.isConfigured) {
            _uiState.update { it.copy(isSettingsOpen = true) }
            return
        }

        val validation = validatePromptUseCase(
            rawPrompt = rawText,
            rawModelOverride = state.selectedModel ?: state.selectedMode
        )

        when (validation) {
            is ValidatePromptUseCase.ValidationResult.Invalid -> {
                _effects.trySend(ChatEffect.ShowSnackbar(validation.reason))
            }

            is ValidatePromptUseCase.ValidationResult.Valid -> {
                viewModelScope.launch {
                    val targetSessionId = state.selectedSessionId ?: run {
                        val created = createSessionUseCase().getOrElse { err ->
                            _uiState.update {
                                it.copy(errorBanner = err.localizedMessage ?: "Création impossible.")
                            }
                            return@launch
                        }
                        agyRepository.setViewedSession(created.sessionId)
                        _uiState.update { it.copy(selectedSessionId = created.sessionId) }
                        created.sessionId
                    }

                    val validated = validation.prompt
                    val mode = state.selectedMode
                    val model = state.selectedModel

                    if (validated.requiresSensitiveConfirmation &&
                        state.nasConfig.requireBiometricForSensitivePrompts
                    ) {
                        _effects.trySend(
                            ChatEffect.TriggerSensitivePromptBiometric(
                                PendingSensitivePrompt(
                                    sessionId = targetSessionId,
                                    prompt = validated.text,
                                    mode = mode,
                                    modelOverride = model
                                )
                            )
                        )
                    } else {
                        dispatchValidatedPrompt(
                            sessionId = targetSessionId,
                            prompt = validated.text,
                            mode = mode,
                            modelOverride = model
                        )
                    }
                }
            }
        }
    }

    private fun dispatchValidatedPrompt(
        sessionId: String,
        prompt: String,
        mode: String,
        modelOverride: String?
    ) {
        _uiState.update { state ->
            state.copy(promptDrafts = state.promptDrafts - sessionId - "")
        }

        viewModelScope.launch {
            sendPromptUseCase(
                sessionId = sessionId,
                prompt = prompt,
                mode = mode,
                modelOverride = modelOverride
            ).onFailure { error ->
                _effects.trySend(
                    ChatEffect.ShowSnackbar(
                        error.localizedMessage ?: "Erreur lors de l'envoi du prompt."
                    )
                )
            }
        }
    }

    private fun cancelCurrentSession() {
        val sessionId = _uiState.value.selectedSessionId ?: return
        viewModelScope.launch {
            cancelSessionUseCase(sessionId)
                .onSuccess {
                    _effects.trySend(ChatEffect.ShowSnackbar("Exécution interrompue."))
                }
                .onFailure { error ->
                    _effects.trySend(
                        ChatEffect.ShowSnackbar(
                            "Flux local arrêté (serveur : ${error.localizedMessage ?: "injoignable"})."
                        )
                    )
                }
        }
    }

    private fun saveSettings(config: NasConfig) {
        viewModelScope.launch {
            securityConfigRepository.saveNasConfig(config)
                .onSuccess {
                    _uiState.update {
                        it.copy(
                            isSettingsOpen = false,
                            errorBanner = null,
                            connectionTestMessage = null
                        )
                    }
                    _effects.trySend(ChatEffect.ShowSnackbar("Configuration enregistrée et chiffrée."))
                    if (config.isConfigured) {
                        syncEverything(hydrateActive = true)
                    }
                }
                .onFailure { error ->
                    _effects.trySend(
                        ChatEffect.ShowSnackbar(
                            error.localizedMessage ?: "Configuration invalide."
                        )
                    )
                }
        }
    }

    private fun clearSecrets() {
        viewModelScope.launch {
            securityConfigRepository.clearSecrets()
            _uiState.update { it.copy(isSettingsOpen = true) }
            _effects.trySend(ChatEffect.ShowSnackbar("Secrets effacés du stockage sécurisé."))
        }
    }
}
