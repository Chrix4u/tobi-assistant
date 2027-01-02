package com.lightworldtech.tobiassistant.data.repository

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Visual theme chosen by the user (§4: HIGH_CONTRAST accessibility mode). */
enum class ThemeMode { SYSTEM, LIGHT, DARK, HIGH_CONTRAST }

/**
 * P0-05 voice-gender preference: Male, Female or the system default. The
 * resolution uses ONLY engine-reported voice metadata; when the engine
 * reports no gendered voices the preference is surfaced honestly as
 * unavailable instead of being simulated with pitch.
 */
enum class VoiceGenderPreference { SYSTEM_DEFAULT, MALE, FEMALE }

/** User settings, persisted locally in SharedPreferences (no account, no network). */
data class TobiSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val fontScale: Float = 1.0f,        // 0.85 .. 2.0
    val speechRate: Float = 1.0f,       // 0.5 .. 3.0
    val pitch: Float = 1.0f,            // 0.5 .. 2.0
    val voiceName: String? = null,      // explicit voice (overrides gender)
    /** P0-05: preferred voice gender when no explicit voice is chosen. */
    val voiceGender: VoiceGenderPreference = VoiceGenderPreference.SYSTEM_DEFAULT,
    val speakStatusMessages: Boolean = true,
    /** Offline-capable voices only (TA-001A P1-9, default ON for private
     * document mode: speech must never silently require the network). */
    val offlineVoicesOnly: Boolean = true,
    /** §1 Accessible Reading View: reader font family. */
    val readerFontFamily: String = "Default",
    /** §1: reader text scale (multiplies the global font scale). */
    val readerFontScale: Float = 1.0f,
    /** §1: reader line spacing multiplier. */
    val readerLineSpacing: Float = 1.0f,
    /** §4: first-run onboarding shown. */
    val onboardingDone: Boolean = false,
    // ---- TA-003 Tobi Screen (Android screen reader) ----
    val screenVerbosity: String = "Medium",
    val screenPunctuation: String = "Some",
    /** Off | Characters | Words | CharactersAndWords — transient, never in password fields. */
    val screenEcho: String = "Off",
    val screenAnnounceWindows: Boolean = true,
    /** P1: speak notifications from other apps (public content only). Off by default — notifications can carry one-time codes. */
    val screenAnnounceNotifications: Boolean = false,
    /** P1: customized gesture map "Gesture=Action;…" (see BindingMap). Empty = defaults. Mute/stop/activate gestures are reserved. */
    val screenGestures: String = ""
)

class SettingsRepository(context: Context) {

