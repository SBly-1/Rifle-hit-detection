package journal.training

import android.os.SystemClock
import android.accessibilityservice.AccessibilityService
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
                await(context.getString(R.string.progress_choose_training))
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
    fun trainingHotspotPickerUsesTrainingNameAndDate(): Unit = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        try {
            val dao = db.journalDao()
            val today = LocalDate.now()
            dao.insertTraining(TrainingRow("balance", today.toString(), "Баланс", completed = true))
            val series = dao.addSeries("balance", null)
            dao.addMark(series, MarkPage.Target, .4, .4)
            val format = DateTimeFormatter.ofPattern("dd.MM.uuuu")
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { it.setContent { MaterialTheme { TrainingJournal(dao) } } }
                click(context.getString(R.string.nav_analytics))
                await(context.getString(R.string.progress_training_hotspot))
                val chooseTraining = context.getString(R.string.progress_choose_training)
                click(chooseTraining)
                val trainingOption = "${today.format(format)} · Баланс"
                await(trainingOption)
                click(trainingOption)
                await(chooseTraining)
            }
        } finally {
            db.close()
        }
    }

    private fun click(label: String) {
        val target = generateSequence(await(label)) { it.parent }.first { it.isClickable }
        check(target.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        instrumentation.waitForIdleSync()
    }

    private fun await(label: String): AccessibilityNodeInfo {
        val deadline = SystemClock.uptimeMillis() + 8_000
        var nextScroll = SystemClock.uptimeMillis() + 700
        while (SystemClock.uptimeMillis() < deadline) {
            val tree = instrumentation.uiAutomation.rootInActiveWindow?.let(::descendants)?.toList().orEmpty()
            tree.firstOrNull { it.text?.lines()?.contains(label) == true || it.contentDescription?.toString() == label }?.let { return it }
            if (SystemClock.uptimeMillis() >= nextScroll) {
                tree.firstOrNull { it.isScrollable }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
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
