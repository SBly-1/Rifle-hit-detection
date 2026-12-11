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
    fun selectedExerciseOpensExactSourceAndBackRestoresMonth(): Unit = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        try {
            val dao = db.journalDao()
            val today = LocalDate.now()
            val title = "Растяжка"
            dao.insertTraining(TrainingRow("balance", today.toString(), "Баланс", completed = true))
            dao.insertTraining(TrainingRow("a", today.toString(), title, note = "Первая запись", completed = true))
            dao.insertTraining(TrainingRow("b", today.toString(), title, note = "Вторая запись", completed = false))
            dao.appendResults(dao.addSeries("a", null), listOf("8"))
            dao.appendResults(dao.addSeries("b", null), listOf("0"))
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { it.setContent { MaterialTheme { TrainingJournal(dao) } } }
                await("Баланс")
                click(context.getString(R.string.period_progress))
                click(context.getString(R.string.progress_month))
                click(context.getString(R.string.progress_exercise, "Баланс"))
                click(title)
                click(context.getString(R.string.progress_score, "0"))
                await("Вторая запись")
                check(instrumentation.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
                await(context.getString(R.string.progress_exercise, title))
                val format = DateTimeFormatter.ofPattern("dd.MM.uuuu")
                await(context.getString(R.string.progress_dates, today.withDayOfMonth(1).format(format),
                    today.withDayOfMonth(today.lengthOfMonth()).format(format)))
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
            tree.firstOrNull { it.text?.lines()?.contains(label) == true }?.let { return it }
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
