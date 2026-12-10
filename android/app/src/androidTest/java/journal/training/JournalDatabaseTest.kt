package journal.training

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class JournalDatabaseTest {
    @Test
    fun distinctSeriesAndUnscoredMarkSurviveReopen() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val filename = "journal-test-${UUID.randomUUID()}.db"
        fun open() = Room.databaseBuilder(context, JournalDatabase::class.java, filename).build()
        val training = TrainingRow("t", "2026-12-09", "Утренняя тренировка")
        var db = open()
        try {
            val writer = db.journalDao()
            writer.insertTraining(training)
            val one = writer.addSeries(training.id, "Серия")
            val two = writer.addSeries(training.id, "Серия")
            assertNotEquals(one, two)
            val first = ResultRow(seriesId = one, position = 0, value = "0")
            val second = first.copy(id = "result-two", seriesId = two)
            writer.insertResult(first)
            writer.insertResult(second)
            val photo = AttachmentRow(seriesId = one, fileRef = "local-photo.jpg")
            writer.insertAttachment(photo)
            val unscored = MarkRow(seriesId = one, position = 0, x = 0.1, y = 0.4)
            val linked = unscored.copy(id = "mark-two", position = 1, resultId = first.id)
            writer.insertMark(linked)
            writer.insertMark(unscored)
            db.close()
            db = open()

            val reader = db.journalDao()
            assertEquals(training, reader.observeTrainings().first().single())
            assertEquals(listOf(one, two), reader.observeSeries(training.id).first().map { it.id })
            assertEquals(listOf(first), reader.results(one))
            assertEquals(listOf(second), reader.results(two))
            assertEquals(photo, reader.attachment(one))
            assertEquals(listOf(unscored, linked), reader.marks(one))
            assertEquals(1, reader.observeResultCount(one).first())

            reader.deleteTraining(training.id)
            assertTrue(reader.observeSeries(training.id).first().isEmpty())
            assertTrue(reader.results(one).isEmpty())
            assertTrue(reader.marks(one).isEmpty())
            assertNull(reader.attachment(one))
        } finally {
            db.close()
            context.deleteDatabase(filename)
        }
    }
}
