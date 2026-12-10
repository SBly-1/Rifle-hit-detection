package journal.training

import android.graphics.Bitmap
import android.graphics.Color
import androidx.exifinterface.media.ExifInterface
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PhotoGeometryTest {
    @Test fun fitPanPinchRotationAndHitCoordinates() {
        val landscape = IntSize(1600, 900)
        val phone = IntSize(400, 800)
        val initial = PhotoView()
        val fit = initial.frame(landscape, phone)
        assertEquals(400f, fit.width, .001f)
        assertEquals(225f, fit.height, .001f)
        assertNull(fit.toSheet(Offset.Zero))
        assertEquals(Offset.Zero, fit.clampToSheet(Offset(-200f, -100f)))

        val anchor = Offset(170f, 400f)
        val normalized = fit.toSheet(anchor)!!
        val pan = Offset(10f, 0f)
        val zoomed = initial.transform(landscape, phone, anchor, pan, 2f)
        val moved = zoomed.frame(landscape, phone).toScreen(normalized)
        assertEquals((anchor + pan).x, moved.x, .001f)
        assertEquals((anchor + pan).y, moved.y, .001f)

        val extreme = zoomed.transform(landscape, phone, anchor, Offset(5000f, 5000f), 99f)
        assertEquals(PhotoView.MAX_ZOOM, extreme.zoom, 0f)
        val clamped = extreme.frame(landscape, phone)
        assertEquals(0f, clamped.left, .001f)
        assertEquals(0f, clamped.top, .001f)
        val rotated = extreme.frame(landscape, IntSize(800, 400))
        val roundtrip = rotated.toSheet(rotated.toScreen(normalized))!!
        assertEquals(normalized.x, roundtrip.x, .0001f)
        assertEquals(normalized.y, roundtrip.y, .0001f)
    }

    @Test fun temporaryImageFitsSquareSheetWithoutStretchingTheNotes() {
        val sheet = PhotoFrame(left = 20f, top = 40f, width = 400f, height = 400f)
        val wide = sheet.containing(IntSize(1600, 800))
        val tall = sheet.containing(IntSize(800, 1600))
        assertEquals(PhotoFrame(20f, 140f, 400f, 200f), wide)
        assertEquals(PhotoFrame(120f, 40f, 200f, 400f), tall)
        assertEquals(Offset(1f, .25f), sheet.toSheet(wide.toScreen(Offset(1f, 0f))))
        assertEquals(Offset(.25f, 1f), sheet.toSheet(tall.toScreen(Offset(0f, 1f))))
    }

    @Test fun decoderHonorsAllExifOrientationsAndSamplesLargeImages() {
        val dir = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val file = File.createTempFile("photo-exif-", ".jpg", dir)
        val source = Bitmap.createBitmap(160, 80, Bitmap.Config.ARGB_8888)
        val colors = listOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW)
        val canvas = android.graphics.Canvas(source)
        colors.forEachIndexed { index, color ->
            val x = (index % 2) * 80f
            val y = (index / 2) * 40f
            canvas.drawRect(x, y, x + 80f, y + 40f, android.graphics.Paint().apply { this.color = color })
        }
        try {
            file.outputStream().use { assertTrue(source.compress(Bitmap.CompressFormat.JPEG, 95, it)) }
            val corners = listOf("0123", "1032", "3210", "2301", "0213", "2031", "3120", "1302")
            for (orientation in 1..8) {
                ExifInterface(file.path).apply {
                    setAttribute(ExifInterface.TAG_ORIENTATION, orientation.toString())
                    saveAttributes()
                }
                val decoded = decodePhoto(file, maxSide = 64)
                val image = decoded.bitmap
                try {
                    assertEquals(if (orientation < 5) IntSize(160, 80) else IntSize(80, 160), decoded.sourceSize)
                    assertTrue(maxOf(image.width, image.height) <= 64)
                    corners[orientation - 1].forEachIndexed { index, c ->
                        val pixel = image.getPixel((1 + 2 * (index % 2)) * image.width / 4,
                            (1 + 2 * (index / 2)) * image.height / 4)
                        val expected = colors[c.digitToInt()]
                        assertEquals(Color.red(expected).toDouble(), Color.red(pixel).toDouble(), 12.0)
                        assertEquals(Color.green(expected).toDouble(), Color.green(pixel).toDouble(), 12.0)
                        assertEquals(Color.blue(expected).toDouble(), Color.blue(pixel).toDouble(), 12.0)
                    }
                } finally {
                    image.recycle()
                }
            }
        } finally {
            source.recycle()
            file.delete()
        }
    }
}
