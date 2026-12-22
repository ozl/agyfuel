package com.example.antigravitylimits.data.worker

import com.example.antigravitylimits.data.model.SourceStatus

enum class AlertType(val notificationId: Int) {
    NONE(0),
    FIVE_HOUR_LOW(2001),
    WEEKLY_LOW(2002),
    WEEKLY_RESET_APPROACHING(2003),
    WEEKLY_RESET_COMPLETED(2004),
    DATA_STALE(2005),
    COLLECTOR_OFFLINE(2006),
    SYNC_RESTORED(2007)
}

data class AlertConfig(
    val globalNotificationsEnabled: Boolean = true,
    val hasPermission: Boolean = true,
    val notif5hLowEnabled: Boolean = true,
    val threshold5h: Int = 15,
    val notifWeeklyLowEnabled: Boolean = true,
    val thresholdWeekly: Int = 15,
    val notifWeeklyResetApproachingEnabled: Boolean = true,
    val notifWeeklyResetCompletedEnabled: Boolean = true,
    val notifDataStaleEnabled: Boolean = true,
    val staleThresholdMinutes: Int = 30,
    val notifCollectorOfflineEnabled: Boolean = true,
    val notifSyncRestoredEnabled: Boolean = true
)

data class AlertState(
    val is5hLowLatched: Boolean = false,
    val isWeeklyLowLatched: Boolean = false,
    val isWeeklyResetApproachingLatched: Boolean = false,
    val lastWeeklyResetEpochMs: Long = 0L,
    val isStaleLatched: Boolean = false,
    val isOfflineLatched: Boolean = false
)

data class AlertItem(
    val type: AlertType,
    val title: String,
    val message: String
)

data class AlertDecision(
    val alerts: List<AlertItem>,
    val nextState: AlertState
) {
    val type: AlertType get() = alerts.firstOrNull()?.type ?: AlertType.NONE
    val title: String get() = alerts.firstOrNull()?.title.orEmpty()
    val message: String get() = alerts.firstOrNull()?.message.orEmpty()
}

object AlertEvaluator {

