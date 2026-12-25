package com.virlin.app.ui.apps

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.virlin.app.domain.VirlinGraph
import com.virlin.app.platform.agent.AgentCloud
import com.virlin.app.platform.agent.AgentLink
import kotlinx.coroutines.delay

const val ConnectAgentsRoute = "connect_agents"
const val ConnectAgentsScreenTag = "connect_agents_screen"

private val Cream = Color(0xFFF9F8F5)
private val Ink = Color(0xFF192019)
private val Muted = Color(0xFF565D59)
private val Danger = Color(0xFF9B2C2C)

/**
 * Settings page for letting assistants such as Claude read the user's Virlin day (phase 1) and
 * control its timers while Virlin is open (phase 2).
 * Only reads state from [AgentLink]; every change goes through AgentLink's functions.
 */
@Composable
fun ConnectAgentsScreen(onBack: () -> Unit, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val state by AgentLink.state.collectAsState()
    val projects by VirlinGraph.repository.projects.collectAsState()
    val now = remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); now.longValue = System.currentTimeMillis() } }

    Column(
        modifier.fillMaxSize().testTag(ConnectAgentsScreenTag).background(Cream).verticalScroll(rememberScrollState()),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = 18.dp, top = 20.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Ink)
            }
            Text("Connect AI agents", color = Ink, fontWeight = FontWeight.Bold, fontSize = 26.sp)
        }
        Text(
            "Let Claude read your Virlin day, so you can ask \"what's on my plate?\" or \"how long have I " +
                "been on a project?\". You can also let it start, pause, resume and stop your timers while Virlin is open.",
            color = Muted, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
        )
        Spacer(Modifier.height(16.dp))

        Card {
            if (!state.signedIn) {
                Text("Step 1: sign in", color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                Text("Use the Google account you want Claude to sign in with.", color = Muted, fontSize = 13.sp)
                Spacer(Modifier.height(12.dp))
                Button(
                    onClick = { AgentLink.startGoogleSignIn(context) },
                    enabled = !state.busy,
                    colors = ButtonDefaults.buttonColors(containerColor = Ink, contentColor = Color.White),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) {
                    if (state.busy) CircularProgressIndicator(Modifier.padding(2.dp), color = Color.White, strokeWidth = 2.dp)
                    else Text("Continue with Google")
                }
            } else {
                Text("Signed in", color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                Text(state.email ?: "Google account", color = Muted, fontSize = 13.sp)
                Spacer(Modifier.height(12.dp))
                Row(
                    Modifier.fillMaxWidth()
                        .semantics { contentDescription = "Let assistants read my day" }
                        .clickable(role = Role.Switch) { AgentLink.setEnabled(!state.enabled) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Let assistants read my day", color = Ink, fontSize = 16.sp)
                        Text(
                            when {
                                !state.enabled -> "Off. Nothing is uploaded."
                                state.lastUploadAtMillis == 0L -> "On. Uploading the first summary…"
                                else -> "On. Summary updated ${ago(now.longValue - state.lastUploadAtMillis)}."
                            },
                            color = Muted, fontSize = 13.sp,
                        )
                    }
                    Switch(checked = state.enabled, onCheckedChange = { AgentLink.setEnabled(it) })
                }
                if (state.enabled) {
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = { AgentLink.refreshNow() }, modifier = Modifier.fillMaxWidth()) {
                        Text("Update summary now", color = Ink)
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(
                        Modifier.fillMaxWidth()
                            .semantics { contentDescription = "Let assistants control my timers" }
                            .clickable(role = Role.Switch) { AgentLink.setControlEnabled(!state.controlEnabled) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Let assistants control my timers", color = Ink, fontSize = 16.sp)
                            Text(
                                if (state.controlEnabled) "On. Start, pause, resume and stop work while Virlin is open on this phone. A request waits up to 15 minutes, then it is dropped."
                                else "Off. Assistants can only read.",
                                color = Muted, fontSize = 13.sp,
                            )
                        }
                        Switch(checked = state.controlEnabled, onCheckedChange = { AgentLink.setControlEnabled(it) })
                    }
                    state.lastCommand?.let { last ->
                        Spacer(Modifier.height(6.dp))
                        Text("Last request: $last (${ago(now.longValue - state.lastCommandAtMillis)})", color = Muted, fontSize = 13.sp)
                    }
                }
            }
            state.error?.let {
                Spacer(Modifier.height(10.dp))
                Text(it, color = Danger, fontSize = 13.sp)
            }
        }

        if (state.signedIn) {
            Card {
                Text("Step 2: add Virlin to Claude", color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                Text(
                    "In Claude, open Settings, then Connectors, then Add custom connector. Name it Virlin and paste " +
                        "this address. Claude opens a page where you sign in with the same Google account and press Allow.",
                    color = Muted, fontSize = 13.sp,
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    AgentCloud.MCP_URL, color = Ink, fontSize = 13.sp, fontFamily = FontFamily.Monospace,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Cream).padding(10.dp),
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { copy(context, AgentCloud.MCP_URL) }, modifier = Modifier.fillMaxWidth()) {
                    Text("Copy address", color = Ink)
                }
            }

            Card {
                Text("Hide projects from assistants", color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                Text("A hidden project, its WorkStreams, tasks, focus time and Inbox items are never uploaded.",
                    color = Muted, fontSize = 13.sp)
                Spacer(Modifier.height(6.dp))
                if (projects.isEmpty()) Text("No projects yet.", color = Muted, fontSize = 13.sp)
                projects.forEach { p ->
                    val hidden = p.id in state.hiddenProjectIds
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .clickable(role = Role.Checkbox) { AgentLink.setProjectHidden(p.id, !hidden) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = hidden, onCheckedChange = { AgentLink.setProjectHidden(p.id, it) })
                        Text(p.title, color = Ink, fontSize = 15.sp, modifier = Modifier.weight(1f))
                        if (hidden) Text("Hidden", color = Muted, fontSize = 12.sp)
                    }
                }
            }

            Card {
                Text("Sign out", color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                Text("Removes your summary and this phone from the Virlin cloud. Claude can no longer read anything.",
                    color = Muted, fontSize = 13.sp)
                Spacer(Modifier.height(10.dp))
                OutlinedButton(onClick = { AgentLink.signOut() }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                    Text("Sign out", color = Danger)
                }
            }
        }
        Spacer(Modifier.height(32.dp))
    }
}

@Composable
private fun Card(content: @Composable () -> Unit) {
    Column(
        Modifier.padding(horizontal = 20.dp, vertical = 6.dp).fillMaxWidth()
            .clip(RoundedCornerShape(18.dp)).background(Color.White).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) { content() }
}

private fun ago(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return when {
        s < 60 -> "just now"
        s < 3600 -> "${s / 60} min ago"
        s < 86_400 -> "${s / 3600} h ago"
        else -> "${s / 86_400} days ago"
    }
}

private fun copy(context: Context, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("Virlin connector address", text))
    Toast.makeText(context, "Address copied", Toast.LENGTH_SHORT).show()
}
