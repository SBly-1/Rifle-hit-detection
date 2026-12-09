package journal.training

import android.database.sqlite.SQLiteException
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
fun TrainingSeriesSection(dao: JournalDao, trainingId: String) {
    key(trainingId) {
        val series by remember(dao, trainingId) { dao.observeSeries(trainingId) }
            .collectAsState(initial = emptyList())
        val context = LocalContext.current
        val drafts = remember(context) { TrainingDraftStore(context) }
        var activeSeries by remember { mutableStateOf(drafts.seriesValue(trainingId, "active")) }
        fun activate(id: String?) {
            if (drafts.putSeriesValue(trainingId, "active", id)) activeSeries = id
        }
        val scope = rememberCoroutineScope()
        var pending by remember { mutableStateOf(false) }
        var writeError by remember { mutableStateOf(false) }

        fun save(change: suspend () -> Unit) {
            if (pending) return
            pending = true
            writeError = false
            scope.launch {
                try {
                    change()
                } catch (_: SQLiteException) {
                    writeError = true
                } finally {
                    pending = false
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.series_heading), style = MaterialTheme.typography.titleLarge)
            series.forEachIndexed { index, row ->
                key(row.id) {
                    val count by remember(dao, row.id) { dao.observeResultCount(row.id) }
                        .collectAsState(initial = 0)
                    val number = stringResource(R.string.series_number, index + 1)
                    val label = row.name?.takeIf { it.isNotBlank() }?.let { "$number · $it" } ?: number
                    val renameKey = "${row.id}/rename"
                    var proposedName by remember { mutableStateOf(drafts.seriesValue(trainingId, renameKey)) }
                    fun editName(value: String?) {
                        if (drafts.putSeriesValue(trainingId, renameKey, value)) proposedName = value
                    }
                    SeriesCard(
                        label = label,
                        name = row.name.orEmpty(),
                        proposedName = proposedName,
                        onEditName = ::editName,
                        count = count,
                        onContinue = { activate(row.id) },
                        enabled = !pending,
                        onRename = { name ->
                            save {
                                dao.renameSeries(row.id, name)
                                editName(null)
                            }
                        },
                        onRemove = { save {
                            dao.deleteSeries(row.id)
                            drafts.clearSeries(trainingId, row.id)
                        } },
                    )
                    if (activeSeries == row.id) {
                        SeriesDraftDialog(dao, drafts, trainingId, row.id, label, onClose = { activate(null) })
                    }
                }
            }
            if (writeError) {
                Text(stringResource(R.string.series_write_error), color = MaterialTheme.colorScheme.error)
            }
            OutlinedButton(
                enabled = !pending,
                onClick = { save { dao.addSeries(trainingId, null) } },
            ) { Text(stringResource(R.string.add_series)) }
        }
    }
}

