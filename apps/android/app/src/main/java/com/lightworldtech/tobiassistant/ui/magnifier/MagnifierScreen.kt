package com.lightworldtech.tobiassistant.ui.magnifier

import android.content.Context
import androidx.camera.core.CameraSelector
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.asAndroidColorFilter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.core.content.ContextCompat
import com.lightworldtech.tobiassistant.R
import com.lightworldtech.tobiassistant.TobiApplication
import com.lightworldtech.tobiassistant.ui.components.BigTextButton

/**
 * TA-011 Access (low vision): a camera magnifier. Zoom 1×–5× with a slider
 * (no pinch gestures needed), invert-colour and grayscale filters for
 * contrast, a torch toggle, and front/back switching. Everything is local:
 * frames never leave the device and nothing is saved. Controls are large and
 * every change is announced.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MagnifierScreen(app: TobiApplication, onBack: () -> Unit) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val previewView = remember {
        PreviewView(context).apply { implementationMode = PreviewView.ImplementationMode.COMPATIBLE }
    }
    var camera by remember { mutableStateOf<androidx.camera.core.Camera?>(null) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var invert by remember { mutableStateOf(false) }
    var grayscale by remember { mutableStateOf(false) }
    var torch by remember { mutableStateOf(false) }
    var front by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val backLabel = stringResource(R.string.action_back)

    var hasPermission by remember {
        mutableStateOf(ContextCompat.checkSelfPermission(context, android.Manifest.permission.CAMERA) == android.content.pm.PackageManager.PERMISSION_GRANTED)
    }
    val permissionLauncher = androidx.activity.compose.rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        hasPermission = granted
        if (!granted) status = context.getString(R.string.magnifier_camera_error)
    }

    // Contrast filters are applied to the preview's TextureView (created once the stream starts).
    fun applyFilter() {
        previewView.post {
            val view = previewView.getChildAt(0) as? android.view.TextureView ?: return@post
            val filter = when {
                invert && grayscale -> ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
                    -0.213f, -0.715f, -0.072f, 0f, 255f, -0.213f, -0.715f, -0.072f, 0f, 255f, -0.213f, -0.715f, -0.072f, 0f, 255f, 0f, 0f, 0f, 1f, 0f)))
                invert -> ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
                    -1f, 0f, 0f, 0f, 255f, 0f, -1f, 0f, 0f, 255f, 0f, 0f, -1f, 0f, 255f, 0f, 0f, 0f, 1f, 0f)))
                grayscale -> ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
                    0.213f, 0.715f, 0.072f, 0f, 0f, 0.213f, 0.715f, 0.072f, 0f, 0f, 0.213f, 0.715f, 0.072f, 0f, 0f, 0f, 0f, 0f, 1f, 0f)))
                else -> null
            }
            val paint = android.graphics.Paint()
            filter?.let { paint.colorFilter = it.asAndroidColorFilter() }
            view.setLayerPaint(paint)
        }
    }
    LaunchedEffect(invert, grayscale) { applyFilter() }

    DisposableEffect(front, hasPermission) {
        if (!hasPermission) return@DisposableEffect onDispose { }
        var provider: ProcessCameraProvider? = null
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            try {
                provider = future.get()
                val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
                val selector = if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA
                provider?.unbindAll()
                camera = provider?.bindToLifecycle(lifecycleOwner, selector, preview)
                camera?.cameraControl?.setZoomRatio(zoom)
                camera?.cameraControl?.enableTorch(torch)
                applyFilter()
            } catch (e: Exception) {
                status = context.getString(R.string.magnifier_camera_error)
            }
        }, ContextCompat.getMainExecutor(context))
        onDispose { provider?.unbindAll() }
    }

    LaunchedEffect(zoom) { camera?.cameraControl?.setZoomRatio(zoom) }
    LaunchedEffect(torch) { camera?.cameraControl?.enableTorch(torch) }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(stringResource(R.string.magnifier_title), modifier = Modifier.semantics { heading() }) },
            navigationIcon = {
                IconButton(onClick = onBack, modifier = Modifier.semantics { contentDescription = backLabel }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
                }
            }
        )
    }) { inner ->
        Column(
            Modifier
                .padding(inner)
                .fillMaxSize()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (hasPermission) {
                AndroidView(factory = { previewView }, modifier = Modifier.fillMaxWidth().weight(1f))
            } else {
                BigTextButton(
                    text = stringResource(R.string.magnifier_allow_camera),
                    description = stringResource(R.string.magnifier_allow_camera),
                    onClick = { permissionLauncher.launch(android.Manifest.permission.CAMERA) },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Text(
                stringResource(R.string.magnifier_zoom, zoom),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }
            )
            Slider(
                value = zoom,
                onValueChange = { zoom = (it * 20).toInt() / 20f },
                valueRange = 1f..5f,
                modifier = Modifier
                    .fillMaxWidth()
                    .semantics { contentDescription = context.getString(R.string.magnifier_zoom_slider) }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                FilterChip(
                    selected = invert, onClick = { invert = !invert },
                    label = { Text(stringResource(R.string.magnifier_invert)) },
                    modifier = Modifier.semantics { contentDescription = context.getString(R.string.magnifier_invert) }
                )
                FilterChip(
                    selected = grayscale, onClick = { grayscale = !grayscale },
                    label = { Text(stringResource(R.string.magnifier_grayscale)) },
                    modifier = Modifier.semantics { contentDescription = context.getString(R.string.magnifier_grayscale) }
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                BigTextButton(
                    text = stringResource(if (torch) R.string.magnifier_torch_off else R.string.magnifier_torch_on),
                    description = stringResource(if (torch) R.string.magnifier_torch_off else R.string.magnifier_torch_on),
                    onClick = { torch = !torch },
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = { front = !front }, modifier = Modifier.semantics { contentDescription = context.getString(R.string.magnifier_switch_camera) }) {
                    Icon(Icons.Filled.Refresh, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                }
            }
            if (status.isNotEmpty()) {
                Text(status, color = MaterialTheme.colorScheme.error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
            }
            Spacer(Modifier.height(8.dp))
        }
    }
}
