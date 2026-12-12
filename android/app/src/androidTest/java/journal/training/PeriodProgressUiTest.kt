package journal.training

import android.os.SystemClock
import android.accessibilityservice.AccessibilityService
import android.graphics.Rect
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PeriodProgressUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext.withJournalLanguage()

    @Test
    fun periodControlsNavigateWeeksAndMonthsAndRestoreSelection(): Unit = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        try {
            val dao = db.journalDao()
            val today = LocalDate.now()
            dao.insertTraining(TrainingRow("balance", today.toString(), "Баланс", completed = true))
            val series = dao.addSeries("balance", null)
            dao.appendResults(series, listOf("8"))
            val format = DateTimeFormatter.ofPattern("dd.MM.uuuu")
            fun awaitRange(period: ProgressPeriod, date: LocalDate) {
                val range = period.range(date)
                await(context.getString(R.string.progress_dates, range.first.format(format),
                    range.endExclusive.minusDays(1).format(format)))
            }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { it.setContent { MaterialTheme { TrainingJournal(dao) } } }
                await("Баланс")
                click(context.getString(R.string.nav_analytics))
                await(context.getString(R.string.period_progress))
                awaitRange(ProgressPeriod.Week, today)
                await(context.getString(R.string.progress_daily_average))
                val day = today.format(DateTimeFormatter.ofPattern("d MMM", context.resources.configuration.locales[0]))
                await("$day: 8")
                await(context.getString(R.string.progress_daily_shots))
                await("$day: 1")
                await(context.getString(R.string.progress_daily_group_area))
                await(context.getString(R.string.progress_no_groups))
                await(context.getString(R.string.progress_training_hotspot))
                await("Баланс ${today.format(format)}")
                val added = dao.appendResults(series, listOf("0")).single()
                await("$day: 2")
                dao.deleteResult(series, added.id)
                await("$day: 1")
                click(context.getString(R.string.progress_previous))
                awaitRange(ProgressPeriod.Week, today.minusWeeks(1))
                await(context.getString(R.string.progress_empty_chart))
                await(context.getString(R.string.progress_no_shots))
                click(context.getString(R.string.progress_next))
                awaitRange(ProgressPeriod.Week, today)
                click(context.getString(R.string.progress_month))
                val first = ProgressPeriod.Week.range(today).first.withDayOfMonth(1)
                awaitRange(ProgressPeriod.Month, first)
                click(context.getString(R.string.progress_next))
                awaitRange(ProgressPeriod.Month, first.plusMonths(1))
                val removed = listOf(R.string.back_to_journal, R.string.progress_scores, R.string.progress_daily)
                    .map { context.getString(it) }
                check(descendants(instrumentation.uiAutomation.rootInActiveWindow).none { it.text?.toString() in removed })
                check(instrumentation.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
                await("Баланс")
                click(context.getString(R.string.nav_analytics))
                awaitRange(ProgressPeriod.Month, first.plusMonths(1))
            }
        } finally {
            db.close()
        }
    }

    @Test
    fun trainingPickerShowsLatestAndScrollsThroughTheOtherTrainings(): Unit = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        try {
            val dao = db.journalDao()
            val today = LocalDate.now()
            val trainings = listOf(
                TrainingRow("evening", today.toString(), "Вечерняя", time = "19:00"),
                TrainingRow("day", today.toString(), "Утренняя", time = "08:00"),
                TrainingRow("tempo", today.minusDays(1).toString(), "Темп"),
                TrainingRow("classic", today.minusDays(2).toString(), "Классика"),
                TrainingRow("balance", today.minusDays(10).toString(), "Баланс"),
            )
            for (training in trainings.reversed()) dao.insertTraining(training)
            val series = dao.addSeries(trainings.last().id, null)
            dao.addMark(series, MarkPage.Target, .4, .4)
            val format = DateTimeFormatter.ofPattern("dd.MM.uuuu")
            val labels = trainings.map { "${it.title} ${LocalDate.parse(it.date).format(format)}" }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { it.setContent { MaterialTheme { TrainingJournal(dao) } } }
                click(context.getString(R.string.nav_analytics))
                await(context.getString(R.string.progress_training_hotspot))
                click(labels.first())
                instrumentation.uiAutomation.waitForIdle(350, 5_000)
                val menu = generateSequence(await(labels[1])) { it.parent }.first { it.isScrollable }
                val visible = descendants(menu).filter { it.isVisibleToUser }
                    .mapNotNull { it.text?.toString() }.filter { it in labels }.distinct().toList()
                assertEquals(labels.subList(1, 4), visible)
                check(menu.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD))
                click(labels.last())
                await(labels.last())
                await(context.getString(R.string.target_hotspot))
                click(context.getString(R.string.nav_records))
                await(trainings.first().title)
                click(context.getString(R.string.nav_analytics))
                await(context.getString(R.string.target_hotspot))
                val page = generateSequence(await(labels.last())) { it.parent }.first { it.isScrollable }
                page.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                await(labels.last(), scroll = false) { node ->
                    val screen = generateSequence(node) { it.parent }.firstOrNull { it.isScrollable }
                    screen != null && screen.actionList.none { it.id == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD }
                }
                fun fieldTop(label: String): Int {
                    instrumentation.uiAutomation.waitForIdle(500, 5_000)
                    return Rect().also(await(label, scroll = false)::getBoundsInScreen).top
                }
                val beforeSwitch = fieldTop(labels.last())
                click(labels.last())
                click(labels.first())
                await(context.getString(R.string.target_board), scroll = false)
                assertEquals(beforeSwitch, fieldTop(labels.first()))
                click(labels.first())
                val reopened = generateSequence(await(labels[1], scroll = false)) { it.parent }.first { it.isScrollable }
                check(reopened.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD))
                click(labels.last())
                await(context.getString(R.string.target_hotspot), scroll = false)
                assertEquals(beforeSwitch, fieldTop(labels.last()))
                click(labels.last())
                click(labels.first())
                dao.deleteTraining(trainings.first().id)
                await(labels[1])
                for (training in trainings.drop(1)) dao.deleteTraining(training.id)
                await(context.getString(R.string.empty_journal))
            }
        } finally {
            db.close()
        }
    }

    private fun click(label: String) {
        await(label) { node ->
            generateSequence(node) { it.parent }.any {
                it.isEnabled && it.isClickable && it.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
        }
        instrumentation.waitForIdleSync()
    }

    private fun await(label: String, scroll: Boolean = true, ready: (AccessibilityNodeInfo) -> Boolean = { true }): AccessibilityNodeInfo {
        val deadline = SystemClock.uptimeMillis() + 8_000
        var nextScroll = SystemClock.uptimeMillis() + 700
        var direction = AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
        while (SystemClock.uptimeMillis() < deadline) {
            val tree = instrumentation.uiAutomation.rootInActiveWindow?.let(::descendants)?.toList().orEmpty()
            tree.firstOrNull {
                (it.text?.lines()?.contains(label) == true || it.contentDescription?.toString() == label) && ready(it)
            }?.let { return it }
            if (scroll && SystemClock.uptimeMillis() >= nextScroll) {
                tree.firstOrNull { it.isScrollable }?.let { container ->
                    if (container.actionList.none { it.id == direction }) {
                        direction = if (direction == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                    }
                    container.performAction(direction)
                }
                nextScroll = SystemClock.uptimeMillis() + 700
            }
            SystemClock.sleep(60)
        }
        val visible = instrumentation.uiAutomation.rootInActiveWindow?.let(::descendants)
            ?.mapNotNull { it.text }?.take(24)?.joinToString()
        throw AssertionError("Экран не показал «$label». Видны: $visible")
    }

    private fun descendants(node: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> = sequence {
        yield(node)
        for (index in 0 until node.childCount) node.getChild(index)?.let { yieldAll(descendants(it)) }
    }
}
