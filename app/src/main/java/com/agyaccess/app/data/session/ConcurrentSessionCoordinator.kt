package com.agyaccess.app.data.session

import com.agyaccess.app.data.remote.sse.AgySseClient
import com.agyaccess.app.di.ApplicationScope
import com.agyaccess.app.domain.model.ChatMessage
import com.agyaccess.app.domain.model.ConnectionState
import com.agyaccess.app.domain.model.Session
import com.agyaccess.app.domain.model.SessionRuntimeState
import com.agyaccess.app.domain.model.SessionStatus
import com.agyaccess.app.domain.model.StreamEvent
import com.agyaccess.app.domain.model.TokenUsage
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Coordinateur multi-sessions concurrentes en arrière-plan.
 *
 * Chaque session dispose de son propre [Job] SSE indépendant exécuté dans un
 * [CoroutineScope] muni d'un `SupervisorJob` (une erreur sur la session A n'affecte
 * jamais la session B). Gère de façon fiable :
 * - le multi-turn persistant (`CONNECTED_IDLE` entre deux tours) ;
 * - l'hydratation complète de l'historique serveur sans écraser un streaming local ;
 * - la reprise sans perte de tokens via `Last-Event-ID` monotone.
 */
@Singleton
class ConcurrentSessionCoordinator @Inject constructor(
    private val sseClient: AgySseClient,
    @ApplicationScope private val appScope: CoroutineScope
) {
    private val _sessionsRuntime = MutableStateFlow<Map<String, SessionRuntimeState>>(emptyMap())
    val sessionsRuntime: StateFlow<Map<String, SessionRuntimeState>> = _sessionsRuntime.asStateFlow()

    private val activeStreamJobs = ConcurrentHashMap<String, Job>()
    private val lastKnownEventIds = ConcurrentHashMap<String, String>()

    @Volatile
    private var currentlyViewedSessionId: String? = null

    fun setViewedSession(sessionId: String?) {
        currentlyViewedSessionId = sessionId
        if (sessionId != null) {
            markRead(sessionId)
        }
    }

    fun markRead(sessionId: String) {
        updateSession(sessionId) { state ->
            if (state.hasUnreadUpdates) state.copy(hasUnreadUpdates = false) else state
        }
    }

    /**
     * Fusionne la liste légère des sessions synchronisées depuis le serveur tout en préservant
     * l'historique hydraté et les buffers de streaming locaux.
     */
    fun mergeRemoteSessions(remoteStates: List<SessionRuntimeState>) {
        val remoteIds = remoteStates.mapTo(mutableSetOf()) { it.session.sessionId }
        _sessionsRuntime.update { current ->
            val merged = current.toMutableMap()
            // Retire uniquement les sessions absentes côté serveur qui ne sont pas en cours de streaming local
            val toRemove = merged.keys.filter { id ->
                id !in remoteIds && activeStreamJobs[id]?.isActive != true
            }
            toRemove.forEach { merged.remove(it) }

            for (remote in remoteStates) {
                val id = remote.session.sessionId
                if (remote.session.lastEventId >= 0 && !lastKnownEventIds.containsKey(id)) {
                    lastKnownEventIds[id] = remote.session.lastEventId.toString()
                }
                val existing = merged[id]
                if (existing == null) {
                    merged[id] = remote
                } else {
                    val isStreamingLocally = existing.isRunning && activeStreamJobs[id]?.isActive == true
                    val mergedSession = remote.session.copy(
                        isArchived = existing.session.isArchived || remote.session.isArchived,
                        status = if (isStreamingLocally) existing.session.status else remote.session.status,
                        activeModel = remote.session.activeModel ?: existing.session.activeModel,
                        cwd = remote.session.cwd ?: existing.session.cwd
                    )
                    val remoteHasMoreMessages = remote.isHydrated &&
                        remote.messages.size > existing.messages.size &&
                        !isStreamingLocally
                    merged[id] = existing.copy(
                        session = mergedSession,
                        messages = if (remoteHasMoreMessages) remote.messages else existing.messages,
                        isHydrated = existing.isHydrated || remoteHasMoreMessages,
                        lastError = if (isStreamingLocally) existing.lastError else remote.lastError
                    )
                }
            }
            merged
        }
    }

    /**
     * Applique le détail complet retourné par `GET /api/v1/sessions/{id}` (messages, outils, usage).
     * Préserve la bulle de streaming en cours si la session streame activement localement.
     */
    fun hydrateSessionDetail(remote: SessionRuntimeState) {
        val id = remote.session.sessionId
        if (remote.session.lastEventId >= 0) {
            val currentSeq = lastKnownEventIds[id]?.toIntOrNull() ?: -1
            if (remote.session.lastEventId > currentSeq) {
                lastKnownEventIds[id] = remote.session.lastEventId.toString()
            }
        }
        _sessionsRuntime.update { current ->
            val existing = current[id]
            val isActivelyStreamingLocally = existing != null &&
                existing.isRunning &&
                activeStreamJobs[id]?.isActive == true &&
                existing.messages.lastOrNull().let { it is ChatMessage.Assistant && it.isStreaming }

            val merged = if (existing == null) {
                remote.copy(isHydrated = true, isLoadingHistory = false)
            } else {
                existing.copy(
                    session = remote.session.copy(
                        isArchived = existing.session.isArchived || remote.session.isArchived,
                        status = if (isActivelyStreamingLocally) existing.session.status else remote.session.status,
                        activeModel = remote.session.activeModel ?: existing.session.activeModel,
                        cwd = remote.session.cwd ?: existing.session.cwd
                    ),
                    messages = if (isActivelyStreamingLocally && existing.messages.size >= remote.messages.size) {
                        existing.messages
                    } else {
                        remote.messages
                    },
                    isHydrated = true,
                    isLoadingHistory = false,
                    lastError = if (isActivelyStreamingLocally) existing.lastError else remote.lastError
                )
            }
            current + (id to merged)
        }
    }

    fun markLoadingHistory(sessionId: String, loading: Boolean) {
        updateSession(sessionId) { state ->
            state.copy(isLoadingHistory = loading)
        }
    }

    fun registerNewSession(session: Session) {
        _sessionsRuntime.update { current ->
            current + (session.sessionId to SessionRuntimeState(session = session, isHydrated = true))
        }
    }

    fun updateSessionMetadata(updatedSession: Session) {
        updateSession(updatedSession.sessionId) { state ->
            state.copy(
                session = state.session.copy(
                    title = updatedSession.title,
                    updatedAtEpochMs = updatedSession.updatedAtEpochMs
                )
            )
        }
    }

    fun toggleArchive(sessionId: String) {
        updateSession(sessionId) { state ->
            state.copy(session = state.session.copy(isArchived = !state.session.isArchived))
        }
    }

    fun removeSession(sessionId: String) {
        stopLocalStream(sessionId, markCancelled = true)
        lastKnownEventIds.remove(sessionId)
        _sessionsRuntime.update { current ->
            current - sessionId
        }
    }

    /**
     * Prépare la session de façon optimiste : ajoute le message utilisateur et une bulle
     * assistant en streaming, puis met à jour le titre si la session était vierge.
     */
    fun appendOptimisticPrompt(
        sessionId: String,
        prompt: String,
        mode: String,
        modelOverride: String?
    ) {
        val now = System.currentTimeMillis()
        updateSession(sessionId) { state ->
            val updatedTitle = if (state.messages.isEmpty() && state.session.title.startsWith("Nouvelle")) {
                prompt.lineSequence().firstOrNull()?.take(48)?.trim().orEmpty()
                    .ifBlank { state.session.title }
            } else {
                state.session.title
            }
            val userMsg = ChatMessage.User(
                content = prompt,
                timestampEpochMs = now,
                mode = mode,
                modelOverride = modelOverride
            )
            val streamingPlaceholder = ChatMessage.Assistant(
                id = "stream_${UUID.randomUUID()}",
                timestampEpochMs = now + 1,
                content = "",
                isStreaming = true,
                modelName = modelOverride ?: state.session.activeModel
            )
            state.copy(
                session = state.session.copy(
                    title = updatedTitle,
                    status = SessionStatus.WAITING,
                    mode = mode,
                    updatedAtEpochMs = now,
                    activeModel = modelOverride ?: state.session.activeModel
                ),
                messages = state.messages + userMsg + streamingPlaceholder,
                liveStatusBanner = "Envoi vers agy…",
                lastError = null,
                isHydrated = true
            )
        }
    }

    /**
     * Lance (ou garantit) une écoute SSE dédiée à [sessionId] en tâche de fond.
     * Attend brièvement l'ouverture du flux (`onOpen`) pour éviter la perte des premiers tokens.
     */
    suspend fun ensureStreamStarted(
        sessionId: String,
        waitForOpenMs: Long = 1_500L,
        onReconnected: (suspend () -> Unit)? = null
    ) {
        val existingJob = activeStreamJobs[sessionId]
        if (existingJob != null && existingJob.isActive) return

        val openedSignal: CompletableDeferred<Unit> = sseClient.createReadinessSignal()

        updateSession(sessionId) { state ->
            state.copy(
                connectionState = ConnectionState.CONNECTING,
                reconnectAttempt = 0
            )
        }

        val initialLastId = lastKnownEventIds[sessionId]

        val job = appScope.launch {
            try {
                sseClient.streamSession(
                    sessionId = sessionId,
                    initialLastEventId = initialLastId,
                    onStreamOpened = { openedSignal.complete(Unit) }
                ).collect { signal ->
                    handleSseSignal(sessionId, signal, onReconnected)
                }
            } finally {
                if (!openedSignal.isCompleted) {
                    openedSignal.complete(Unit)
                }
                activeStreamJobs.remove(sessionId)
                finalizeDisconnectedState(sessionId)
            }
        }

        activeStreamJobs[sessionId] = job
        if (waitForOpenMs > 0L) {
            withTimeoutOrNull(waitForOpenMs) { openedSignal.await() }
        }
    }

    fun attachStreamIfNotRunning(
        sessionId: String,
        onReconnected: (suspend () -> Unit)? = null
    ) {
        if (activeStreamJobs[sessionId]?.isActive == true) return
        appScope.launch {
            ensureStreamStarted(
                sessionId = sessionId,
                waitForOpenMs = 0L,
                onReconnected = onReconnected
            )
        }
    }

    fun reconnectActiveStreams(onReconnected: (suspend (String) -> Unit)? = null) {
        val runningIds = _sessionsRuntime.value.values
            .filter { it.isRunning || it.connectionState == ConnectionState.RECONNECTING }
            .map { it.session.sessionId }
        for (id in runningIds) {
            if (activeStreamJobs[id]?.isActive != true) {
                attachStreamIfNotRunning(id) {
                    onReconnected?.invoke(id)
                }
            }
        }
    }

    fun markPromptSubmissionFailed(sessionId: String, errorMessage: String) {
        stopLocalStream(sessionId, markCancelled = false)
        updateSession(sessionId) { state ->
            val cleanedMessages = finalizeActiveAssistantMessage(
                messages = state.messages,
                cancelled = false,
                dropIfEmpty = true
            ) + ChatMessage.SystemError(
                code = "PROMPT_FAILED",
                message = errorMessage,
                recoverable = true
            )
            state.copy(
                session = state.session.copy(
                    status = SessionStatus.ERROR,
                    updatedAtEpochMs = System.currentTimeMillis()
                ),
                messages = cleanedMessages,
                connectionState = ConnectionState.DISCONNECTED,
                liveStatusBanner = null,
                activeToolName = null,
                lastError = errorMessage
            )
        }
    }

    fun stopLocalStream(sessionId: String, markCancelled: Boolean) {
        activeStreamJobs.remove(sessionId)?.cancel()
        updateSession(sessionId) { state ->
            val finalizedMessages = finalizeActiveAssistantMessage(
                messages = state.messages,
                cancelled = markCancelled,
                dropIfEmpty = !markCancelled
            )
            state.copy(
                session = state.session.copy(
                    status = if (markCancelled) SessionStatus.IDLE else state.session.status,
                    updatedAtEpochMs = System.currentTimeMillis()
                ),
                messages = finalizedMessages,
                connectionState = ConnectionState.DISCONNECTED,
                liveStatusBanner = null,
                activeToolName = null
            )
        }
    }

    private fun handleSseSignal(
        sessionId: String,
        signal: AgySseClient.SseSignal,
        onReconnected: (suspend () -> Unit)?
    ) {
        val isBackground = currentlyViewedSessionId != sessionId
        when (signal) {
            is AgySseClient.SseSignal.Connected -> {
                updateSession(sessionId) { state ->
                    val nextConn = if (state.isRunning) {
                        ConnectionState.STREAMING
                    } else {
                        ConnectionState.CONNECTED_IDLE
                    }
                    state.copy(
                        connectionState = nextConn,
                        reconnectAttempt = 0,
                        liveStatusBanner = if (state.isRunning) {
                            state.liveStatusBanner ?: "Connecté à agy…"
                        } else {
                            null
                        }
                    )
                }
                if (signal.isReconnect && onReconnected != null) {
                    appScope.launch {
                        runCatching { onReconnected.invoke() }
                    }
                }
            }

            is AgySseClient.SseSignal.Reconnecting -> {
                updateSession(sessionId) { state ->
                    state.copy(
                        connectionState = ConnectionState.RECONNECTING,
                        reconnectAttempt = signal.attempt,
                        liveStatusBanner = "Reconnexion (${signal.attempt}) : ${signal.reason}"
                    )
                }
            }

            is AgySseClient.SseSignal.Terminated -> {
                updateSession(sessionId) { state ->
                    val finishedStatus = when (state.session.status) {
                        SessionStatus.ERROR -> SessionStatus.ERROR
                        SessionStatus.RUNNING, SessionStatus.WAITING -> SessionStatus.COMPLETED
                        else -> state.session.status
                    }
                    state.copy(
                        session = state.session.copy(
                            status = finishedStatus,
                            updatedAtEpochMs = System.currentTimeMillis()
                        ),
                        messages = finalizeActiveAssistantMessage(
                            messages = state.messages,
                            cancelled = false,
                            dropIfEmpty = true
                        ),
                        connectionState = ConnectionState.DISCONNECTED,
                        liveStatusBanner = null,
                        activeToolName = null
                    )
                }
            }

            is AgySseClient.SseSignal.Event -> {
                signal.event.eventId?.takeIf { it.isNotBlank() }?.let {
                    lastKnownEventIds[sessionId] = it
                }
                applyStreamEvent(sessionId, signal.event, isBackground)
            }
        }
    }

    private fun applyStreamEvent(
        sessionId: String,
        event: StreamEvent,
        isBackground: Boolean
    ) {
        val now = System.currentTimeMillis()
        updateSession(sessionId) { state ->
            when (event) {
                is StreamEvent.Init -> {
                    val resolvedModel = event.model?.takeIf { it.isNotBlank() } ?: state.session.activeModel
                    val updatedMessages = updateStreamingAssistantModel(state.messages, resolvedModel)
                    state.copy(
                        session = state.session.copy(
                            status = SessionStatus.RUNNING,
                            activeModel = resolvedModel,
                            cwd = event.cwd ?: state.session.cwd,
                            agyConversationId = event.conversationId ?: state.session.agyConversationId,
                            updatedAtEpochMs = now
                        ),
                        messages = updatedMessages,
                        connectionState = ConnectionState.STREAMING,
                        liveStatusBanner = resolvedModel?.let { "Agent prêt · $it" } ?: "Agent initialisé"
                    )
                }

                is StreamEvent.Token -> {
                    val updatedMessages = appendTokenToAssistant(
                        messages = state.messages,
                        token = event.text,
                        messageId = event.messageId,
                        modelName = state.session.activeModel,
                        timestamp = now
                    )
                    state.copy(
                        session = state.session.copy(
                            status = SessionStatus.RUNNING,
                            updatedAtEpochMs = now
                        ),
                        messages = updatedMessages,
                        connectionState = ConnectionState.STREAMING,
                        activeToolName = null,
                        liveStatusBanner = null,
                        hasUnreadUpdates = state.hasUnreadUpdates || isBackground
                    )
                }

                is StreamEvent.StatusUpdate -> {
                    state.copy(
                        session = state.session.copy(
                            status = event.status,
                            updatedAtEpochMs = now
                        ),
                        connectionState = if (event.status == SessionStatus.RUNNING) {
                            ConnectionState.STREAMING
                        } else {
                            state.connectionState
                        },
                        liveStatusBanner = event.detail.ifBlank { null },
                        hasUnreadUpdates = state.hasUnreadUpdates || isBackground
                    )
                }

                is StreamEvent.ToolCall -> {
                    val updatedMessages = upsertToolCallMessage(
                        messages = state.messages,
                        event = event,
                        timestamp = now
                    )
                    val banner = if (event.toolStatus == com.agyaccess.app.domain.model.ToolCallStatus.RUNNING) {
                        "${event.toolName} · ${event.summary}"
                    } else {
                        null
                    }
                    state.copy(
                        session = state.session.copy(
                            status = SessionStatus.RUNNING,
                            updatedAtEpochMs = now
                        ),
                        messages = updatedMessages,
                        connectionState = ConnectionState.STREAMING,
                        activeToolName = if (banner != null) event.toolName else null,
                        liveStatusBanner = banner,
                        hasUnreadUpdates = state.hasUnreadUpdates || isBackground
                    )
                }

                is StreamEvent.TurnResult -> {
                    val isErr = event.status.equals("ERROR", ignoreCase = true) || !event.error.isNullOrBlank()
                    if (isErr) {
                        val errMsg = event.error ?: "Erreur retournée par l'agent agy."
                        val updatedMessages = finalizeActiveAssistantMessage(
                            messages = state.messages,
                            cancelled = false,
                            dropIfEmpty = true
                        ) + ChatMessage.SystemError(
                            code = "AGY_RESULT_ERROR",
                            message = errMsg,
                            recoverable = true,
                            timestampEpochMs = now
                        )
                        state.copy(
                            session = state.session.copy(
                                status = SessionStatus.ERROR,
                                updatedAtEpochMs = now
                            ),
                            messages = updatedMessages,
                            lastError = errMsg,
                            liveStatusBanner = null,
                            activeToolName = null,
                            hasUnreadUpdates = state.hasUnreadUpdates || isBackground
                        )
                    } else {
                        val updatedMessages = applyTurnResultToAssistant(
                            messages = state.messages,
                            responseText = event.responseText,
                            modelName = state.session.activeModel,
                            durationSeconds = event.durationSeconds,
                            usage = event.usage,
                            numTurns = event.numTurns,
                            timestamp = now
                        )
                        val mergedTotalUsage = mergeUsage(state.session.totalUsage, event.usage)
                        state.copy(
                            session = state.session.copy(
                                updatedAtEpochMs = now,
                                totalUsage = mergedTotalUsage
                            ),
                            messages = updatedMessages,
                            hasUnreadUpdates = state.hasUnreadUpdates || isBackground
                        )
                    }
                }

                is StreamEvent.Done -> {
                    val finalStatus = when (event.status?.lowercase()) {
                        "error", "failed" -> SessionStatus.ERROR
                        "cancelled" -> SessionStatus.IDLE
                        else -> if (state.session.status == SessionStatus.ERROR) {
                            SessionStatus.ERROR
                        } else {
                            SessionStatus.COMPLETED
                        }
                    }
                    state.copy(
                        session = state.session.copy(
                            status = finalStatus,
                            activeModel = event.activeModel ?: state.session.activeModel,
                            updatedAtEpochMs = now
                        ),
                        messages = finalizeActiveAssistantMessage(
                            messages = state.messages,
                            cancelled = event.status.equals("cancelled", ignoreCase = true),
                            dropIfEmpty = true
                        ),
                        // Le flux SSE reste ouvert en veille pour le multi-turn !
                        connectionState = ConnectionState.CONNECTED_IDLE,
                        liveStatusBanner = null,
                        activeToolName = null,
                        lastError = event.error ?: state.lastError,
                        hasUnreadUpdates = state.hasUnreadUpdates || isBackground
                    )
                }

                is StreamEvent.Error -> {
                    val alreadyHasSameError = (state.messages.lastOrNull() as? ChatMessage.SystemError)
                        ?.message == event.message
                    val baseMessages = finalizeActiveAssistantMessage(
                        messages = state.messages,
                        cancelled = false,
                        dropIfEmpty = true
                    )
                    val updatedMessages = if (alreadyHasSameError) {
                        baseMessages
                    } else {
                        baseMessages + ChatMessage.SystemError(
                            code = event.code,
                            message = event.message,
                            recoverable = event.recoverable,
                            timestampEpochMs = now
                        )
                    }
                    state.copy(
                        session = state.session.copy(
                            status = SessionStatus.ERROR,
                            updatedAtEpochMs = now
                        ),
                        messages = updatedMessages,
                        connectionState = if (event.recoverable) {
                            state.connectionState
                        } else {
                            ConnectionState.DISCONNECTED
                        },
                        liveStatusBanner = null,
                        activeToolName = null,
                        lastError = event.message,
                        hasUnreadUpdates = state.hasUnreadUpdates || isBackground
                    )
                }
            }
        }
    }

    private fun updateStreamingAssistantModel(
        messages: List<ChatMessage>,
        modelName: String?
    ): List<ChatMessage> {
        if (modelName.isNullOrBlank()) return messages
        val last = messages.lastOrNull() as? ChatMessage.Assistant ?: return messages
        if (!last.isStreaming) return messages
        return messages.dropLast(1) + last.copy(modelName = modelName)
    }

    private fun appendTokenToAssistant(
        messages: List<ChatMessage>,
        token: String,
        messageId: String?,
        modelName: String?,
        timestamp: Long
    ): List<ChatMessage> {
        if (token.isEmpty()) return messages
        val last = messages.lastOrNull()
        return if (last is ChatMessage.Assistant && last.isStreaming) {
            messages.dropLast(1) + last.copy(
                id = messageId ?: last.id,
                content = last.content + token,
                modelName = modelName ?: last.modelName,
                timestampEpochMs = timestamp
            )
        } else {
            messages + ChatMessage.Assistant(
                id = messageId ?: "stream_${UUID.randomUUID()}",
                content = token,
                isStreaming = true,
                modelName = modelName,
                timestampEpochMs = timestamp
            )
        }
    }

    private fun applyTurnResultToAssistant(
        messages: List<ChatMessage>,
        responseText: String?,
        modelName: String?,
        durationSeconds: Double?,
        usage: TokenUsage?,
        numTurns: Int?,
        timestamp: Long
    ): List<ChatMessage> {
        val last = messages.lastOrNull()
        if (last is ChatMessage.Assistant) {
            val resolvedText = if (last.content.isBlank() && !responseText.isNullOrBlank()) {
                responseText
            } else {
                last.content
            }
            if (resolvedText.isBlank()) {
                return messages.dropLast(1)
            }
            return messages.dropLast(1) + last.copy(
                content = resolvedText,
                isStreaming = false,
                modelName = modelName ?: last.modelName,
                durationSeconds = durationSeconds ?: last.durationSeconds,
                usage = usage ?: last.usage,
                numTurns = numTurns ?: last.numTurns,
                timestampEpochMs = timestamp
            )
        }
        if (!responseText.isNullOrBlank()) {
            return messages + ChatMessage.Assistant(
                id = "result_${UUID.randomUUID()}",
                content = responseText,
                isStreaming = false,
                modelName = modelName,
                durationSeconds = durationSeconds,
                usage = usage,
                numTurns = numTurns,
                timestampEpochMs = timestamp
            )
        }
        return messages
    }

    private fun upsertToolCallMessage(
        messages: List<ChatMessage>,
        event: StreamEvent.ToolCall,
        timestamp: Long
    ): List<ChatMessage> {
        val existingIndex = messages.indexOfLast {
            it is ChatMessage.ToolCall && it.id == event.callId
        }
        val existingTool = if (existingIndex >= 0) messages[existingIndex] as? ChatMessage.ToolCall else null
        val toolMessage = ChatMessage.ToolCall(
            id = event.callId,
            timestampEpochMs = timestamp,
            toolName = event.toolName,
            summary = event.summary,
            argumentsPreview = event.argumentsPreview ?: existingTool?.argumentsPreview,
            outputPreview = event.outputPreview ?: existingTool?.outputPreview,
            durationSeconds = event.durationSeconds ?: existingTool?.durationSeconds,
            status = event.toolStatus
        )
        return if (existingIndex >= 0) {
            messages.toMutableList().apply { set(existingIndex, toolMessage) }
        } else {
            val last = messages.lastOrNull()
            if (last is ChatMessage.Assistant && last.isStreaming && last.content.isEmpty()) {
                messages.dropLast(1) + toolMessage + last
            } else {
                messages + toolMessage
            }
        }
    }

    private fun finalizeActiveAssistantMessage(
        messages: List<ChatMessage>,
        cancelled: Boolean,
        dropIfEmpty: Boolean
    ): List<ChatMessage> {
        val last = messages.lastOrNull() as? ChatMessage.Assistant ?: return messages
        if (!last.isStreaming) return messages
        if (dropIfEmpty && last.content.isBlank()) {
            return messages.dropLast(1)
        }
        return messages.dropLast(1) + last.copy(
            isStreaming = false,
            wasCancelled = cancelled
        )
    }

    private fun finalizeDisconnectedState(sessionId: String) {
        updateSession(sessionId) { state ->
            if (state.connectionState != ConnectionState.DISCONNECTED) {
                state.copy(
                    connectionState = ConnectionState.DISCONNECTED,
                    messages = finalizeActiveAssistantMessage(
                        messages = state.messages,
                        cancelled = false,
                        dropIfEmpty = true
                    )
                )
            } else {
                state
            }
        }
    }

    private fun mergeUsage(base: TokenUsage?, delta: TokenUsage?): TokenUsage? {
        if (delta == null) return base
        if (base == null) return delta
        return TokenUsage(
            inputTokens = base.inputTokens + delta.inputTokens,
            outputTokens = base.outputTokens + delta.outputTokens,
            thinkingTokens = base.thinkingTokens + delta.thinkingTokens,
            cacheReadTokens = base.cacheReadTokens + delta.cacheReadTokens,
            totalTokens = base.totalTokens + delta.totalTokens
        )
    }

    private fun updateSession(
        sessionId: String,
        transform: (SessionRuntimeState) -> SessionRuntimeState
    ) {
        _sessionsRuntime.update { map ->
            val current = map[sessionId] ?: return@update map
            map + (sessionId to transform(current))
        }
    }
}
