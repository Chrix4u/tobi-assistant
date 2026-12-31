package com.lightworldtech.tobiassistant.ocr

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Rect
import java.io.File
import java.io.FileOutputStream

/**
 * Bitmap utilities for the import pipeline: safe decoding with size caps,
 * contrast enhancement for weak scans, orientation correction and JPEG storage.
 */
object BitmapTools {

    /** Maximum pixels on the long side fed into OCR (keeps memory bounded). */
    const val MAX_SIDE = 2400

    fun decodeScaled(file: File, maxSide: Int = MAX_SIDE, rotationDegrees: Int = 0): Bitmap? {
        if (!file.exists() || file.length() == 0L) return null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxSide / 2 && bounds.outHeight / (sample * 2) >= maxSide / 2) {
            sample *= 2
        }
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        val raw = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        val rotated = rotate(raw, rotationDegrees)
        return capLongSide(rotated, maxSide)
    }

    fun rotate(src: Bitmap, degrees: Int): Bitmap {
        if (degrees % 360 == 0) return src
        val matrix = android.graphics.Matrix().apply { postRotate(degrees.toFloat()) }
        return Bitmap.createBitmap(src, 0, 0, src.width, src.height, matrix, true)
    }

    fun capLongSide(src: Bitmap, maxSide: Int): Bitmap {
        val longSide = maxOf(src.width, src.height)
        if (longSide <= maxSide) return src
        val scale = maxSide.toFloat() / longSide
        return Bitmap.createScaledBitmap(src, (src.width * scale).toInt().coerceAtLeast(1), (src.height * scale).toInt().coerceAtLeast(1), true)
    }

    /**
     * Grayscale + percentile contrast stretch. Applied when a scan's dynamic
     * range is poor (faint photocopied text, dim photos). Returns the source
     * untouched when the image already has healthy contrast.
     */
    fun enhanceContrast(src: Bitmap): Bitmap {
        val w = src.width
        val h = src.height
        if (w * h > 4_000_000) return src // skip on very large images for speed
        val pixels = IntArray(w * h)
        src.getPixels(pixels, 0, w, 0, 0, w, h)
        val histogram = IntArray(256)
        val gray = IntArray(pixels.size)
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = (p shr 16) and 0xFF
            val g = (p shr 8) and 0xFF
            val b = p and 0xFF
            val y = (r * 299 + g * 587 + b * 114) / 1000
            gray[i] = y
            histogram[y]++
        }
        // 1st and 99th percentile
        val low = percentile(histogram, pixels.size, 0.01)
        val high = percentile(histogram, pixels.size, 0.99)
        if (high - low >= 110) return src // already good contrast
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val outPixels = IntArray(pixels.size)
        val range = (high - low).coerceAtLeast(1)
        for (i in pixels.indices) {
            val stretched = (((gray[i] - low) * 255) / range).coerceIn(0, 255)
            outPixels[i] = (0xFF shl 24) or (stretched shl 16) or (stretched shl 8) or stretched
        }
        out.setPixels(outPixels, 0, w, 0, 0, w, h)
        return out
    }

    private fun percentile(histogram: IntArray, total: Int, fraction: Double): Int {
        var acc = 0
        val target = (total * fraction).toInt()
        for (i in histogram.indices) {
            acc += histogram[i]
            if (acc >= target) return i
        }
        return 255
    }

    fun saveJpeg(bitmap: Bitmap, target: File, quality: Int = 85): Boolean = try {
        target.parentFile?.mkdirs()
        FileOutputStream(target).use { fos ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, fos)
        }
        true
    } catch (_: Exception) {
        false
    }

    fun scanForExifRotation(jpegFile: File): Int {
        return try {
            val exif = androidx.exifinterface.media.ExifInterface(jpegFile.absolutePath)
            when (exif.getAttributeInt(androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION, androidx.exifinterface.media.ExifInterface.ORIENTATION_NORMAL)) {
                androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_90 -> 90
                androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_180 -> 180
                androidx.exifinterface.media.ExifInterface.ORIENTATION_ROTATE_270 -> 270
                else -> 0
            }
        } catch (_: Exception) {
            0
        }
    }
}
