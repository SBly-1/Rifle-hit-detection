package journal.training

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

internal data class HistoryFilter(val day: LocalDate? = null, val month: YearMonth? = null, val query: String = "") {
    val active: Boolean get() = day != null || month != null || query.isNotBlank()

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
internal fun LocalDate.toPickerMillis() = atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
internal fun Long.pickerDay() = Instant.ofEpochMilli(this).atZone(ZoneOffset.UTC).toLocalDate()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun HistoryControls(filter: HistoryFilter, onChange: (HistoryFilter) -> Unit) {
    val focusManager = LocalFocusManager.current
    var calendarOpen by rememberSaveable { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = filter.query, onValueChange = { onChange(filter.copy(query = it)) },
                label = { Text(stringResource(R.string.history_search)) }, singleLine = true,
                leadingIcon = { Icon(painterResource(R.drawable.ic_history_search), null, Modifier.size(19.dp)) },
                trailingIcon = if (filter.query.isNotEmpty()) {
                    {
                        IconButton(onClick = { onChange(filter.copy(query = "")) }) {
                            Icon(
                                painterResource(R.drawable.ic_history_clear),
                                stringResource(R.string.history_clear_search),
                                Modifier.size(20.dp),
                            )
                        }
                    }
                } else null,
                colors = OutlinedTextFieldDefaults.colors(
                    unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                    unfocusedBorderColor = MaterialTheme.colorScheme.outline,
                ),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { focusManager.clearFocus() }),
                shape = MaterialTheme.shapes.large, modifier = Modifier.weight(1f),
            )
            FilledTonalIconButton(onClick = { focusManager.clearFocus(); calendarOpen = true }) {
                Icon(painterResource(R.drawable.ic_history_calendar), stringResource(R.string.history_calendar))
            }
        }
        if (filter.active) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (filter.day != null || filter.month != null) OutlinedButton(onClick = {
                    calendarOpen = true; focusManager.clearFocus()
                }) {
                    Text(if (filter.day != null) stringResource(R.string.history_filter_day, filter.day.format(filterDayFormat))
                        else stringResource(R.string.history_filter_month, requireNotNull(filter.month).format(filterMonthFormat)))
                }
                TextButton(onClick = { onChange(HistoryFilter()); focusManager.clearFocus() }) {
                    Text(stringResource(R.string.history_reset))
                }
            }
        }
    }

    if (calendarOpen) {
        val initialDay = filter.newTrainingDate(LocalDate.now())
        val calendar = rememberDatePickerState(initialSelectedDateMillis = initialDay.toPickerMillis())
        val selected = calendar.selectedDateMillis?.pickerDay()
        val displayed = YearMonth.from(calendar.displayedMonthMillis.pickerDay())
        val chooseDay = {
            onChange(filter.copy(day = selected, month = null))
            calendarOpen = false
        }
        val chooseMonth = {
            onChange(filter.copy(day = null, month = displayed))
            calendarOpen = false
        }
        val dayEnabled = selected != null && YearMonth.from(selected) == displayed
        val picker: @Composable () -> Unit = {
            DatePicker(state = calendar, title = null, headline = null, showModeToggle = false,
                modifier = Modifier.verticalScroll(rememberScrollState()))
        }
        val windowWidth = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
        if (windowWidth < 360.dp || LocalDensity.current.fontScale >= 1.5f) {
            Dialog(onDismissRequest = { calendarOpen = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                Surface(Modifier.widthIn(max = 480.dp).fillMaxWidth(), shape = MaterialTheme.shapes.large) {
                    Column {
                        Column(Modifier.weight(1f, fill = false)) { CompactHistoryCalendar(calendar) }
                        FlowRow(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = chooseMonth) { Text(stringResource(R.string.history_choose_month)) }
                            TextButton(onClick = chooseDay, enabled = dayEnabled) { Text(stringResource(R.string.history_choose_day)) }
                        }
                    }
                }
            }
        } else {
            DatePickerDialog(onDismissRequest = { calendarOpen = false },
                confirmButton = {
                    TextButton(onClick = chooseDay, enabled = dayEnabled) { Text(stringResource(R.string.history_choose_day)) }
                },
                dismissButton = { TextButton(onClick = chooseMonth) { Text(stringResource(R.string.history_choose_month)) } },
                content = { picker() },
            )
        }
    }
}
