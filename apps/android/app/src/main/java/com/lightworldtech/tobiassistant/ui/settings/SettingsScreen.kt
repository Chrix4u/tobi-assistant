package com.lightworldtech.tobiassistant.ui.settings

import android.content.Context
import android.content.Intent
import android.provider.Settings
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
import androidx.compose.foundation.clickable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import com.lightworldtech.tobiassistant.data.repository.TobiSettings
import com.lightworldtech.tobiassistant.domain.screen.BindingMap
import com.lightworldtech.tobiassistant.domain.screen.ScreenAction
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.lightworldtech.tobiassistant.BuildConfig
import com.lightworldtech.tobiassistant.R
import com.lightworldtech.tobiassistant.TobiApplication
import com.lightworldtech.tobiassistant.data.repository.ThemeMode
import com.lightworldtech.tobiassistant.screen.TobiAccessibilityService
import com.lightworldtech.tobiassistant.ui.components.BigButton
import com.lightworldtech.tobiassistant.ui.components.BigTextButton
import com.lightworldtech.tobiassistant.ui.components.SettingsSection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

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

    // TA-003: Tobi Screen's on/off state lives in Android's accessibility
    // settings, so re-read it every time this screen resumes (the user
    // toggles it in the system UI and comes straight back here).
    val lifecycleOwner = LocalLifecycleOwner.current
    var screenReaderOn by remember { mutableStateOf(false) }
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            screenReaderOn = isTobiScreenEnabled(context)
        }
    }

    var statusMessage by remember { mutableStateOf("") }

    // TA-001A §2: engine state is reactive so the voice list appears as soon
    // as the engine finishes initializing (it can arrive AFTER first frame).
    val speechState by app.speaker.state.collectAsStateWithLifecycle()
    var diagRevision by remember { mutableStateOf(0) }
    val voices = remember(speechState) { app.speaker.availableVoices() }
    val diagnostics = remember(speechState, diagRevision) { app.speaker.diagnostics() }
    var testStatus by remember { mutableStateOf<String?>(null) }

    // Resolve the "speaking…" placeholder once the test utterance settles.
    LaunchedEffect(testStatus) {
        if (testStatus == context.getString(R.string.tts_test_speaking)) {
            kotlinx.coroutines.delay(2500)
            testStatus = when (app.speaker.lastTestResult) {
                com.lightworldtech.tobiassistant.speech.TobiSpeaker.TestResult.Completed ->
                    context.getString(R.string.tts_test_ok)
                com.lightworldtech.tobiassistant.speech.TobiSpeaker.TestResult.Failed ->
                    context.getString(R.string.tts_test_failed)
                com.lightworldtech.tobiassistant.speech.TobiSpeaker.TestResult.Started ->
                    context.getString(R.string.tts_test_no_result)
                else -> context.getString(R.string.tts_test_no_result)
            }
            diagRevision++
        }
    }

    fun applySpeechViaPolicy() {
        val s = app.settings.settings.value
        val gender = when (s.voiceGender) {
            com.lightworldtech.tobiassistant.data.repository.VoiceGenderPreference.MALE ->
                com.lightworldtech.tobiassistant.speech.VoiceGender.MALE
            com.lightworldtech.tobiassistant.data.repository.VoiceGenderPreference.FEMALE ->
                com.lightworldtech.tobiassistant.speech.VoiceGender.FEMALE
            else -> com.lightworldtech.tobiassistant.speech.VoiceGender.NOT_REPORTED
        }
        val (effective, _) = app.speaker.resolveVoice(s.voiceName, s.offlineVoicesOnly, gender)
        app.speaker.applySettings(s.speechRate, s.pitch, effective)
    }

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
                // §4: high-contrast accessibility mode (black/white/yellow).
                val contrastLabel = stringResource(R.string.settings_theme_high_contrast)
                FilterChip(
                    selected = settings.themeMode == ThemeMode.HIGH_CONTRAST,
                    onClick = {
                        app.settings.update {
                            it.copy(
                                themeMode =
                                    if (it.themeMode == ThemeMode.HIGH_CONTRAST) ThemeMode.SYSTEM
                                    else ThemeMode.HIGH_CONTRAST
                            )
                        }
                    },
                    label = { Text(contrastLabel) }
                )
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

            // §1: Accessible Reading View typography.
            SettingsSection(stringResource(R.string.settings_reading_view)) {
                Text(stringResource(R.string.settings_reading_font), style = MaterialTheme.typography.bodyLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = settings.readerFontFamily == "Default",
                        onClick = { app.settings.update { it.copy(readerFontFamily = "Default") } },
                        label = { Text(stringResource(R.string.settings_font_default)) }
                    )
                    FilterChip(
                        selected = settings.readerFontFamily == "Serif",
                        onClick = { app.settings.update { it.copy(readerFontFamily = "Serif") } },
                        label = { Text(stringResource(R.string.settings_font_serif)) }
                    )
                    FilterChip(
                        selected = settings.readerFontFamily == "Monospace",
                        onClick = { app.settings.update { it.copy(readerFontFamily = "Monospace") } },
                        label = { Text(stringResource(R.string.settings_font_mono)) }
                    )
                }
                val readerSizeLabel = stringResource(R.string.settings_reader_text_size)
                Text(readerSizeLabel, style = MaterialTheme.typography.bodyLarge)
                Slider(
                    value = settings.readerFontScale,
                    onValueChange = { scale -> app.settings.update { it.copy(readerFontScale = scale) } },
                    valueRange = 0.8f..2.5f,
                    modifier = Modifier.semantics { contentDescription = readerSizeLabel }
                )
                val spacingLabel = stringResource(R.string.settings_line_spacing)
                Text(spacingLabel, style = MaterialTheme.typography.bodyLarge)
                Slider(
                    value = settings.readerLineSpacing,
                    onValueChange = { spacing -> app.settings.update { it.copy(readerLineSpacing = spacing) } },
                    valueRange = 1.0f..2.0f,
                    modifier = Modifier.semantics { contentDescription = spacingLabel }
                )
            }

            SettingsSection(stringResource(R.string.settings_speech)) {
                val rateLabel = stringResource(R.string.settings_reading_speed)
                Text(rateLabel, style = MaterialTheme.typography.bodyLarge)
                Slider(
                    value = settings.speechRate,
                    onValueChange = { rate ->
                        app.settings.update { it.copy(speechRate = rate) }
                        applySpeechViaPolicy()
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
                        applySpeechViaPolicy()
                    },
                    valueRange = 0.5f..2f,
                    modifier = Modifier.semantics { contentDescription = pitchLabel }
                )

                // Offline voice policy (TA-001A P1-9): private document mode
                // refuses network-dependent voices by default and says so.
                if (voices.isNotEmpty()) {
                    // P0-05: voice-gender preference. Resolution uses ONLY
                    // engine-reported metadata; when the engine reports no
                    // gendered voices the preference is shown as unavailable
                    // rather than simulated with pitch tricks.
                    val maleCount = voices.count {
                        it.gender == com.lightworldtech.tobiassistant.speech.VoiceGender.MALE
                    }
                    val femaleCount = voices.count {
                        it.gender == com.lightworldtech.tobiassistant.speech.VoiceGender.FEMALE
                    }
                    Text(
                        stringResource(R.string.settings_voice_gender),
                        style = MaterialTheme.typography.bodyLarge
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        com.lightworldtech.tobiassistant.ui.components.GenderChip(
                            label = stringResource(R.string.voice_gender_system),
                            selected = settings.voiceGender ==
                                com.lightworldtech.tobiassistant.data.repository.VoiceGenderPreference.SYSTEM_DEFAULT,
                            enabled = true,
                            onClick = {
                                app.settings.update {
                                    it.copy(voiceGender = com.lightworldtech.tobiassistant.data.repository.VoiceGenderPreference.SYSTEM_DEFAULT)
                                }
                                applySpeechViaPolicy()
                            }
                        )
                        com.lightworldtech.tobiassistant.ui.components.GenderChip(
                            label = stringResource(R.string.voice_gender_male).replaceFirstChar { it.uppercase() },
                            selected = settings.voiceGender ==
                                com.lightworldtech.tobiassistant.data.repository.VoiceGenderPreference.MALE,
                            enabled = maleCount > 0,
                            onClick = {
                                app.settings.update {
                                    it.copy(voiceGender = com.lightworldtech.tobiassistant.data.repository.VoiceGenderPreference.MALE)
                                }
                                applySpeechViaPolicy()
                            }
                        )
                        com.lightworldtech.tobiassistant.ui.components.GenderChip(
                            label = stringResource(R.string.voice_gender_female).replaceFirstChar { it.uppercase() },
                            selected = settings.voiceGender ==
                                com.lightworldtech.tobiassistant.data.repository.VoiceGenderPreference.FEMALE,
                            enabled = femaleCount > 0,
                            onClick = {
                                app.settings.update {
                                    it.copy(voiceGender = com.lightworldtech.tobiassistant.data.repository.VoiceGenderPreference.FEMALE)
                                }
                                applySpeechViaPolicy()
                            }
                        )
                    }
                    Text(
                        if (maleCount == 0 && femaleCount == 0)
                            stringResource(R.string.voice_gender_not_reported)
                        else buildString {
                            append("$maleCount male, $femaleCount female voice(s) report their gender. ")
                            if (maleCount == 0) append("No male voice is installed, so that option is switched off. ")
                            if (femaleCount == 0) append("No female voice is installed, so that option is switched off.")
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.semantics {
                            liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite
                        }
                    )

                    val voiceLabel = stringResource(R.string.settings_voice)
                    Text(voiceLabel, style = MaterialTheme.typography.bodyLarge)

                    val visibleVoices = voices
                    val noOfflineAvailable = settings.offlineVoicesOnly &&
                        voices.isNotEmpty() && voices.none { it.offline }
                    if (noOfflineAvailable) {
                        Text(
                            stringResource(R.string.no_offline_voice),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = {
                            app.settings.update { it.copy(voiceName = null) }
                            val (effective, _) = app.speaker.resolveVoice(null, settings.offlineVoicesOnly)
                            app.speaker.applySettings(settings.speechRate, settings.pitch, effective)
                        }) {
                            Text(
                                stringResource(R.string.settings_voice_system_default) +
                                    if (settings.voiceName == null) " ✓" else "",
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                        visibleVoices.take(12).forEach { voice ->
                            val blocked = settings.offlineVoicesOnly && !voice.offline
                            TextButton(
                                enabled = !blocked,
                                onClick = {
                                    app.settings.update { it.copy(voiceName = voice.name) }
                                    val (effective, _) = app.speaker.resolveVoice(voice.name, settings.offlineVoicesOnly)
                                    app.speaker.applySettings(settings.speechRate, settings.pitch, effective)
                                }
                            ) {
                                val label = buildString {
                                    append(voice.displayName)
                                    append(" (")
                                    append(stringResource(if (voice.offline) R.string.voice_offline else R.string.voice_network))
                                    append(")")
                                    if (settings.voiceName == voice.name) append(" ✓")
                                    if (blocked) append(" — ").append(stringResource(R.string.voice_blocked_offline))
                                }
                                Text(label, style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }

                    val offlineLabel = stringResource(R.string.settings_offline_only)
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.settings_offline_only), style = MaterialTheme.typography.bodyLarge)
                            Text(
                                stringResource(R.string.settings_offline_only_hint),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(
                            checked = settings.offlineVoicesOnly,
                            onCheckedChange = { checked ->
                                app.settings.update { it.copy(offlineVoicesOnly = checked) }
                                applySpeechViaPolicy()
                            }
                        )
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

                // TA-001A §2: a WORKING Test Voice control with an accessible
                // diagnostics panel, so "no audible speech" is diagnosable on
                // the device without a computer.
                BigButton(
                    text = stringResource(R.string.tts_test_voice),
                    description = stringResource(R.string.tts_test_voice),
                    onClick = {
                        val outcome = app.speaker.speakTest(
                            context.getString(R.string.tts_test_sentence)
                        )
                        testStatus = when (outcome) {
                            is com.lightworldtech.tobiassistant.speech.TobiSpeaker.SpeechOutcome.Queued ->
                                context.getString(R.string.tts_test_speaking)
                            is com.lightworldtech.tobiassistant.speech.TobiSpeaker.SpeechOutcome.Blocked ->
                                when (outcome.reason) {
                                    com.lightworldtech.tobiassistant.speech.TobiSpeaker.BlockReason.NotInitialized ->
                                        context.getString(R.string.tts_starting)
                                    com.lightworldtech.tobiassistant.speech.TobiSpeaker.BlockReason.EngineFailed ->
                                        context.getString(R.string.tts_test_failed)
                                    com.lightworldtech.tobiassistant.speech.TobiSpeaker.BlockReason.LanguageData ->
                                        context.getString(R.string.tts_install_voice_data)
                                    com.lightworldtech.tobiassistant.speech.TobiSpeaker.BlockReason.VolumeMuted ->
                                        context.getString(R.string.tts_volume_muted)
                                }
                        }
                        diagRevision++
                    }
                )
                if (testStatus != null) {
                    Text(
                        testStatus!!,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (testStatus == context.getString(R.string.tts_test_ok))
                            MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error,
                        modifier = Modifier.semantics {
                            liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite
                        }
                    )
                }

                if (app.speaker.isLanguageMissing()) {
                    Text(
                        stringResource(R.string.tts_install_voice_data),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.error
                    )
                    BigTextButton(
                        text = stringResource(R.string.tts_install_button),
                        description = stringResource(R.string.tts_install_button),
                        onClick = {
                            try {
                                app.speaker.installVoiceDataIntent()?.let {
                                    context.startActivity(it)
                                }
                            } catch (_: Exception) {
                            }
                        }
                    )
                }

                // Diagnostics (§2 + P0-04): engine, language, voice, media
                // volume, audio route, focus state and the last engine error.
                Text(stringResource(R.string.tts_diag_title), style = MaterialTheme.typography.bodyLarge)
                val diagText = buildString {
                    appendLine(
                        if (diagnostics.engineName == null) stringResource(R.string.tts_diag_engine_none)
                        else stringResource(R.string.tts_diag_engine, diagnostics.engineName)
                    )
                    appendLine(
                        stringResource(
                            R.string.tts_diag_language,
                            diagnostics.languageName ?: stringResource(R.string.tts_diag_unknown)
                        ) + if (diagnostics.languageMissing) " — " + stringResource(R.string.tts_diag_language_missing) else ""
                    )
                    appendLine(
                        if (diagnostics.voiceName == null) stringResource(R.string.tts_diag_voice_none)
                        else stringResource(
                            R.string.tts_diag_voice, diagnostics.voiceName,
                            stringResource(
                                if (diagnostics.voiceOffline == true) R.string.voice_offline
                                else R.string.voice_network
                            )
                        )
                    )
                    appendLine(
                        stringResource(R.string.diag_voice_gender_label) + ": " +
                            when (diagnostics.voiceGender) {
                                com.lightworldtech.tobiassistant.speech.VoiceGender.MALE ->
                                    stringResource(R.string.voice_gender_male)
                                com.lightworldtech.tobiassistant.speech.VoiceGender.FEMALE ->
                                    stringResource(R.string.voice_gender_female)
                                else -> stringResource(R.string.voice_gender_not_reported)
                            } + if (diagnostics.voiceApplyFailed) " — " +
                            context.getString(R.string.tts_test_failed) else ""
                    )
                    appendLine(
                        stringResource(R.string.tts_diag_volume, diagnostics.mediaVolume, diagnostics.mediaVolumeMax)
                    )
                    // P0-04: audio routing + focus + last engine error
                    appendLine(stringResource(R.string.diag_audio_route) + ": " + diagnostics.audioRoute)
                    appendLine(
                        stringResource(R.string.diag_focus) + ": " +
                            if (diagnostics.focusHeld) "held (${diagnostics.focusRequestResult})" else "not requested"
                    )
                    append(
                        stringResource(R.string.diag_last_error) + ": " +
                            (diagnostics.lastError ?: stringResource(R.string.diag_none))
                    )
                }
                Text(
                    diagText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            // TA-003: Tobi Screen — the Android screen reader. Turning it on or
            // off ALWAYS happens in Android's accessibility settings, so the
            // user keeps full independent control (and TalkBack stays available).
            SettingsSection(stringResource(R.string.settings_screen_title)) {
                val enabled = screenReaderOn
                Text(
                    if (enabled) stringResource(R.string.settings_screen_status_on)
                    else stringResource(R.string.settings_screen_status_off),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (enabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.semantics { liveRegion = androidx.compose.ui.semantics.LiveRegionMode.Polite }
                )
                Text(stringResource(R.string.settings_screen_hint), style = MaterialTheme.typography.bodyMedium)
                BigTextButton(
                    text = stringResource(R.string.settings_screen_enable),
                    description = stringResource(R.string.settings_screen_enable),
                    onClick = { openAccessibilitySettings(context) }
                )

                Text(stringResource(R.string.settings_screen_verbosity), style = MaterialTheme.typography.bodyLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Short", "Medium", "Long").forEach { option ->
                        com.lightworldtech.tobiassistant.ui.components.GenderChip(
                            label = option,
                            selected = settings.screenVerbosity == option,
                            enabled = true,
                            onClick = { app.settings.update { it.copy(screenVerbosity = option) } }
                        )
                    }
                }
                Text(stringResource(R.string.settings_screen_punctuation), style = MaterialTheme.typography.bodyLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("None", "Some", "All").forEach { option ->
                        com.lightworldtech.tobiassistant.ui.components.GenderChip(
                            label = option,
                            selected = settings.screenPunctuation == option,
                            enabled = true,
                            onClick = { app.settings.update { it.copy(screenPunctuation = option) } }
                        )
                    }
                }
                Text(stringResource(R.string.settings_screen_echo), style = MaterialTheme.typography.bodyLarge)
                Text(
                    stringResource(R.string.settings_screen_echo_hint),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Off", "Characters", "Words", "CharactersAndWords").forEach { option ->
                        com.lightworldtech.tobiassistant.ui.components.GenderChip(
                            label = if (option == "CharactersAndWords") "Chars + words" else option,
                            selected = settings.screenEcho == option,
                            enabled = true,
                            onClick = { app.settings.update { it.copy(screenEcho = option) } }
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        stringResource(R.string.settings_screen_windows),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = settings.screenAnnounceWindows,
                        onCheckedChange = { on -> app.settings.update { it.copy(screenAnnounceWindows = on) } }
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        stringResource(R.string.settings_screen_notifications),
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = settings.screenAnnounceNotifications,
                        onCheckedChange = { on -> app.settings.update { it.copy(screenAnnounceNotifications = on) } }
                    )
                }
                Text(stringResource(R.string.settings_screen_notifications_hint), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                GestureSettings(app = app, settings = settings, onChange = { newMap -> app.settings.update { it.copy(screenGestures = newMap) } })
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

            if (statusMessage.isNotEmpty()) {
                com.lightworldtech.tobiassistant.ui.components.StatusAnnouncer(
                    message = statusMessage,
                    settings = settings,
                    speaker = app.speaker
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
                    scope.launch {
                        // Deletion failures are announced, never silent (P1-11).
                        val report = withContext(Dispatchers.IO) { app.documents.deleteAllData() }
                        confirmDeleteAll = false
                        statusMessage = if (report.filesFailedToDelete > 0) {
                            context.getString(R.string.document_delete_partial_failure, report.filesFailedToDelete)
                        } else {
                            context.getString(R.string.settings_delete_all_done)
                        }
                    }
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

/** True when Android lists [TobiAccessibilityService] among the enabled accessibility services. */
/**
 * TA-MASTER-004 P1: customizable Tobi Screen gestures. Six gestures can be re-bound; the
 * mute, stop and activate gestures are reserved (see [BindingMap]) so the user always has a
 * recovery path. Assigning an action that another gesture holds swaps the two.
 */
@Composable
private fun GestureSettings(app: TobiApplication, settings: TobiSettings, onChange: (String) -> Unit) {
    val map = remember(settings.screenGestures) { BindingMap.parse(settings.screenGestures) }
    var editing by remember { mutableStateOf<String?>(null) }
    var announce by remember { mutableStateOf("") }
    Text(stringResource(R.string.settings_screen_gestures), style = MaterialTheme.typography.bodyLarge)
    Text(stringResource(R.string.settings_screen_gestures_text), style = MaterialTheme.typography.bodyMedium)
    for (gesture in BindingMap.CUSTOMIZABLE) {
        val label = stringResource(gestureLabel(gesture))
        val action = map.actionFor(gesture)
        Text(
            text = "$label: ${ScreenAction.nameOf(action)}",
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { editing = gesture }
                .padding(vertical = 8.dp)
                .semantics { contentDescription = "$label, ${ScreenAction.nameOf(action)}. Tap to change." }
        )
    }
    editing?.let { gesture ->
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(stringResource(gestureLabel(gesture))) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    for (action in BindingMap.CUSTOMIZABLE_ACTIONS.sortedBy { ScreenAction.nameOf(it) }) {
                        val current = action == map.actionFor(gesture)
                        Text(
                            text = (if (current) "✓ " else "") + ScreenAction.nameOf(action),
                            style = MaterialTheme.typography.bodyLarge,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    val updated = BindingMap.parse(settings.screenGestures)
                                    val error = updated.bind(gesture, action)
                                    if (error == null) { onChange(updated.serialize()); announce = ScreenAction.nameOf(action) }
                                    else announce = error
                                    editing = null
                                }
                                .padding(vertical = 8.dp)
                                .semantics {
                                    role = Role.RadioButton
                                    contentDescription = ScreenAction.nameOf(action) + if (current) ", selected" else ""
                                }
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { editing = null }) { Text(stringResource(android.R.string.cancel)) }
            }
        )
    }
    BigTextButton(
        text = stringResource(R.string.settings_screen_gestures_reset),
        description = stringResource(R.string.settings_screen_gestures_reset),
        onClick = { onChange(""); announce = app.getString(R.string.settings_screen_gestures_reset_done) }
    )
    if (announce.isNotEmpty()) {
        LaunchedEffect(announce) { app.speaker.speakAnnouncement(announce, interrupt = true); announce = "" }
    }
}

private fun gestureLabel(gesture: String): Int = when (gesture) {
    BindingMap.SWIPE_UP -> R.string.gesture_SwipeUp
    BindingMap.SWIPE_DOWN -> R.string.gesture_SwipeDown
    BindingMap.SWIPE_LEFT -> R.string.gesture_SwipeLeft
    BindingMap.SWIPE_RIGHT -> R.string.gesture_SwipeRight
    BindingMap.SWIPE_RIGHT_AND_LEFT -> R.string.gesture_SwipeRightAndLeft
    else -> R.string.gesture_SwipeUpAndDown
}

internal fun isTobiScreenEnabled(context: Context): Boolean = try {
    val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
    TobiAccessibilityService.isServiceListed(
        enabledServices = enabled,
        flattenedComponent = TobiAccessibilityService.flattenedComponentName(context.packageName)
    )
} catch (_: Exception) {
    // Secure settings unreadable (e.g. restricted profile): report "off" rather than crash.
    false
}

/** Opens Android's accessibility settings; Tobi never enables itself. */
internal fun openAccessibilitySettings(context: Context) {
    try {
        context.startActivity(
            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    } catch (_: Exception) {
        // Device without an accessibility settings activity: nothing to open.
    }
}
