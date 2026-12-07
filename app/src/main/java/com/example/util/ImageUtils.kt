package com.example.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
import java.io.ByteArrayOutputStream
import kotlin.math.min

object ImageUtils {

    /**
     * Decodes an image from [uri], optionally center-crops to a square (for avatars) or 16:9 banner,
     * scales down to [maxDimension], and compresses to JPEG Base64 bounded under [maxBytes].
     */
    fun processAndCompressImage(
        context: Context,
        uri: Uri,
        cropSquare: Boolean = true,
        maxDimension: Int = 320,
        maxBytes: Int = 80_000
    ): Result<String> {
        return try {
            val inputBytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return Result.failure(IllegalArgumentException("Unable to read selected image"))

            if (inputBytes.isEmpty()) {
                return Result.failure(IllegalArgumentException("Selected image file is empty"))
            }

            // First decode bounds only to prevent OutOfMemoryError on large camera photos
            val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(inputBytes, 0, inputBytes.size, options)
            if (options.outWidth <= 0 || options.outHeight <= 0) {
                return Result.failure(IllegalArgumentException("Invalid or unsupported image format"))
            }

            var sampleSize = 1
            while (options.outWidth / sampleSize > maxDimension * 2 || options.outHeight / sampleSize > maxDimension * 2) {
                sampleSize *= 2
            }

            val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            val rawBitmap = BitmapFactory.decodeByteArray(inputBytes, 0, inputBytes.size, decodeOptions)
                ?: return Result.failure(IllegalArgumentException("Could not decode image"))

            val cropped = if (cropSquare) {
                cropCenterSquare(rawBitmap)
            } else {
                cropCenterBanner(rawBitmap)
            }

            val scaled = scaleBitmapDown(cropped, maxDimension)
            val base64 = compressToBoundedBase64(scaled, maxBytes)
            Result.success(base64)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun cropCenterSquare(source: Bitmap): Bitmap {
        val size = min(source.width, source.height)
        val x = (source.width - size) / 2
        val y = (source.height - size) / 2
        return Bitmap.createBitmap(source, x, y, size, size)
    }

    fun cropCenterBanner(source: Bitmap): Bitmap {
        val targetWidth = source.width
        val targetHeight = (source.width * 9 / 16).coerceAtMost(source.height)
        val y = (source.height - targetHeight) / 2
        return Bitmap.createBitmap(source, 0, y, targetWidth, targetHeight)
    }

    fun scaleBitmapDown(source: Bitmap, maxDimension: Int): Bitmap {
        val width = source.width
        val height = source.height
        if (width <= maxDimension && height <= maxDimension) return source
        val ratio = width.toFloat() / height.toFloat()
        val (newW, newH) = if (width >= height) {
            maxDimension to (maxDimension / ratio).toInt().coerceAtLeast(1)
        } else {
            (maxDimension * ratio).toInt().coerceAtLeast(1) to maxDimension
        }
        return Bitmap.createScaledBitmap(source, newW, newH, true)
    }

    fun compressToBoundedBase64(bitmap: Bitmap, maxBytes: Int): String {
        var quality = 82
        val baos = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, quality, baos)
        while (baos.size() > maxBytes && quality > 25) {
            baos.reset()
            quality -= 12
            bitmap.compress(Bitmap.CompressFormat.JPEG, quality, baos)
        }
        return Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
    }

    fun decodeBase64ToBitmap(base64: String?): Bitmap? {
        if (base64.isNullOrBlank()) return null
        return try {
            val clean = base64.substringAfter("base64,", base64)
            val bytes = Base64.decode(clean, Base64.DEFAULT)
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        } catch (_: Exception) {
            null
        }
    }
}
