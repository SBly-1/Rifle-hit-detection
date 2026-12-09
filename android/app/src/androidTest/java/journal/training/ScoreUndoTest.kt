package journal.training

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class ScoreUndoTest {
    @Test
    fun migrationFromV1PreservesValuesAndSupportsNewUndo() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val name = "migration-${UUID.randomUUID()}.db"
        try {
            val json = instrumentation.context.assets.open("journal.training.JournalDatabase/1.json")
                .bufferedReader().use { JSONObject(it.readText()).getJSONObject("database") }
            context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { old ->
                val entities = json.getJSONArray("entities")
                for (i in 0 until entities.length()) {
                    val table = entities.getJSONObject(i)
                    fun ddl(sql: String) = old.execSQL(sql.replace("\${TABLE_NAME}", table.getString("tableName")))
                    ddl(table.getString("createSql"))
                    table.optJSONArray("indices")?.let { indices ->
                        for (n in 0 until indices.length()) ddl(indices.getJSONObject(n).getString("createSql"))
                    }
                }
                val setup = json.getJSONArray("setupQueries")
                for (i in 0 until setup.length()) old.execSQL(setup.getString(i))
                old.execSQL("INSERT INTO trainings(id,date,title,completed) VALUES('t','2026-12-09','Журнал',1)")
                old.execSQL("INSERT INTO series(id,trainingId,position) VALUES('s','t',0)")
                old.execSQL("INSERT INTO results(id,seriesId,position,value) VALUES('r','s',0,'0')")
                old.execSQL("INSERT INTO series(id,trainingId,position) VALUES('photo-series','t',1)")
                old.execSQL("INSERT INTO attachments(id,seriesId,fileRef) VALUES('a','photo-series','local.jpg')")
                old.execSQL("INSERT INTO marks(id,seriesId,position,x,y) VALUES('m1','s',0,0.2,0.3)")
                old.execSQL("INSERT INTO marks(id,seriesId,position,x,y) VALUES('m2','photo-series',0,0.4,0.5)")
                old.version = 1
            }
            val database = Room.databaseBuilder(context, JournalDatabase::class.java, name).build()
            try {
                val dao = database.journalDao()
                assertEquals("0", dao.results("s").single().value)
                assertEquals("m1", dao.observeMarks("s", MarkPage.Sheet).first().single().id)
                assertEquals("m2", dao.observeMarks("photo-series", MarkPage.Photo).first().single().id)
                assertNull(dao.observeUndo("s").first())
                dao.replaceResult("s", "r", "5")
                dao.undoLast("s", dao.observeUndo("s").first()!!.operationId)
                assertEquals("0", dao.results("s").single().value)
            } finally {
                database.close()
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun lastActionIsScopedAndRestoresOriginalIdentityAndLinks() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "undo-${UUID.randomUUID()}.db"
        fun open() = Room.databaseBuilder(context, JournalDatabase::class.java, name).build()
        var db = open()
        try {
            var dao = db.journalDao()
            dao.insertTraining(TrainingRow("t", "2026-12-09", "Журнал"))
            val s = dao.addSeries("t", null)
            val other = dao.addSeries("t", null)
            val rows = dao.appendResults(s, listOf("0", "9.5", "10"))
            val otherRow = dao.appendResults(other, listOf("4")).single()
            val batchId = dao.observeUndo(s).first()!!.operationId
            val target = rows[1]
            val mark = MarkRow(seriesId = s, position = 0, x = 0.3, y = 0.4, resultId = target.id)
            dao.insertMark(mark)
            dao.replaceResult(s, target.id, "7")
            val replaceId = dao.observeUndo(s).first()!!.operationId
            dao.replaceResult(s, target.id, "7")
            assertEquals(replaceId, dao.observeUndo(s).first()!!.operationId)
            dao.undoLast(s, batchId)
            assertEquals("7", dao.results(s)[1].value)
            dao.undoLast(s, replaceId)
            assertEquals(rows, dao.results(s))
            dao.deleteResult(s, target.id)
            val deleteId = dao.observeUndo(s).first()!!.operationId
            assertEquals(listOf(rows.first(), rows.last()), dao.results(s))
            assertNull(dao.marks(s).single().resultId)
            db.close()
            db = open()
            dao = db.journalDao()
            dao.undoLast(s, deleteId)
            dao.undoLast(s, deleteId)
            assertEquals(rows, dao.results(s))
            assertEquals(mark, dao.marks(s).single())
            val extra = dao.appendSubmission(s, listOf("0", "1"), "batch")
            assertEquals(extra, dao.appendSubmission(s, listOf("0", "1"), "batch"))
            dao.undoLast(s, "batch")
            assertEquals(rows, dao.results(s))
            assertNull(dao.observeUndo(s).first())
            assertEquals(otherRow, dao.results(other).single())
            assertNotNull(dao.observeUndo(other).first())
        } finally {
            db.close()
            context.deleteDatabase(name)
        }
    }
}
