package journal.training

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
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
    val recoveryGeneration by ImportRecovery.needsRecovery.collectAsState()
    var attempt by remember { mutableStateOf(0) }
    var recovered by remember(recoveryGeneration, attempt) { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(recoveryGeneration, attempt) {
        recovered = try {
            ImportRecovery.apply(dao, context)
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }
    }
    when (recovered) {
        true -> {
            val history = remember(dao) { dao.observeHistory() }.collectAsState(initial = null)
            JournalDeletionGate(dao, drafts, history) { pending, refreshRequests ->
                JournalScreens(dao, drafts, history.value, pending, refreshRequests)
            }
        }
        false -> Column {
            Text(stringResource(R.string.import_recovery))
            TextButton(onClick = { attempt++ }) { Text(stringResource(R.string.import_retry)) }
        }
        null -> CircularProgressIndicator()
    }
}

@Composable
private fun JournalScreens(
    dao: JournalDao, drafts: TrainingDraftStore, history: List<HistoryEntry>?, pending: Set<String>, refreshRequests: () -> Unit,
) {
    var newId by rememberSaveable { mutableStateOf<String?>(null) }
    var newDate by rememberSaveable { mutableStateOf<String?>(null) }
    var filter by rememberSaveable(stateSaver = HistoryFilter.saver) { mutableStateOf(HistoryFilter()) }
    val importRefresh by ImportRecovery.refresh.collectAsState()
    LaunchedEffect(importRefresh) { refreshRequests() }
    val rows = remember(history, pending) { history?.filterNot { it.training.id in pending } }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var progressOpen by rememberSaveable { mutableStateOf(false) }
    val screenState = rememberSaveableStateHolder()

    Scaffold { insets ->
        val content = Modifier.fillMaxSize().padding(insets).consumeWindowInsets(insets).imePadding()
        val id = selectedId
        when {
            rows == null -> Column(content.padding(24.dp)) { CircularProgressIndicator() }
            id == null && progressOpen -> screenState.SaveableStateProvider("progress") {
                PeriodProgressScreen(dao, rows, content,
                    onBack = { progressOpen = false }, onOpen = { selectedId = it })
            }
            id == null -> screenState.SaveableStateProvider("history") {
                JournalHome(
                    dao = dao,
                    entries = remember(rows, importRefresh, pending) {
                        mergeJournalHistory(rows, drafts.cards().filterNot { it.id in pending })
                    },
                    modifier = Modifier.fillMaxSize().windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                    ).imePadding(),
                    filter = filter,
                    onFilterChange = { filter = it },
                    onAdd = {
                        newDate = filter.newTrainingDate(LocalDate.now()).toString()
                        newId = UUID.randomUUID().toString()
                        selectedId = newId
                    },
                    onOpen = { selectedId = it },
                    onProgress = { progressOpen = true },
                    onDelete = { trainingId -> if (drafts.requestDeletion(trainingId)) refreshRequests() },
                )
            }
            id in pending || (id != newId && rows.none { it.training.id == id } && drafts.card(id) == null) -> {
                LaunchedEffect(id) { selectedId = null }
            }
            else -> TrainingForm(
                id = id,
                initialDate = newDate.takeIf { id == newId },
                original = rows.find { it.training.id == id }?.training,
                drafts = drafts,
                dao = dao,
                modifier = content,
                backLabel = if (progressOpen) R.string.back_to_progress else R.string.back_to_journal,
                onClose = { selectedId = null },
                onDeletionRequested = { selectedId = null; refreshRequests() },
            )
        }
    }
}

