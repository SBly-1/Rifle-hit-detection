package journal.training

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteFullException
import android.graphics.Bitmap
import android.system.ErrnoException
import android.system.OsConstants
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StorageRecoveryTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test fun v3JournalRetainsPhotoScoresLinksAndDraftsAfterUpdate() = runBlocking {
        val token = UUID.randomUUID().toString()
        val name = "upgrade-$token.db"
        val root = File(context.cacheDir, "upgrade-$token")
        val photo = AttachmentRow("photo", "series", "example.photo")
        val training = TrainingRow(token, "2024-02-29", "Прогулка", "00:00", completed = false)
        val drafts = TrainingDraftStore(context)
        val store = SeriesPhotos(root)
        val bytes = png()
        try {
            val file = store.file(photo)
            check(file.parentFile!!.mkdirs())
            file.writeBytes(bytes)
            context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { old ->
                createHistoricalSchema(old, 3)
                old.execSQL("INSERT INTO trainings(id,date,title,time,completed) VALUES(?,?,?,?,0)",
                    arrayOf(token, training.date, training.title, training.time))
                old.execSQL("INSERT INTO series(id,trainingId,position) VALUES('series',?,0)", arrayOf(token))
                old.execSQL("INSERT INTO results VALUES('score','series',0,'0')")
                old.execSQL("INSERT INTO attachments VALUES('photo','series','example.photo')")
                old.execSQL("INSERT INTO marks(id,seriesId,position,x,y,page,resultId) VALUES('mark','series',0,.1,.4,'Photo','score')")
                old.version = 3
            }
            check(drafts.putKeyboardDraft(token, "series", "8,", 2, 2))
            val db = Room.databaseBuilder(context, JournalDatabase::class.java, name).build()
            try {
                val dao = db.journalDao()
                assertEquals(training, dao.observeTrainings().first().single())
                assertEquals("0", dao.results("series").single().value)
                assertEquals("score", dao.marks("series").single().resultId)
                assertEquals(photo, dao.attachment("series"))
                assertArrayEquals(bytes, store.file(photo).readBytes())
                assertEquals("8,", drafts.seriesValue(token, "series/input"))
            } finally { db.close() }
        } finally {
            context.deleteDatabase(name)
            drafts.finishDeletion(token)
            root.deleteRecursively()
        }
    }

    @Test fun failedPhotoWriteCanBeRetriedWithoutOrphansOrDuplicates() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        val root = File(context.cacheDir, "retry-${UUID.randomUUID()}")
        try {
            val dao = db.journalDao()
            dao.insertTraining(TrainingRow("t", "2024-02-29", "Прогулка"))
            val series = dao.addSeries("t", null)
            val photo = SeriesPhotos(root)
            check(root.mkdirs())
            val directory = File(root, "series-photos")
            // A file at the destination prevents creating the photo directory.
            check(directory.createNewFile())
            val bytes = png()
            assertTrue(runCatching { photo.attach(dao, series) { bytes.inputStream() } }.exceptionOrNull() is IOException)
            assertNull(dao.attachment(series))
            check(directory.delete())
            assertTrue(photo.attach(dao, series) { bytes.inputStream() })
            assertFalse(photo.attach(dao, series) { bytes.inputStream() })
            val saved = checkNotNull(dao.attachment(series))
            assertEquals(listOf(saved.fileRef), directory.list()!!.toList())
            assertArrayEquals(bytes, photo.file(saved).readBytes())
            assertEquals(R.string.storage_full, storageErrorMessage(IOException(ErrnoException("write", OsConstants.ENOSPC)), R.string.photo_import_failed))
            assertEquals(R.string.storage_full, storageErrorMessage(SQLiteFullException(), R.string.save_failed))
            assertEquals(R.string.photo_import_failed, storageErrorMessage(IOException("invalid image"), R.string.photo_import_failed))
        } finally {
            db.close()
            root.deleteRecursively()
        }
    }

    private fun png(): ByteArray {
        val bitmap = Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888)
        return try {
            ByteArrayOutputStream().use { out ->
                check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
                out.toByteArray()
            }
        } finally { bitmap.recycle() }
    }
}

internal fun createHistoricalSchema(db: SQLiteDatabase, version: Int) {
    val schema = InstrumentationRegistry.getInstrumentation().context.assets.open("journal.training.JournalDatabase/$version.json")
        .bufferedReader().use { JSONObject(it.readText()).getJSONObject("database") }
    val tables = schema.getJSONArray("entities")
    for (i in 0 until tables.length()) {
        val table = tables.getJSONObject(i)
        fun run(sql: String) = db.execSQL(sql.replace("\${TABLE_NAME}", table.getString("tableName")))
        run(table.getString("createSql"))
        table.optJSONArray("indices")?.let { indices ->
            for (j in 0 until indices.length()) run(indices.getJSONObject(j).getString("createSql"))
        }
    }
    val setup = schema.getJSONArray("setupQueries")
    for (i in 0 until setup.length()) db.execSQL(setup.getString(i))
}
