package com.lightworldtech.tobiassistant

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lightworldtech.tobiassistant.data.repository.ThemeMode
import com.lightworldtech.tobiassistant.ui.camera.CameraScreen
import com.lightworldtech.tobiassistant.ui.documents.DocumentsScreen
import com.lightworldtech.tobiassistant.ui.help.HelpScreen
import com.lightworldtech.tobiassistant.ui.home.HomeScreen
import com.lightworldtech.tobiassistant.ui.reader.ReaderScreen
import com.lightworldtech.tobiassistant.ui.settings.SettingsScreen
import com.lightworldtech.tobiassistant.ui.theme.TobiTheme

/**
 * Shell activity. Handles navigation and the incoming share/Open-With
 * intake (TA-001A P1-8): PDFs and images shared from WhatsApp, Gmail or a
 * file manager are imported with spoken progress and opened in the reader.
 */
class MainActivity : ComponentActivity() {

    /** URIs received via ACTION_SEND / ACTION_SEND_MULTIPLE / ACTION_VIEW. */
    private val intakeUris = mutableStateOf<List<Uri>>(emptyList())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as TobiApplication
        collectIntake(intent)

        setContent {
            val settings by app.settings.settings.collectAsStateWithLifecycle()
            TobiTheme(themeMode = settings.themeMode, fontScale = settings.fontScale) {
                // §4: first-run onboarding, shown once and skippable.
                if (!settings.onboardingDone) {
                    com.lightworldtech.tobiassistant.ui.onboarding.OnboardingScreen(app) { }
                } else {
                    TobiApp(app)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        collectIntake(intent)
    }

    private fun collectIntake(intent: Intent?) {
        if (intent == null) return
        val uris = urisFromIntent(intent)
        if (uris.isNotEmpty()) {
            intakeUris.value = uris
        }
    }

    private fun urisFromIntent(intent: Intent): List<Uri> {
        val result = mutableListOf<Uri>()
        try {
            when (intent.action) {
                Intent.ACTION_SEND -> {
                    if (Build.VERSION.SDK_INT >= 33) {
                        intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)?.let { result.add(it) }
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)?.let { result.add(it) }
                    }
                    intent.data?.let { result.add(it) }
                }
                Intent.ACTION_SEND_MULTIPLE -> {
                    if (Build.VERSION.SDK_INT >= 33) {
                        intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)?.let { result.addAll(it) }
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let { result.addAll(it) }
                    }
                }
                Intent.ACTION_VIEW -> intent.data?.let { result.add(it) }
            }
        } catch (_: Exception) {
        }
        return result.filter { it.scheme == "content" || it.scheme == "file" }
    }

    @Composable
    fun TobiApp(app: TobiApplication) {
        // Navigation is a screen tag + document id, both saveable across
        // process death and configuration changes.
        var screenTag by rememberSaveable { mutableStateOf("Home") }
        var screenDocId by rememberSaveable { mutableStateOf(0L) }
        val pendingUris by intakeUris

        val current: Screen = when (screenTag) {
            "Documents" -> Screen.Documents
            "Settings" -> Screen.Settings
            "Camera" -> Screen.Camera
            "Help" -> Screen.Help
            "Braille" -> Screen.Braille
            "Magnifier" -> Screen.Magnifier
            "Reader" -> Screen.Reader(screenDocId)
            else -> Screen.Home
        }

        fun navigate(next: Screen) {
            when (next) {
                is Screen.Home -> { screenTag = "Home"; screenDocId = 0 }
                is Screen.Documents -> { screenTag = "Documents"; screenDocId = 0 }
                is Screen.Settings -> { screenTag = "Settings"; screenDocId = 0 }
                is Screen.Camera -> { screenTag = "Camera"; screenDocId = 0 }
                is Screen.Help -> { screenTag = "Help"; screenDocId = 0 }
                is Screen.Braille -> { screenTag = "Braille"; screenDocId = 0 }
                is Screen.Magnifier -> { screenTag = "Magnifier"; screenDocId = 0 }
                is Screen.Reader -> { screenTag = "Reader"; screenDocId = next.documentId }
            }
        }

        BackHandler(enabled = current !is Screen.Home) { navigate(Screen.Home) }

        // Incoming share/Open-With intake (P1-8): import on a background
        // coroutine, announce progress, then open the reader. The Home
        // screen shows the import state while it runs.
        LaunchedEffect(pendingUris) {
            if (pendingUris.isNotEmpty()) {
                navigate(Screen.Home)
                app.shareIntake.importUris(pendingUris)
                intakeUris.value = emptyList()
            }
        }

        when (val s = current) {
            is Screen.Home -> HomeScreen(app = app, onOpenDocument = { navigate(Screen.Reader(it)) },
                onScanAndRead = { navigate(Screen.Camera) },
                onMyDocuments = { navigate(Screen.Documents) },
                onSettings = { navigate(Screen.Settings) },
                onHelp = { navigate(Screen.Help) },
                onBraille = { navigate(Screen.Braille) },
                onMagnifier = { navigate(Screen.Magnifier) },
                shareIntakeState = app.shareIntake.state.collectAsState().value,
                onShareIntakeConsumed = { app.shareIntake.consume() })
            is Screen.Documents -> DocumentsScreen(app = app, onOpen = { navigate(Screen.Reader(it)) },
                onBack = { navigate(Screen.Home) })
            is Screen.Settings -> SettingsScreen(app = app, onBack = { navigate(Screen.Home) })
            is Screen.Camera -> CameraScreen(app = app, onDone = { navigate(Screen.Reader(it)) },
                onCancelled = { navigate(Screen.Home) })
            is Screen.Help -> HelpScreen(app = app, onBack = { navigate(Screen.Home) })
            is Screen.Braille -> com.lightworldtech.tobiassistant.ui.braille.BrailleScreen(app = app, onBack = { navigate(Screen.Home) })
            is Screen.Magnifier -> com.lightworldtech.tobiassistant.ui.magnifier.MagnifierScreen(app = app, onBack = { navigate(Screen.Home) })
            is Screen.Reader -> ReaderScreen(app = app, documentId = s.documentId, onBack = { navigate(Screen.Documents) },
                onGoHome = { navigate(Screen.Home) }, onOpenSettings = { navigate(Screen.Settings) },
                onOpenHelp = { navigate(Screen.Help) }, onOpenBraille = { navigate(Screen.Braille) })        }

        // Make sure no TTS audio survives leaving the reader.
        LaunchedEffect(screenTag) {
            if (screenTag != "Reader") app.speaker.stop()
        }
    }
}

/** Simple, predictable navigation state. */
sealed class Screen {
    data object Home : Screen()
    data object Documents : Screen()
    data object Settings : Screen()
    data object Camera : Screen()
    data object Help : Screen()
    data object Braille : Screen()
    data object Magnifier : Screen()
    data class Reader(val documentId: Long) : Screen()
}
