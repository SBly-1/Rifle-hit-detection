package journal.training

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class JournalHistoryTest {
    @Test fun sameDayCardsKeepOwnSeriesAndMoveToTheirEditedLocalDate() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        try {
            val dao = db.journalDao()
            val oldDate = LocalDate.of(2026, 12, 8)
            val newDate = oldDate.plusDays(1)
            val evening = TrainingRow("a", oldDate.toString(), "Занятие", time = "20:35", completed = true)
            val morning = TrainingRow("b", oldDate.toString(), "Занятие", time = "00:00", completed = false)
            val localOnly = TrainingRow("c", oldDate.toString(), "Занятие")
            dao.insertTraining(evening)
            dao.insertTraining(morning)
            dao.addSeries(evening.id, null)
            dao.addSeries(morning.id, null)
            val removable = dao.addSeries(morning.id, null)

            suspend fun groups(vararg overlays: TrainingRow): Map<LocalDate, List<HistoryEntry>> =
                mergeJournalHistory(dao.observeHistory().first(), overlays.toList()).groupBy { LocalDate.parse(it.training.date) }

            val day = groups(localOnly).getValue(oldDate)
            assertEquals(listOf(evening, morning, localOnly), day.map { it.training })
            assertEquals(listOf(1, 2, 0), day.map { it.seriesCount })

            val moved = morning.copy(date = newDate.toString())
            val preview = groups(moved, localOnly, evening.copy(date = newDate.toString()))
            assertEquals(listOf(oldDate), preview.keys.toList())
            assertEquals(day, preview.getValue(oldDate))

            dao.updateTraining(moved)
            dao.deleteSeries(removable)
            val saved = groups(localOnly)
            assertEquals(listOf(newDate, oldDate), saved.keys.toList())
            assertEquals(listOf(HistoryEntry(moved, 1)), saved.getValue(newDate))
            assertEquals(listOf(evening, localOnly), saved.getValue(oldDate).map { it.training })
        } finally {
            db.close()
        }
    }
}