@Composable
private fun TrainingForm(
    id: String,
    initialDate: String?,
    original: TrainingRow?,
    drafts: TrainingDraftStore,
    dao: JournalDao,
    modifier: Modifier,
    backLabel: Int,
    onClose: () -> Unit,
    onDeletionRequested: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val initial = remember(id) { if (original?.completed == true) original else drafts.card(id) ?: original }
    var card by rememberSaveable(id, stateSaver = editingCardSaver) {
        mutableStateOf(initial ?: TrainingRow(id = id, date = initialDate ?: LocalDate.now().toString(), title = ""))
    }
    var saving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<Int?>(null) }
    var pendingStart by remember(id) { mutableStateOf(drafts.firstSeriesRequested(id)) }
    var seriesReady by remember(id) { mutableStateOf(false) }

    fun edit(updated: TrainingRow) {
        if (saving) return
        if (original?.completed == true || drafts.putCard(updated)) {
            card = updated
            pendingStart = false
            saveError = null
        } else {
            saveError = R.string.save_failed
        }
    }

    fun save(completed: Boolean, startSeries: Boolean = false) {
        if (saving || card.title.isBlank()) return
        saving = true
        saveError = null
        val row = card.copy(title = card.title.trim(), note = card.note?.trim()?.ifEmpty { null }, completed = completed)
        scope.launch {
            try {
                if (startSeries) {
                    if (!drafts.putCard(row, startFirstSeries = true)) {
                        saveError = R.string.save_failed
                        return@launch
                    }
                    pendingStart = true
                    val seriesId = dao.startFirstSeries(row)
                    if (drafts.openFirstSeries(id, seriesId)) {
                        seriesReady = true
                        pendingStart = false
                    } else saveError = R.string.save_failed
                } else {
                    if (original == null) dao.insertTraining(row) else dao.updateTraining(row)
                    val cleared = drafts.clearCard(id) && (!row.completed || drafts.putSeriesValue(id, "active", null))
                    if (cleared) onClose() else saveError = R.string.save_failed
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                saveError = storageErrorMessage(failure, R.string.save_failed)
            } finally {
                saving = false
            }
        }
    }

    LaunchedEffect(id) {
        if (pendingStart) save(completed = false, startSeries = true)
    }

    BackHandler { if (!saving) onClose() }
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val selectedDate = LocalDate.parse(card.date)
    val canSave = card.title.isNotBlank() && !saving
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Column(
            Modifier.weight(1f).widthIn(max = 680.dp).fillMaxWidth()
                .verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                TextButton(onClick = onClose, enabled = !saving, contentPadding = PaddingValues(horizontal = 4.dp)) {
                    Text("←", Modifier.clearAndSetSemantics { }.padding(end = 8.dp), style = type.titleMedium)
                    Text(stringResource(backLabel))
                }
                Surface(shape = MaterialTheme.shapes.small, color = colors.secondaryContainer) {
                    Text(
                        stringResource(if (card.completed) R.string.training_completed else R.string.training_draft),
                        Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        style = type.labelLarge, color = colors.onSecondaryContainer,
                    )
                }
            }
            Text(
                stringResource(if (original == null) R.string.new_training else R.string.edit_training),
                modifier = Modifier.semantics { heading() }, style = type.headlineLarge, color = colors.onSurface,
            )
            OutlinedTextField(
                card.title, { edit(card.copy(title = it)) }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.training_title)) }, singleLine = true,
                textStyle = type.titleLarge, shape = MaterialTheme.shapes.medium,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        DatePickerDialog(context, { _, year, month, day ->
                            edit(card.copy(date = LocalDate.of(year, month + 1, day).toString()))
                        }, selectedDate.year, selectedDate.monthValue - 1, selectedDate.dayOfMonth).show()
                    }, shape = MaterialTheme.shapes.medium, contentPadding = PaddingValues(horizontal = 14.dp),
                ) { Text(stringResource(R.string.training_date, selectedDate.format(calendarDate))) }
                OutlinedButton(
                    onClick = {
                        val current = card.time?.let(LocalTime::parse) ?: LocalTime.now()
                        TimePickerDialog(context, { _, hour, minute ->
                            edit(card.copy(time = LocalTime.of(hour, minute).format(clockTime)))
                        }, current.hour, current.minute, true).show()
                    }, shape = MaterialTheme.shapes.medium, contentPadding = PaddingValues(horizontal = 14.dp),
                ) {
                    Text(card.time?.let { stringResource(R.string.training_time, it) } ?: stringResource(R.string.choose_time))
                }
                if (card.time != null) {
                    TextButton(onClick = { edit(card.copy(time = null)) }) { Text(stringResource(R.string.clear_time)) }
                }
            }
            OutlinedTextField(
                card.note.orEmpty(), { edit(card.copy(note = it)) }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.training_note)) }, minLines = 2,
                shape = MaterialTheme.shapes.medium,
            )
            if (seriesReady || (original != null && !pendingStart)) {
                TrainingSeriesSection(dao, id, original?.completed == true)
            } else {
                OutlinedButton(
                    onClick = { save(completed = false, startSeries = true) }, enabled = canSave,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp), shape = MaterialTheme.shapes.medium,
                ) { Text(stringResource(R.string.start_first_series), style = type.titleMedium) }
            }
            HorizontalDivider(color = colors.outlineVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (original?.completed != true) {
                    TextButton(enabled = canSave, onClick = { save(true) }) {
                        Text(stringResource(R.string.finish_training))
                    }
                }
                TrainingDeletionAction(
                    drafts = drafts, training = original ?: card.takeIf { drafts.card(id) != null },
                    enabled = !saving, onRequested = onDeletionRequested,
                )
            }
        }
        HorizontalDivider(color = colors.outlineVariant)
        Column(
            Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            saveError?.let { Text(stringResource(it), color = colors.error, style = type.bodyMedium) }
            Button(
                enabled = canSave, onClick = { save(original?.completed == true) },
                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp), shape = MaterialTheme.shapes.medium,
            ) {
                Text(stringResource(R.string.save_training), style = type.titleMedium)
            }
        }
    }
}