@Composable
private fun SeriesCard(
    label: String,
    name: String,
    proposedName: String?,
    onEditName: (String?) -> Unit,
    count: Int,
    enabled: Boolean,
    onContinue: () -> Unit,
    onRename: (String?) -> Unit,
    onRemove: () -> Unit,
) {
    var removing by rememberSaveable { mutableStateOf(false) }

    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Text(label, style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.series_count, count), style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onContinue, enabled = enabled) { Text(stringResource(R.string.series_continue)) }
            Row {
                TextButton(enabled = enabled, onClick = {
                    onEditName(name)
                }) { Text(stringResource(R.string.series_rename)) }
                TextButton(enabled = enabled, onClick = { removing = true }) {
                    Text(stringResource(R.string.series_remove))
                }
            }
        }
    }

    if (proposedName != null) {
        AlertDialog(
            onDismissRequest = { if (enabled) onEditName(null) },
            title = { Text(label) },
            text = {
                OutlinedTextField(
                    value = proposedName,
                    onValueChange = onEditName,
                    enabled = enabled,
                    label = { Text(stringResource(R.string.series_name)) },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(enabled = enabled, onClick = {
                    onRename(proposedName.trim().ifEmpty { null })
                }) { Text(stringResource(R.string.series_save)) }
            },
            dismissButton = {
                TextButton(enabled = enabled, onClick = { onEditName(null) }) { Text(stringResource(R.string.series_cancel)) }
            },
        )
    }

    if (removing) {
        AlertDialog(
            onDismissRequest = { removing = false },
            title = { Text(stringResource(R.string.series_remove_question, label)) },
            text = { Text(stringResource(R.string.series_remove_details)) },
            confirmButton = {
                TextButton(enabled = enabled, onClick = {
                    removing = false
                    onRemove()
                }) {
                    Text(stringResource(R.string.series_remove), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { removing = false }) { Text(stringResource(R.string.series_cancel)) }
            },
        )
    }
}

private enum class InputMethod(val label: Int) {
    Keyboard(R.string.mode_keyboard), Cells(R.string.mode_cells), Photo(R.string.mode_photo), Sheet(R.string.mode_sheet)
}

@Composable
private fun SeriesDraftDialog(
    dao: JournalDao,
    drafts: TrainingDraftStore,
    trainingId: String,
    seriesId: String,
    label: String,
    onClose: () -> Unit,
) {
    var method by remember(seriesId) {
        mutableStateOf(InputMethod.entries.find { it.name == drafts.seriesValue(trainingId, "$seriesId/method") }
            ?: InputMethod.Keyboard)
    }
    var menuOpen by remember { mutableStateOf(false) }
    var text by remember(seriesId) { mutableStateOf(drafts.seriesValue(trainingId, "$seriesId/input").orEmpty()) }
    val results by remember(dao, seriesId) { dao.observeResults(seriesId) }.collectAsState(initial = emptyList())
    var submission by remember(seriesId) { mutableStateOf(drafts.pendingScores(trainingId, seriesId)) }
    var retry by remember { mutableStateOf(0) }
    var submitFailed by remember { mutableStateOf(false) }
    var selectedId by rememberSaveable(seriesId) { mutableStateOf<String?>(null) }
    val padQueue = remember(trainingId, seriesId) { PadQueue(drafts, trainingId, seriesId) }
    var padFailed by remember { mutableStateOf(false) }
    var padRetry by remember { mutableStateOf(0) }
    val nextTap = padQueue.taps.firstOrNull()
    val undo by remember(dao, seriesId) { dao.observeUndo(seriesId) }.collectAsState(initial = null)
    val historyScope = rememberCoroutineScope()
    var editingHistory by remember(seriesId) { mutableStateOf(false) }
    var historyFailed by remember(seriesId) { mutableStateOf(false) }
    val editable = submission == null && nextTap == null && !editingHistory

    fun changeHistory(change: suspend () -> String?) {
        if (submission != null || padQueue.taps.isNotEmpty() || editingHistory) return
        editingHistory = true
        historyFailed = false
        historyScope.launch {
            try {
                selectedId = change()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                historyFailed = true
            } finally {
                editingHistory = false
            }
        }
    }

    LaunchedEffect(nextTap, padRetry) {
        val tap = nextTap ?: return@LaunchedEffect
        padFailed = false
        try {
            if (tap.cell == null) {
                dao.appendSubmission(seriesId, listOf(tap.score), tap.id)
            } else {
                check(dao.replaceResult(seriesId, tap.cell, tap.score) == 1)
            }
            padFailed = !padQueue.acknowledge(tap)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            padFailed = true
        }
    }

    fun enterScore(score: Int) {
        if (submission != null || padFailed || editingHistory) return
        val target = selectedId
        if (padQueue.enqueue(target, score)) {
            val current = results.indexOfFirst { it.id == target }
            selectedId = if (current >= 0) results.getOrNull(current + 1)?.id else null
        }
    }

    fun editText(value: String) {
        if (submission == null && drafts.putSeriesValue(trainingId, "$seriesId/input", value)) text = value
    }

    LaunchedEffect(submission, retry) {
        val request = submission ?: return@LaunchedEffect
        submitFailed = false
        try {
            dao.appendSubmission(seriesId, request.values, request.id)
            if (drafts.finishScores(trainingId, seriesId)) {
                text = ""
                submission = null
            } else {
                submitFailed = true
            }
        } catch (_: SQLiteException) {
            submitFailed = true
        }
    }

    AlertDialog(
        onDismissRequest = { if (nextTap == null && !editingHistory) onClose() },
        title = { Text(label) },
        text = {
            Column(
                Modifier.heightIn(max = 400.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.input_mode), style = MaterialTheme.typography.labelLarge)
                androidx.compose.foundation.layout.Box {
                    OutlinedButton(enabled = editable, onClick = { menuOpen = true }) { Text(stringResource(method.label)) }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        InputMethod.entries.forEach { option ->
                            DropdownMenuItem(text = { Text(stringResource(option.label)) }, onClick = {
                                if (drafts.putSeriesValue(trainingId, "$seriesId/method", option.name)) {
                                    method = option
                                    menuOpen = false
                                }
                            })
                        }
                    }
                }
                if (method == InputMethod.Keyboard) {
                    KeyboardScoreEntry(text, ::editText, editable) { values ->
                        if (submission == null && text.isNotBlank()) {
                            submission = drafts.beginScores(trainingId, seriesId, values)
                        }
                    }
                } else if (method == InputMethod.Cells) {
                    NumberPad(results, selectedId, { selectedId = it }, ::enterScore)
                } else {
                    OutlinedTextField(text, ::editText, enabled = editable, label = {
                        Text(stringResource(R.string.series_draft))
                    })
                }
                if (method == InputMethod.Keyboard || method == InputMethod.Cells) {
                    TextButton(enabled = editable && undo != null, onClick = {
                        undo?.let { action -> changeHistory { dao.undoLast(seriesId, action.operationId) } }
                    }) { Text(stringResource(R.string.score_undo)) }
                    if (method == InputMethod.Cells) {
                        TextButton(enabled = editable && results.any { it.id == selectedId }, onClick = {
                            val index = results.indexOfFirst { it.id == selectedId }
                            val selected = results.getOrNull(index)
                            if (selected != null) {
                                val neighbor = results.getOrNull(index + 1) ?: results.getOrNull(index - 1)
                                changeHistory {
                                    dao.deleteResult(seriesId, selected.id)
                                    neighbor?.id
                                }
                            }
                        }) { Text(stringResource(R.string.score_delete)) }
                    }
                    if (historyFailed) {
                        Text(stringResource(R.string.series_write_error), color = MaterialTheme.colorScheme.error)
                    }
                }
                if (padFailed) {
                    Text(stringResource(R.string.pad_write_failed), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { padRetry++ }) { Text(stringResource(R.string.scores_retry)) }
                }
                if (submitFailed) {
                    Text(stringResource(R.string.series_write_error), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = { retry++ }) { Text(stringResource(R.string.scores_retry)) }
                }
                if (method != InputMethod.Cells && results.isNotEmpty()) {
                    Text(stringResource(R.string.scores_saved, results.size), style = MaterialTheme.typography.labelLarge)
                    Text(results.joinToString(" · ") { it.value.replace('.', ',') })
                }
            }
        },
        confirmButton = {
            TextButton(enabled = nextTap == null && !editingHistory, onClick = onClose) { Text(stringResource(R.string.back_to_training)) }
        },
    )
}
