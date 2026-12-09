package journal.training

import androidx.compose.ui.geometry.Offset
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class MarkEditorTest {
    @Test
    fun changesUndoAcrossReopenAndStayOnTheirOwnSheet() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val filename = "marks-${UUID.randomUUID()}.db"
        fun open() = Room.databaseBuilder(context, JournalDatabase::class.java, filename).build()
        var database = open()
        val photo = MarkPage.Photo
        val sheet = MarkPage.Sheet
        try {
            var dao = database.journalDao()
            dao.insertTraining(TrainingRow("t", "2026-12-09", "Дневник"))
            val series = dao.addSeries("t", null)
            val another = dao.addSeries("t", null)
            val first = dao.addMark(series, photo, 0.25, 0.25)
            val second = dao.addMark(series, photo, 0.4, 0.75)
            val original = dao.observeMarks(series, photo).first()
            val blank = dao.addMark(series, sheet, 0.5, 0.6)
            val other = dao.addMark(another, photo, 1.0, 0.0)

            dao.moveMark(series, photo, first, 0.6, 0.8)
            val move = dao.observeMarkUndo(series, photo).first()!!
            assertEquals(original[0].copy(x = 0.6, y = 0.8), dao.observeMarks(series, photo).first()[0])
            assertEquals(original[1], dao.observeMarks(series, photo).first()[1])
            database.close()
            database = open()
            dao = database.journalDao()

            assertEquals(first, dao.undoMark(series, photo, move.operationId))
            assertEquals(original, dao.observeMarks(series, photo).first())
            dao.deleteMark(series, sheet, first)
            dao.moveMark(another, photo, first, 0.0, 0.0)
            assertEquals(original, dao.observeMarks(series, photo).first())
            dao.deleteMark(series, photo, second)
            val deletion = dao.observeMarkUndo(series, photo).first()!!
            assertEquals(listOf(first), dao.observeMarks(series, photo).first().map { it.id })
            assertNull(dao.undoMark(series, photo, move.operationId))
            assertEquals(second, dao.undoMark(series, photo, deletion.operationId))
            assertEquals(original, dao.observeMarks(series, photo).first())
            assertEquals(blank, dao.observeMarks(series, sheet).first().single().id)
            dao.undoMark(series, sheet, dao.observeMarkUndo(series, sheet).first()!!.operationId)
            assertTrue(dao.observeMarks(series, sheet).first().isEmpty())
            assertEquals(original, dao.observeMarks(series, photo).first())
            assertEquals(other, dao.observeMarks(another, photo).first().single().id)
        } finally {
            database.close()
            context.deleteDatabase(filename)
        }
    }

    @Test
    fun nearestMarkUsesViewportPixelsAndIgnoresDistantTaps() {
        val a = MarkRow(seriesId = "s", position = 0, x = 0.5, y = 0.25)
        val b = a.copy(id = "b", position = 1, x = 0.55)
        val frame = PhotoFrame(left = 20f, top = 100f, width = 400f, height = 200f)
        assertEquals(a, nearestMark(frame, listOf(a,b), Offset(223f,151f), 24f))
        assertEquals(b, nearestMark(frame, listOf(a,b), Offset(237f,151f), 24f))
        assertNull(nearestMark(frame, listOf(a,b), Offset(300f,250f), 24f))
        assertEquals(Offset(0.5f, 0.25f), frame.toSheet(Offset(220f,150f)))
    }
}
