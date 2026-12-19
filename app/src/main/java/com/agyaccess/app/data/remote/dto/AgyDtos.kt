package com.agyaccess.app.data.remote.dto

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * DTOs réseau strictement typés (Zero Raw Command).
 * Aucune commande shell ni argument système brut n'est jamais construit côté client.
 */

@Serializable
data class HealthResponseDto(
    @SerialName("status") val status: String = "ok",
    @SerialName("host") val host: String = "",
    @SerialName("version") val version: String = "",
    @SerialName("uptime_seconds") val uptimeSeconds: Int = 0
)

@Serializable
data class QuotaBucketDto(
    @SerialName("remaining_pct") val remainingPct: Double = 100.0,
    @SerialName("reset_in_seconds") val resetInSeconds: Int = 0,
    @SerialName("reset_time") val resetTime: String? = null
)

@Serializable
data class ServerQuotasDto(
    @SerialName("gemini_5h") val gemini5h: QuotaBucketDto? = null,
    @SerialName("gemini_weekly") val geminiWeekly: QuotaBucketDto? = null,
    @SerialName("claude_5h") val claude5h: QuotaBucketDto? = null,
    @SerialName("claude_weekly") val claudeWeekly: QuotaBucketDto? = null
)

@Serializable
data class ServerStatusDto(
    @SerialName("bridge_version") val bridgeVersion: String = "",
    @SerialName("host") val host: String = "",
    @SerialName("hostname") val hostname: String = "",
    @SerialName("cwd") val cwd: String = "/home/ah",
    @SerialName("uptime_seconds") val uptimeSeconds: Int = 0,
    @SerialName("sessions_count") val sessionsCount: Int = 0,
    @SerialName("running_sessions_count") val runningSessionsCount: Int = 0,
    @SerialName("default_model") val defaultModel: String = "Gemini Hydrogen (Low)",
    @SerialName("router_models") val routerModels: Map<String, String> = emptyMap(),
    @SerialName("available_models") val availableModels: List<String> = emptyList(),
    @SerialName("quotas") val quotas: ServerQuotasDto? = null,
    @SerialName("today_tokens") val todayTokens: Long = 0L
)

@Serializable
data class TokenUsageDto(
    @SerialName("input_tokens") val inputTokens: Int = 0,
    @SerialName("output_tokens") val outputTokens: Int = 0,
    @SerialName("thinking_tokens") val thinkingTokens: Int = 0,
    @SerialName("cache_read_tokens") val cacheReadTokens: Int = 0,
    @SerialName("total_tokens") val totalTokens: Int = 0
)

@Serializable
data class SessionsListResponseDto(
    @SerialName("sessions") val sessions: List<SessionDto> = emptyList(),
    @SerialName("count") val count: Int = 0
)

@Serializable
data class SessionDto(
    @SerialName("session_id") val rawSessionId: String? = null,
    @SerialName("id") val rawId: String? = null,
    @SerialName("agy_conversation_id") val agyConversationId: String? = null,
    @SerialName("title") val title: String? = null,
    @SerialName("status") val status: String = "idle",
    @SerialName("mode") val mode: String = "auto",
    @SerialName("archived") val archived: Boolean = false,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
    @SerialName("created_at_epoch_ms") val createdAtEpochMs: Long? = null,
    @SerialName("updated_at_epoch_ms") val updatedAtEpochMs: Long? = null,
    @SerialName("active_model") val activeModel: String? = null,
    @SerialName("cwd") val cwd: String? = null,
    @SerialName("last_prompt") val lastPrompt: String? = null,
    @SerialName("last_message_preview") val lastMessagePreview: String? = null,
    @SerialName("active_tool") val activeTool: String? = null,
    @SerialName("error") val error: String? = null,
    @SerialName("events_count") val eventsCount: Int? = null,
    @SerialName("last_event_id") val lastEventId: Int? = null,
    @SerialName("messages_count") val messagesCount: Int? = null,
    @SerialName("total_usage") val totalUsage: TokenUsageDto? = null,
    @SerialName("messages") val messages: List<MessageDto>? = null
) {
    val sessionId: String
        get() = rawSessionId ?: rawId ?: ""
}

