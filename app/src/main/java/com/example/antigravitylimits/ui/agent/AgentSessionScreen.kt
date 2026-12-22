package com.example.antigravitylimits.ui.agent

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.antigravitylimits.data.model.safeResumeUrl
import com.example.antigravitylimits.data.model.safeState
import com.example.antigravitylimits.data.storage.LimitsPreferences

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
fun AgentSessionScreen(
    preferences: LimitsPreferences,
    sessionId: String?,
    onBack: () -> Unit
) {
    val snapshot by preferences.agentStatusFlow.collectAsState(initial = com.example.antigravitylimits.data.model.AgentStatusSnapshot())
    val session = snapshot.sessions.firstOrNull { it.id == sessionId }
    val context = LocalContext.current
    Scaffold(topBar = {
        TopAppBar(
            title = { Text("Agent session") },
            navigationIcon = {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                }
            }
        )
    }) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (session == null) {
                Text("Session is no longer available.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                return@Column
            }
            Text(session.displayName, style = MaterialTheme.typography.headlineSmall)
            Text("${session.providerId} · ${session.safeState()}")
            if (session.needsDecision) {
                Text("This session is waiting for your decision. Review it before continuing.")
            } else {
                Text("Opened from a notification. No action was taken automatically.")
            }
            session.safeResumeUrl()?.let { url ->
                Button(onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }) {
                    Text("Open session")
                }
            }
        }
    }
}
