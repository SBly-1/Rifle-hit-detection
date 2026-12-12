package journal.training

import android.os.Build
import android.view.ContextThemeWrapper
import android.view.View
import androidx.compose.ui.viewinterop.AndroidView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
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

private fun newTrainingRow(id: String, date: String?, previous: TrainingRow?, title: String = "") =
    TrainingRow(id = id, date = date ?: LocalDate.now().toString(), title = title,
        time = LocalTime.now().format(clockTime), weaponName = previous?.weaponName,
        pelletName = previous?.pelletName, targetType = previous?.targetType)

private val editingCardSaver = listSaver<TrainingRow, String>(
    save = { listOf(it.id, it.date, it.title, it.time.orEmpty(), it.note.orEmpty(),
        it.weaponName.orEmpty(), it.pelletName.orEmpty(), it.targetType.orEmpty(),
        it.plannedSeries?.toString().orEmpty(), it.shotsPerSeries?.toString().orEmpty()) },
    restore = { TrainingRow(
        id = it[0], date = it[1], title = it[2], time = it[3].ifEmpty { null },
        note = it[4].ifEmpty { null },
        weaponName = it.getOrNull(5)?.ifEmpty { null }, pelletName = it.getOrNull(6)?.ifEmpty { null },
        targetType = it.getOrNull(7)?.ifEmpty { null }, plannedSeries = it.getOrNull(8)?.toIntOrNull(),
        shotsPerSeries = it.getOrNull(9)?.toIntOrNull(),
    ) },
)

@Composable
private fun JournalLoading(modifier: Modifier = Modifier) {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        CircularProgressIndicator(modifier)
    } else {
        AndroidView(modifier = modifier.fillMaxSize(), factory = { context ->
            val style = JournalThemeColor.read(context).launchStyle(JournalAppearance.read(context))
            View(ContextThemeWrapper(context, style)).apply { setBackgroundResource(R.drawable.launch_window) }
        })
    }
}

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
        null -> JournalLoading()
    }
}

@Composable
private fun JournalScreens(
    dao: JournalDao, drafts: TrainingDraftStore, history: List<HistoryEntry>?, pending: Set<String>, refreshRequests: () -> Unit,
) {
    var newId by rememberSaveable { mutableStateOf<String?>(null) }
    var voiceId by rememberSaveable { mutableStateOf<String?>(null) }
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
        val entries = if (id == null && rows != null) remember(rows, importRefresh, pending) {
            mergeJournalHistory(rows, drafts.cards().filterNot { it.id in pending })
        } else emptyList()
        when {
            rows == null -> Column(content) { JournalLoading() }
            id == null -> screenState.SaveableStateProvider("history") {
                val voiceSeed = voiceId?.let { session ->
                    val title = stringResource(R.string.voice_default_title)
                    rememberSaveable(session, saver = editingCardSaver) {
                        newTrainingRow(session, filter.newTrainingDate(LocalDate.now()).toString(),
                            rows.minWithOrNull(newestTrainingFirst)?.training, title)
                    }
                }
                var afterRecording by remember { mutableStateOf<(() -> Unit)?>(null) }
                fun leaveRecords(action: () -> Unit) {
                    if (voiceSeed == null) action() else afterRecording = action
                }
                JournalHome(
                    dao = dao,
                    entries = entries,
                    modifier = Modifier.fillMaxSize().windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
                    ).imePadding(),
                    filter = filter,
                    onVoice = { voiceId = UUID.randomUUID().toString() },
                    voiceBar = voiceSeed?.let { seed -> {
                        VoiceTrainingBar(dao, seed, finishRequested = afterRecording != null) {
                            voiceId = null
                            afterRecording?.invoke()
                            afterRecording = null
                        }
                    } },
                    onFilterChange = { filter = it },
                    onAdd = {
                        newDate = filter.newTrainingDate(LocalDate.now()).toString()
                        newId = UUID.randomUUID().toString()
                        selectedId = newId
                    },
                    onOpen = { trainingId ->
                        leaveRecords {
                            newId = trainingId.takeIf { rows.none { entry -> entry.training.id == trainingId } }
                            newDate = null
                            selectedId = trainingId
                        }
                    },
                    onProgress = { leaveRecords { progressOpen = true } },
                    analyticsOpen = progressOpen,
                    onCloseAnalytics = { progressOpen = false },
                    onDelete = { trainingId -> leaveRecords {
                        if (drafts.requestDeletion(trainingId)) refreshRequests()
                    } },
                )

            }
            id in pending || (id != newId && rows.none { it.training.id == id } && drafts.card(id) == null) -> {
                LaunchedEffect(id) { selectedId = null }
            }
            else -> TrainingSession(
                id = id,
                newCard = {
                    newTrainingRow(id, newDate, rows.minWithOrNull(newestTrainingFirst)?.training)
                },
                original = rows.find { it.training.id == id }?.training,
                drafts = drafts,
                dao = dao,
                modifier = content,
                onClose = { selectedId = null },
            )
        }
    }
}