    private val prefs: SharedPreferences =
        context.getSharedPreferences("tobi_settings", Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(read())
    val settings: StateFlow<TobiSettings> = _settings

    private fun read(): TobiSettings {
        val theme = when (prefs.getString(KEY_THEME, "system")) {
            "light" -> ThemeMode.LIGHT
            "dark" -> ThemeMode.DARK
            "high_contrast" -> ThemeMode.HIGH_CONTRAST
            else -> ThemeMode.SYSTEM
        }
        return TobiSettings(
            themeMode = theme,
            fontScale = prefs.getFloat(KEY_FONT, 1.0f),
            speechRate = prefs.getFloat(KEY_RATE, 1.0f).coerceIn(0.5f, 3.0f),
            pitch = prefs.getFloat(KEY_PITCH, 1.0f).coerceIn(0.5f, 2.0f),
            voiceName = prefs.getString(KEY_VOICE, null),
            voiceGender = when (prefs.getString(KEY_VOICE_GENDER, "system")) {
                "male" -> VoiceGenderPreference.MALE
                "female" -> VoiceGenderPreference.FEMALE
                else -> VoiceGenderPreference.SYSTEM_DEFAULT
            },
            speakStatusMessages = prefs.getBoolean(KEY_SPEAK_STATUS, true),
            offlineVoicesOnly = prefs.getBoolean(KEY_OFFLINE_VOICES, true),
            readerFontFamily = prefs.getString(KEY_READER_FONT, "Default") ?: "Default",
            readerFontScale = prefs.getFloat(KEY_READER_SCALE, 1.0f).coerceIn(0.8f, 2.5f),
            readerLineSpacing = prefs.getFloat(KEY_READER_SPACING, 1.0f).coerceIn(1.0f, 2.0f),
            onboardingDone = prefs.getBoolean(KEY_ONBOARDING, false),
            screenVerbosity = prefs.getString(KEY_SCREEN_VERBOSITY, "Medium") ?: "Medium",
            screenPunctuation = prefs.getString(KEY_SCREEN_PUNCTUATION, "Some") ?: "Some",
            screenEcho = prefs.getString(KEY_SCREEN_ECHO, "Off") ?: "Off",
            screenAnnounceWindows = prefs.getBoolean(KEY_SCREEN_WINDOWS, true),
            screenAnnounceNotifications = prefs.getBoolean(KEY_SCREEN_NOTIFICATIONS, false),
            screenGestures = prefs.getString(KEY_SCREEN_GESTURES, "") ?: ""
        )
    }

    fun update(transform: (TobiSettings) -> TobiSettings) {
        val next = transform(_settings.value)
        prefs.edit()
            .putString(KEY_THEME, when (next.themeMode) {
                ThemeMode.LIGHT -> "light"; ThemeMode.DARK -> "dark"
                ThemeMode.HIGH_CONTRAST -> "high_contrast"; ThemeMode.SYSTEM -> "system"
            })
            .putFloat(KEY_FONT, next.fontScale)
            .putFloat(KEY_RATE, next.speechRate)
            .putFloat(KEY_PITCH, next.pitch)
            .putString(KEY_VOICE, next.voiceName)
            .putString(KEY_VOICE_GENDER, when (next.voiceGender) {
                VoiceGenderPreference.MALE -> "male"
                VoiceGenderPreference.FEMALE -> "female"
                VoiceGenderPreference.SYSTEM_DEFAULT -> "system"
            })
            .putBoolean(KEY_SPEAK_STATUS, next.speakStatusMessages)
            .putBoolean(KEY_OFFLINE_VOICES, next.offlineVoicesOnly)
            .putString(KEY_READER_FONT, next.readerFontFamily)
            .putFloat(KEY_READER_SCALE, next.readerFontScale)
            .putFloat(KEY_READER_SPACING, next.readerLineSpacing)
            .putBoolean(KEY_ONBOARDING, next.onboardingDone)
            .putString(KEY_SCREEN_VERBOSITY, next.screenVerbosity)
            .putString(KEY_SCREEN_PUNCTUATION, next.screenPunctuation)
            .putString(KEY_SCREEN_ECHO, next.screenEcho)
            .putBoolean(KEY_SCREEN_WINDOWS, next.screenAnnounceWindows)
            .putBoolean(KEY_SCREEN_NOTIFICATIONS, next.screenAnnounceNotifications)
            .putString(KEY_SCREEN_GESTURES, next.screenGestures)
            .apply()
        _settings.value = next
    }

    private companion object {
        const val KEY_THEME = "theme"
        const val KEY_FONT = "font_scale"
        const val KEY_RATE = "speech_rate"
        const val KEY_PITCH = "pitch"
        const val KEY_VOICE = "voice"
        const val KEY_VOICE_GENDER = "voice_gender"
        const val KEY_SPEAK_STATUS = "speak_status"
        const val KEY_OFFLINE_VOICES = "offline_voices_only"
        const val KEY_READER_FONT = "reader_font_family"
        const val KEY_READER_SCALE = "reader_font_scale"
        const val KEY_READER_SPACING = "reader_line_spacing"
        const val KEY_ONBOARDING = "onboarding_done"
        const val KEY_SCREEN_VERBOSITY = "screen_verbosity"
        const val KEY_SCREEN_PUNCTUATION = "screen_punctuation"
        const val KEY_SCREEN_ECHO = "screen_echo"
        const val KEY_SCREEN_WINDOWS = "screen_announce_windows"
        const val KEY_SCREEN_NOTIFICATIONS = "screen_announce_notifications"
        const val KEY_SCREEN_GESTURES = "screen_gestures"
    }
}
