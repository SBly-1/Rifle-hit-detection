package journal.training

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import androidx.exifinterface.media.ExifInterface
import androidx.compose.ui.unit.IntSize
import java.io.File
import java.io.IOException
import java.io.InputStream

internal data class DecodedPhoto(val bitmap: Bitmap, val sourceSize: IntSize)

internal fun decodePhoto(file: File, maxSide: Int = 2048): DecodedPhoto =
    decodePhoto(maxSide) { file.inputStream() }

internal fun decodePhoto(maxSide: Int, open: () -> InputStream): DecodedPhoto {
    require(maxSide > 0)
    val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    open().use { BitmapFactory.decodeStream(it, null, options) }
    val width = options.outWidth
    val height = options.outHeight
    if (width <= 0 || height <= 0) throw IOException("Unreadable image")
    val orientation = try {
        open().use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
    } catch (_: IOException) {
        ExifInterface.ORIENTATION_NORMAL
    }

    options.inJustDecodeBounds = false
    options.inSampleSize = 1
    while ((maxOf(width, height) - 1) / options.inSampleSize >= maxSide) options.inSampleSize *= 2
    val decoded = open().use { BitmapFactory.decodeStream(it, null, options) } ?: throw IOException("Unreadable bitmap")
    val matrix = Matrix().apply {
        when (orientation) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { setRotate(90f); postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> { setRotate(270f); postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(270f)
        }
    }
    val oriented = if (matrix.isIdentity) decoded else {
        Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true).also {
            if (it !== decoded) decoded.recycle()
        }
    }
    val swapsAxes = orientation in ExifInterface.ORIENTATION_TRANSPOSE..ExifInterface.ORIENTATION_ROTATE_270
    return DecodedPhoto(oriented, if (swapsAxes) IntSize(height, width) else IntSize(width, height))
}

internal fun readPhotoOrNull(file: File, maxSide: Int): DecodedPhoto? =
    try {
        decodePhoto(file, maxSide)
    } catch (_: IOException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: SecurityException) {
        null
    }
