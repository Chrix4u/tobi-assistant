package com.lightworldtech.tobiassistant.data.repository

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Visual theme chosen by the user. */
enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** User settings, persisted locally in SharedPreferences (no account, no network). */
data class TobiSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val fontScale: Float = 1.0f,        // 0.85 .. 2.0
    val speechRate: Float = 1.0f,       // 0.5 .. 3.0
    val pitch: Float = 1.0f,            // 0.5 .. 2.0
    val voiceName: String? = null,      // null = engine default
    val speakStatusMessages: Boolean = true,
    /** Offline-capable voices only (TA-001A P1-9, default ON for private
     * document mode: speech must never silently require the network). */
    val offlineVoicesOnly: Boolean = true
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
            else -> ThemeMode.SYSTEM
        }
        return TobiSettings(
            themeMode = theme,
            fontScale = prefs.getFloat(KEY_FONT, 1.0f),
            speechRate = prefs.getFloat(KEY_RATE, 1.0f).coerceIn(0.5f, 3.0f),
            pitch = prefs.getFloat(KEY_PITCH, 1.0f).coerceIn(0.5f, 2.0f),
            voiceName = prefs.getString(KEY_VOICE, null),
            speakStatusMessages = prefs.getBoolean(KEY_SPEAK_STATUS, true),
            offlineVoicesOnly = prefs.getBoolean(KEY_OFFLINE_VOICES, true)
        )
    }

    fun update(transform: (TobiSettings) -> TobiSettings) {
        val next = transform(_settings.value)
        prefs.edit()
            .putString(KEY_THEME, when (next.themeMode) { ThemeMode.LIGHT -> "light"; ThemeMode.DARK -> "dark"; ThemeMode.SYSTEM -> "system" })
            .putFloat(KEY_FONT, next.fontScale)
            .putFloat(KEY_RATE, next.speechRate)
            .putFloat(KEY_PITCH, next.pitch)
            .putString(KEY_VOICE, next.voiceName)
            .putBoolean(KEY_SPEAK_STATUS, next.speakStatusMessages)
            .putBoolean(KEY_OFFLINE_VOICES, next.offlineVoicesOnly)
            .apply()
        _settings.value = next
    }

    private companion object {
        const val KEY_THEME = "theme"
        const val KEY_FONT = "font_scale"
        const val KEY_RATE = "speech_rate"
        const val KEY_PITCH = "pitch"
        const val KEY_VOICE = "voice"
        const val KEY_SPEAK_STATUS = "speak_status"
        const val KEY_OFFLINE_VOICES = "offline_voices_only"
    }
}
