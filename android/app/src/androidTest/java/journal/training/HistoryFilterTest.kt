package journal.training

import java.time.LocalDate
import java.time.YearMonth
import org.junit.Assert.*
import org.junit.Test

class HistoryFilterTest {
    @Test fun dayMonthAndExerciseUseStoredCalendarDate() {
        val leap = LocalDate.of(2024, 2, 29)
        val earlier = leap.minusDays(1)
        val march = leap.plusDays(1)
        fun training(day: LocalDate, title: String) = TrainingRow("id", day.toString(), title)
        val both = HistoryFilter(day = leap, query = " БЕГ ")
        assertTrue(both.matches(training(leap, "Лёгкий бег")))
        assertFalse(both.matches(training(earlier, "Бег")))
        assertFalse(both.matches(training(leap, "Ходьба")))
        val month = HistoryFilter(month = YearMonth.from(leap), query = "бег")
        assertTrue(month.matches(training(earlier, "Бег")))
        assertFalse(month.matches(training(march, "Бег")))
        assertEquals(leap, both.newTrainingDate(march))
        assertEquals(leap, month.newTrainingDate(leap))
        assertEquals(leap.withDayOfMonth(1), month.newTrainingDate(march))
        assertTrue(HistoryFilter().matches(training(march, "Ходьба")))
    }
}
