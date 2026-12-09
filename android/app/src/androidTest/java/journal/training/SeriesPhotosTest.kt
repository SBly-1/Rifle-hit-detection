package journal.training

import android.graphics.Bitmap
import androidx.core.content.FileProvider
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SeriesPhotosTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun png(): ByteArray {
        val bitmap = Bitmap.createBitmap(12, 8, Bitmap.Config.ARGB_8888)
        return try {
            ByteArrayOutputStream().use { out ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
                out.toByteArray()
            }
        } finally { bitmap.recycle() }
    }

    @Test
    fun cameraUriCopiesReadablePhotoAndReopensWithoutSource() = runBlocking {
        val id = UUID.randomUUID().toString()
        val name = "photos-$id.db"
        val root = File(context.filesDir, "test-$id")
        val dir = File(context.cacheDir, "series-camera").apply { mkdirs() }
        val camera = File.createTempFile("test-camera-", ".jpg", dir)
        fun open() = Room.databaseBuilder(context, JournalDatabase::class.java, name).build()
        var db = open()
        try {
            val photos = SeriesPhotos(root)
            var dao = db.journalDao()
            dao.insertTraining(TrainingRow("t", "2026-12-09", "Фото"))
            val series = dao.addSeries("t", null)
            val bytes = png()
            camera.writeBytes(bytes)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.camera", camera)
            assertTrue(photos.attach(dao, series) { checkNotNull(context.contentResolver.openInputStream(uri)) })
            assertTrue(camera.delete())
            db.close()
            db = open()
            dao = db.journalDao()
            val original = checkNotNull(dao.attachment(series))
            assertArrayEquals(bytes, photos.file(original).readBytes())
            assertFalse(photos.attach(dao, series) { png().inputStream() })
            assertEquals(original, dao.attachment(series))
            assertEquals(1, photos.file(original).parentFile!!.list()!!.size)
            dao.deleteTraining("t")
            photos.prune(dao)
            assertFalse(photos.file(original).exists())
        } finally {
            db.close()
            context.deleteDatabase(name)
            camera.delete()
            root.deleteRecursively()
        }
    }

    @Test
    fun refusedOrInvalidSourcesAndMarkedSheetsLeaveNoAttachment() = runBlocking {
        val root = File(context.filesDir, "test-${UUID.randomUUID()}")
        val photos = SeriesPhotos(root)
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        try {
            val dao = db.journalDao()
            dao.insertTraining(TrainingRow("t", "2026-12-09", "Фото"))
            val series = dao.addSeries("t", null)
            assertTrue(runCatching { photos.attach(dao, series) { throw SecurityException() } }.isFailure)
            assertTrue(runCatching { photos.attach(dao, series) { "broken".byteInputStream() } }.isFailure)
            dao.insertMark(MarkRow(seriesId = series, position = 0, x = 0.1, y = 0.4))
            assertFalse(photos.attach(dao, series) { png().inputStream() })
            assertNull(dao.attachment(series))
            assertEquals(1, dao.marks(series).size)
            assertTrue(File(root, "series-photos").list()!!.isEmpty())
        } finally {
            db.close()
            root.deleteRecursively()
        }
    }
}
