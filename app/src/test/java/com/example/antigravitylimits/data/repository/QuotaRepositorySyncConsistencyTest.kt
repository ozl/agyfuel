package com.example.antigravitylimits.data.repository

import android.content.Context
import android.content.ContextWrapper
import com.example.antigravitylimits.TestPreferencesDataStore
import com.example.antigravitylimits.data.model.AntigravityLimitsState
import com.example.antigravitylimits.data.model.SourceStatus
import com.example.antigravitylimits.data.storage.LimitsPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

class QuotaRepositorySyncConsistencyTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val dummyContext: Context = ContextWrapper(null)

    class FakeSecureStorage : com.example.antigravitylimits.data.security.SecureBridgeStorage {
        override fun encrypt(plainText: String): Pair<String, String> = Pair("ENC:$plainText", "IV_TEST")
        override fun decrypt(cipherBase64: String, ivBase64: String): String = cipherBase64.removePrefix("ENC:")
    }

    private fun createPreferences(file: File): LimitsPreferences {
        val dataStore = TestPreferencesDataStore.create(file)
        return LimitsPreferences(
            context = dummyContext,
            customSecureStorage = FakeSecureStorage(),
            customDataStore = dataStore
        )
    }

    private fun createInterceptedClient(handler: (Request) -> Response): OkHttpClient {
        return OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                handler(chain.request())
            })
            .build()
    }

    private fun mockOkHttpClient(statusCode: Int, responseBody: String): OkHttpClient {
        return createInterceptedClient { request ->
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(statusCode)
                .message(if (statusCode == 200) "OK" else "Error")
                .body(responseBody.toResponseBody("application/json".toMediaType()))
                .build()
        }
    }

    private fun mockFailingOkHttpClient(exception: IOException): OkHttpClient {
        return createInterceptedClient { _ ->
            throw exception
        }
    }

    private fun sampleBridgeJson(observedAtEpochMs: Long, geminiWeekly: Int, gemini5h: Int): String {
        return """
        {
            "schema_version": 1,
            "observed_at_epoch_ms": $observedAtEpochMs,
            "source_status": "LIVE",
            "source": "bridge",
            "tier_name": "Pro",
            "active_model": "gemini-3.8-flash-high",
            "gemini": {
                "weekly": { "available": true, "remaining_percentage": $geminiWeekly },
                "five_hour": { "available": true, "remaining_percentage": $gemini5h }
            },
            "claude_gpt": {
                "weekly": { "available": true, "remaining_percentage": 70 },
                "five_hour": { "available": true, "remaining_percentage": 80 }
            }
        }
        """.trimIndent()
    }

    @Test
    fun testTwoRepositoryInstances_outOfOrderResponses_neverOverwritesNewerData() = runBlocking {
        val prefsFile = File(tempFolder.root, "sync_shared_storage.preferences_pb")
        val fakeStorage = FakeSecureStorage()
        val sharedDataStore = TestPreferencesDataStore.create(prefsFile)
        val prefs1 = LimitsPreferences(context = dummyContext, customSecureStorage = fakeStorage, customDataStore = sharedDataStore)
        val prefs2 = LimitsPreferences(context = dummyContext, customSecureStorage = fakeStorage, customDataStore = sharedDataStore)

        // Configure bridge URL and auth in shared storage
        prefs1.saveBridgeUrl("https://limits.example.com/quota")
        prefs1.saveBridgeAuthToken("test_token")

        val now = System.currentTimeMillis()
        val newerObserved = now - 60_000L
        val olderObserved = now - 120_000L

        val clientNewer = mockOkHttpClient(200, sampleBridgeJson(newerObserved, 90, 94))
        val clientOlder = mockOkHttpClient(200, sampleBridgeJson(olderObserved, 100, 100))

        var widgetUpdates1 = 0
        var widgetUpdates2 = 0

        val repo1 = QuotaRepository(dummyContext, prefs1, clientNewer, onWidgetUpdate = { widgetUpdates1++ })
        val repo2 = QuotaRepository(dummyContext, prefs2, clientOlder, onWidgetUpdate = { widgetUpdates2++ })

        // 1. Repo1 refreshes with newer snapshot
        val result1 = repo1.refreshLimits()
        assertTrue(result1.isSuccess)
        val state1 = result1.getOrThrow()
        assertEquals(newerObserved, state1.observedAtEpochMs)
        assertEquals(94, state1.categories.first { it.category.name == "GEMINI" }.fiveHour.remainingPercent)
        assertEquals(1, widgetUpdates1)

        // 2. Repo2 arrives later with out-of-order older snapshot
        val result2 = repo2.refreshLimits()
        assertTrue(result2.isSuccess)
        val state2 = result2.getOrThrow()
        // Must reject older snapshot and return existing newer state
        assertEquals(newerObserved, state2.observedAtEpochMs)
        assertEquals(94, state2.categories.first { it.category.name == "GEMINI" }.fiveHour.remainingPercent)
        // Widget update must NOT be dispatched for rejected older snapshot in repo2
        assertEquals(0, widgetUpdates2)

        // Storage remains at newer data
        val finalStored = prefs2.stateFlow.first()
        assertEquals(newerObserved, finalStored.observedAtEpochMs)
        assertEquals(94, finalStored.categories.first { it.category.name == "GEMINI" }.fiveHour.remainingPercent)
    }

    @Test
    fun testRejectedOlderData_doesNotAdvanceDataFreshnessOrSuccessTimestamps() = runBlocking {
        val prefsFile = File(tempFolder.root, "sync_freshness.preferences_pb")
        val prefs = createPreferences(prefsFile)
        prefs.saveBridgeUrl("https://limits.example.com/quota")
        prefs.saveBridgeAuthToken("test_token")

        val now = System.currentTimeMillis()
        val newerObserved = now - 60_000L
        val olderObserved = now - 120_000L

        val repoNewer = QuotaRepository(dummyContext, prefs, mockOkHttpClient(200, sampleBridgeJson(newerObserved, 80, 85)))
        repoNewer.refreshLimits()

        val initialSuccessEpoch = prefs.lastSyncSuccessEpochFlow.first()
        assertTrue(initialSuccessEpoch > 0L)

        // Short sleep to ensure system time would advance
        Thread.sleep(10)

        // Receive older response
        val repoOlder = QuotaRepository(dummyContext, prefs, mockOkHttpClient(200, sampleBridgeJson(olderObserved, 100, 100)))
        val result = repoOlder.refreshLimits()
        assertTrue(result.isSuccess)

        // Stored state is unchanged
        val stored = prefs.stateFlow.first()
        assertEquals(newerObserved, stored.observedAtEpochMs)

        // Success timestamp must NOT be advanced when rejected older data arrives
        val afterSuccessEpoch = prefs.lastSyncSuccessEpochFlow.first()
        assertEquals(initialSuccessEpoch, afterSuccessEpoch)
    }

    @Test
    fun testFailedRefresh_preservesNewerDataAndLastKnownGoodCategories() = runBlocking {
        val prefsFile = File(tempFolder.root, "sync_failure.preferences_pb")
        val prefs = createPreferences(prefsFile)
        prefs.saveBridgeUrl("https://limits.example.com/quota")
        prefs.saveBridgeAuthToken("test_token")

        val observed = System.currentTimeMillis() - 60_000L
        val successRepo = QuotaRepository(dummyContext, prefs, mockOkHttpClient(200, sampleBridgeJson(observed, 75, 80)))
        successRepo.refreshLimits()

        val widgetUpdateCount = AtomicInteger(0)
        val failRepo = QuotaRepository(
            dummyContext,
            prefs,
            mockFailingOkHttpClient(IOException("502 Bad Gateway upstream")),
            onWidgetUpdate = { widgetUpdateCount.incrementAndGet() }
        )

        val failResult = failRepo.refreshLimits()
        assertTrue(failResult.isFailure)

        val stored = prefs.stateFlow.first()
        // Last good quota and observed epoch preserved
        assertEquals(observed, stored.observedAtEpochMs)
        assertEquals(80, stored.categories.first { it.category.name == "GEMINI" }.fiveHour.remainingPercent)
        // Transitioned to CACHED with sanitized error
        assertEquals(SourceStatus.CACHED, stored.sourceStatus)
        assertTrue(stored.syncError?.contains("502 Bad Gateway") == true)
        // Widget update dispatched after committing failure state
        assertEquals(1, widgetUpdateCount.get())
    }

    @Test
    fun testRefresh_preservesCoroutineCancellation() = runBlocking {
        val prefsFile = File(tempFolder.root, "sync_cancel.preferences_pb")
        val prefs = createPreferences(prefsFile)
        prefs.saveBridgeUrl("https://limits.example.com/quota")
        prefs.saveBridgeAuthToken("test_token")

        val client = createInterceptedClient { _ ->
            throw CancellationException("Job was cancelled")
        }

        val repo = QuotaRepository(dummyContext, prefs, client)

        try {
            repo.refreshLimits()
            fail("Expected CancellationException to be rethrown")
        } catch (e: Exception) {
            assertTrue("Expected CancellationException, got ${e::class.java.name}", e is CancellationException)
        }
    }

    @Test
    fun testTwoRepositoryInstances_deterministicOverlappingRefreshes_serializesAndRejectsOlderData() = runBlocking {
        val prefsFile = File(tempFolder.root, "sync_barrier_shared_storage.preferences_pb")
        val fakeStorage = FakeSecureStorage()
        val sharedDataStore = TestPreferencesDataStore.create(prefsFile)
        val prefs1 = LimitsPreferences(context = dummyContext, customSecureStorage = fakeStorage, customDataStore = sharedDataStore)
        val prefs2 = LimitsPreferences(context = dummyContext, customSecureStorage = fakeStorage, customDataStore = sharedDataStore)

        prefs1.saveBridgeUrl("https://limits.example.com/quota")
        prefs1.saveBridgeAuthToken("test_token")

        val now = System.currentTimeMillis()
        val newerObserved = now - 30_000L
        val olderObserved = now - 90_000L

        val repo1NetworkStarted = kotlinx.coroutines.CompletableDeferred<Unit>()
        val allowRepo1NetworkToFinish = kotlinx.coroutines.CompletableDeferred<Unit>()
        val repo2Dispatched = kotlinx.coroutines.CompletableDeferred<Unit>()

        val client1 = createInterceptedClient { request ->
            repo1NetworkStarted.complete(Unit)
            runBlocking {
                allowRepo1NetworkToFinish.await()
            }
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(sampleBridgeJson(newerObserved, 88, 77).toResponseBody("application/json".toMediaType()))
                .build()
        }

        val client2 = mockOkHttpClient(200, sampleBridgeJson(olderObserved, 100, 100))

        val widgetUpdates1 = AtomicInteger(0)
        val widgetUpdates2 = AtomicInteger(0)

        val repo1 = QuotaRepository(dummyContext, prefs1, client1, onWidgetUpdate = { widgetUpdates1.incrementAndGet() })
        val repo2 = QuotaRepository(dummyContext, prefs2, client2, onWidgetUpdate = { widgetUpdates2.incrementAndGet() })

        // Launch repo1 in coroutine: enters mutex, triggers network, and halts on allowRepo1NetworkToFinish
        val job1 = launch(kotlinx.coroutines.Dispatchers.IO) {
            repo1.refreshLimits()
        }

        // Wait until repo1 has entered network interceptor (holds sharedRefreshMutex)
        repo1NetworkStarted.await()

        // Launch repo2 while repo1 is still holding sharedRefreshMutex
        val job2 = launch(kotlinx.coroutines.Dispatchers.IO) {
            repo2Dispatched.complete(Unit)
            repo2.refreshLimits()
        }

        repo2Dispatched.await()

        // Verify repo1 has not yet completed and repo2 is blocked on sharedRefreshMutex
        assertFalse("job1 should still be running while network is paused", job1.isCompleted)
        assertFalse("job2 should be blocked waiting for sharedRefreshMutex", job2.isCompleted)

        // Release repo1 network call to finish, commit newer snapshot, and release sharedRefreshMutex
        allowRepo1NetworkToFinish.complete(Unit)

        // Both jobs complete deterministically
        job1.join()
        job2.join()

        // Verify storage contains newer snapshot from repo1, and repo2's older snapshot was rejected
        val storedState = prefs1.stateFlow.first()
        assertEquals(newerObserved, storedState.observedAtEpochMs)
        assertEquals(77, storedState.categories.first { it.category.name == "GEMINI" }.fiveHour.remainingPercent)

        // Widget callback: exactly 1 for repo1 (committed newer), 0 for repo2 (rejected older)
        assertEquals(1, widgetUpdates1.get())
        assertEquals(0, widgetUpdates2.get())
    }
}


