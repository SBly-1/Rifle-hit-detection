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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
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

private val editingCardSaver = listSaver<TrainingRow, String>(
    save = { listOf(it.id, it.date, it.title, it.time.orEmpty(), it.note.orEmpty(), it.completed.toString()) },
    restore = { TrainingRow(
        id = it[0], date = it[1], title = it[2], time = it[3].ifEmpty { null },
        note = it[4].ifEmpty { null }, completed = it[5].toBoolean(),
    ) },
)

@Composable
internal fun TrainingJournal(dao: JournalDao) {
    val context = LocalContext.current
    val drafts = remember(context) { TrainingDraftStore(context) }
    JournalDeletionGate(dao, drafts) { refreshRequests ->
        JournalScreens(dao, drafts, refreshRequests)
    }
}

@Composable
private fun JournalScreens(dao: JournalDao, drafts: TrainingDraftStore, refreshRequests: () -> Unit) {
    var newId by remember { mutableStateOf<String?>(null) }
    val trainings by remember(dao) { dao.observeTrainings() }.collectAsState(initial = null)
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }

    Scaffold { insets ->
        val content = Modifier.fillMaxSize().padding(insets)
        val rows = trainings
        val id = selectedId
        when {
            rows == null -> Column(content.padding(24.dp)) { CircularProgressIndicator() }
            id == null -> JournalList(
                rows = remember(rows) {
                    val persisted = rows.associateBy { it.id }
                    val overlays = drafts.cards().filter { persisted[it.id]?.completed != true }
                    (persisted + overlays.associateBy { it.id }).values
                        .sortedWith(compareByDescending<TrainingRow> { it.date }.thenByDescending { it.time }.thenBy { it.id })
                },
                modifier = content,
                onAdd = { newId = UUID.randomUUID().toString(); selectedId = newId },
                onOpen = { selectedId = it },
            )
            id != newId && rows.none { it.id == id } && drafts.card(id) == null -> {
                LaunchedEffect(id) { selectedId = null }
            }
            else -> TrainingForm(
                id = id,
                original = rows.find { it.id == id },
                drafts = drafts,
                dao = dao,
                modifier = content,
                onClose = { selectedId = null },
                onDeletionRequested = { selectedId = null; refreshRequests() },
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
                    Text(row.title.ifBlank { stringResource(R.string.training_untitled) }, style = MaterialTheme.typography.titleLarge)
                    if (row.completed) {
                        Text(stringResource(R.string.training_completed), style = MaterialTheme.typography.labelMedium)
                        TextButton(onClick = { onOpen(row.id) }) { Text(stringResource(R.string.edit_completed_training)) }
                    } else {
                        Text(stringResource(R.string.training_draft), style = MaterialTheme.typography.labelMedium)
                        TextButton(onClick = { onOpen(row.id) }) { Text(stringResource(R.string.continue_training)) }
                    }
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
    drafts: TrainingDraftStore,
    dao: JournalDao,
    modifier: Modifier,
    onClose: () -> Unit,
    onDeletionRequested: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val initial = remember(id) { if (original?.completed == true) original else drafts.card(id) ?: original }
    var card by rememberSaveable(id, stateSaver = editingCardSaver) {
        mutableStateOf(initial ?: TrainingRow(id = id, date = LocalDate.now().toString(), title = ""))
    }
    var saving by remember { mutableStateOf(false) }
    var saveFailed by remember { mutableStateOf(false) }

    fun edit(updated: TrainingRow) {
        if (original?.completed == true || drafts.putCard(updated)) {
            card = updated
            saveFailed = false
        } else {
            saveFailed = true
        }
    }

    fun save(completed: Boolean) {
        if (saving || card.title.isBlank()) return
        saving = true
        saveFailed = false
        val row = card.copy(title = card.title.trim(), note = card.note?.trim()?.ifEmpty { null }, completed = completed)
        scope.launch {
            try {
                if (original == null) dao.insertTraining(row) else dao.updateTraining(row)
                val cleared = drafts.clearCard(id) && (!row.completed || drafts.putSeriesValue(id, "active", null))
                if (cleared) onClose() else saveFailed = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                saveFailed = true
            } finally {
                saving = false
            }
        }
    }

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
            card.title, { edit(card.copy(title = it)) }, Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.training_title)) }, singleLine = true,
        )
        val selectedDate = LocalDate.parse(card.date)
        OutlinedButton(onClick = {
            DatePickerDialog(context, { _, year, month, day ->
                edit(card.copy(date = LocalDate.of(year, month + 1, day).toString()))
            }, selectedDate.year, selectedDate.monthValue - 1, selectedDate.dayOfMonth).show()
        }) { Text(stringResource(R.string.training_date, selectedDate.format(calendarDate))) }
        OutlinedButton(onClick = {
            val current = card.time?.let { LocalTime.parse(it) } ?: LocalTime.now()
            TimePickerDialog(context, { _, hour, minute ->
                edit(card.copy(time = LocalTime.of(hour, minute).format(clockTime)))
            }, current.hour, current.minute, true).show()
        }) {
            Text(card.time?.let { stringResource(R.string.training_time, it) } ?: stringResource(R.string.choose_time))
        }
        if (card.time != null) {
            TextButton(onClick = { edit(card.copy(time = null)) }) { Text(stringResource(R.string.clear_time)) }
        }
        OutlinedTextField(
            card.note.orEmpty(), { edit(card.copy(note = it)) }, Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.training_note)) }, minLines = 2,
        )
        if (saveFailed) {
            Text(stringResource(R.string.save_failed), color = MaterialTheme.colorScheme.error)
        }
        Button(enabled = card.title.isNotBlank() && !saving, onClick = { save(original?.completed == true) }) {
            Text(stringResource(R.string.save_training))
        }
        if (original?.completed != true) {
            OutlinedButton(enabled = card.title.isNotBlank() && !saving, onClick = { save(true) }) {
                Text(stringResource(R.string.finish_training))
            }
        }
        if (original != null) TrainingSeriesSection(dao, id)
        TrainingDeletionAction(
            drafts = drafts,
            training = original ?: card.takeIf { drafts.card(id) != null },
            enabled = !saving,
            onRequested = onDeletionRequested,
        )
    }
}
