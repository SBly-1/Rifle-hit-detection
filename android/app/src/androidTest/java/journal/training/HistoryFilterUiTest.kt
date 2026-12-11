package journal.training

import android.content.res.Configuration
import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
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
    private val context = instrumentation.targetContext.withJournalLanguage()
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
                val clearSearch = context.getString(R.string.history_clear_search)
                waitFor("счётчик отфильтрованных тренировок") {
                    byLabel(context.getString(R.string.history_results_count, 1)) != null
                }
                click(clearSearch)
                waitFor("запрос очищен, выбранный день сохранён") {
                    byLabel(clearSearch) == null && byLabel(dayButton) != null && byLabel(newTitle) != null
                }
                assertNull(byLabel(oldTitle))
                // Restore the query so month selection and the full reset still exercise both filters.
                setText(token)
                click(dayButton)
                click(context.getString(R.string.history_choose_month))
                waitFor("обе тренировки за месяц") {
                    byLabel(context.getString(R.string.history_results_count, 2)) != null
                }
                if (byLabel(oldTitle) == null) {
                    val list = generateSequence(byLabel(newTitle)) { it.parent }.first { it.isScrollable }
                    val direction = if (today > chosen) AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                        else AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                    waitFor(oldTitle) {
                        if (byLabel(oldTitle) != null) true else {
                            list.performAction(direction)
                            false
                        }
                    }
                }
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

    @OptIn(ExperimentalMaterial3Api::class)
    @Test fun compactCalendarShowsSaturdayAt320DpAndChangesMonth() {
        val locale = java.util.Locale.US // Saturday is the seventh column in this locale.
        val labels = DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.FULL).withLocale(locale)
        val first = LocalDate.of(2024, 8, 1)
        lateinit var calendar: DatePickerState
        val config = Configuration(context.resources.configuration).apply { setLocale(locale) }
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity -> activity.setContent {
                val density = Density(LocalDensity.current.density, fontScale = 2f)
                CompositionLocalProvider(LocalDensity provides density, LocalConfiguration provides config) {
                    MaterialTheme { Box(Modifier.width(320.dp)) {
                        calendar = rememberDatePickerState(initialSelectedDateMillis = first.toPickerMillis())
                        CompactHistoryCalendar(calendar)
                    } }
                }
            } }
            val saturday = first.withDayOfMonth(31)
            waitFor("семь полных колонок") {
                val rects = (25..31).map { day ->
                    val node = byLabel(first.withDayOfMonth(day).format(labels)) ?: return@waitFor false
                    Rect().also { node.getBoundsInScreen(it) }
                }
                rects.all { it.width() > 0 && kotlin.math.abs(it.width() - rects.first().width()) <= 2 } &&
                    rects.zipWithNext().all { (left, right) -> left.top == right.top && left.right <= right.left }
            }
            click(saturday.format(labels))
            waitFor("выбрана суббота 31 августа") { dayIsChecked(byLabel(saturday.format(labels))) }
            scenario.onActivity { assertEquals(saturday.toPickerMillis(), calendar.selectedDateMillis) }
            click(context.getString(R.string.compact_calendar_next))
            val nextSaturday = saturday.plusWeeks(1).format(labels)
            click(nextSaturday)
            waitFor(nextSaturday) { dayIsChecked(byLabel(nextSaturday)) }
            click(context.getString(R.string.compact_calendar_change_year, "September 2024"))
            setText("2000")
            click(context.getString(android.R.string.ok))
            val historicDay = LocalDate.of(2000, 9, 30).format(labels)
            click(historicDay)
            waitFor(historicDay) { dayIsChecked(byLabel(historicDay)) }
            scenario.onActivity { assertEquals(LocalDate.of(2000, 9, 30).toPickerMillis(), calendar.selectedDateMillis) }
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
        waitFor("выбор $label") { dayIsChecked(dateNode()) }
    }

    // Compose can expose the spoken date on a child and the radio-button state on its parent.
    private fun dayIsChecked(label: AccessibilityNodeInfo?): Boolean =
        generateSequence(label) { it.parent }.firstOrNull { it.isCheckable || it.isClickable }
            ?.let { it.isChecked || it.isSelected } == true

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
