package com.lightworldtech.tobiassistant.ocr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.lightworldtech.tobiassistant.domain.OcrBlock
import com.lightworldtech.tobiassistant.domain.OcrEngine
import com.lightworldtech.tobiassistant.domain.OcrLine
import com.lightworldtech.tobiassistant.domain.OcrPageResult
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * On-device OCR using the bundled Google ML Kit Latin text recognizer.
 * The model ships inside the APK, so recognition works with no network.
 */
class MlKitOcrEngine(private val context: Context) : OcrEngine {

    private val recognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }

    override suspend fun recognize(bitmap: Bitmap, rotationHint: Int): OcrPageResult {
        val oriented = if (rotationHint % 360 != 0) {
            val matrix = Matrix().apply { postRotate(rotationHint.toFloat()) }
            Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        } else bitmap

        val image = InputImage.fromBitmap(oriented, 0)
        val mlText = recognizer.process(image).awaitTask()
        return convert(oriented.width, oriented.height, mlText)
    }

    private fun convert(width: Int, height: Int, text: Text): OcrPageResult {
        val blocks = mutableListOf<OcrBlock>()
        var lowConfidence = false
        for (block in text.textBlocks) {
            val lines = block.lines.mapNotNull { line ->
                val box = line.boundingBox ?: return@mapNotNull null
                val confidence = try { line.confidence } catch (_: Exception) { null }
                if (confidence != null && confidence < 0.5f) lowConfidence = true
                OcrLine(line.text, box, confidence?.takeIf { it >= 0f })
            }
            if (lines.isEmpty()) continue
            val blockText = lines.joinToString("\n") { it.text }
            // TextBlock exposes no confidence in ML Kit v2; lines carry it.
            blocks.add(OcrBlock(blockText, lines, null))
        }
        return OcrPageResult(width, height, blocks, lowConfidence)
    }

    private suspend fun <T> com.google.android.gms.tasks.Task<T>.awaitTask(): T =
        suspendCancellableCoroutine { cont ->
            addOnSuccessListener { if (cont.isActive) cont.resume(it) }
            addOnFailureListener { if (cont.isActive) cont.resumeWithException(it) }
            addOnCanceledListener { if (cont.isActive) cont.cancel() }
        }

    fun close() {
        recognizer.close()
    }
}
