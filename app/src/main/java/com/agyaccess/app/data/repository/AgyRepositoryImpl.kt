package com.agyaccess.app.data.repository

import android.os.SystemClock
import com.agyaccess.app.data.remote.api.AgyApiService
import com.agyaccess.app.data.remote.dto.CreateSessionRequestDto
import com.agyaccess.app.data.remote.dto.MessageDto
import com.agyaccess.app.data.remote.dto.PromptRequestDto
import com.agyaccess.app.data.remote.dto.QuotaBucketDto
import com.agyaccess.app.data.remote.dto.ServerStatusDto
import com.agyaccess.app.data.remote.dto.SessionDto
import com.agyaccess.app.data.remote.dto.TokenUsageDto
import com.agyaccess.app.data.remote.dto.UpdateSessionRequestDto
import com.agyaccess.app.data.remote.sse.AgySseEventParser.Companion.toSessionStatus
import com.agyaccess.app.data.remote.sse.AgySseEventParser.Companion.toToolCallStatus
import com.agyaccess.app.data.session.ConcurrentSessionCoordinator
import com.agyaccess.app.domain.model.ChatMessage
import com.agyaccess.app.domain.model.QuotaBucket
import com.agyaccess.app.domain.model.ServerHealthState
import com.agyaccess.app.domain.model.ServerQuotas
import com.agyaccess.app.domain.model.ServerStatus
import com.agyaccess.app.domain.model.Session
import com.agyaccess.app.domain.model.SessionRuntimeState
import com.agyaccess.app.domain.model.SessionStatus
import com.agyaccess.app.domain.model.TokenUsage
import com.agyaccess.app.domain.repository.AgyRepository
import kotlinx.coroutines.flow.StateFlow
import java.time.Instant
import java.time.OffsetDateTime
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AgyRepositoryImpl @Inject constructor(
    private val apiService: AgyApiService,
    private val coordinator: ConcurrentSessionCoordinator
) : AgyRepository {

    override val sessionsRuntime: StateFlow<Map<String, SessionRuntimeState>>
        get() = coordinator.sessionsRuntime

    override suspend fun checkHealth(): Result<ServerHealthState.Online> = runCatching {
        val t0 = SystemClock.elapsedRealtime()
        val resp = apiService.checkHealth()
        val latency = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(1L)
        ServerHealthState.Online(
            latencyMs = latency,
            version = resp.version
        )
    }

    override suspend fun fetchServerStatus(): Result<ServerStatus> = runCatching {
        apiService.getServerStatus().toDomain()
    }

    override suspend fun refreshSessions(): Result<List<Session>> = runCatching {
        val response = apiService.listSessions()
        val runtimeStates = response.sessions
            .filter { Session.isValidSessionId(it.sessionId) }
            .map { it.toRuntimeState(hydrated = it.messages != null) }

        coordinator.mergeRemoteSessions(runtimeStates)

        // Raccroche automatiquement les flux SSE pour les sessions distantes actives
        runtimeStates
            .filter { it.session.status == SessionStatus.RUNNING || it.session.status == SessionStatus.WAITING }
            .forEach { state ->
                val sid = state.session.sessionId
                coordinator.attachStreamIfNotRunning(sid) {
                    runCatching { loadSessionDetail(sid) }
                }
            }

        runtimeStates.map { it.session }
    }

    override suspend fun loadSessionDetail(sessionId: String): Result<SessionRuntimeState> = runCatching {
        require(Session.isValidSessionId(sessionId)) { "session_id UUID invalide." }
        coordinator.markLoadingHistory(sessionId, true)
        try {
            val dto = apiService.getSession(sessionId)
            val state = dto.toRuntimeState(hydrated = true)
            coordinator.hydrateSessionDetail(state)
            if (state.session.status == SessionStatus.RUNNING || state.session.status == SessionStatus.WAITING) {
                coordinator.attachStreamIfNotRunning(sessionId) {
                    runCatching { loadSessionDetail(sessionId) }
                }
            }
            coordinator.sessionsRuntime.value[sessionId] ?: state
        } finally {
            coordinator.markLoadingHistory(sessionId, false)
        }
    }

    override suspend fun createSession(title: String?): Result<Session> = runCatching {
        val response = apiService.createSession(CreateSessionRequestDto(title = title))
        val sid = response.sessionId
        require(Session.isValidSessionId(sid)) {
            "Le serveur a retourné un session_id non conforme au format UUID."
        }
        val now = parseIsoOrEpoch(response.createdAt, response.createdAtEpochMs)
        val session = Session(
            sessionId = sid,
            title = response.title?.takeIf { it.isNotBlank() } ?: "Nouvelle conversation",
            status = response.status.toSessionStatus(),
            isArchived = false,
            createdAtEpochMs = now,
            updatedAtEpochMs = now,
            mode = response.mode.ifBlank { "auto" },
            activeModel = response.activeModel,
            cwd = response.cwd,
            agyConversationId = response.agyConversationId
        )
        coordinator.registerNewSession(session)
        session
    }

    override suspend fun renameSession(sessionId: String, title: String): Result<Session> = runCatching {
        require(Session.isValidSessionId(sessionId)) { "session_id UUID invalide." }
        val dto = apiService.updateSession(sessionId, UpdateSessionRequestDto(title = title.trim()))
        val updated = dto.toRuntimeState(hydrated = false).session
        coordinator.updateSessionMetadata(updated)
        updated
    }

    override suspend fun sendPrompt(
        sessionId: String,
        prompt: String,
        mode: String,
        modelOverride: String?
    ): Result<Unit> {
        if (!Session.isValidSessionId(sessionId)) {
            return Result.failure(IllegalArgumentException("session_id UUID invalide."))
        }

        val executionMode = when (mode.trim().lowercase()) {
            "accept-edits" -> "accept-edits"
            "plan" -> "plan"
            else -> "auto"
        }
        val normalizedModel = modelOverride?.trim()?.takeIf {
            it.isNotEmpty() && !it.equals("default", ignoreCase = true) && !it.equals("auto", ignoreCase = true)
        }

        // 1. Mise à jour optimiste de la conversation
        coordinator.appendOptimisticPrompt(
            sessionId = sessionId,
            prompt = prompt,
            mode = executionMode,
            modelOverride = normalizedModel
        )

        // 2. Ouvre d'abord le flux SSE pour ne manquer aucun token précoce
        coordinator.ensureStreamStarted(
            sessionId = sessionId,
            onReconnected = { runCatching { loadSessionDetail(sessionId) } }
        )

        // 3. Envoie le DTO JSON strictement typé (Zero Raw Command)
        return runCatching {
            apiService.sendPrompt(
                sessionId = sessionId,
                body = PromptRequestDto(
                    prompt = prompt,
                    mode = executionMode,
                    model = normalizedModel
                )
            )
            Unit
        }.onFailure { throwable ->
            coordinator.markPromptSubmissionFailed(
                sessionId = sessionId,
                errorMessage = throwable.localizedMessage
                    ?: "Échec de l'envoi du prompt vers le serveur agy."
            )
        }
    }

    override fun attachStreamIfRunning(sessionId: String) {
        if (Session.isValidSessionId(sessionId)) {
            coordinator.attachStreamIfNotRunning(sessionId) {
                runCatching { loadSessionDetail(sessionId) }
            }
        }
    }

    override fun reconnectActiveStreams() {
        coordinator.reconnectActiveStreams { sid ->
            runCatching { loadSessionDetail(sid) }
        }
    }

    override suspend fun cancelSession(sessionId: String): Result<Unit> {
        if (!Session.isValidSessionId(sessionId)) {
            return Result.failure(IllegalArgumentException("session_id UUID invalide."))
        }
        coordinator.stopLocalStream(sessionId, markCancelled = true)
        return runCatching {
            apiService.cancelSession(sessionId)
            Unit
        }
    }

    override fun markSessionRead(sessionId: String) {
        if (Session.isValidSessionId(sessionId)) {
            coordinator.markRead(sessionId)
        }
    }

    override fun setViewedSession(sessionId: String?) {
        coordinator.setViewedSession(sessionId)
    }

    override fun toggleArchiveLocal(sessionId: String) {
        if (Session.isValidSessionId(sessionId)) {
            coordinator.toggleArchive(sessionId)
        }
    }

    override suspend fun deleteSession(sessionId: String): Result<Unit> {
        if (!Session.isValidSessionId(sessionId)) {
            return Result.failure(IllegalArgumentException("session_id UUID invalide."))
        }
        return runCatching {
            apiService.deleteSession(sessionId)
            coordinator.removeSession(sessionId)
            Unit
        }.onFailure {
            // Si la session n'existe plus côté serveur (404), on la retire quand même localement
            val msg = it.message.orEmpty()
            if (msg.contains("404")) {
                coordinator.removeSession(sessionId)
            }
        }
    }

    private fun parseIsoOrEpoch(isoString: String?, epochMs: Long?): Long {
        if (epochMs != null && epochMs > 0) return epochMs
        if (!isoString.isNullOrBlank()) {
            try {
                return Instant.parse(isoString).toEpochMilli()
            } catch (_: Exception) {
                try {
                    return OffsetDateTime.parse(isoString).toInstant().toEpochMilli()
                } catch (_: Exception) {}
            }
        }
        return System.currentTimeMillis()
    }

    private fun ServerStatusDto.toDomain(): ServerStatus = ServerStatus(
        bridgeVersion = bridgeVersion,
        host = host,
        hostname = hostname,
        cwd = cwd,
        uptimeSeconds = uptimeSeconds,
        sessionsCount = sessionsCount,
        runningSessionsCount = runningSessionsCount,
        defaultModel = defaultModel,
        routerModels = routerModels,
        availableModels = availableModels,
        quotas = ServerQuotas(
            gemini5h = quotas?.gemini5h?.toDomain(),
            geminiWeekly = quotas?.geminiWeekly?.toDomain(),
            claude5h = quotas?.claude5h?.toDomain(),
            claudeWeekly = quotas?.claudeWeekly?.toDomain()
        ),
        todayTokens = todayTokens
    )

    private fun QuotaBucketDto.toDomain(): QuotaBucket = QuotaBucket(
        remainingPct = remainingPct,
        resetInSeconds = resetInSeconds,
        resetTime = resetTime
    )

    private fun TokenUsageDto.toDomain(): TokenUsage = TokenUsage(
        inputTokens = inputTokens,
        outputTokens = outputTokens,
        thinkingTokens = thinkingTokens,
        cacheReadTokens = cacheReadTokens,
        totalTokens = totalTokens
    )

    private fun SessionDto.toRuntimeState(hydrated: Boolean): SessionRuntimeState {
        val created = parseIsoOrEpoch(createdAt, createdAtEpochMs)
        val updated = parseIsoOrEpoch(updatedAt, updatedAtEpochMs ?: createdAtEpochMs)
        val sid = sessionId
        val session = Session(
            sessionId = sid,
            title = title?.takeIf { it.isNotBlank() } ?: "Session ${sid.take(8)}",
            status = status.toSessionStatus(),
            isArchived = archived,
            createdAtEpochMs = created,
            updatedAtEpochMs = updated,
            mode = mode.ifBlank { "auto" },
            activeModel = activeModel?.takeIf { it.isNotBlank() },
            cwd = cwd?.takeIf { it.isNotBlank() },
            agyConversationId = agyConversationId?.takeIf { it.isNotBlank() },
            lastMessagePreview = lastMessagePreview?.takeIf { it.isNotBlank() } ?: lastPrompt,
            messagesCount = messagesCount ?: messages?.size ?: 0,
            lastEventId = lastEventId ?: -1,
            totalUsage = totalUsage?.toDomain()
        )
        val initialMessages = (messages ?: emptyList()).map { it.toDomain() }
        return SessionRuntimeState(
            session = session,
            messages = initialMessages,
            activeToolName = activeTool,
            liveStatusBanner = activeTool?.let { "Outil actif : $it" },
            lastError = error,
            isHydrated = hydrated
        )
    }

    private fun MessageDto.toDomain(): ChatMessage {
        val ts = timestampEpochMs ?: System.currentTimeMillis()
        return when (role.trim().lowercase()) {
            "user" -> ChatMessage.User(
                id = id,
                timestampEpochMs = ts,
                content = content,
                mode = mode,
                modelOverride = modelOverride
            )

            "tool_call", "tool" -> ChatMessage.ToolCall(
                id = id,
                timestampEpochMs = ts,
                toolName = toolName ?: "tool",
                summary = content.ifBlank { "Appel d'outil" },
                argumentsPreview = argumentsPreview,
                outputPreview = outputPreview,
                durationSeconds = durationSeconds,
                status = (toolStatus ?: "success").toToolCallStatus()
            )

            "error" -> ChatMessage.SystemError(
                id = id,
                timestampEpochMs = ts,
                code = code,
                message = content
            )

            else -> ChatMessage.Assistant(
                id = id,
                timestampEpochMs = ts,
                content = content,
                isStreaming = false,
                modelName = modelOverride,
                durationSeconds = durationSeconds,
                usage = usage?.toDomain(),
                numTurns = numTurns
            )
        }
    }
}
