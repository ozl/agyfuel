package com.example.widget

import io.ktor.client.*
import io.ktor.client.features.websocket.*
import io.ktor.client.request.*
import io.ktor.http.cio.websocket.*
import kotlinx.coroutines.*
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * Simple wrapper around the Antigravity daemon WebSocket API.
 * Allows sending commands (e.g. "/quota total") and receiving JSON replies.
 */
object AntigravityClient {
    private const val WS_URL = "ws://127.0.0.1:50051" // daemon default
    private val client = HttpClient { install(WebSockets) }
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun sendCommand(command: String): String = coroutineScope {
        var response = ""
        client.ws(method = HttpMethod.Get, host = "127.0.0.1", port = 50051, path = "/") {
            // send user message prefixed with '/' as a chat command
            send(Frame.Text(command))
            for (frame in incoming) {
                when (frame) {
                    is Frame.Text -> {
                        response = frame.readText()
                        // break after first response
                        break
                    }
                    else -> {}
                }
            }
        }
        response
    }

    suspend fun getQuotaTotal(): QuotaState {
        val raw = sendCommand("/quota total")
        // daemon returns JSON matching QuotaState – decode safely
        return json.decodeFromString(raw)
    }

    suspend fun triggerSync() {
        sendCommand("/run sync") // custom command defined in Antigravity config
    }
}
