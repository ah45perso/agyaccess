package com.agyaccess.app.data.remote.sse

import com.agyaccess.app.data.remote.dto.SseErrorPayloadDto
import com.agyaccess.app.data.remote.dto.SseStatusUpdatePayloadDto
import com.agyaccess.app.data.remote.dto.SseTokenPayloadDto
import com.agyaccess.app.data.remote.dto.SseToolCallPayloadDto
import com.agyaccess.app.domain.model.SessionStatus
import com.agyaccess.app.domain.model.StreamEvent
import com.agyaccess.app.domain.model.TokenUsage
import com.agyaccess.app.domain.model.ToolCallStatus
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Parseur universel des événements SSE émis par `GET /api/v1/sessions/{session_id}/stream`.
 *
 * Supporte :
 * 1. Les événements SSE standards (`token`, `status_update`, `tool_call`, `done`, `error`).
 * 2. Les événements natifs `agy --output-format stream-json` enrichis par agy-bridge v2
 *    (`init`, `step_update` avec `tool`/`tool_call`/`agent_response`, `result` avec usage/durée/erreur,
 *    `done`, `stderr`, `raw`).
 */
@Singleton
class AgySseEventParser @Inject constructor(
    private val json: Json
) {
    fun parse(eventId: String?, eventType: String?, rawData: String): StreamEvent? {
        val trimmed = rawData.trim()
        val normalizedType = eventType?.trim()?.lowercase()

        if (trimmed.isEmpty()) {
            return if (normalizedType == "done") StreamEvent.Done(eventId = eventId) else null
        }

        return runCatching {
            val jsonElement = runCatching { json.parseToJsonElement(trimmed) }.getOrNull()
            val jsonObject = jsonElement as? JsonObject
            val payloadEventType = jsonObject?.get("event")?.jsonPrimitive?.contentOrNull?.lowercase()

            val effectiveType = payloadEventType ?: normalizedType ?: inferTypeFromJson(jsonObject)

            when (effectiveType) {
                "init" -> parseInit(eventId, jsonObject)
                "step_update" -> parseStepUpdate(eventId, jsonObject)
                "result" -> parseResult(eventId, jsonObject)
                "stderr" -> {
                    val msg = jsonObject?.get("message")?.jsonPrimitive?.contentOrNull.orEmpty()
                    if (msg.isBlank()) {
                        null
                    } else {
                        StreamEvent.StatusUpdate(
                            eventId = eventId,
                            status = SessionStatus.RUNNING,
                            detail = msg
                        )
                    }
                }
                "raw" -> {
                    val text = jsonObject?.get("text")?.jsonPrimitive?.contentOrNull
                        ?: jsonObject?.get("data")?.jsonPrimitive?.contentOrNull
                        ?: trimmed
                    StreamEvent.Token(
                        eventId = eventId,
                        text = text
                    )
                }

                // Événements SSE du contrat standard
                "token" -> {
                    val dto = json.decodeFromString<SseTokenPayloadDto>(trimmed)
                    val chunk = dto.delta ?: dto.text
                    StreamEvent.Token(
                        eventId = eventId,
                        text = chunk,
                        messageId = dto.messageId
                    )
                }

                "status_update" -> {
                    val dto = json.decodeFromString<SseStatusUpdatePayloadDto>(trimmed)
                    StreamEvent.StatusUpdate(
                        eventId = eventId,
                        status = dto.status.toSessionStatus(),
                        detail = dto.detail.ifBlank { dto.message.orEmpty() }
                    )
                }

                "tool_call" -> {
                    val dto = json.decodeFromString<SseToolCallPayloadDto>(trimmed)
                    StreamEvent.ToolCall(
                        eventId = eventId,
                        callId = dto.callId ?: UUID.randomUUID().toString(),
                        toolName = dto.toolName,
                        summary = dto.summary.ifBlank { "Exécution de ${dto.toolName}" },
                        argumentsPreview = dto.argumentsPreview,
                        outputPreview = dto.outputPreview,
                        durationSeconds = dto.durationSeconds,
                        toolStatus = dto.status.toToolCallStatus()
                    )
                }

                "done" -> {
                    val statusValue = jsonObject?.get("status")?.jsonPrimitive?.contentOrNull
                    val finishReason = statusValue
                        ?: jsonObject?.get("finish_reason")?.jsonPrimitive?.contentOrNull
                        ?: "completed"
                    val errorText = jsonObject?.get("error")?.jsonPrimitive?.contentOrNull
                    val activeModel = jsonObject?.get("active_model")?.jsonPrimitive?.contentOrNull
                    StreamEvent.Done(
                        eventId = eventId,
                        finishReason = finishReason,
                        status = statusValue,
                        error = errorText,
                        activeModel = activeModel
                    )
                }

                "error" -> {
                    val dto = json.decodeFromString<SseErrorPayloadDto>(trimmed)
                    StreamEvent.Error(
                        eventId = eventId,
                        code = dto.code,
                        message = dto.message,
                        recoverable = dto.recoverable
                    )
                }

                else -> {
                    if (jsonObject?.containsKey("text") == true || jsonObject?.containsKey("delta") == true) {
                        val dto = json.decodeFromString<SseTokenPayloadDto>(trimmed)
                        StreamEvent.Token(
                            eventId = eventId,
                            text = dto.delta ?: dto.text,
                            messageId = dto.messageId
                        )
                    } else {
                        null
                    }
                }
            }
        }.getOrElse { error ->
            StreamEvent.Error(
                eventId = eventId,
                code = "PARSE_ERROR",
                message = "Événement SSE illisible : ${error.localizedMessage}",
                recoverable = true
            )
        }
    }

    private fun inferTypeFromJson(obj: JsonObject?): String? {
        if (obj == null) return null
        return when {
            obj.containsKey("init") -> "init"
            obj.containsKey("step_update") -> "step_update"
            obj.containsKey("result") -> "result"
            obj.containsKey("text") || obj.containsKey("delta") -> "token"
            obj.containsKey("finish_reason") -> "done"
            obj.containsKey("code") && obj.containsKey("message") -> "error"
            else -> null
        }
    }

    private fun parseInit(eventId: String?, root: JsonObject?): StreamEvent.Init {
        val initObj = root?.get("init")?.let { runCatching { it.jsonObject }.getOrNull() }
        val convId = root?.get("conversation_id")?.jsonPrimitive?.contentOrNull
        return StreamEvent.Init(
            eventId = eventId,
            model = initObj?.get("model")?.jsonPrimitive?.contentOrNull,
            cwd = initObj?.get("cwd")?.jsonPrimitive?.contentOrNull,
            conversationId = convId,
            permissionMode = initObj?.get("permission_mode")?.jsonPrimitive?.contentOrNull
        )
    }

    private fun parseStepUpdate(eventId: String?, root: JsonObject?): StreamEvent? {
        val stepUpdate = root?.get("step_update")?.let { runCatching { it.jsonObject }.getOrNull() }
            ?: return null

        val stepType = stepUpdate["step_type"]?.jsonPrimitive?.contentOrNull?.lowercase()
        val textDelta = stepUpdate["text_delta"]?.jsonPrimitive?.contentOrNull
        val state = stepUpdate["state"]?.jsonPrimitive?.contentOrNull
        val stepIndex = stepUpdate["step_index"]?.jsonPrimitive?.intOrNull
        val messageId = stepUpdate["message_id"]?.jsonPrimitive?.contentOrNull

        if (stepType == "user_input") {
            return null
        }

        if (stepType == "agent_response") {
            if (!textDelta.isNullOrEmpty()) {
                return StreamEvent.Token(
                    eventId = eventId,
                    text = textDelta,
                    messageId = messageId
                )
            }
            // Étape intermédiaire de réflexion avant appel d'outil
            return if (state.equals("ACTIVE", ignoreCase = true)) {
                StreamEvent.StatusUpdate(
                    eventId = eventId,
                    status = SessionStatus.RUNNING,
                    detail = "Réflexion en cours…"
                )
            } else {
                null
            }
        }

        if (stepType == "tool" || stepType == "tool_call") {
            val toolInfo = stepUpdate["tool_info"]?.let { runCatching { it.jsonObject }.getOrNull() }
            val toolName = stepUpdate["tool_name"]?.jsonPrimitive?.contentOrNull
                ?: toolInfo?.get("name")?.jsonPrimitive?.contentOrNull
                ?: "tool"

            val callId = stepUpdate["call_id"]?.jsonPrimitive?.contentOrNull
                ?: stepIndex?.let { "step-$it" }
                ?: UUID.randomUUID().toString()

            val parametersObj = toolInfo?.get("parameters")?.let { runCatching { it.jsonObject }.getOrNull() }
            val summary = stepUpdate["summary"]?.jsonPrimitive?.contentOrNull
                ?.takeIf { it.isNotBlank() }
                ?: deriveToolSummary(toolName, parametersObj)

            val argsPreview = stepUpdate["arguments_preview"]?.jsonPrimitive?.contentOrNull
                ?: parametersObj?.toString()
            val outputPreview = stepUpdate["output_preview"]?.jsonPrimitive?.contentOrNull
                ?: toolInfo?.get("output")?.jsonPrimitive?.contentOrNull
                ?: toolInfo?.get("error")?.jsonPrimitive?.contentOrNull
            val durationSeconds = stepUpdate["duration_seconds"]?.jsonPrimitive?.doubleOrNull

            val explicitStatus = stepUpdate["tool_status"]?.jsonPrimitive?.contentOrNull
            val hasError = !toolInfo?.get("error")?.jsonPrimitive?.contentOrNull.isNullOrBlank()
            val toolStatus = when {
                !explicitStatus.isNullOrBlank() -> explicitStatus.toToolCallStatus()
                hasError || state.equals("ERROR", ignoreCase = true) || state.equals("FAILED", ignoreCase = true) ->
                    ToolCallStatus.FAILED
                state.equals("DONE", ignoreCase = true) -> ToolCallStatus.SUCCESS
                else -> ToolCallStatus.RUNNING
            }

            return StreamEvent.ToolCall(
                eventId = eventId,
                callId = callId,
                toolName = toolName,
                summary = summary,
                argumentsPreview = argsPreview,
                outputPreview = outputPreview,
                durationSeconds = durationSeconds,
                toolStatus = toolStatus
            )
        }

        return if (!state.isNullOrBlank() && !stepType.isNullOrBlank()) {
            StreamEvent.StatusUpdate(
                eventId = eventId,
                status = state.toSessionStatus(),
                detail = stepType
            )
        } else {
            null
        }
    }

    private fun parseResult(eventId: String?, root: JsonObject?): StreamEvent {
        val result = root?.get("result")?.let { runCatching { it.jsonObject }.getOrNull() }
        val status = result?.get("status")?.jsonPrimitive?.contentOrNull ?: "SUCCESS"
        val responseText = result?.get("response")?.jsonPrimitive?.contentOrNull
        val errorText = result?.get("error")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val durationSeconds = result?.get("duration_seconds")?.jsonPrimitive?.doubleOrNull
        val numTurns = result?.get("num_turns")?.jsonPrimitive?.intOrNull
        val usage = result?.get("usage")?.let { runCatching { it.jsonObject }.getOrNull() }
            ?.let(::parseTokenUsage)

        return StreamEvent.TurnResult(
            eventId = eventId,
            status = status,
            responseText = responseText,
            error = errorText,
            durationSeconds = durationSeconds,
            usage = usage,
            numTurns = numTurns
        )
    }

    private fun parseTokenUsage(obj: JsonObject): TokenUsage = TokenUsage(
        inputTokens = obj["input_tokens"]?.jsonPrimitive?.intOrNull ?: 0,
        outputTokens = obj["output_tokens"]?.jsonPrimitive?.intOrNull ?: 0,
        thinkingTokens = obj["thinking_tokens"]?.jsonPrimitive?.intOrNull ?: 0,
        cacheReadTokens = obj["cache_read_tokens"]?.jsonPrimitive?.intOrNull ?: 0,
        totalTokens = obj["total_tokens"]?.jsonPrimitive?.intOrNull ?: 0
    )

    private fun deriveToolSummary(toolName: String, params: JsonObject?): String {
        if (params == null) return "Exécution de $toolName"
        val cmd = params["CommandLine"]?.jsonPrimitive?.contentOrNull
            ?: params["command"]?.jsonPrimitive?.contentOrNull
        if (!cmd.isNullOrBlank()) {
            val firstLine = cmd.lineSequence().firstOrNull()?.trim().orEmpty()
            return "$ ${firstLine.take(90)}"
        }
        val path = params["Path"]?.jsonPrimitive?.contentOrNull
            ?: params["AbsolutePath"]?.jsonPrimitive?.contentOrNull
            ?: params["TargetFile"]?.jsonPrimitive?.contentOrNull
        if (!path.isNullOrBlank()) {
            return "$toolName : ${path.substringAfterLast('/')}"
        }
        val query = params["Query"]?.jsonPrimitive?.contentOrNull
            ?: params["query"]?.jsonPrimitive?.contentOrNull
        if (!query.isNullOrBlank()) {
            return "$toolName : ${query.take(80)}"
        }
        return "Exécution de $toolName"
    }

    companion object {
        fun String.toSessionStatus(): SessionStatus = when (trim().lowercase()) {
            "running", "streaming", "thinking", "executing", "active" -> SessionStatus.RUNNING
            "waiting", "queued", "pending" -> SessionStatus.WAITING
            "completed", "done", "finished", "success" -> SessionStatus.COMPLETED
            "error", "failed" -> SessionStatus.ERROR
            else -> SessionStatus.IDLE
        }

        fun String.toToolCallStatus(): ToolCallStatus = when (trim().lowercase()) {
            "success", "completed", "done", "ok" -> ToolCallStatus.SUCCESS
            "failed", "error" -> ToolCallStatus.FAILED
            else -> ToolCallStatus.RUNNING
        }
    }
}
