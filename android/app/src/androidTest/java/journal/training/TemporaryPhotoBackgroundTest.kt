package journal.training

import android.graphics.Bitmap
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.zip.ZipInputStream
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class TemporaryPhotoBackgroundTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun png(width: Int, height: Int): ByteArray {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        return try {
            ByteArrayOutputStream().use { out ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
                out.toByteArray()
            }
        } finally { bitmap.recycle() }
    }

    @Test fun cameraAndGalleryStayOutOfArchiveWhileLegacyPhotosAndSheetMarksSurviveEviction() = runBlocking {
        val root = File(context.cacheDir, "background-${UUID.randomUUID()}").apply { check(mkdir()) }
        val cache = File(root, "cache").apply { check(mkdir()) }
        val originals = SeriesPhotos(File(root, "files"))
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        try {
            val dao = db.journalDao()
            dao.insertTraining(TrainingRow("card", "2026-12-10", "Равновесие"))
            val series = dao.addSeries("card", null)
            val archived = png(5, 5)
            assertTrue(originals.attach(dao, series) { archived.inputStream() })
            val old = requireNotNull(dao.attachment(series))
            dao.addMark(series, MarkPage.Photo, .1, .2)
            val mark = dao.addMark(series, MarkPage.Sheet, .4, .6)
            val saved = dao.marks(series)

            val photo = png(48, 24)
            val camera = TemporaryPhotoBackground(cache, UUID.randomUUID().toString())
            val discardedCapture = camera.cameraDestination()
            discardedCapture.writeBytes(photo)
            camera.clear()
            assertFalse(discardedCapture.exists())
            camera.cameraDestination().writeBytes(photo)
            camera.fromCamera()
            camera.fromCamera() // completion redelivered after rotation
            assertArrayEquals(photo, camera.image.readBytes())
            assertFalse(discardedCapture.exists())
            val gallery = TemporaryPhotoBackground(cache, UUID.randomUUID().toString())
            gallery.fromGallery { photo.inputStream() }
            val decoded = requireNotNull(readPhotoOrNull(gallery.image, 80))
            try { assertEquals(2, decoded.sourceSize.width / decoded.sourceSize.height) } finally { decoded.bitmap.recycle() }

            val out = ByteArrayOutputStream()
            exportJournal(dao, originals, cache, { emptyMap<String, Any>() }) { out }
            val entries = mutableMapOf<String, ByteArray>()
            ZipInputStream(out.toByteArray().inputStream()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    entries[entry.name] = zip.readBytes()
                }
            }
            val path = BackupFormat.photoPath(old.id)
            assertEquals(setOf("data.json", "manifest.json", path), entries.keys)
            assertArrayEquals(archived, entries[path])
            val journal = JSONObject(entries.getValue("data.json").decodeToString())
            assertEquals(1, journal.getJSONArray("attachments").length())
            val marks = journal.getJSONArray("marks")
            val sheet = (0 until marks.length()).map(marks::getJSONObject).single { it.getString("id") == mark }
            assertEquals("Sheet", sheet.getString("page"))
            assertEquals(.4, sheet.getDouble("x"), 0.0)

            val stale = File(gallery.image.parentFile!!.parentFile, "former-process-session").apply { check(mkdir()) }
            File(stale, "camera.jpg").writeBytes(photo)
            TemporaryPhotoBackground.cleanPriorProcesses(cache)
            assertFalse(stale.exists())
            assertTrue(camera.image.isFile)
            assertTrue(gallery.image.delete()) // Android can reclaim a cache file while its screen is saved.
            gallery.dispose()
            camera.clear()
            assertFalse(camera.image.exists())
            assertEquals(saved, dao.marks(series))
            assertEquals(old, dao.attachment(series))
            assertArrayEquals(archived, originals.file(old).readBytes())
        } finally {
            db.close()
            root.deleteRecursively()
        }
    }
}