@Composable
private fun TrainingSession(
    id: String,
    newCard: () -> TrainingRow,
    original: TrainingRow?,
    drafts: TrainingDraftStore,
    dao: JournalDao,
    modifier: Modifier,
    onClose: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val resumeStart = remember(id) { drafts.firstSeriesRequested(id) }
    val initial = remember(id) { if (original != null && !resumeStart) original else drafts.card(id) ?: original }
    var card by rememberSaveable(id, stateSaver = editingCardSaver) {
        mutableStateOf(initial ?: newCard())
    }
    var saving by remember { mutableStateOf(false) }
    var saveError by remember { mutableStateOf<Int?>(null) }
    var seriesOpen by rememberSaveable(id) { mutableStateOf(original != null && !resumeStart) }

    fun edit(updated: TrainingRow) {
        if (saving) return
        if (drafts.putCard(updated)) {
            card = updated
            saveError = null
        } else {
            saveError = R.string.save_failed
        }
    }

    fun startSeries() {
        if (saving || card.title.isBlank()) return
        saving = true
        saveError = null
        val row = card.copy(
            title = card.title.trim(), note = card.note?.trim()?.ifEmpty { null },
            completed = original?.completed ?: card.completed,
        )
        scope.launch {
            try {
                if (!drafts.putCard(row, startFirstSeries = true)) {
                    saveError = R.string.save_failed
                    return@launch
                }
                dao.prepareTrainingSeries(row)
                if (drafts.clearCard(id)) {
                    card = row
                    seriesOpen = true
                } else saveError = R.string.save_failed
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
        if (resumeStart) startSeries()
    }

    BackHandler {
        if (!saving) {
            if (!seriesOpen && original != null) seriesOpen = true else onClose()
        }
    }
    if (seriesOpen) {
        TrainingSeriesScreen(dao, original ?: card, modifier, onEditDetails = {
            card = drafts.card(id) ?: original ?: card
            saveError = null
            seriesOpen = false
        }, onJournal = onClose)
        return
    }
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val selectedDate = LocalDate.parse(card.date)
    var timeOpen by rememberSaveable(id) { mutableStateOf(false) }
    var calendarOpen by rememberSaveable(id) { mutableStateOf(false) }
    val canStart = card.title.isNotBlank() && !saving
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Column(
            Modifier.weight(1f).widthIn(max = 680.dp).fillMaxWidth()
                .verticalScroll(rememberScrollState()).padding(start = 20.dp, end = 20.dp, top = 32.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp),
        ) {
            Text(
                stringResource(if (original == null && initial == null) R.string.new_training else R.string.edit_training),
                modifier = Modifier.semantics { heading() }, style = type.headlineLarge, color = colors.onSurface,
            )
            OutlinedTextField(
                card.title, { edit(card.copy(title = it)) }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.training_title)) }, singleLine = true,
                textStyle = type.titleLarge, shape = MaterialTheme.shapes.medium,
            )
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val date = selectedDate.format(calendarDate)
                PickerField(date, R.drawable.ic_history_calendar, stringResource(R.string.training_date, date),
                    Modifier.weight(1f), enabled = !saving) {
                    calendarOpen = true
                }
                val time = card.time
                PickerField(time ?: "––:––", R.drawable.ic_time,
                    time?.let { stringResource(R.string.training_time, it) } ?: stringResource(R.string.choose_time),
                    Modifier.weight(1f), enabled = !saving) {
                    timeOpen = true
                }
            }
            TrainingSetupFields(card, enabled = !saving, onEdit = ::edit)
            OutlinedTextField(
                card.note.orEmpty(), { edit(card.copy(note = it)) }, Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.training_note)) }, minLines = 2,
                shape = MaterialTheme.shapes.medium,
            )
        }
        HorizontalDivider(color = colors.outlineVariant)
        Column(
            Modifier.widthIn(max = 680.dp).fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            saveError?.let { Text(stringResource(it), color = colors.error, style = type.bodyMedium) }
            Button(
                enabled = canStart, onClick = ::startSeries,
                modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp), shape = MaterialTheme.shapes.medium,
            ) {
                Text(stringResource(R.string.go_to_series), style = type.titleMedium)
            }
        }
    }
    if (timeOpen) {
        val initialTime = remember(id) { card.time?.let(LocalTime::parse) ?: LocalTime.now() }
        TrainingTimeDialog(initialTime, onDismiss = { timeOpen = false }) { selected ->
            edit(card.copy(time = selected.format(clockTime)))
            timeOpen = false
        }
    }
    if (calendarOpen) {
        TrainingDateDialog(selectedDate, onDismiss = { calendarOpen = false }) { date ->
            edit(card.copy(date = date.toString()))
            calendarOpen = false
        }
    }
}

@Composable
private fun PickerField(value: String, icon: Int, description: String, modifier: Modifier, enabled: Boolean, onClick: () -> Unit) {
    OutlinedButton(
        onClick = onClick, enabled = enabled,
        modifier = modifier.heightIn(min = 52.dp).semantics { contentDescription = description },
        shape = MaterialTheme.shapes.medium, contentPadding = PaddingValues(horizontal = 12.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Text(value, Modifier.padding(end = 6.dp), style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface, maxLines = 1, softWrap = false)
            Icon(painterResource(icon), null, Modifier.size(20.dp))
        }
    }
}
