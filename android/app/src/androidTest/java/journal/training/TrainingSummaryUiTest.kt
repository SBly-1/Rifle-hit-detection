package journal.training

import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.Test
import org.junit.runner.RunWith
import java.time.LocalDate
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class TrainingSummaryUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext.withJournalLanguage()

    @Test
    fun reopenedTrainingReflectsChangesToScoresAttachmentsAndLastSeries(): Unit = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        try {
            val dao = db.journalDao()
            val id = UUID.randomUUID().toString()
            val title = "Проверка итогов ${id.take(8)}"
            dao.insertTraining(TrainingRow(id, LocalDate.now().toString(), title, completed = false))
            val first = dao.addSeries(id, null)
            val second = dao.addSeries(id, null)
            val eight = dao.appendResults(first, listOf("8")).single()
            dao.appendResults(second, listOf("0"))
            dao.insertMark(MarkRow(seriesId = first, position = 0, x = .4, y = .2, resultId = eight.id))
            dao.addMark(second, MarkPage.Sheet, .5, .5)
            dao.insertAttachment(AttachmentRow(seriesId = first, fileRef = "summary-$id.jpg"))

            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { it.setContent { MaterialTheme { TrainingJournal(dao) } } }
                val entry = awaitLabel(title)
                val clickable = generateSequence(entry) { it.parent }.first { it.isClickable }
                check(clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                awaitLabel(context.getString(R.string.training_summary))
                expectTotals(2, 1, 2, "8", "4")

                dao.replaceResult(first, eight.id, "6.5")
                expectTotals(2, 1, 2, "6.5", "3.25")
                dao.deleteSeries(first)
                expectTotals(1, 0, 1, "0", "0")
                dao.deleteSeries(second)
                awaitLabel(context.getString(R.string.summary_counts, 0, 0, 0))
                awaitLabel(context.getString(R.string.summary_no_scores))
            }
        } finally {
            db.close()
        }
    }

    private fun expectTotals(series: Int, photos: Int, scores: Int, sum: String, average: String) {
        awaitLabel(context.getString(R.string.summary_counts, series, photos, scores))
        val language = context.resources.configuration.locales[0].language
        val separator = if (language == "en") '.' else ','
        awaitLabel(context.getString(R.string.summary_values, sum.replace('.', separator), average.replace('.', separator)))
    }

    private fun awaitLabel(label: String): AccessibilityNodeInfo {
        val deadline = SystemClock.uptimeMillis() + 8_000
        var nextScroll = SystemClock.uptimeMillis() + 600
        while (SystemClock.uptimeMillis() < deadline) {
            val tree = instrumentation.uiAutomation.rootInActiveWindow?.let(::descendants)?.toList().orEmpty()
            tree.firstOrNull { it.text?.lines()?.contains(label) == true }?.let { return it }
            if (SystemClock.uptimeMillis() >= nextScroll) {
                tree.firstOrNull { it.isScrollable }?.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD)
                nextScroll = SystemClock.uptimeMillis() + 650
            }
            SystemClock.sleep(60)
        }
        throw AssertionError("Карточка не показала «$label»")
    }

    private fun descendants(node: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> = sequence {
        yield(node)
        for (index in 0 until node.childCount) node.getChild(index)?.let { yieldAll(descendants(it)) }
    }
}
