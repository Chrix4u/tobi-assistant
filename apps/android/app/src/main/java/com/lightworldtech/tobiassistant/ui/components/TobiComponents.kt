package com.lightworldtech.tobiassistant.ui.components

import android.view.accessibility.AccessibilityManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.lightworldtech.tobiassistant.data.repository.TobiSettings

/**
 * Large, high-contrast, clearly-labelled button row used on every screen.
 * Touch targets are at least 64dp tall (well above the 48dp minimum) because
 * the primary users navigate by touch without seeing the screen.
 */
@Composable
fun BigButton(
    text: String,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .semantics { contentDescription = description }
    ) {
        Text(text = text, style = MaterialTheme.typography.titleMedium)
    }
}

/** Secondary action button. */
@Composable
fun BigTextButton(
    text: String,
    description: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 56.dp)
            .semantics { contentDescription = description }
    ) {
        Text(text = text, style = MaterialTheme.typography.labelLarge)
    }
}

/**
 * Status line that (1) is a polite accessibility live region so TalkBack
 * announces changes automatically, and (2) optionally speaks the message
 * through the app TTS engine for users not running a screen reader.
 */
@Composable
fun StatusAnnouncer(
    message: String,
    settings: TobiSettings,
    speaker: com.lightworldtech.tobiassistant.speech.TobiSpeaker,
    modifier: Modifier = Modifier
) {
    val view = LocalView.current
    val context = LocalContext.current
    val spokenMessage = remember { arrayOf("") }

    Text(
        text = message,
        style = MaterialTheme.typography.bodyMedium,
        modifier = modifier
            .fillMaxWidth()
            .semantics { liveRegion = LiveRegionMode.Polite }
    )

    if (message.isNotBlank() && spokenMessage[0] != message) {
        spokenMessage[0] = message
        // Always fire the accessibility announcement (no-op without TalkBack).
        LaunchedEffect(message) {
            view.announceForAccessibility(message)
            val am = context.getSystemService(AccessibilityManager::class.java)
            val talkBackLikely = am?.isEnabled == true || am?.isTouchExplorationEnabled == true
            if (settings.speakStatusMessages && !talkBackLikely && !speaker.isBusy()) {
                speaker.speakStatus(message)
            }
        }
    }
}

/** Small titled section container for the settings screen. */
@Composable
fun SettingsSection(title: String, content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

/**
 * TA-001B P0-05: single-select chip for the voice-gender preference. A
 * disabled chip carries an accessible "not available on this device" state —
 * unavailable options are visible and explained, never silently removed.
 */
@Composable
fun GenderChip(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    androidx.compose.material3.FilterChip(
        selected = selected,
        enabled = enabled,
        onClick = onClick,
        label = { Text(label) },
        modifier = Modifier.semantics {
            contentDescription = label + if (enabled) "" else " — not available on this device"
        }
    )
}
