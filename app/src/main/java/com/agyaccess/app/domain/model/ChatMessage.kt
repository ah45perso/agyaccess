package com.agyaccess.app.domain.model

import java.util.UUID

enum class ToolCallStatus {
    RUNNING,
    SUCCESS,
    FAILED
}

data class TokenUsage(
    val inputTokens: Int = 0,
    val outputTokens: Int = 0,
    val thinkingTokens: Int = 0,
    val cacheReadTokens: Int = 0,
    val totalTokens: Int = 0
) {
    val hasAnyTokens: Boolean
        get() = totalTokens > 0 || inputTokens > 0 || outputTokens > 0
}

/**
 * Modèle scellé représentant un élément de l'historique d'une session agy.
 */
sealed interface ChatMessage {
    val id: String
    val timestampEpochMs: Long

    data class User(
        override val id: String = UUID.randomUUID().toString(),
        override val timestampEpochMs: Long = System.currentTimeMillis(),
        val content: String,
        val mode: String? = null,
        val modelOverride: String? = null
    ) : ChatMessage

    data class Assistant(
        override val id: String = UUID.randomUUID().toString(),
        override val timestampEpochMs: Long = System.currentTimeMillis(),
        val content: String,
        val isStreaming: Boolean = false,
        val wasCancelled: Boolean = false,
        val modelName: String? = null,
        val durationSeconds: Double? = null,
        val usage: TokenUsage? = null,
        val numTurns: Int? = null
    ) : ChatMessage

    data class ToolCall(
        override val id: String = UUID.randomUUID().toString(),
        override val timestampEpochMs: Long = System.currentTimeMillis(),
        val toolName: String,
        val summary: String,
        val argumentsPreview: String? = null,
        val outputPreview: String? = null,
        val durationSeconds: Double? = null,
        val status: ToolCallStatus = ToolCallStatus.RUNNING
    ) : ChatMessage

    data class SystemError(
        override val id: String = UUID.randomUUID().toString(),
        override val timestampEpochMs: Long = System.currentTimeMillis(),
        val code: String?,
        val message: String,
        val recoverable: Boolean = true
    ) : ChatMessage
}
