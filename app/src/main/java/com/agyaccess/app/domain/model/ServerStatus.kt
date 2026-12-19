package com.agyaccess.app.domain.model

data class QuotaBucket(
    val remainingPct: Double,
    val resetInSeconds: Int = 0,
    val resetTime: String? = null
)

data class ServerQuotas(
    val gemini5h: QuotaBucket? = null,
    val geminiWeekly: QuotaBucket? = null,
    val claude5h: QuotaBucket? = null,
    val claudeWeekly: QuotaBucket? = null
)

data class ServerStatus(
    val bridgeVersion: String = "",
    val host: String = "",
    val hostname: String = "",
    val cwd: String = "/home/ah",
    val uptimeSeconds: Int = 0,
    val sessionsCount: Int = 0,
    val runningSessionsCount: Int = 0,
    val defaultModel: String = "Gemini Hydrogen (Low)",
    val routerModels: Map<String, String> = emptyMap(),
    val availableModels: List<String> = emptyList(),
    val quotas: ServerQuotas = ServerQuotas(),
    val todayTokens: Long = 0L
)

sealed interface ServerHealthState {
    data object Unknown : ServerHealthState
    data object Checking : ServerHealthState
    data class Online(val latencyMs: Long, val version: String = "") : ServerHealthState
    data class Offline(val reason: String) : ServerHealthState
}
