package journal.training

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PeriodProgressTest {
    @Test
    fun selectedTrainingHotspotFindsMostOverlaidAreaWithoutMixingOtherTrainings() {
        val points = listOf(
            TargetGroupPoint("2026-12-07", "s1", "chosen", .24, .26),
            TargetGroupPoint("2026-12-07", "s1", "chosen", .25, .26),
            TargetGroupPoint("2026-12-07", "s2", "chosen", .26, .25),
            TargetGroupPoint("2026-12-07", "s2", "chosen", .25, .24),
            TargetGroupPoint("2026-12-07", "other", "other", .75, .75),
        )
        val hotspot = trainingHotspot(points.filter { it.trainingId == "chosen" }
            .map { TrainingHotspotPoint(it.x, it.y) })!!
        assertEquals(4, hotspot.shots)
        assertEquals(.25, hotspot.x, .02)
        assertEquals(.25, hotspot.y, .02)
        assertEquals(null, trainingHotspot(emptyList()))
    }

    @Test
    fun weekAcrossYearAndLeapMonthUseLocalCalendarBoundaries() {
        val week = ProgressPeriod.Week.range(LocalDate.parse("2025-01-05"))
        assertEquals(ProgressRange(LocalDate.parse("2024-12-30"), LocalDate.parse("2025-01-06")), week)
        val month = ProgressPeriod.Month.range(LocalDate.parse("2024-02-29"))
        assertEquals(ProgressRange(LocalDate.parse("2024-02-01"), LocalDate.parse("2024-03-01")), month)
    }

    @Test
    fun targetGroupAreaIsAveragedAcrossSeriesInEachDay() {
        val week = ProgressPeriod.Week.range(LocalDate.parse("2026-12-07"))
        val points = listOf(
            TargetGroupPoint("2026-12-07", "one", "training", .2, .2),
            TargetGroupPoint("2026-12-07", "one", "training", .6, .6),
            TargetGroupPoint("2026-12-07", "two", "training", .5, .5),
            TargetGroupPoint("2026-12-08", "three", "training", .4, .4),
            TargetGroupPoint("2026-12-14", "outside", "training", .5, .5),
        )
        val groups = dailyGroupAreas(points, week)
        assertEquals(listOf("2026-12-07", "2026-12-08"), groups.map { it.date })
        assertEquals(2, groups.first().groups)
        assertEquals(1, groups[1].groups)
        assertEquals(
            (AirRifleTarget.groupAreaMm2(listOf(.2 to .2, .6 to .6)) +
                AirRifleTarget.groupAreaMm2(listOf(.5 to .5))) / 2.0,
            groups.first().averageAreaMm2,
            1e-9,
        )
    }

    @Test
    fun frequencyIncludesScorelessCardsAndHistoryUsesOnlyCellsOfSelectedExercise(): Unit = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        try {
            val dao = db.journalDao()
            val monday = "2024-12-30"
            val week = ProgressPeriod.Week.range(LocalDate.parse(monday))
            val exercise = "Растяжка"
            suspend fun create(id: String, date: String, title: String, completed: Boolean, vararg scores: String): String {
                dao.insertTraining(TrainingRow(id, date, title, completed = completed))
                val seriesId = dao.addSeries(id, null)
                if (scores.isNotEmpty()) dao.appendResults(seriesId, scores.toList())
                return seriesId
            }
            val series = create("A", monday, exercise, true, "8", "0")
            create("B", monday, exercise, true)
            val draftSeries = create("C", monday, exercise, false, "7")
            create("previous", "2024-12-29", exercise, true, "10")
            create("next", "2025-01-06", exercise, true, "10")
            dao.insertMark(MarkRow(seriesId = series, page = MarkPage.Target, position = 0, x = .5, y = .4,
                resultId = dao.results(series).first().id))
            dao.addMark(draftSeries, MarkPage.Target, .4, .45)
            val targetOptions = dao.observeTargetTrainingOptions().first()
            assertEquals(listOf("next", "A", "B", "C", "previous"), targetOptions.map { it.id })
            assertEquals(setOf("C", "A"), dao.observeTargetGroupPoints(week.first.toString(), week.endExclusive.toString())
                .first().map { it.trainingId }.toSet())
            assertEquals(1, dao.observeTrainingHotspotPoints("C").first().size)
            dao.addMark(series, MarkPage.Sheet, .2, .5)
            val history = dao.observeHistory()
            val scores = dao.observePeriodScores(week.first.toString(), week.endExclusive.toString(), exercise)
            assertEquals(PeriodCounts(3, 1), periodCounts(history.first(), week))
            assertEquals(listOf("8", "0", "7"), scores.first().map { it.value })

            create("other", "2025-01-03", "Баланс", true, "6")
            create("sunday", "2025-01-05", exercise, true, "2.5")
            assertEquals(PeriodCounts(5, 3), periodCounts(history.first(), week))
            assertEquals(listOf("A" to "8", "A" to "0", "C" to "7", "sunday" to "2.5"),
                scores.first().map { it.trainingId to it.value })

            val another = dao.addSeries("A", "Archived series")
            dao.appendResults(another, listOf("1.5", "3"))
            val chart = dao.observeDailyResults(week.first.toString(), week.endExclusive.toString())
            assertEquals(listOf(DailyResults(monday, 3.9, 5), DailyResults("2025-01-03", 6.0, 1),
                DailyResults("2025-01-05", 2.5, 1)), chart.first())
            val allSeries = summarizeSeries(dao.observeSeriesScoreRows().first())
            assertEquals(0, allSeries.single { it.series.trainingId == "B" }.count)
            val comparable = seriesInPeriod(allSeries, week, exercise).filter { it.count == 2 }
            assertEquals(listOf(series, another), comparable.map { it.series.seriesId })
            assertEquals("8", comparable.first().total.toPlainString())
            assertEquals("6.25", medianSeriesTotal(comparable)?.toPlainString())

            val month = ProgressPeriod.Month.range(LocalDate.parse("2025-01-01"))
            assertEquals(PeriodCounts(3, 3), periodCounts(history.first(), month))
            assertEquals(listOf("2.5", "10"), dao.observePeriodScores(
                month.first.toString(), month.endExclusive.toString(), exercise).first().map { it.value })
        } finally {
            db.close()
        }
    }
}
