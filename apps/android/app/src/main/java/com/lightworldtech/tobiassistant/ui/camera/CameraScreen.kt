package com.lightworldtech.tobiassistant.ui.camera

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.lightworldtech.tobiassistant.R
import com.lightworldtech.tobiassistant.TobiApplication
import com.lightworldtech.tobiassistant.data.repository.ImportException
import com.lightworldtech.tobiassistant.ui.components.BigButton
import com.lightworldtech.tobiassistant.ui.components.StatusAnnouncer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Scan and Read: live camera preview, capture one or more pages, then run
 * offline OCR on all of them. Every capture is spoken so a blind user can
 * work without seeing the screen.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CameraScreen(app: TobiApplication, onDone: (Long) -> Unit, onCancelled: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var hasPermission by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var permissionDenied by remember { mutableStateOf(false) }
    var pageCount by remember { mutableIntStateOf(0) }
    var processing by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        hasPermission = granted
        if (!granted) permissionDenied = true
    }

    val captureDir = remember { File(context.cacheDir, "camera-captures").apply { mkdirs() } }
    val capturedFiles = remember { mutableListOf<File>() }
    val imageCapture = remember { ImageCapture.Builder().setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY).build() }
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    LaunchedEffect(Unit) {
        if (!hasPermission) permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    // Announce each captured page aloud.
    val capturedAnnouncement = stringResource(R.string.camera_photo_saved, pageCount)
    LaunchedEffect(pageCount) {
        if (pageCount > 0) {
            statusMessage = capturedAnnouncement
        }
    }

    fun takePhoto() {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss-SSS", Locale.US).format(Date())
        val file = File(captureDir, "page-$stamp.jpg")
        val options = ImageCapture.OutputFileOptions.Builder(file).build()
        imageCapture.takePicture(
            options,
            ContextCompat.getMainExecutor(context),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    capturedFiles.add(file)
                    pageCount = capturedFiles.size
                }
                override fun onError(exception: ImageCaptureException) {
                    error = (app as android.content.Context).getString(R.string.error_generic)
                }
            }
        )
    }

    fun finishAndRecognize() {
        if (capturedFiles.isEmpty() || processing) return
        processing = true
        statusMessage = (app as android.content.Context).getString(R.string.import_creating_document)
        scope.launch(Dispatchers.IO) {
            try {
                val listener = object : com.lightworldtech.tobiassistant.data.repository.DocumentRepository.ProgressListener {
                    override fun onStatus(message: String) {
                        scope.launch { statusMessage = message }
                    }
                    override fun onPage(page: Int, total: Int) {
                        scope.launch {
                            statusMessage = (app as android.content.Context)
                                .getString(R.string.import_page_progress, page, total)
                        }
                    }
                }
                val result = app.documents.importCameraCaptures(capturedFiles.toList(), listener)
                capturedFiles.forEach { it.delete() } // import stored its own enhanced JPEGs
                app.pendingImportNote = app.importSummaryNote(result.summary).ifEmpty { null }
                withContext(Dispatchers.Main) { onDone(result.documentId) }
            } catch (e: ImportException) {
                withContext(Dispatchers.Main) { error = e.message }
                processing = false
            } catch (_: Exception) {
                withContext(Dispatchers.Main) {
                    error = (app as android.content.Context).getString(R.string.error_generic)
                }
                processing = false
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.camera_title), style = MaterialTheme.typography.titleLarge) },
                navigationIcon = {
                    IconButton(onClick = onCancelled) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                }
            )
        }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (hasPermission) {
                    AndroidView(
                        factory = { ctx ->
                            val previewView = PreviewView(ctx)
                            val providerFuture = ProcessCameraProvider.getInstance(ctx)
                            providerFuture.addListener({
                                try {
                                    val provider = providerFuture.get()
                                    val preview = Preview.Builder().build().also {
                                        it.setSurfaceProvider(previewView.surfaceProvider)
                                    }
                                    provider.unbindAll()
                                    provider.bindToLifecycle(
                                        lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageCapture
                                    )
                                } catch (_: Exception) {
                                    // Camera unavailable (e.g. no hardware); capture buttons still work
                                    // through accessibility but show the error below.
                                }
                            }, ContextCompat.getMainExecutor(ctx))
                            previewView
                        },
                        modifier = Modifier.fillMaxSize()
                            .semantics { contentDescription = context.getString(R.string.camera_preview) }
                    )
                } else {
                    Column(
                        Modifier.fillMaxSize().padding(24.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            stringResource(R.string.camera_permission_explanation),
                            style = MaterialTheme.typography.bodyLarge,
                            textAlign = androidx.compose.ui.text.style.TextAlign.Center
                        )
                    }
                }
            }

            Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                StatusAnnouncer(
                    message = if (error != null) error!! else statusMessage,
                    settings = app.settings.settings.collectAsStateWithLifecycle().value,
                    speaker = app.speaker
                )
                Text(
                    stringResource(R.string.camera_page_count, pageCount),
                    style = MaterialTheme.typography.titleMedium
                )
                if (pageCount == 0) {
                    Text(
                        stringResource(R.string.camera_no_pages),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                // §4: two concise labelled buttons ("Take photo" / "Read
                // pages") with UNIFORM dimensions. At very large accessibility
                // font sizes the row STACKS instead of clipping text — the
                // buttons keep equal, readable sizes in both layouts.
                val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
                if (fontScale >= 1.5f) {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        BigButton(
                            text = stringResource(R.string.camera_take_photo),
                            description = stringResource(R.string.camera_take_photo_desc),
                            onClick = { takePhoto() },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = hasPermission && !processing
                        )
                        BigButton(
                            text = stringResource(R.string.camera_read_pages),
                            description = stringResource(R.string.camera_read_pages_desc),
                            onClick = { finishAndRecognize() },
                            modifier = Modifier.fillMaxWidth(),
                            enabled = hasPermission && pageCount > 0 && !processing
                        )
                    }
                } else {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        BigButton(
                            text = stringResource(R.string.camera_take_photo),
                            description = stringResource(R.string.camera_take_photo_desc),
                            onClick = { takePhoto() },
                            modifier = Modifier.weight(1f),
                            enabled = hasPermission && !processing
                        )
                        BigButton(
                            text = stringResource(R.string.camera_read_pages),
                            description = stringResource(R.string.camera_read_pages_desc),
                            onClick = { finishAndRecognize() },
                            modifier = Modifier.weight(1f),
                            enabled = hasPermission && pageCount > 0 && !processing
                        )
                    }
                }
                if (processing) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        CircularProgressIndicator()
                        Text(statusMessage)
                    }
                }
                if (permissionDenied) {
                    TextButton(onClick = { permissionLauncher.launch(Manifest.permission.CAMERA) }) {
                        Text(stringResource(R.string.camera_grant_permission))
                    }
                }
            }
        }
    }

    if (error != null) {
        AlertDialog(
            onDismissRequest = { error = null },
            title = { Text(stringResource(R.string.error_generic)) },
            text = { Text(error ?: "") },
            confirmButton = {
                TextButton(onClick = { error = null }) { Text(stringResource(R.string.action_close)) }
            }
        )
    }
}
