package com.example.widget

import kotlinx.serialization.Serializable

@Serializable
data class Quota(
    val used: Long,
    val total: Long,
    val unit: String = "GB",
    val updatedAt: String // ISO‑8601 timestamp
)

@Serializable
data class QuotaChange(
    val description: String,
    val timestamp: String
)

@Serializable
data class QuotaState(
    val quota: Quota,
    val recentChanges: List<QuotaChange> = emptyList(),
    val isSyncing: Boolean = false
)
