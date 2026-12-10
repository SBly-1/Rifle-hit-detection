package journal.training

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MarkScoreTest {
    @Test
    fun confirmationKeepsDistinctScoresAndUnscoredMarksAndRespectsUndo() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        try {
            val dao = db.journalDao()
            dao.insertTraining(TrainingRow("t", "2026-12-09", "Дневник"))
            val series = dao.addSeries("t", null)
            val other = dao.addSeries("t", null)
            val page = MarkPage.Sheet
            val point = dao.addMark(series, page, .3, .4)
            val empty = dao.addMark(series, page, .6, .2)
            val cell = dao.appendResults(series, listOf("8")).single()
            val foreign = dao.appendResults(other, listOf("9")).single()
            suspend fun change(id: String, choice: MarkScoreChoice) = dao.confirmMarkScore(series, page, id, choice)
            suspend fun pointRow(id: String) = dao.marks(series).single { it.id == id }

            assertFalse(change(point, MarkScoreChoice.Existing(foreign.id)))
            assertTrue(change(point, MarkScoreChoice.Existing(cell.id)))
            assertTrue(change(point, MarkScoreChoice.Existing(cell.id)))
            assertEquals(listOf(cell), dao.results(series))
            assertEquals(2, dao.marks(series).size)
            assertNull(pointRow(empty).resultId)

            assertTrue(change(empty, MarkScoreChoice.Entered("0")))
            assertTrue(change(empty, MarkScoreChoice.Entered("0")))
            val zero = dao.results(series).last()
            assertEquals(listOf("8", "0"), dao.results(series).map { it.value })
            assertEquals(zero.id, pointRow(empty).resultId)
            assertTrue(change(empty, MarkScoreChoice.Entered("9,5")))
            assertEquals(listOf(cell, zero.copy(value = "9.5")), dao.results(series))
            assertNull(pointRow(empty).value)
            dao.undoLast(series, dao.observeUndo(series).first()!!.operationId)
            assertEquals(listOf(cell, zero), dao.results(series))
            assertFalse(change(empty, MarkScoreChoice.Entered("12")))
            assertFalse(dao.confirmMarkScore(series, MarkPage.Photo, empty, MarkScoreChoice.Empty))

            dao.deleteResult(series, cell.id)
            assertNull(pointRow(point).resultId)
            dao.undoLast(series, dao.observeUndo(series).first()!!.operationId)
            assertEquals(cell.id, pointRow(point).resultId)
            assertTrue(change(point, MarkScoreChoice.Empty))
            assertNull(pointRow(point).resultId)
            assertEquals(listOf(cell, zero), dao.results(series))
        } finally {
            db.close()
        }
    }
}
