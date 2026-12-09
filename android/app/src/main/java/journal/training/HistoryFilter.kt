package journal.training

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

internal data class HistoryFilter(val day: LocalDate? = null, val month: YearMonth? = null, val query: String = "") {
    val active: Boolean get() = day != null || month != null || query.isNotEmpty()

    fun matches(row: TrainingRow): Boolean {
        val date = LocalDate.parse(row.date)
        return (day == null || date == day) && (month == null || YearMonth.from(date) == month) &&
            row.title.contains(query.trim(), ignoreCase = true)
    }

    fun newTrainingDate(today: LocalDate): LocalDate = day ?: month?.let {
        if (YearMonth.from(today) == it) today else it.atDay(1)
    } ?: today

    companion object {
        val saver = listSaver<HistoryFilter, String>(
            save = { listOf(it.day?.toString().orEmpty(), it.month?.toString().orEmpty(), it.query) },
            restore = { HistoryFilter(it[0].takeIf(String::isNotEmpty)?.let(LocalDate::parse),
                it[1].takeIf(String::isNotEmpty)?.let(YearMonth::parse), it[2]) },
        )
    }
}

private val filterDayFormat = DateTimeFormatter.ofPattern("dd.MM.uuuu")
private val filterMonthFormat = DateTimeFormatter.ofPattern("MM.uuuu")

// Material date pickers encode the calendar day at UTC midnight, including on devices west of UTC.
private fun LocalDate.toPickerMillis() = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
private fun Long.pickerDay() = Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HistoryControls(filter: HistoryFilter, onChange: (HistoryFilter) -> Unit) {
    val focusManager = LocalFocusManager.current
    var calendarOpen by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(
            value = filter.query, onValueChange = { onChange(filter.copy(query = it)) },
            label = { Text(stringResource(R.string.history_search)) }, singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                focusManager.clearFocus()
                calendarOpen = true
            }) {
                Text(when {
                    filter.day != null -> stringResource(R.string.history_filter_day, filter.day.format(filterDayFormat))
                    filter.month != null -> stringResource(R.string.history_filter_month, filter.month.format(filterMonthFormat))
                    else -> stringResource(R.string.history_calendar)
                })
            }
            if (filter.active) TextButton(onClick = { onChange(HistoryFilter()) }) {
                Text(stringResource(R.string.history_reset))
            }
        }
    }
    if (calendarOpen) {
        val initialDay = filter.newTrainingDate(LocalDate.now())
        val calendar = rememberDatePickerState(initialSelectedDateMillis = initialDay.toPickerMillis())
        val selected = calendar.selectedDateMillis?.pickerDay()
        val displayed = YearMonth.from(calendar.displayedMonthMillis.pickerDay())
        DatePickerDialog(
            onDismissRequest = { calendarOpen = false },
            confirmButton = {
                TextButton(enabled = selected != null && YearMonth.from(selected) == displayed, onClick = {
                    onChange(filter.copy(day = selected, month = null))
                    calendarOpen = false
                }) { Text(stringResource(R.string.history_choose_day)) }
            },
            dismissButton = {
                TextButton(onClick = {
                    onChange(filter.copy(day = null, month = displayed))
                    calendarOpen = false
                }) { Text(stringResource(R.string.history_choose_month)) }
            },
        ) {
            DatePicker(state = calendar, title = null, headline = null, showModeToggle = false,
                modifier = Modifier.verticalScroll(rememberScrollState()))
        }
    }
}
