package journal.training

import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class HistoryFilterUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val dateFormat = DateTimeFormatter.ofPattern("dd.MM.uuuu")

    @Test fun createOnEmptyDayKeepFiltersAcrossRotationAndReset() {
        val dao = JournalDatabase.get(context).journalDao()
        val token = "Test-" + UUID.randomUUID().toString().take(6)
        val today = LocalDate.now()
        val chosen = today.withDayOfMonth(if (today.dayOfMonth == 10) 11 else 10)
        val oldTitle = "$token A"
        val newTitle = "$token B"
        val source = TrainingRow(UUID.randomUUID().toString(), today.toString(), oldTitle)
        runBlocking { dao.insertTraining(source) }
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                setText(token)
                waitFor(oldTitle) { byLabel(oldTitle) != null }
                click(context.getString(R.string.history_calendar))
                selectDay(chosen)
                click(context.getString(R.string.history_choose_day))
                waitFor("пустой день") { byLabel(context.getString(R.string.history_no_matches)) != null }
                click(context.getString(R.string.add_training))
                val prefilled = context.getString(R.string.training_date, chosen.format(dateFormat))
                waitFor(prefilled) { byLabel(prefilled) != null }
                scenario.recreate()
                waitFor(prefilled) { byLabel(prefilled) != null }
                setText(newTitle)
                click(context.getString(R.string.save_training))
                val dayButton = context.getString(R.string.history_filter_day, chosen.format(dateFormat))
                fun filteredListVisible() = byLabel(dayButton) != null && byLabel(newTitle) != null &&
                    editable()?.text?.toString() == token
                waitFor("карточка в отфильтрованном журнале") { filteredListVisible() }
                assertNull(byLabel(oldTitle))
                assertEquals(chosen.toString(), runBlocking {
                    dao.observeTrainings().first().single { it.title == newTitle }.date
                })
                scenario.recreate()
                waitFor("восстановленный журнал с фильтрами") { filteredListVisible() }
                click(dayButton)
                click(context.getString(R.string.history_choose_month))
                waitFor(oldTitle) { byLabel(oldTitle) != null }
                assertNotNull(byLabel(newTitle))
                click(context.getString(R.string.history_reset))
                waitFor("пустой запрос и календарь без ограничения") {
                    byLabel(context.getString(R.string.history_calendar)) != null &&
                        editable()?.text?.toString()?.contains(token) != true
                }
                assertNull(byLabel(context.getString(R.string.history_reset)))
            }
        } finally {
            runBlocking {
                dao.observeTrainings().first().filter { it.id == source.id || it.title == newTitle }.forEach {
                    dao.deleteTraining(it.id)
                }
            }
            val drafts = TrainingDraftStore(context)
            drafts.cards().filter { it.title == newTitle }.forEach { drafts.finishDeletion(it.id) }
        }
    }

    private fun selectDay(day: LocalDate) {
        val locale = context.resources.configuration.locales[0]
        val label = day.format(DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.FULL).withLocale(locale))
        fun dateNode() = find(instrumentation.uiAutomation.rootInActiveWindow) {
            it.text?.contains(label, ignoreCase = true) == true ||
                it.contentDescription?.contains(label, ignoreCase = true) == true
        }
        waitFor(label) { performClick(dateNode()) }
        // The confirmation button is enabled for the previously selected date as well.
        waitFor("выбор $label") { dateNode()?.isChecked == true }
    }

    private fun setText(text: String) {
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        waitFor("редактируемое поле") { editable()?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) == true }
        instrumentation.waitForIdleSync()
    }

    private fun editable() = find(instrumentation.uiAutomation.rootInActiveWindow) { it.isEditable }
    private fun byLabel(label: String) = find(instrumentation.uiAutomation.rootInActiveWindow) {
        it.text?.toString() == label || it.contentDescription?.toString() == label
    }

    private fun find(node: AccessibilityNodeInfo?, predicate: (AccessibilityNodeInfo) -> Boolean): AccessibilityNodeInfo? {
        node ?: return null
        if (predicate(node)) return node
        for (i in 0 until node.childCount) find(node.getChild(i), predicate)?.let { return it }
        return null
    }

    private fun performClick(node: AccessibilityNodeInfo?): Boolean {
        var target = node
        while (target != null && !target.isClickable) target = target.parent
        return target?.isEnabled == true && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }

    private fun click(label: String) {
        waitFor(label) { performClick(byLabel(label)) }
        instrumentation.waitForIdleSync()
    }

    private fun waitFor(label: String, condition: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + 8_000
        while (SystemClock.uptimeMillis() < end) {
            if (condition()) return
            SystemClock.sleep(75)
        }
        val visible = mutableListOf<String>()
        find(instrumentation.uiAutomation.rootInActiveWindow) {
            (it.text ?: it.contentDescription)?.let { text -> visible.add(text.toString()) }
            false
        }
        assertTrue("$label — $visible", condition())
    }
}
