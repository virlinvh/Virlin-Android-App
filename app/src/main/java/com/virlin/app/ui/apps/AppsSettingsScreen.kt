package com.virlin.app.ui.apps

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.SmartToy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

const val AppsSettingsRoute = "apps_settings"
const val AppsSettingsScreenTag = "apps_settings_screen"
const val AppsSettingsCustomizationRowTag = "apps_settings_customization"
const val AppsSettingsAgentsRowTag = "apps_settings_agents"

private val Cream = Color(0xFFF9F8F5)
private val Ink = Color(0xFF192019)
private val Muted = Color(0xFF565D59)

@Composable
fun AppsSettingsScreen(
    onBack: () -> Unit,
    onOpenCustomization: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenAgents: (() -> Unit)? = null,
) {
    Column(modifier.fillMaxSize().testTag(AppsSettingsScreenTag).background(Cream)) {
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = 18.dp, top = 20.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack, modifier = Modifier.testTag("apps_settings_back")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = Ink)
            }
            Text("Settings", color = Ink, fontWeight = FontWeight.Bold, fontSize = 28.sp)
        }
        Text(
            "App preferences. More options will appear here later.",
            color = Muted, fontSize = 14.sp,
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 4.dp),
        )
        Spacer(Modifier.height(16.dp))
        Row(
            Modifier
                .padding(horizontal = 20.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(Color.White)
                .testTag(AppsSettingsCustomizationRowTag)
                .semantics { contentDescription = "Customization" }
                .clickable(role = Role.Button, onClick = onOpenCustomization)
                .padding(horizontal = 16.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Outlined.Palette, contentDescription = null, tint = Ink, modifier = Modifier.size(24.dp))
            Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                Text("Customization", color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                Text("Now accent and dock colour", color = Muted, fontSize = 13.sp)
            }
            Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Muted)
        }
        if (onOpenAgents != null) {
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier
                    .padding(horizontal = 20.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color.White)
                    .testTag(AppsSettingsAgentsRowTag)
                    .semantics { contentDescription = "Connect AI agents" }
                    .clickable(role = Role.Button, onClick = onOpenAgents)
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Outlined.SmartToy, contentDescription = null, tint = Ink, modifier = Modifier.size(24.dp))
                Column(Modifier.weight(1f).padding(horizontal = 14.dp)) {
                    Text("Connect AI agents", color = Ink, fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
                    Text("Let Claude read your Virlin day", color = Muted, fontSize = 13.sp)
                }
                Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = Muted)
            }
        }
    }
}
