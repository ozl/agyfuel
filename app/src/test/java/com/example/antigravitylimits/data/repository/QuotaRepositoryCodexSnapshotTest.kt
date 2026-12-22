package com.example.antigravitylimits.data.repository

import android.content.Context
import android.content.ContextWrapper
import com.example.antigravitylimits.TestPreferencesDataStore
import com.example.antigravitylimits.data.model.AntigravityLimitsState
import com.example.antigravitylimits.data.model.CategoryQuota
import com.example.antigravitylimits.data.model.CodexPlanLimits
import com.example.antigravitylimits.data.model.QuotaCategory
import com.example.antigravitylimits.data.model.QuotaWindow
import com.example.antigravitylimits.data.model.SourceStatus
import com.example.antigravitylimits.data.storage.LimitsPreferences
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

class QuotaRepositoryCodexSnapshotTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val dummyContext: Context = ContextWrapper(null)

    private class FakeSecureStorage : com.example.antigravitylimits.data.security.SecureBridgeStorage {
        override fun encrypt(plainText: String): Pair<String, String> = Pair("ENC:$plainText", "IV_TEST")
        override fun decrypt(cipherBase64: String, ivBase64: String): String = cipherBase64.removePrefix("ENC:")
    }

    private fun createPreferences(name: String): LimitsPreferences {
        val file = File(tempFolder.root, "$name.preferences_pb")
        val dataStore = TestPreferencesDataStore.create(file)
        return LimitsPreferences(
            context = dummyContext,
            customSecureStorage = FakeSecureStorage(),
            customDataStore = dataStore
        )
    }

    private fun mockOkHttpClient(responseBody: String, statusCode: Int = 200): OkHttpClient {
        return OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(statusCode)
                    .message(if (statusCode == 200) "OK" else "Error")
                    .body(responseBody.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()
    }

    private fun seedAntigravityState(nowMs: Long): AntigravityLimitsState {
        return AntigravityLimitsState(
            tierName = "Antigravity",
            activeModelId = "Gemini 3 Pro",
            categories = listOf(
                CategoryQuota(
                    category = QuotaCategory.GEMINI,
                    title = "Gemini Models",
                    fiveHour = QuotaWindow(name = "5h", remainingPercent = 88, resetTimestampEpochMs = nowMs + 7_200_000L, description = "5h"),
                    weekly = QuotaWindow(name = "Weekly", remainingPercent = 72, resetTimestampEpochMs = nowMs + 400_000_000L, description = "Weekly")
                )
            ),
            observedAtEpochMs = nowMs,
            lastUpdatedEpochMs = nowMs,
            sourceStatus = SourceStatus.LIVE,
            source = "Synthetic Bridge"
        )
    }

    private fun bridgeUnavailableCodexJson(nowMs: Long): String = """
        {
          "observed_at_epoch_ms": $nowMs,
          "source_status": "LIVE",
          "codex_plan": {
            "remaining_percentage": null,
            "reset_at_epoch_ms": null,
            "captured_at_epoch_ms": null,
            "source": "None",
            "source_status": "UNKNOWN"
          },
          "openai_api": {
            "spend_usd": null,
            "budget_limit_usd": null,
            "source_status": "UNAVAILABLE"
          }
        }
    """.trimIndent()

    @Test
    fun saveAndClearManualCodexSnapshotUpdatePersistedAndWidgetStatesWithoutMutatingAgyOrOpenAi() = runBlocking {
        val nowMs = System.currentTimeMillis()
        val futureReset = nowMs + 7_200_000L
        val prefs = createPreferences("save_clear")
        prefs.saveState(seedAntigravityState(nowMs))

        val widgetUpdates = AtomicInteger(0)
        val repo = QuotaRepository(
            context = dummyContext,
            preferences = prefs,
            onWidgetUpdate = { widgetUpdates.incrementAndGet() }
        )

        // 1. Save manual snapshot -> updates both codexStateFlow and stateFlow (widget-backed)
        repo.saveManualCodexSnapshot(percent = 64, resetTimestampEpochMs = futureReset, source = "Manual Snapshot")

        val codexAfterSave = prefs.codexStateFlow.first()
        val limitsAfterSave = prefs.stateFlow.first()
        assertEquals(64, codexAfterSave.planLimits.remainingPercent)
        assertEquals(SourceStatus.LIVE, codexAfterSave.planLimits.sourceStatus)
        assertEquals(futureReset, codexAfterSave.planLimits.resetTimestampEpochMs)
        assertEquals(64, limitsAfterSave.codexState.planLimits.remainingPercent)
        assertEquals(SourceStatus.LIVE, limitsAfterSave.codexState.planLimits.sourceStatus)
        assertEquals(1, widgetUpdates.get())

        // Antigravity quota and OpenAI API usage remain unchanged and separate
        assertEquals(88, limitsAfterSave.geminiQuota?.fiveHour?.remainingPercent)
        assertEquals(72, limitsAfterSave.geminiQuota?.weekly?.remainingPercent)
        assertFalse(codexAfterSave.apiUsage.isConfigured)
        assertNull(codexAfterSave.apiUsage.spendUsd)

        // 2. Clear manual snapshot -> removes from both and never coerces to 0%
        repo.clearManualCodexSnapshot()

        val codexAfterClear = prefs.codexStateFlow.first()
        val limitsAfterClear = prefs.stateFlow.first()
        assertNull(codexAfterClear.planLimits.remainingPercent)
        assertEquals(SourceStatus.UNAVAILABLE, codexAfterClear.planLimits.sourceStatus)
        assertFalse(codexAfterClear.planLimits.isAvailable)
        assertNull(limitsAfterClear.codexState.planLimits.remainingPercent)
        assertEquals(SourceStatus.UNAVAILABLE, limitsAfterClear.codexState.planLimits.sourceStatus)
        assertEquals(2, widgetUpdates.get())
        assertEquals(88, limitsAfterClear.geminiQuota?.fiveHour?.remainingPercent)
    }

    @Test
    fun refreshCodexLimitsPreservesValidAndExhaustedZeroManualSnapshotWhenBridgeUnavailable() = runBlocking {
        val nowMs = System.currentTimeMillis()
        val futureReset = nowMs + 7_200_000L
        val prefs = createPreferences("refresh_preserve")
        prefs.saveBridgeUrl("http://127.0.0.1:8787/quota")
        prefs.saveBridgeAuthToken("synthetic-test-token")
        prefs.saveState(seedAntigravityState(nowMs))

        val widgetUpdates = AtomicInteger(0)
        val repo = QuotaRepository(
            context = dummyContext,
            preferences = prefs,
            customClient = mockOkHttpClient(bridgeUnavailableCodexJson(nowMs)),
            onWidgetUpdate = { widgetUpdates.incrementAndGet() }
        )

        // Valid 64% manual snapshot survives bridge UNAVAILABLE refresh
        repo.saveManualCodexSnapshot(percent = 64, resetTimestampEpochMs = futureReset, source = "Manual Snapshot")
        val refresh64 = repo.refreshCodexLimits()
        assertTrue(refresh64.isSuccess)
        assertEquals(64, prefs.codexStateFlow.first().planLimits.remainingPercent)
        assertEquals(SourceStatus.LIVE, prefs.codexStateFlow.first().planLimits.sourceStatus)
        assertEquals(64, prefs.stateFlow.first().codexState.planLimits.remainingPercent)
        assertFalse(prefs.codexStateFlow.first().apiUsage.isConfigured)

        // Exhausted 0% manual snapshot survives bridge UNAVAILABLE refresh distinct from UNAVAILABLE
        repo.saveManualCodexSnapshot(percent = 0, resetTimestampEpochMs = futureReset, source = "Manual Snapshot")
        val refresh0 = repo.refreshCodexLimits()
        assertTrue(refresh0.isSuccess)
        val plan0 = prefs.stateFlow.first().codexState.planLimits
        assertTrue(plan0.isAvailable)
        assertEquals(0, plan0.remainingPercent)
        assertEquals(SourceStatus.LIVE, plan0.sourceStatus)
        assertTrue(widgetUpdates.get() >= 4)
    }

    @Test
    fun refreshCodexLimitsMarksExpiredOrOlderManualSnapshotStale() = runBlocking {
        val nowMs = System.currentTimeMillis()
        val prefs = createPreferences("refresh_stale")
        prefs.saveBridgeUrl("http://127.0.0.1:8787/quota")
        prefs.saveBridgeAuthToken("synthetic-test-token")
        prefs.saveState(seedAntigravityState(nowMs))

        val repo = QuotaRepository(
            context = dummyContext,
            preferences = prefs,
            customClient = mockOkHttpClient(bridgeUnavailableCodexJson(nowMs)),
            onWidgetUpdate = { }
        )

        // 1. Reset time already passed -> STALE
        repo.saveManualCodexSnapshot(percent = 42, resetTimestampEpochMs = nowMs - 60_000L, source = "Manual Snapshot")
        val refreshExpired = repo.refreshCodexLimits()
        assertTrue(refreshExpired.isSuccess)
        assertEquals(42, prefs.stateFlow.first().codexState.planLimits.remainingPercent)
        assertEquals(SourceStatus.STALE, prefs.stateFlow.first().codexState.planLimits.sourceStatus)

        // 2. Snapshot older than 7 days -> STALE
        val oldSnapshot = CodexPlanLimits(
            remainingPercent = 55,
            resetTimestampEpochMs = nowMs + 7_200_000L,
            capturedAtEpochMs = nowMs - (8L * 86_400_000L),
            source = "Manual Snapshot",
            sourceStatus = SourceStatus.LIVE
        )
        prefs.saveManualCodexSnapshot(oldSnapshot)
        val refreshOld = repo.refreshCodexLimits()
        assertTrue(refreshOld.isSuccess)
        assertEquals(55, prefs.stateFlow.first().codexState.planLimits.remainingPercent)
        assertEquals(SourceStatus.STALE, prefs.stateFlow.first().codexState.planLimits.sourceStatus)
    }

    @Test
    fun refreshLimitsPreservesSavedManualCodexSnapshotWhileUpdatingAntigravityQuota() = runBlocking {
        val nowMs = System.currentTimeMillis() - 5_000L
        val futureReset = nowMs + 7_200_000L
        val prefs = createPreferences("refresh_limits_preserve_codex")
        prefs.saveBridgeUrl("http://127.0.0.1:8787/quota")
        prefs.saveBridgeAuthToken("synthetic-test-token")
        prefs.saveState(seedAntigravityState(nowMs - 60_000L))

        val quotaJson = """
            {
              "schema_version": 1,
              "source": "Synthetic Bridge",
              "tier_name": "Antigravity",
              "active_model": "Gemini 3 Pro",
              "observed_at_epoch_ms": $nowMs,
              "source_status": "LIVE",
              "gemini": {
                "five_hour": { "available": true, "remaining_percentage": 91, "reset_at_epoch_ms": ${nowMs + 18_000_000L} },
                "weekly": { "available": true, "remaining_percentage": 76, "reset_at_epoch_ms": ${nowMs + 400_000_000L} }
              },
              "claude_gpt": {
                "five_hour": { "available": false, "remaining_percentage": null, "reset_at_epoch_ms": null },
                "weekly": { "available": true, "remaining_percentage": 0, "reset_at_epoch_ms": ${nowMs + 400_000_000L} }
              }
            }
        """.trimIndent()

        val widgetUpdates = AtomicInteger(0)
        val repo = QuotaRepository(
            context = dummyContext,
            preferences = prefs,
            customClient = mockOkHttpClient(quotaJson),
            onWidgetUpdate = { widgetUpdates.incrementAndGet() }
        )

        repo.saveManualCodexSnapshot(percent = 64, resetTimestampEpochMs = futureReset, source = "Manual Snapshot")
        val updatesBeforeRefresh = widgetUpdates.get()

        val result = repo.refreshLimits()
        assertTrue(result.isSuccess)

        val persisted = prefs.stateFlow.first()
        // Antigravity quota updated independently
        assertEquals(91, persisted.geminiQuota?.fiveHour?.remainingPercent)
        assertEquals(76, persisted.geminiQuota?.weekly?.remainingPercent)
        assertEquals(0, persisted.claudeGptQuota?.weekly?.remainingPercent)

        // Locally saved manual Codex snapshot preserved when bridge /quota has no Codex data
        assertEquals(64, persisted.codexState.planLimits.remainingPercent)
        assertEquals(SourceStatus.LIVE, persisted.codexState.planLimits.sourceStatus)
        assertEquals(futureReset, persisted.codexState.planLimits.resetTimestampEpochMs)
        assertEquals("Manual Snapshot", persisted.codexState.planLimits.source)

        // OpenAI API usage remains separate and unconfigured
        assertFalse(persisted.codexState.apiUsage.isConfigured)
        assertNull(persisted.codexState.apiUsage.spendUsd)

        // Widget update callback invoked on full refresh
        assertTrue(widgetUpdates.get() > updatesBeforeRefresh)
    }

    @Test
    fun syncFlowFetchesQuotaAndV2CodexAndIsolatesEndpointFailures() = runBlocking {
        val nowMs = System.currentTimeMillis() - 5_000L
        val prefs = createPreferences("sync_v2_isolation")
        prefs.saveBridgeUrl("http://127.0.0.1:8787/quota")
        prefs.saveBridgeAuthToken("synthetic-test-token")

        val quotaJson = """
            {
              "schema_version": 1,
              "source": "Synthetic Bridge",
              "tier_name": "Antigravity",
              "active_model": "Gemini 3 Pro",
              "observed_at_epoch_ms": $nowMs,
              "source_status": "LIVE",
              "gemini": {
                "five_hour": { "available": true, "remaining_percentage": 69, "reset_at_epoch_ms": ${nowMs + 18_000_000L} },
                "weekly": { "available": true, "remaining_percentage": 55, "reset_at_epoch_ms": ${nowMs + 400_000_000L} }
              },
              "claude_gpt": {
                "five_hour": { "available": false, "remaining_percentage": null, "reset_at_epoch_ms": null },
                "weekly": { "available": true, "remaining_percentage": 0, "reset_at_epoch_ms": ${nowMs + 400_000_000L} }
              }
            }
        """.trimIndent()

        val codexV2Json = """
            {
              "schema_version": 1,
              "observed_at_epoch_ms": $nowMs,
              "source_status": "LIVE",
              "codex_plan": {
                "remaining_percentage": 17,
                "reset_at_epoch_ms": null,
                "captured_at_epoch_ms": $nowMs,
                "source": "Manual Codex snapshot via bridge",
                "source_status": "LIVE"
              },
              "work_codex_snapshot": {
                "schema_version": 2,
                "captured_at_epoch_ms": $nowMs,
                "plan": "Plus",
                "work_codex": {
                  "five_hour": { "remaining_percentage": 97, "reset_at_epoch_ms": null, "source_status": "LIVE" },
                  "weekly": { "remaining_percentage": 17, "reset_at_epoch_ms": ${nowMs + 400_000_000L}, "source_status": "LIVE" }
                },
                "dot_daily": { "remaining_percentage": 0, "reset_at_epoch_ms": null, "source_status": "LIVE" }
              },
              "openai_api": { "spend_usd": null, "budget_limit_usd": null, "source_status": "UNAVAILABLE" }
            }
        """.trimIndent()

        var failCodex = false
        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val path = chain.request().url.encodedPath
                if (path.endsWith("/codex") && failCodex) {
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(503)
                        .message("Service Unavailable")
                        .body("{}".toResponseBody("application/json".toMediaType()))
                        .build()
                } else {
                    val body = if (path.endsWith("/codex")) codexV2Json else quotaJson
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(body.toResponseBody("application/json".toMediaType()))
                        .build()
                }
            })
            .build()

        val widgetUpdates = AtomicInteger(0)
        val repo = QuotaRepository(
            context = dummyContext,
            preferences = prefs,
            customClient = client,
            onWidgetUpdate = { widgetUpdates.incrementAndGet() }
        )

        // 1. Both /quota and /codex v2 succeed
        assertTrue(repo.refreshLimits().isSuccess)
        assertTrue(repo.refreshCodexLimits().isSuccess)
        val state1 = prefs.stateFlow.first()
        assertEquals(69, state1.geminiQuota?.fiveHour?.remainingPercent)
        assertEquals("Plus", state1.codexState.workCodex.plan)
        assertEquals(97, state1.codexState.workCodex.fiveHour.remainingPercent)
        assertEquals(17, state1.codexState.workCodex.weekly.remainingPercent)
        assertEquals(0, state1.codexState.workCodex.dotDaily.remainingPercent)
        assertEquals("5H 97% · Wk 17%", state1.codexState.workCodex.expandedSummaryText())
        assertTrue(widgetUpdates.get() >= 2)

        // 2. /codex fails (503) -> preserves last good v2 5H/Wk/Dot values and Antigravity quota
        failCodex = true
        assertTrue(repo.refreshLimits().isSuccess)
        assertTrue(repo.refreshCodexLimits().isFailure)
        val state2 = prefs.stateFlow.first()
        assertEquals(69, state2.geminiQuota?.fiveHour?.remainingPercent)
        assertEquals(97, state2.codexState.workCodex.fiveHour.remainingPercent)
        assertEquals(17, state2.codexState.workCodex.weekly.remainingPercent)
        assertEquals(0, state2.codexState.workCodex.dotDaily.remainingPercent)
    }
}
