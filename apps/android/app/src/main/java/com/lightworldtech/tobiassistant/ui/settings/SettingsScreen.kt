package com.lightworldtech.tobiassistant.ui.settings

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lightworldtech.tobiassistant.BuildConfig
import com.lightworldtech.tobiassistant.R
import com.lightworldtech.tobiassistant.TobiApplication
import com.lightworldtech.tobiassistant.data.repository.ThemeMode
import com.lightworldtech.tobiassistant.ui.components.BigTextButton
import com.lightworldtech.tobiassistant.ui.components.SettingsSection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Accessible settings: theme, text size, speech rate/pitch/voice, status
 * announcements, system TTS hand-off and the privacy "delete everything"
 * control. Every control has a visible label so it is discoverable both
 * visually and with TalkBack.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(app: TobiApplication, onBack: () -> Unit) {
    val context = LocalContext.current
    val settings by app.settings.settings.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    var confirmDeleteAll by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.settings_title), style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                }
            )
        }
    ) { padding ->
        Column(
            Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            SettingsSection(stringResource(R.string.settings_appearance)) {
                Text(stringResource(R.string.settings_theme), style = MaterialTheme.typography.bodyLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = settings.themeMode == ThemeMode.SYSTEM,
                        onClick = { app.settings.update { it.copy(themeMode = ThemeMode.SYSTEM) } },
                        label = { Text(stringResource(R.string.settings_theme_system)) }
                    )
                    FilterChip(
                        selected = settings.themeMode == ThemeMode.LIGHT,
                        onClick = { app.settings.update { it.copy(themeMode = ThemeMode.LIGHT) } },
                        label = { Text(stringResource(R.string.settings_theme_light)) }
                    )
                    FilterChip(
                        selected = settings.themeMode == ThemeMode.DARK,
                        onClick = { app.settings.update { it.copy(themeMode = ThemeMode.DARK) } },
                        label = { Text(stringResource(R.string.settings_theme_dark)) }
                    )
                }
                val sizeLabel = stringResource(R.string.settings_text_size)
                Text(sizeLabel, style = MaterialTheme.typography.bodyLarge)
                Slider(
                    value = settings.fontScale,
                    onValueChange = { scale -> app.settings.update { it.copy(fontScale = scale) } },
                    valueRange = 0.85f..2.0f,
                    modifier = Modifier.semantics { contentDescription = sizeLabel }
                )
                Text(
                    stringResource(R.string.settings_text_size_value, (settings.fontScale * 100).toInt()),
                    style = MaterialTheme.typography.labelMedium
                )
            }

            SettingsSection(stringResource(R.string.settings_speech)) {
                val rateLabel = stringResource(R.string.settings_reading_speed)
                Text(rateLabel, style = MaterialTheme.typography.bodyLarge)
                Slider(
                    value = settings.speechRate,
                    onValueChange = { rate ->
                        app.settings.update { it.copy(speechRate = rate) }
                        app.speaker.applySettings(rate, settings.pitch, settings.voiceName)
                    },
                    valueRange = 0.5f..3f,
                    modifier = Modifier.semantics { contentDescription = rateLabel }
                )
                Text(
                    stringResource(
                        R.string.settings_rate_value,
                        "%.1f".format(settings.speechRate)
                    ),
                    style = MaterialTheme.typography.labelMedium
                )

                val pitchLabel = stringResource(R.string.settings_pitch)
                Text(pitchLabel, style = MaterialTheme.typography.bodyLarge)
                Slider(
                    value = settings.pitch,
                    onValueChange = { pitch ->
                        app.settings.update { it.copy(pitch = pitch) }
                        app.speaker.applySettings(settings.speechRate, pitch, settings.voiceName)
                    },
                    valueRange = 0.5f..2f,
                    modifier = Modifier.semantics { contentDescription = pitchLabel }
                )

                val voices = remember { app.speaker.availableVoices() }
                if (voices.isNotEmpty()) {
                    val voiceLabel = stringResource(R.string.settings_voice)
                    Text(voiceLabel, style = MaterialTheme.typography.bodyLarge)
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = {
                            app.settings.update { it.copy(voiceName = null) }
                            app.speaker.applySettings(settings.speechRate, settings.pitch, null)
                        }) {
                            Text(
                                stringResource(R.string.settings_voice_system_default) +
                                    if (settings.voiceName == null) " ✓" else "",
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                        voices.take(12).forEach { voice ->
                            TextButton(onClick = {
                                app.settings.update { it.copy(voiceName = voice) }
                                app.speaker.applySettings(settings.speechRate, settings.pitch, voice)
                            }) {
                                Text(
                                    voice + if (settings.voiceName == voice) " ✓" else "",
                                    style = MaterialTheme.typography.labelLarge
                                )
                            }
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.settings_speak_status), style = MaterialTheme.typography.bodyLarge)
                        Text(
                            stringResource(R.string.settings_speak_status_hint),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = settings.speakStatusMessages,
                        onCheckedChange = { checked ->
                            app.settings.update { it.copy(speakStatusMessages = checked) }
                        }
                    )
                }

                BigTextButton(
                    text = stringResource(R.string.settings_open_tts),
                    description = stringResource(R.string.settings_open_tts),
                    onClick = {
                        try {
                            context.startActivity(Intent("com.android.settings.TTS_SETTINGS"))
                        } catch (_: Exception) {
                            try {
                                context.startActivity(Intent(android.provider.Settings.ACTION_SETTINGS))
                            } catch (_: Exception) {
                            }
                        }
                    }
                )
            }

            SettingsSection(stringResource(R.string.settings_privacy)) {
                Text(
                    "Tobi Assistant processes documents on this device only. " +
                        "The app has no internet permission, so nothing can be uploaded.",
                    style = MaterialTheme.typography.bodyMedium
                )
                BigTextButton(
                    text = stringResource(R.string.settings_delete_all),
                    description = stringResource(R.string.settings_delete_all_hint),
                    onClick = { confirmDeleteAll = true }
                )
            }

            SettingsSection(stringResource(R.string.settings_about)) {
                Text(
                    stringResource(R.string.settings_about_text, BuildConfig.VERSION_NAME),
                    style = MaterialTheme.typography.bodyMedium
                )
            }
        }
    }

    if (confirmDeleteAll) {
        AlertDialog(
            onDismissRequest = { confirmDeleteAll = false },
            title = { Text(stringResource(R.string.settings_delete_all_title)) },
            text = { Text(stringResource(R.string.settings_delete_all_confirm)) },
            confirmButton = {
                TextButton(onClick = {
                    scope.launch(Dispatchers.IO) { app.documents.deleteAllData() }
                    confirmDeleteAll = false
                }) { Text(stringResource(R.string.document_delete_confirm_yes)) }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteAll = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}
