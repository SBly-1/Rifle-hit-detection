package journal.training

import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class BlankSheetUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun threeTapsStepReopenAndUndo() {
        val databaseName = "sheet-ui-${UUID.randomUUID()}.db"
        fun open() = Room.databaseBuilder(context, JournalDatabase::class.java, databaseName).build()
        var database = open()
        try {
            var dao = database.journalDao()
            val series = runBlocking {
                dao.insertTraining(TrainingRow("t", "2026-12-09", "Лист"))
                dao.addSeries("t", null)
            }
            fun marks() = runBlocking { dao.observeMarks(series, MarkPage.Sheet).first() }
            lateinit var originals: List<MarkRow>
            lateinit var stepped: List<MarkRow>
            withEditor(dao, series) {
                for ((i, x) in listOf(.2f, .5f, .8f).withIndex()) {
                    tapSheet(x, .5f)
                    waitFor("добавление отметки ${i + 1}") { marks().size == i + 1 }
                    val selectedLabel = context.getString(R.string.mark_number, i + 1)
                    waitFor(selectedLabel) { find(selectedLabel) != null }
                }
                originals = marks()
                assertTrue(originals.all { it.resultId == null && it.value == null })
                click(context.getString(R.string.mark_step_plus, "X"))
                waitFor("сохранение шага X") { marks().last().x > originals.last().x }
                stepped = marks()
                assertEquals(originals.take(2), stepped.take(2))
                assertEquals(originals.last().x + .005, stepped.last().x, 1e-8)
                assertEquals(originals.last().copy(x = stepped.last().x), stepped.last())
                click(context.getString(R.string.back_to_training_series))
            }

            database.close()
            database = open()
            dao = database.journalDao()
            withEditor(dao, series) {
                val count = context.getString(R.string.mark_count, 3)
                waitFor(count) { find(count) != null }
                assertEquals(stepped, marks())
                click(context.getString(R.string.mark_undo))
                waitFor("отмена шага после повторного открытия") { marks() == originals }
                runBlocking {
                    assertTrue(dao.observeMarks(series, MarkPage.Photo).first().isEmpty())
                    assertTrue(dao.results(series).isEmpty())
                    assertNull(dao.attachment(series))
                }
            }
        } finally {
            database.close()
            context.deleteDatabase(databaseName)
        }
    }

    @Test
    fun inlineSheetAndMissingTemporaryPhotoUseTheSameNotes() {
        val database = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        try {
            val dao = database.journalDao()
            val series = runBlocking {
                dao.insertTraining(TrainingRow("t", "2026-12-09", "Лист"))
                dao.addSeries("t", null)
            }
            val used = AtomicInteger()
            val evicted = File(context.cacheDir, "absent-${UUID.randomUUID()}.photo")
            fun marks() = runBlocking { dao.observeMarks(series, MarkPage.Sheet).first() }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity -> activity.setContent { MaterialTheme {
                    var temporary by remember { mutableStateOf(false) }
                    if (temporary) {
                        MarkEditorDialog(dao, series, file = evicted, page = MarkPage.Sheet, onClose = { temporary = false })
                    } else {
                        // This standalone fixture scrolls just like the normal input panel.
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            BlankSheetEntry(dao, series, onInputUsed = { used.incrementAndGet() }, onDone = { temporary = true })
                        }
                    }
                } } }
                waitFor("встроенный лист") { find(context.getString(R.string.photo_blank)) != null }
                tapSheet(.25f, .5f)
                waitFor("запись встроенной отметки") { marks().size == 1 && used.get() == 1 }
                val original = marks().single()
                click(context.getString(R.string.confirm_mark_page))
                waitFor("временное фото недоступно") { find(context.getString(R.string.temporary_photo_missing)) != null }
                tapSheet(.8f, .5f)
                waitFor("вторая отметка листа") { marks().size == 2 }
                assertEquals(original, marks().first())
                assertTrue(runBlocking { dao.observeMarks(series, MarkPage.Photo).first().isEmpty() })
                assertNull(runBlocking { dao.attachment(series) })
            }
        } finally { database.close() }
    }

    private fun withEditor(dao: JournalDao, series: String, check: () -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent { MaterialTheme { BlankSheetEntry(dao, series) } }
            }
            val stored = runBlocking { dao.observeMarks(series, MarkPage.Sheet).first().size }
            val loaded = context.getString(R.string.mark_page_counts, stored, 0)
            click(context.getString(R.string.sheet_open))
            // Both the inline preview and the dialog expose the sheet label. Only the dialog
            // has the back button; its counts appear once Room has enabled the gesture layer.
            waitFor("полноэкранный лист готов к вводу") {
                find(context.getString(R.string.back_to_training_series)) != null && find(loaded) != null &&
                    find(context.getString(R.string.photo_blank)) != null
            }
            check()
        }
    }

    private fun tapSheet(x: Float, y: Float) {
        instrumentation.uiAutomation.waitForIdle(100, 5_000)
        val rect = Rect()
        checkNotNull(find(context.getString(R.string.photo_blank))).getBoundsInScreen(rect)
        val side = minOf(rect.width(), rect.height())
        val px = rect.exactCenterX() + (x - .5f) * side
        val py = rect.exactCenterY() + (y - .5f) * side
        val t = SystemClock.uptimeMillis()
        for (action in intArrayOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(t, SystemClock.uptimeMillis(), action, px, py, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try {
                instrumentation.sendPointerSync(event)
            } finally {
                event.recycle()
            }
        }
    }

    private fun find(label: String): AccessibilityNodeInfo? {
        fun search(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            node ?: return null
            if (node.text?.toString() == label || node.contentDescription?.toString() == label) return node
            for (i in 0 until node.childCount) search(node.getChild(i))?.let { return it }
            return null
        }
        return search(instrumentation.uiAutomation.rootInActiveWindow)
    }

    private fun click(label: String) {
        waitFor(label) {
            var target = find(label)
            while (target != null && !target.isClickable) target = target.parent
            target?.isEnabled == true && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
        instrumentation.waitForIdleSync()
    }

    private fun waitFor(expected: String, condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 8_000
        while (SystemClock.uptimeMillis() < end) {
            if (condition()) return
            SystemClock.sleep(60)
        }
        assertTrue(expected, condition())
    }
}
