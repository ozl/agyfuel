package com.example.antigravitylimits

import com.example.antigravitylimits.data.model.AgentSession
import com.example.antigravitylimits.data.model.safeState
import com.example.antigravitylimits.data.model.safeTransport
import org.junit.Assert.assertEquals
import org.junit.Test

class AgentStatusTest {
    @Test
    fun unknownProviderMetadataFailsClosed() {
        val session = AgentSession("id", "provider", "Agent", "remote", "paused", false, "now")
        assertEquals("unknown", session.safeTransport())
        assertEquals("unknown", session.safeState())
    }
}
