package journal.training

import android.graphics.Bitmap
import androidx.core.content.FileProvider
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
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
    fun blankPageRetainsItsMarksWhenFirstPhotoIsAttachedAndDatabaseReopens() = runBlocking {
        val token = UUID.randomUUID().toString()
        val root = File(context.filesDir, "test-$token")
        val name = "blank-$token.db"
        val photos = SeriesPhotos(root)
        fun open() = Room.databaseBuilder(context, JournalDatabase::class.java, name).build()
        var db = open()
        try {
            var dao = db.journalDao()
            dao.insertTraining(TrainingRow("t", "2026-12-09", "Лист и фото"))
            val series = dao.addSeries("t", null)
            repeat(3) { n -> dao.addMark(series, MarkPage.Sheet, .1 * (n + 1), .5) }
            val sheet = dao.observeMarks(series, MarkPage.Sheet).first()
            assertEquals(3, sheet.size)
            assertNull(dao.attachment(series))
            assertTrue(dao.results(series).isEmpty())

            assertTrue(photos.attach(dao, series) { png().inputStream() })
            val attachment = checkNotNull(dao.attachment(series))
            val image = dao.addMark(series, MarkPage.Photo, .7, .8)
            val photo = dao.observeMarks(series, MarkPage.Photo).first()
            dao.moveMark(series, MarkPage.Sheet, sheet.first().id, .4, .6)
            val operation = checkNotNull(dao.observeMarkUndo(series, MarkPage.Sheet).first())

            db.close()
            db = open()
            dao = db.journalDao()
            assertEquals(sheet.first().id, dao.undoMark(series, MarkPage.Sheet, operation.operationId))
            assertEquals(sheet, dao.observeMarks(series, MarkPage.Sheet).first())
            assertEquals(photo, dao.observeMarks(series, MarkPage.Photo).first())
            assertEquals(image, photo.single().id)
            assertFalse(photos.attach(dao, series) { png().inputStream() })
            assertEquals(attachment, dao.attachment(series))
            assertTrue(photos.file(attachment).isFile)
            assertTrue(dao.results(series).isEmpty())
            assertTrue(sheet.all { it.value == null && it.resultId == null })
        } finally {
            db.close()
            context.deleteDatabase(name)
            root.deleteRecursively()
        }
    }

    @Test
    fun replacementCommitsOnlyOnceAndPreservesScoresAndBlankSheet() = runBlocking {
        val root = File(context.filesDir, "replace-${UUID.randomUUID()}")
        val photos = SeriesPhotos(root)
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        try {
            val dao = db.journalDao()
            dao.insertTraining(TrainingRow("t", "2026-12-09", "Замена"))
            val series = dao.addSeries("t", null)
            val image = png()
            assertTrue(photos.attach(dao, series) { image.inputStream() })
            val old = checkNotNull(dao.attachment(series))
            val scores = dao.appendResults(series, listOf("0", "9.5"))
            val linked = MarkRow(seriesId = series, page = MarkPage.Photo, position = 0,
                x = .4, y = .2, resultId = scores.first().id)
            dao.insertMark(linked)
            val removed = dao.addMark(series, MarkPage.Photo, .3, .7)
            dao.deleteMark(series, MarkPage.Photo, removed)
            val oldUndo = checkNotNull(dao.observeMarkUndo(series, MarkPage.Photo).first())
            dao.addMark(series, MarkPage.Sheet, .1, .6)
            val sheet = dao.observeMarks(series, MarkPage.Sheet).first()
            val sheetUndo = dao.observeMarkUndo(series, MarkPage.Sheet).first()

            // Decode failure happens before DB commit: original bytes, marks and undo survive.
            assertTrue(runCatching { photos.attach(dao, series, old.id) { "broken".byteInputStream() } }.isFailure)
            assertEquals(old, dao.attachment(series))
            assertArrayEquals(image, photos.file(old).readBytes())
            assertEquals(listOf(linked), dao.observeMarks(series, MarkPage.Photo).first())
            assertEquals(oldUndo, dao.observeMarkUndo(series, MarkPage.Photo).first())

            val attempts = List(2) { async { photos.attach(dao, series, old.id) { image.inputStream() } } }.awaitAll()
            assertEquals(1, attempts.count { it })
            val new = checkNotNull(dao.attachment(series))
            assertNotEquals(old.id, new.id)
            assertArrayEquals(image, photos.file(new).readBytes())
            assertTrue(dao.observeMarks(series, MarkPage.Photo).first().isEmpty())
            assertNull(dao.undoMark(series, MarkPage.Photo, oldUndo.operationId))
            assertEquals(sheet, dao.observeMarks(series, MarkPage.Sheet).first())
            assertEquals(sheetUndo, dao.observeMarkUndo(series, MarkPage.Sheet).first())
            assertEquals(scores, dao.results(series))
            photos.prune(dao)
            assertEquals(listOf(new.fileRef), photos.file(new).parentFile!!.list()!!.toList())
        } finally {
            db.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun refusedOrInvalidSourcesAndMarkedPhotoPageLeaveNoAttachment() = runBlocking {
        val root = File(context.filesDir, "test-${UUID.randomUUID()}")
        val photos = SeriesPhotos(root)
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        try {
            val dao = db.journalDao()
            dao.insertTraining(TrainingRow("t", "2026-12-09", "Фото"))
            val series = dao.addSeries("t", null)
            assertTrue(runCatching { photos.attach(dao, series) { throw SecurityException() } }.isFailure)
            assertTrue(runCatching { photos.attach(dao, series) { "broken".byteInputStream() } }.isFailure)
            dao.addMark(series, MarkPage.Photo, 0.1, 0.4)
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
