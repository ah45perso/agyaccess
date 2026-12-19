package com.agyaccess.app.domain.usecase

import com.agyaccess.app.domain.model.ServerHealthState
import com.agyaccess.app.domain.model.ServerStatus
import com.agyaccess.app.domain.model.Session
import com.agyaccess.app.domain.model.SessionRuntimeState
import com.agyaccess.app.domain.repository.AgyRepository
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

class ObserveSessionsRuntimeUseCase @Inject constructor(
    private val repository: AgyRepository
) {
    operator fun invoke(): StateFlow<Map<String, SessionRuntimeState>> =
        repository.sessionsRuntime
}

class CheckHealthUseCase @Inject constructor(
    private val repository: AgyRepository
) {
    suspend operator fun invoke(): Result<ServerHealthState.Online> =
        repository.checkHealth()
}

class FetchServerStatusUseCase @Inject constructor(
    private val repository: AgyRepository
) {
    suspend operator fun invoke(): Result<ServerStatus> =
        repository.fetchServerStatus()
}

class RefreshSessionsUseCase @Inject constructor(
    private val repository: AgyRepository
) {
    suspend operator fun invoke(): Result<List<Session>> =
        repository.refreshSessions()
}

class LoadSessionDetailUseCase @Inject constructor(
    private val repository: AgyRepository
) {
    suspend operator fun invoke(sessionId: String): Result<SessionRuntimeState> {
        if (!Session.isValidSessionId(sessionId)) {
            return Result.failure(IllegalArgumentException("Identifiant de session UUID invalide."))
        }
        return repository.loadSessionDetail(sessionId)
    }
}

class CreateSessionUseCase @Inject constructor(
    private val repository: AgyRepository
) {
    suspend operator fun invoke(title: String? = null): Result<Session> =
        repository.createSession(title)
}

class RenameSessionUseCase @Inject constructor(
    private val repository: AgyRepository
) {
    suspend operator fun invoke(sessionId: String, title: String): Result<Session> {
        if (!Session.isValidSessionId(sessionId)) {
            return Result.failure(IllegalArgumentException("Identifiant de session UUID invalide."))
        }
        val cleaned = title.trim()
        if (cleaned.isEmpty()) {
            return Result.failure(IllegalArgumentException("Le titre ne peut pas être vide."))
        }
        return repository.renameSession(sessionId, cleaned)
    }
}

class SendPromptUseCase @Inject constructor(
    private val repository: AgyRepository
) {
    suspend operator fun invoke(
        sessionId: String,
        prompt: String,
        mode: String = "auto",
        modelOverride: String? = null
    ): Result<Unit> {
        if (!Session.isValidSessionId(sessionId)) {
            return Result.failure(IllegalArgumentException("Identifiant de session UUID invalide."))
        }
        return repository.sendPrompt(
            sessionId = sessionId,
            prompt = prompt,
            mode = mode,
            modelOverride = modelOverride
        )
    }
}

class CancelSessionUseCase @Inject constructor(
    private val repository: AgyRepository
) {
    suspend operator fun invoke(sessionId: String): Result<Unit> {
        if (!Session.isValidSessionId(sessionId)) {
            return Result.failure(IllegalArgumentException("Identifiant de session UUID invalide."))
        }
        return repository.cancelSession(sessionId)
    }
}
