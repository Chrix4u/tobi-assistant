package com.lightworldtech.tobiassistant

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
import com.lightworldtech.tobiassistant.ui.home.HomeScreen
import com.lightworldtech.tobiassistant.ui.reader.ReaderScreen
import com.lightworldtech.tobiassistant.ui.settings.SettingsScreen
import com.lightworldtech.tobiassistant.ui.theme.TobiTheme

/** Simple, predictable navigation state (kept serializable for state restore). */
sealed class Screen {
    data object Home : Screen()
    data object Documents : Screen()
    data object Settings : Screen()
    data object Camera : Screen()
    data class Reader(val documentId: Long) : Screen()
}

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as TobiApplication

        setContent {
            val settings by app.settings.settings.collectAsStateWithLifecycle()
            TobiTheme(themeMode = settings.themeMode, fontScale = settings.fontScale) {
                TobiApp(app)
            }
        }
    }
}

@Composable
fun TobiApp(app: TobiApplication) {
    // Navigation is a screen tag + document id, both saveable across
    // process death and configuration changes.
    var screenTag by rememberSaveable { mutableStateOf("Home") }
    var screenDocId by rememberSaveable { mutableStateOf(0L) }

    val current: Screen = when (screenTag) {
        "Documents" -> Screen.Documents
        "Settings" -> Screen.Settings
        "Camera" -> Screen.Camera
        "Reader" -> Screen.Reader(screenDocId)
        else -> Screen.Home
    }

    fun navigate(next: Screen) {
        when (next) {
            is Screen.Home -> { screenTag = "Home"; screenDocId = 0 }
            is Screen.Documents -> { screenTag = "Documents"; screenDocId = 0 }
            is Screen.Settings -> { screenTag = "Settings"; screenDocId = 0 }
            is Screen.Camera -> { screenTag = "Camera"; screenDocId = 0 }
            is Screen.Reader -> { screenTag = "Reader"; screenDocId = next.documentId }
        }
    }

    BackHandler(enabled = current !is Screen.Home) { navigate(Screen.Home) }

    when (val s = current) {
        is Screen.Home -> HomeScreen(app = app, onOpenDocument = { navigate(Screen.Reader(it)) },
            onScanAndRead = { navigate(Screen.Camera) },
            onMyDocuments = { navigate(Screen.Documents) },
            onSettings = { navigate(Screen.Settings) })
        is Screen.Documents -> DocumentsScreen(app = app, onOpen = { navigate(Screen.Reader(it)) },
            onBack = { navigate(Screen.Home) })
        is Screen.Settings -> SettingsScreen(app = app, onBack = { navigate(Screen.Home) })
        is Screen.Camera -> CameraScreen(app = app, onDone = { navigate(Screen.Reader(it)) },
            onCancelled = { navigate(Screen.Home) })
        is Screen.Reader -> ReaderScreen(app = app, documentId = s.documentId, onBack = { navigate(Screen.Documents) })
    }

    // Make sure no TTS audio survives leaving the reader.
    LaunchedEffect(screenTag) {
        if (screenTag != "Reader") app.speaker.stop()
    }
}
