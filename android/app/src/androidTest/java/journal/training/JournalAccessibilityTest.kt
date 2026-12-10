package journal.training

import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class JournalAccessibilityTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test fun digitKeysHaveReachable48DpTargetsAndSpokenCellSelection() {
        val chosen = AtomicInteger(-1)
        val cell = ResultRow("existing", "s", 0, "4.5")
        withScreen({
            var active by remember { mutableStateOf<String?>(cell.id) }
            Column(Modifier.width(208.dp)) {
                ResultCells(listOf(cell), active) { active = it }
                NumberPad(chosen::set)
            }
        }) {
            val existing = context.getString(R.string.pad_cell_value, 1, "4,5")
            assertSelected(existing)
            val newCell = context.getString(R.string.pad_new_cell)
            click(newCell)
            assertSelected(newCell)
            val minPixels = (48 * context.resources.displayMetrics.density).roundToInt() - 1
            for (score in 0..10) {
                val label = context.getString(R.string.pad_enter_value, score)
                val node = awaitNode(label)
                val bounds = Rect().also(node::getBoundsInScreen)
                assertTrue("$label $bounds", bounds.width() >= minPixels && bounds.height() >= minPixels)
                click(label)
                assertEquals(score, chosen.get())
            }
        }
    }

    @Test fun selectedScoreIsReplacedAfterAppendingTwoCells() {
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        val training = UUID.randomUUID().toString()
        val drafts = TrainingDraftStore(context)
        try {
            val dao = db.journalDao()
            val series = runBlocking {
                dao.insertTraining(TrainingRow(training, "2025-03-16", "Баланс"))
                dao.addSeries(training, null)
            }
            drafts.putSeriesValue(training, "$series/method", InputMethod.Keyboard.name)
            withScreen({ SeriesInputDialog(dao, drafts, training, series, "Серия 1", onClose = {}) }, fontScale = 1f) {
                fun enter(value: Int) = click(context.getString(R.string.pad_enter_value, value))
                fun cell(index: Int, value: Int) = context.getString(R.string.pad_cell_value, index, value.toString())
                click(context.getString(R.string.mode_keyboard))
                click(context.getString(R.string.mode_cells))
                enter(6)
                enter(8)
                awaitNode(cell(2, 8))
                val before = runBlocking { dao.results(series) }
                assertEquals(listOf("6", "8"), before.map { it.value })
                click(cell(1, 6))
                assertSelected(cell(1, 6))
                enter(9)
                val after = runBlocking {
                    withTimeout(8_000) { dao.observeResults(series).first { it != before } }
                }
                assertEquals(listOf("9", "8"), after.map { it.value })
                assertEquals(before.map { it.id }, after.map { it.id })
            }
        } finally {
            drafts.finishDeletion(training)
            db.close()
        }
    }

    @Test fun selectedPointIsAnnouncedAndChangesViaMenu() {
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        try {
            val dao = db.journalDao()
            val series = runBlocking {
                dao.insertTraining(TrainingRow("t", "2025-03-16", "Баланс"))
                dao.addSeries("t", null).also { id ->
                    dao.addMark(id, MarkPage.Sheet, .2, .4)
                    dao.addMark(id, MarkPage.Sheet, .7, .6)
                }
            }
            withScreen({ MarkEditorDialog(dao, series, file = null, onClose = {}) }) {
                click(context.getString(R.string.mark_count, 2))
                val second = context.getString(R.string.mark_number, 2)
                click(second)
                assertSelected(second)
                click(second)
                val first = context.getString(R.string.mark_number, 1)
                click(first)
                assertSelected(first)
                awaitNode(context.getString(R.string.confirm_mark_page), scroll = true)
            }
        } finally {
            db.close()
        }
    }

    @Test fun saveDraftAfterEnteringTitleAtLargeFontAndNarrowWidth() {
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        val title = "Баланс ${UUID.randomUUID()}"
        try {
            val dao = db.journalDao()
            withScreen({ TrainingJournal(dao) }) {
                click(context.getString(R.string.add_training), scroll = true)
                awaitNode(context.getString(R.string.new_training))
                fun titleField() = nodes().filter { it.isEditable }.minBy { node ->
                    Rect().also(node::getBoundsInScreen).top
                }
                val edit = titleField()
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, title)
                }
                check(edit.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                instrumentation.waitForIdleSync()
                check(titleField().performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
                instrumentation.waitForIdleSync()
                val deadline = SystemClock.uptimeMillis() + 5000
                while (TrainingDraftStore(context).cards().none { it.title == title } && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(60)
                assertTrue("Название не передано в форму", TrainingDraftStore(context).cards().any { it.title == title })
                click(context.getString(R.string.save_training), scroll = true)
                awaitNode(context.getString(R.string.add_training), scroll = true)
                val row = runBlocking { dao.observeTrainings().first() }.single()
                assertEquals(title, row.title)
                assertFalse(row.completed)
                assertTrue(runBlocking { dao.observeSeries(row.id).first() }.isEmpty())
            }
        } finally {
            val drafts = TrainingDraftStore(context)
            drafts.cards().filter { it.title == title }.forEach { drafts.finishDeletion(it.id) }
            db.close()
        }
    }

    @Test fun startFirstSeriesRollsBackOnFailureAndOpensEditorOnRetry() {
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        val drafts = TrainingDraftStore(context)
        val id = UUID.randomUUID().toString()
        val row = TrainingRow(id, java.time.LocalDate.now().toString(), "Баланс ${id.take(8)}")
        try {
            check(drafts.putCard(row))
            val dao = db.journalDao()
            val sql = db.openHelper.writableDatabase
            sql.execSQL("CREATE TRIGGER reject_series BEFORE INSERT ON series BEGIN SELECT RAISE(ABORT, 'test'); END")
            withScreen({ TrainingJournal(dao) }, fontScale = 1f) {
                click(row.title, scroll = true)
                val start = context.getString(R.string.start_first_series)
                click(start, scroll = true)
                awaitNode(context.getString(R.string.save_failed))
                assertTrue(runBlocking { dao.observeTrainings().first() }.isEmpty())
                assertTrue(drafts.firstSeriesRequested(id))
                sql.execSQL("DROP TRIGGER reject_series")
                click(start, scroll = true)
                awaitNode(context.getString(R.string.back_to_training))
                val seriesId = runBlocking {
                    // Repeating the operation after commit must reopen the same series.
                    val repeated = dao.startFirstSeries(row)
                    assertEquals(row, dao.observeTrainings().first().single())
                    assertEquals(repeated, dao.observeSeries(id).first().single().id)
                    repeated
                }
                assertEquals(seriesId, drafts.seriesValue(id, "active"))
                assertNull(drafts.card(id))
            }
        } finally {
            drafts.finishDeletion(id)
            db.close()
        }
    }

    private fun assertSelected(label: String) {
        val expected = context.getString(R.string.journal_selected)
        val deadline = SystemClock.uptimeMillis() + 6_000
        while (SystemClock.uptimeMillis() < deadline) {
            val node = nodes().find { matches(it, label) }
            if (generateSequence(node) { it.parent }.any {
                AccessibilityNodeInfoCompat.wrap(it).stateDescription?.toString() == expected
            }) return
            SystemClock.sleep(60)
        }
        throw AssertionError("Для «$label» отсутствует состояние «$expected»")
    }

    private fun withScreen(screen: @Composable () -> Unit, fontScale: Float = 2f, check: () -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity -> activity.setContent {
                val density = Density(LocalDensity.current.density, fontScale = fontScale)
                CompositionLocalProvider(LocalDensity provides density) {
                    MaterialTheme { Box(Modifier.width(320.dp)) { screen() } }
                }
            } }
            check()
        }
    }

    private fun click(label: String, scroll: Boolean = false) {
        val target = awaitNode(label, scroll) { node ->
            generateSequence(node) { it.parent }.firstOrNull { it.isClickable }?.isEnabled == true
        }
        val button = generateSequence(target) { it.parent }.first { it.isClickable }
        assertTrue("Недоступно действие «$label»", button.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        instrumentation.waitForIdleSync()
    }

    private fun nodes(): List<AccessibilityNodeInfo> = buildList {
        fun visit(node: AccessibilityNodeInfo?) {
            node ?: return
            add(node)
            for (index in 0 until node.childCount) visit(node.getChild(index))
        }
        visit(instrumentation.uiAutomation.rootInActiveWindow)
    }

    private fun matches(node: AccessibilityNodeInfo, label: String) =
        node.text?.lines()?.contains(label) == true || node.contentDescription?.lines()?.contains(label) == true

    private fun awaitNode(
        label: String,
        scroll: Boolean = false,
        ready: (AccessibilityNodeInfo) -> Boolean = { true },
    ): AccessibilityNodeInfo {
        val deadline = SystemClock.uptimeMillis() + 10_000
        var next = SystemClock.uptimeMillis() + 650
        while (SystemClock.uptimeMillis() < deadline) {
            val tree = nodes()
            val visible = tree.firstOrNull { it.isVisibleToUser && matches(it, label) }
            if (visible != null && ready(visible)) return visible
            if (visible == null && scroll && SystemClock.uptimeMillis() >= next) {
                tree.filter { it.isScrollable }.any { it.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) }
                next = SystemClock.uptimeMillis() + 650
            }
            SystemClock.sleep(60)
        }
        throw AssertionError("В дереве доступности нет «$label»")
    }
}