@Serializable
data class MessageDto(
    @SerialName("id") val id: String,
    @SerialName("role") val role: String, // "user" | "assistant" | "tool_call" | "error"
    @SerialName("content") val content: String = "",
    @SerialName("timestamp") val timestampEpochMs: Long? = null,
    @SerialName("tool_name") val toolName: String? = null,
    @SerialName("tool_status") val toolStatus: String? = null,
    @SerialName("arguments_preview") val argumentsPreview: String? = null,
    @SerialName("output_preview") val outputPreview: String? = null,
    @SerialName("duration_seconds") val durationSeconds: Double? = null,
    @SerialName("mode") val mode: String? = null,
    @SerialName("model_override") val modelOverride: String? = null,
    @SerialName("usage") val usage: TokenUsageDto? = null,
    @SerialName("num_turns") val numTurns: Int? = null,
    @SerialName("code") val code: String? = null
)

@Serializable
data class CreateSessionRequestDto(
    @SerialName("title") val title: String? = null
)

@Serializable
data class UpdateSessionRequestDto(
    @SerialName("title") val title: String
)

@Serializable
data class CreateSessionResponseDto(
    @SerialName("session_id") val rawSessionId: String? = null,
    @SerialName("id") val rawId: String? = null,
    @SerialName("agy_conversation_id") val agyConversationId: String? = null,
    @SerialName("title") val title: String? = null,
    @SerialName("status") val status: String = "idle",
    @SerialName("mode") val mode: String = "auto",
    @SerialName("active_model") val activeModel: String? = null,
    @SerialName("cwd") val cwd: String? = null,
    @SerialName("created_at") val createdAt: String? = null,
    @SerialName("updated_at") val updatedAt: String? = null,
    @SerialName("created_at_epoch_ms") val createdAtEpochMs: Long? = null
) {
    val sessionId: String
        get() = rawSessionId ?: rawId ?: ""
}

/**
 * Payload exact pour `POST /api/v1/sessions/{session_id}/prompt` :
 * `{"prompt": "texte utilisateur", "mode": "auto"|"accept-edits"|"plan", "model": "..."}`
 */
@Serializable
data class PromptRequestDto(
    @SerialName("prompt") val prompt: String,
    @SerialName("mode") val mode: String = "auto",
    @SerialName("model") val model: String? = null
)

@Serializable
data class PromptAcceptedResponseDto(
    @SerialName("accepted") val accepted: Boolean = true,
    @SerialName("session_id") val sessionId: String? = null,
    @SerialName("status") val status: String = "running",
    @SerialName("mode") val mode: String? = null,
    @SerialName("model") val model: String? = null,
    @SerialName("turn_id") val turnId: Int? = null,
    @SerialName("prompt") val prompt: String? = null
)

@Serializable
data class CancelResponseDto(
    @SerialName("cancelled") val cancelled: Boolean = true,
    @SerialName("session_id") val sessionId: String? = null,
    @SerialName("status") val status: String = "idle",
    @SerialName("active") val active: Boolean = false,
    @SerialName("signal") val signal: String? = null
)

@Serializable
data class DeleteSessionResponseDto(
    @SerialName("deleted") val deleted: Boolean = true,
    @SerialName("session_id") val sessionId: String? = null
)

// --- DTOs des événements SSE (`GET /api/v1/sessions/{session_id}/stream`) ---

@Serializable
data class SseTokenPayloadDto(
    @SerialName("text") val text: String = "",
    @SerialName("delta") val delta: String? = null,
    @SerialName("message_id") val messageId: String? = null
)

@Serializable
data class SseStatusUpdatePayloadDto(
    @SerialName("status") val status: String = "running",
    @SerialName("detail") val detail: String = "",
    @SerialName("message") val message: String? = null
)

@Serializable
data class SseToolCallPayloadDto(
    @SerialName("call_id") val callId: String? = null,
    @SerialName("tool_name") val toolName: String = "tool",
    @SerialName("summary") val summary: String = "",
    @SerialName("arguments_preview") val argumentsPreview: String? = null,
    @SerialName("output_preview") val outputPreview: String? = null,
    @SerialName("duration_seconds") val durationSeconds: Double? = null,
    @SerialName("status") val status: String = "running"
)

@Serializable
data class SseErrorPayloadDto(
    @SerialName("code") val code: String? = null,
    @SerialName("message") val message: String = "Erreur inconnue de l'agent.",
    @SerialName("recoverable") val recoverable: Boolean = true
)
