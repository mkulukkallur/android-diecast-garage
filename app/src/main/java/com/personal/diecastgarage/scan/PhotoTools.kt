package com.personal.diecastgarage.scan

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.math.max
import kotlin.math.roundToInt

object PhotoTools {
    /** Long edge sent to Claude; larger images are downscaled by the API anyway. */
    const val UPLOAD_EDGE = 1568
    private const val WORKING_EDGE = 3200

    /** Decodes the photo upright (EXIF rotation applied), capped at about 3200 px on the long edge. */
    fun loadUpright(context: Context, uri: Uri): Bitmap {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= WORKING_EDGE) sample *= 2
        val bitmap = resolver.openInputStream(uri).use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: throw IllegalArgumentException("Could not read that image")
        val orientation = resolver.openInputStream(uri).use {
            if (it == null) ExifInterface.ORIENTATION_NORMAL
            else ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }
        val m = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, m, true)
    }

    fun scaledJpeg(bitmap: Bitmap, maxEdge: Int = UPLOAD_EDGE, quality: Int = 85): ByteArray {
        val scale = minOf(1f, maxEdge.toFloat() / max(bitmap.width, bitmap.height))
        val out = if (scale < 1f) Bitmap.createScaledBitmap(
            bitmap, (bitmap.width * scale).roundToInt(), (bitmap.height * scale).roundToInt(), true
        ) else bitmap
        return ByteArrayOutputStream().use { out.compress(Bitmap.CompressFormat.JPEG, quality, it); it.toByteArray() }
    }

    /** Crops a 0..1000 box from the bitmap with some padding around it. */
    fun crop(bitmap: Bitmap, box: Box, padding: Float = 0.12f): Bitmap {
        val b = box.normalized()
        val w = bitmap.width; val h = bitmap.height
        val bw = (b.xMax - b.xMin) * w / 1000f; val bh = (b.yMax - b.yMin) * h / 1000f
        val left = (b.xMin * w / 1000f - bw * padding).roundToInt().coerceIn(0, w - 1)
        val top = (b.yMin * h / 1000f - bh * padding).roundToInt().coerceIn(0, h - 1)
        val right = (b.xMax * w / 1000f + bw * padding).roundToInt().coerceIn(left + 1, w)
        val bottom = (b.yMax * h / 1000f + bh * padding).roundToInt().coerceIn(top + 1, h)
        return Bitmap.createBitmap(bitmap, left, top, right - left, bottom - top)
    }

    fun saveCarPhoto(context: Context, bitmap: Bitmap): String {
        val dir = File(context.filesDir, "cars").apply { mkdirs() }
        val file = File(dir, "car_${System.currentTimeMillis()}_${(0..9999).random()}.jpg")
        file.writeBytes(scaledJpeg(bitmap, maxEdge = 900, quality = 88))
        return file.absolutePath
    }
}
