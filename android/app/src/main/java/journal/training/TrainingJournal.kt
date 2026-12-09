package journal.training

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private val calendarDate = DateTimeFormatter.ofPattern("dd.MM.uuuu")
private val clockTime = DateTimeFormatter.ofPattern("HH:mm")

@Composable
internal fun TrainingJournal(dao: JournalDao) {
    val trainings by remember(dao) { dao.observeTrainings() }.collectAsState(initial = null)
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }

    Scaffold { insets ->
        val content = Modifier.fillMaxSize().padding(insets)
        val rows = trainings
        val id = selectedId
        when {
            rows == null -> Column(content.padding(24.dp)) { CircularProgressIndicator() }
            id == null -> JournalList(
                rows = rows,
                modifier = content,
                onAdd = { selectedId = UUID.randomUUID().toString() },
                onOpen = { selectedId = it },
            )
            else -> TrainingForm(
                id = id,
                original = rows.find { it.id == id },
                dao = dao,
                modifier = content,
                onClose = { selectedId = null },
            )
        }
    }
}

@Composable
private fun JournalList(
    rows: List<TrainingRow>,
    modifier: Modifier,
    onAdd: () -> Unit,
    onOpen: (String) -> Unit,
) {
    LazyColumn(
        modifier = modifier,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineLarge) }
        item { Button(onClick = onAdd) { Text(stringResource(R.string.add_training)) } }
        if (rows.isEmpty()) {
            item { Text(stringResource(R.string.empty_journal), style = MaterialTheme.typography.bodyLarge) }
        }
        items(rows, key = { it.id }) { row ->
            Surface(
                onClick = { onOpen(row.id) },
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(row.title, style = MaterialTheme.typography.titleLarge)
                    val date = LocalDate.parse(row.date).format(calendarDate)
                    Text(listOfNotNull(date, row.time).joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
private fun TrainingForm(
    id: String,
    original: TrainingRow?,
    dao: JournalDao,
    modifier: Modifier,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var title by rememberSaveable(id) { mutableStateOf(original?.title.orEmpty()) }
    var date by rememberSaveable(id) { mutableStateOf(original?.date ?: LocalDate.now().toString()) }
    var time by rememberSaveable(id) { mutableStateOf(original?.time) }
    var note by rememberSaveable(id) { mutableStateOf(original?.note.orEmpty()) }
    var saving by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }

    BackHandler { if (!saving) onClose() }
    Column(
        modifier.verticalScroll(rememberScrollState()).padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TextButton(onClick = onClose, enabled = !saving) { Text(stringResource(R.string.back_to_journal)) }
        Text(
            stringResource(if (original == null) R.string.new_training else R.string.edit_training),
            style = MaterialTheme.typography.headlineLarge,
        )
        OutlinedTextField(
            title, { title = it }, Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.training_title)) }, singleLine = true,
        )
        val selectedDate = LocalDate.parse(date)
        OutlinedButton(onClick = {
            DatePickerDialog(context, { _, year, month, day ->
                date = LocalDate.of(year, month + 1, day).toString()
            }, selectedDate.year, selectedDate.monthValue - 1, selectedDate.dayOfMonth).show()
        }) { Text(stringResource(R.string.training_date, selectedDate.format(calendarDate))) }
        OutlinedButton(onClick = {
            val current = time?.let { LocalTime.parse(it) } ?: LocalTime.now()
            TimePickerDialog(context, { _, hour, minute ->
                time = LocalTime.of(hour, minute).format(clockTime)
            }, current.hour, current.minute, true).show()
        }) {
            Text(time?.let { stringResource(R.string.training_time, it) } ?: stringResource(R.string.choose_time))
        }
        if (time != null) {
            TextButton(onClick = { time = null }) { Text(stringResource(R.string.clear_time)) }
        }
        OutlinedTextField(
            note, { note = it }, Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.training_note)) }, minLines = 2,
        )
        if (saveFailed) {
            Text(stringResource(R.string.save_failed), color = MaterialTheme.colorScheme.error)
        }
        Button(enabled = title.isNotBlank() && !saving, onClick = {
            if (saving) return@Button
            saving = true
            saveFailed = false
            val row = (original ?: TrainingRow(id = id, date = date, title = title)).copy(
                title = title.trim(),
                date = date,
                time = time,
                note = note.trim().ifEmpty { null },
            )
            scope.launch {
                try {
                    if (original == null) dao.insertTraining(row) else dao.updateTraining(row)
                    onClose()
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    saveFailed = true
                } finally {
                    saving = false
                }
            }
        }) { Text(stringResource(R.string.save_training)) }
        if (original != null) TrainingSeriesSection(dao, id)
    }
}
