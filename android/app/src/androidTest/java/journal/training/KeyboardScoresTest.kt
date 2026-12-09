package journal.training

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class KeyboardScoresTest {
    @Test
    fun acceptsEitherDecimalSeparatorAndChecksScale() {
        assertEquals("0", parseScore("0"))
        assertEquals("10", parseScore("10.00"))
        assertEquals("9.5", parseScore(" 9,50 "))
        assertEquals("0.5", parseScore(".5"))
        for (invalid in listOf("", " ", "-1", "10.1", "xx", "1e1", "1,2.3")) {
            assertNull(parseScore(invalid))
        }
    }

    @Test
    fun replayAfterCommitPreservesOneCopyAndDistinctSubmissionsCanRepeatScores() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        try {
            val dao = db.journalDao()
            dao.insertTraining(TrainingRow("test", "2026-12-09", "Тренировка"))
            val series = dao.addSeries("test", null)
            val first = dao.appendSubmission(series, listOf("0", "9,5"), "operation-1")
            assertEquals(first, dao.appendSubmission(series, listOf("0", "9,5"), "operation-1"))
            dao.appendResults(series, listOf("0"))
            assertTrue(runCatching { dao.appendResults(series, listOf("9", "11")) }.isFailure)
            val saved = dao.observeResults(series).first()
            assertEquals(listOf("0", "9.5", "0"), saved.map { it.value })
            assertEquals(listOf(0, 1, 2), saved.map { it.position })
        } finally {
            db.close()
        }
    }
}
