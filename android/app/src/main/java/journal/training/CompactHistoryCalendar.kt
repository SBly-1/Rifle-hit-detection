package journal.training

import android.icu.util.Calendar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DatePickerState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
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
    var editYear by rememberSaveable { mutableStateOf(false) }
    fun showMonth(value: YearMonth) { state.displayedMonthMillis = value.atDay(1).toPickerMillis() }

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 4.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            CalendarMonthButton(forward = false, enabled = month.minusMonths(1).year in state.yearRange) {
                showMonth(month.minusMonths(1))
            }
            TextButton(onClick = { editYear = true }, modifier = Modifier.weight(1f)) {
                val monthTitle = month.format(monthLabel)
                val changeYear = stringResource(R.string.compact_calendar_change_year, monthTitle)
                Text(monthTitle, modifier = Modifier.clearAndSetSemantics { contentDescription = changeYear },
                    style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
            }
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
    if (editYear) {
        var entry by rememberSaveable { mutableStateOf("") }
        val year = entry.toIntOrNull()?.takeIf { it in state.yearRange && state.selectableDates.isSelectableYear(it) }
        AlertDialog(onDismissRequest = { editYear = false }, title = { Text(stringResource(R.string.compact_calendar_year)) },
            text = {
                OutlinedTextField(value = entry, onValueChange = { entry = it }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    label = { Text(stringResource(R.string.compact_calendar_year)) },
                    placeholder = { Text(month.year.toString()) },
                    supportingText = { Text(stringResource(R.string.compact_calendar_year_range, state.yearRange.first, state.yearRange.last)) })
            },
            confirmButton = { TextButton(enabled = year != null, onClick = {
                year?.let { showMonth(month.withYear(it)) }; editYear = false
            }) { Text(stringResource(android.R.string.ok)) } },
            dismissButton = { TextButton(onClick = { editYear = false }) { Text(stringResource(android.R.string.cancel)) } })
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
