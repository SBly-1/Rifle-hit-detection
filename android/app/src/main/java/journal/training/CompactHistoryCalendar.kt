package journal.training

import android.icu.util.Calendar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Surface
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import java.text.NumberFormat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.time.format.TextStyle

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TrainingDateDialog(date: LocalDate, onDismiss: () -> Unit, onConfirm: (LocalDate) -> Unit) {
    val calendar = rememberDatePickerState(initialSelectedDateMillis = date.toPickerMillis(),
        yearRange = date.year..date.year)
    val shape = MaterialTheme.shapes.extraLarge
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(modifier = Modifier.padding(12.dp).widthIn(max = 400.dp).fillMaxWidth().journalGlass(shape),
            shape = shape, color = Color.Transparent) {
            Column(Modifier.padding(12.dp)) {
                Column(Modifier.weight(1f, fill = false)) { CompactHistoryCalendar(calendar) }
                FlowRow(Modifier.fillMaxWidth().padding(top = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    itemVerticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
                    Button(onClick = { calendar.selectedDateMillis?.let { onConfirm(it.pickerDay()) } }) {
                        Text(stringResource(R.string.history_choose_day))
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun CompactHistoryCalendar(state: DatePickerState) {
    val locale = LocalConfiguration.current.locales[0]
    val month = YearMonth.from(state.displayedMonthMillis.pickerDay())
    val selected = state.selectedDateMillis?.pickerDay()
    val today = LocalDate.now()
    val firstWeekday = remember(locale) { DayOfWeek.of((Calendar.getInstance(locale).firstDayOfWeek + 5) % 7 + 1) }
    val monthLabel = remember(locale) { DateTimeFormatter.ofPattern("LLLL uuuu", locale) }
    val fullDate = remember(locale) { DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale) }
    val number = remember(locale) { NumberFormat.getIntegerInstance(locale).apply { isGroupingUsed = false } }
    val leading = (month.atDay(1).dayOfWeek.value - firstWeekday.value + 7) % 7
    val rows = (leading + month.lengthOfMonth() + 6) / 7
    fun showMonth(value: YearMonth) { state.displayedMonthMillis = value.atDay(1).toPickerMillis() }

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            CalendarMonthButton(forward = false, enabled = month.minusMonths(1).year in state.yearRange) {
                showMonth(month.minusMonths(1))
            }
            Text(month.format(monthLabel), modifier = Modifier.weight(1f).semantics { heading() },
                style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            CalendarMonthButton(forward = true, enabled = month.plusMonths(1).year in state.yearRange) {
                showMonth(month.plusMonths(1))
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val style = MaterialTheme.typography.bodyLarge
            val size = with(LocalDensity.current) { minOf(style.fontSize.toPx(), (maxWidth / 7 * .70f).toPx()).toSp() }
            Column {
                Row(Modifier.fillMaxWidth()) {
                    repeat(7) { i ->
                        val weekday = firstWeekday.plus(i.toLong())
                        Text(weekday.getDisplayName(TextStyle.NARROW_STANDALONE, locale),
                            modifier = Modifier.weight(1f).padding(vertical = 4.dp).clearAndSetSemantics {},
                            style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                repeat(rows) { week ->
                    Row(Modifier.fillMaxWidth()) {
                        repeat(7) { column ->
                            val day = week * 7 + column - leading + 1
                            if (day !in 1..month.lengthOfMonth()) {
                                Spacer(Modifier.weight(1f))
                            } else {
                                val date = month.atDay(day)
                                val active = date == selected
                                val shape = RoundedCornerShape(12.dp)
                                val colors = MaterialTheme.colorScheme
                                val background = when {
                                    active -> Modifier.background(colors.primary, shape)
                                    date == today -> Modifier.border(1.dp, colors.primary, shape)
                                    else -> Modifier
                                }
                                val label = date.format(fullDate)
                                Box(Modifier.weight(1f).heightIn(min = 48.dp).clip(shape).then(background)
                                    .toggleable(value = active, role = Role.RadioButton,
                                        enabled = state.selectableDates.isSelectableYear(month.year) && state.selectableDates.isSelectableDate(date.toPickerMillis()),
                                        onValueChange = { state.selectedDateMillis = date.toPickerMillis() })
                                    .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
                                    Text(number.format(day), modifier = Modifier.clearAndSetSemantics {},
                                        fontSize = size, style = style, maxLines = 1,
                                        color = if (active) colors.onPrimary else colors.onSurface)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun CalendarMonthButton(forward: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val label = stringResource(if (forward) R.string.compact_calendar_next else R.string.compact_calendar_previous)
    IconButton(enabled = enabled, onClick = onClick) {
        Text(if (forward) "›" else "‹", modifier = Modifier.clearAndSetSemantics { contentDescription = label },
            style = MaterialTheme.typography.titleLarge)
    }
}
