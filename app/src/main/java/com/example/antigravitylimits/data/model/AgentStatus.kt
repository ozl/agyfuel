package com.example.antigravitylimits.data.model

import kotlinx.serialization.Serializable

@Serializable
data class AgentStatusSnapshot(
    val schemaVersion: Int = 1,
    val available: Boolean = false,
    val machine: String? = null,
    val sessions: List<AgentSession> = emptyList()
)

@Serializable
data class AgentSession(
    val id: String,
    val providerId: String,
    val displayName: String,
    val transport: String,
    val state: String,
    val needsDecision: Boolean = false,
    val updatedAt: String,
    val resumeUrl: String? = null
)

fun AgentSession.safeState(): String = when (state.lowercase()) {
    "running", "idle", "waiting", "failed", "stopped" -> state.lowercase()
    else -> "unknown"
}

fun AgentSession.safeTransport(): String = when (transport.lowercase()) {
    "native", "acp" -> transport.lowercase()
    else -> "unknown"
}

fun AgentSession.safeResumeUrl(): String? = resumeUrl
    ?.takeIf { it.length <= 512 && !it.any(Char::isWhitespace) }
    ?.takeIf { it.startsWith("https://") || it.startsWith("antigravity://") }
