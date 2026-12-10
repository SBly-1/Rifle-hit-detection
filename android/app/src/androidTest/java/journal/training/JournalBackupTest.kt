package journal.training

import android.graphics.Bitmap
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipInputStream
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class JournalBackupTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun JSONArray.objects() = List(length(), ::getJSONObject)

    @Test
    fun zipContainsFourInputModesScoresBothPagesOriginalPhotoAndTypedDrafts() = runBlocking {
        val token = UUID.randomUUID().toString()
        val training = "training-$token"
        val draft = "unsaved-$token"
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        val root = File(context.cacheDir, token).apply { mkdir() }
        val photos = SeriesPhotos(root)
        val store = TrainingDraftStore(context)
        try {
            val dao = db.journalDao()
            dao.insertTraining(TrainingRow(training, "2026-12-01", "Декабрь", "14:30", "заметка", true))
            val modes = listOf("Keyboard", "Cells", "Photo", "Sheet")
            val series = modes.map { name -> dao.addSeries(training, name).also {
                assertTrue(store.putSeriesValue(training, "$it/method", name))
            } }
            val keyboard = dao.appendResults(series[0], listOf("9.5", "0"))
            dao.appendResults(series[1], listOf("10"))
            val original = ByteArrayOutputStream().use { out ->
                val bitmap = Bitmap.createBitmap(3, 5, Bitmap.Config.ARGB_8888)
                try { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) } finally { bitmap.recycle() }
                out.toByteArray()
            }
            assertTrue(photos.attach(dao, series[2]) { original.inputStream() })
            val photo = checkNotNull(dao.attachment(series[2]))
            val photoScore = dao.appendResults(series[2], listOf("7")).single()
            val photoMark = dao.addMark(series[2], MarkPage.Photo, .25, .75)
            assertTrue(dao.confirmMarkScore(series[2], MarkPage.Photo, photoMark, MarkScoreChoice.Existing(photoScore.id)))
            val sheetMark = dao.addMark(series[3], MarkPage.Sheet, .1, .2)
            assertTrue(store.putCard(TrainingRow(draft, "2026-12-02", "Черновик")))
            assertTrue(store.putKeyboardDraft(training, series[0], " 9,", 3, 3))
            store.prepareModeDrafts(training, series[0], "Keyboard")

            val out = ByteArrayOutputStream()
            exportJournal(dao, photos, root, store::backupValues) { out }
            val entries = mutableMapOf<String, ByteArray>()
            ZipInputStream(out.toByteArray().inputStream()).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    assertNull(entries.put(entry.name, zip.readBytes()))
                }
            }
            val imagePath = "photos/${photo.id}.bin"
            assertEquals(setOf("data.json", "manifest.json", imagePath), entries.keys)
            assertArrayEquals(original, entries.getValue(imagePath))
            val manifest = JSONObject(entries.getValue("manifest.json").decodeToString())
            assertEquals(1, manifest.getInt("version"))
            val files = manifest.getJSONArray("files").objects()
            assertEquals(setOf("data.json", imagePath), files.map { it.getString("path") }.toSet())
            for (record in files) {
                val bytes = entries.getValue(record.getString("path"))
                assertEquals(bytes.size.toLong(), record.getLong("size"))
                val expected = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
                assertEquals(expected, record.getString("sha256"))
            }

            val data = JSONObject(entries.getValue("data.json").decodeToString())
            assertTrue(data.getJSONArray("trainings").getJSONObject(0).getBoolean("completed"))
            assertEquals(series, data.getJSONArray("series").objects().map { it.getString("id") })
            val results = data.getJSONArray("results").objects()
            assertEquals(4, results.size)
            assertEquals(keyboard.map { it.id }, results.filter { it.getString("seriesId") == series[0] }.map { it.getString("id") })
            assertEquals(listOf("9.5", "0"), results.filter { it.getString("seriesId") == series[0] }.map { it.getString("value") })
            assertFalse(data.getJSONArray("attachments").getJSONObject(0).has("fileRef"))
            val marks = data.getJSONArray("marks").objects().associateBy { it.getString("id") }
            assertEquals(photoScore.id, marks.getValue(photoMark).getString("resultId"))
            assertEquals(.25, marks.getValue(photoMark).getDouble("x"), 0.0)
            assertEquals("Photo", marks.getValue(photoMark).getString("page"))
            assertTrue(marks.getValue(sheetMark).isNull("resultId"))
            assertEquals("Sheet", marks.getValue(sheetMark).getString("page"))
            assertEquals(3, data.getJSONArray("scoreUndo").length())
            assertEquals(2, data.getJSONArray("markUndo").length())
            val prefs = data.getJSONArray("drafts").objects().associate { it.getString("key") to it.get("value") }
            for ((index, name) in modes.withIndex()) assertEquals(name, prefs["series/$training/${series[index]}/method"])
            assertEquals("Черновик", JSONObject(prefs.getValue("card/$draft") as String).getString("title"))
            assertEquals(" 9,", prefs["series/$training/${series[0]}/input"])
            assertEquals(3, prefs["series/$training/${series[0]}/caretStart"])
            assertEquals(true, prefs["series/$training/${series[0]}/separateInputs"])
        } finally {
            store.finishDeletion(training)
            store.finishDeletion(draft)
            db.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun missingPhotoAbortsBeforeDestinationIsOpenedWithoutChangingJournal() = runBlocking {
        val root = File(context.cacheDir, UUID.randomUUID().toString()).apply { mkdir() }
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        try {
            val dao = db.journalDao()
            dao.insertTraining(TrainingRow("card", "2026-12-02", "Тест"))
            val series = dao.addSeries("card", null)
            val photo = AttachmentRow("photo", series, "missing.photo")
            dao.insertAttachment(photo)
            val snapshot = dao.readBackupSnapshot { emptyMap<String, Any>() }
            try {
                exportJournal(dao, SeriesPhotos(root), root, { snapshot.drafts }) { error("Destination opened") }
                fail("Incomplete export accepted")
            } catch (_: IOException) {
                assertEquals(snapshot, dao.readBackupSnapshot { snapshot.drafts })
                assertTrue(root.listFiles()!!.isEmpty())
            }
        } finally {
            db.close()
            root.deleteRecursively()
        }
    }
}