    fun evaluate(
        fiveHourPercent: Int?,
        fiveHourResetEpochMs: Long?,
        weeklyPercent: Int?,
        weeklyResetEpochMs: Long?,
        sourceStatus: SourceStatus = SourceStatus.LIVE,
        observedAtEpochMs: Long = 0L,
        syncError: String? = null,
        currentState: AlertState = AlertState(),
        config: AlertConfig = AlertConfig(),
        currentTimeMs: Long = System.currentTimeMillis()
    ): AlertDecision {
        if (!config.globalNotificationsEnabled || !config.hasPermission) {
            return AlertDecision(emptyList(), currentState)
        }

        val alerts = mutableListOf<AlertItem>()
        var next5hLowLatched = currentState.is5hLowLatched
        var nextWeeklyLowLatched = currentState.isWeeklyLowLatched
        var nextWeeklyResetApproachingLatched = currentState.isWeeklyResetApproachingLatched
        var nextLastWeeklyResetEpochMs = currentState.lastWeeklyResetEpochMs
        var nextStaleLatched = currentState.isStaleLatched
        var nextOfflineLatched = currentState.isOfflineLatched

        // 1. Check Offline / Error condition
        val isOffline = sourceStatus == SourceStatus.ERROR || !syncError.isNullOrBlank()
        if (isOffline) {
            if (!currentState.isOfflineLatched) {
                if (config.notifCollectorOfflineEnabled) {
                    alerts.add(
                        AlertItem(
                            type = AlertType.COLLECTOR_OFFLINE,
                            title = "Collector Offline",
                            message = "Cannot connect to Antigravity collector bridge."
                        )
                    )
                }
                nextOfflineLatched = true
            }
            // Offline suppresses all quota alerts
            return AlertDecision(
                alerts = alerts,
                nextState = currentState.copy(isOfflineLatched = nextOfflineLatched)
            )
        } else if (currentState.isOfflineLatched) {
            // Recovered from offline
            if (sourceStatus == SourceStatus.LIVE || sourceStatus == SourceStatus.CACHED) {
                if (config.notifSyncRestoredEnabled) {
                    alerts.add(
                        AlertItem(
                            type = AlertType.SYNC_RESTORED,
                            title = "Sync Restored",
                            message = "Connected to Antigravity collector bridge."
                        )
                    )
                }
                nextOfflineLatched = false
            }
        }

        // 2. Check Data Stale condition
        val isStale = (sourceStatus == SourceStatus.STALE) ||
                (observedAtEpochMs > 0L && (currentTimeMs - observedAtEpochMs) > config.staleThresholdMinutes * 60_000L)
        if (isStale && sourceStatus != SourceStatus.UNAVAILABLE) {
            if (!currentState.isStaleLatched) {
                if (config.notifDataStaleEnabled) {
                    alerts.add(
                        AlertItem(
                            type = AlertType.DATA_STALE,
                            title = "Telemetry Stale",
                            message = "Antigravity quota data has not refreshed in over ${config.staleThresholdMinutes} minutes."
                        )
                    )
                }
                nextStaleLatched = true
            }
        } else if (sourceStatus == SourceStatus.LIVE || sourceStatus == SourceStatus.CACHED) {
            nextStaleLatched = false
        }

        // 3. Quota alert suppression:
        // "Suppress quota alerts when telemetry is STALE, ERROR, UNAVAILABLE, or otherwise unverified."
        val isTelemetryVerified = (sourceStatus == SourceStatus.LIVE || sourceStatus == SourceStatus.CACHED) && !isStale
        if (!isTelemetryVerified) {
            return AlertDecision(
                alerts = alerts,
                nextState = currentState.copy(
                    isOfflineLatched = nextOfflineLatched,
                    isStaleLatched = nextStaleLatched
                )
            )
        }

        // 4. Weekly Reset Completed (100% and epoch advanced)
        if (weeklyPercent != null && weeklyPercent >= 100 && weeklyResetEpochMs != null && weeklyResetEpochMs > 0L) {
            if (currentState.lastWeeklyResetEpochMs > 0L && weeklyResetEpochMs != currentState.lastWeeklyResetEpochMs) {
                if (config.notifWeeklyResetCompletedEnabled) {
                    alerts.add(
                        AlertItem(
                            type = AlertType.WEEKLY_RESET_COMPLETED,
                            title = "Antigravity Weekly Quota Reset",
                            message = "Your weekly compute quota has fully reset to 100%."
                        )
                    )
                }
                nextLastWeeklyResetEpochMs = weeklyResetEpochMs
                nextWeeklyResetApproachingLatched = false
                nextWeeklyLowLatched = false
            } else if (currentState.lastWeeklyResetEpochMs == 0L) {
                nextLastWeeklyResetEpochMs = weeklyResetEpochMs
            }
        } else if (weeklyResetEpochMs != null && weeklyResetEpochMs > 0L) {
            nextLastWeeklyResetEpochMs = weeklyResetEpochMs
        }

        // 5. Weekly Reset Approaching (within 12h of reset timestamp)
        if (weeklyResetEpochMs != null && weeklyResetEpochMs > currentTimeMs) {
            val msToReset = weeklyResetEpochMs - currentTimeMs
            if (msToReset in 1..(12 * 3600_000L)) {
                if (!currentState.isWeeklyResetApproachingLatched) {
                    if (config.notifWeeklyResetApproachingEnabled) {
                        alerts.add(
                            AlertItem(
                                type = AlertType.WEEKLY_RESET_APPROACHING,
                                title = "Weekly Reset Approaching",
                                message = "Weekly compute quota resets in less than 12 hours."
                            )
                        )
                    }
                    nextWeeklyResetApproachingLatched = true
                }
            } else if (msToReset > 12 * 3600_000L) {
                nextWeeklyResetApproachingLatched = false
            }
        }

        // 6. 5-Hour Low Quota Check
        if (fiveHourPercent != null) {
            if (fiveHourPercent <= config.threshold5h) {
                if (!currentState.is5hLowLatched) {
                    if (config.notif5hLowEnabled) {
                        alerts.add(
                            AlertItem(
                                type = AlertType.FIVE_HOUR_LOW,
                                title = "Antigravity 5-Hour Quota Low",
                                message = "Gemini 5-hour limit is down to $fiveHourPercent%. Pacing recommended."
                            )
                        )
                    }
                    next5hLowLatched = true
                }
            } else {
                next5hLowLatched = false
            }
        }

        // 7. Weekly Low Quota Check
        if (weeklyPercent != null) {
            if (weeklyPercent <= config.thresholdWeekly) {
                if (!currentState.isWeeklyLowLatched) {
                    if (config.notifWeeklyLowEnabled) {
                        alerts.add(
                            AlertItem(
                                type = AlertType.WEEKLY_LOW,
                                title = "Antigravity Weekly Quota Low",
                                message = "Weekly compute quota is down to $weeklyPercent%."
                            )
                        )
                    }
                    nextWeeklyLowLatched = true
                }
            } else {
                nextWeeklyLowLatched = false
            }
        }

        return AlertDecision(
            alerts = alerts,
            nextState = AlertState(
                is5hLowLatched = next5hLowLatched,
                isWeeklyLowLatched = nextWeeklyLowLatched,
                isWeeklyResetApproachingLatched = nextWeeklyResetApproachingLatched,
                lastWeeklyResetEpochMs = nextLastWeeklyResetEpochMs,
                isStaleLatched = nextStaleLatched,
                isOfflineLatched = nextOfflineLatched
            )
        )
    }
}
