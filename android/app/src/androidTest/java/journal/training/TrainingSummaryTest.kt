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
class TrainingSummaryTest {
    @Test fun summaryCountsEachCellOnceAndRefreshesAfterEdits() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        try {
            val dao = db.journalDao()
            dao.insertTraining(TrainingRow("t", "2026-12-09", "Растяжка"))
            dao.insertTraining(TrainingRow("other", "2026-12-09", "Другая тренировка"))
            val one = dao.addSeries("t", null)
            val two = dao.addSeries("t", "Вторая")
            val other = dao.addSeries("other", null)
            dao.appendResults(other, listOf("10"))
            suspend fun summary() = dao.observeSeriesWithScores("t").first()
            assertNull(trainingTotals(summary()).average)
            assertTrue(summary().all { it.sheetEntries == 0 && it.photoEntries == 0 })
            val eight = dao.appendResults(one, listOf("8")).single()
            dao.appendResults(two, listOf("0"))
            dao.insertMark(MarkRow(seriesId = one, position = 0, x = .4, y = .2, resultId = eight.id))
            dao.addMark(two, MarkPage.Sheet, .5, .5)
            dao.addMark(other, MarkPage.Sheet, .1, .2)
            val photo = AttachmentRow(seriesId = one, fileRef = "test.photo")
            dao.insertAttachment(photo)
            val series = summary()
            assertEquals(listOf(one, two), series.map { it.series.id })
            assertEquals(listOf(photo, null), series.map { it.photo })
            assertEquals(listOf(0 to 1, 1 to 0), series.map { it.sheetEntries to it.photoEntries })
            assertEquals(TrainingTotals(2, "8".toBigDecimal(), "4.00".toBigDecimal()), trainingTotals(series))
            dao.replaceResult(one, eight.id, "7.75")
            val updated = trainingTotals(summary())
            assertEquals(2, updated.count)
            assertEquals("7.75".toBigDecimal(), updated.sum)
            assertEquals("3.88".toBigDecimal(), updated.average)
            dao.deleteSeries(one)
            assertEquals(TrainingTotals(1, "0".toBigDecimal(), "0.00".toBigDecimal()), trainingTotals(summary()))
        } finally {
            db.close()
        }
    }
}
