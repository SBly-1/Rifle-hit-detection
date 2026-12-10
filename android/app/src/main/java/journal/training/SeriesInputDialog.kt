package journal.training

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

internal enum class InputMethod(val label: Int) {
    Sheet(R.string.mode_sheet), Camera(R.string.mode_camera), Photo(R.string.mode_photo),
    Keyboard(R.string.mode_keyboard), Cells(R.string.mode_cells)
}

@Composable
internal fun SeriesInputDialog(
    dao: JournalDao,
    drafts: TrainingDraftStore,
    trainingId: String,
    seriesId: String,
    label: String,
    onClose: () -> Unit,
) {
    var method by remember(seriesId) {
        mutableStateOf(drafts.inputMethod(trainingId, seriesId))
    }
    var input by remember(seriesId) {
        val previousMethod = drafts.seriesValue(trainingId, "$seriesId/method") ?: InputMethod.Keyboard.name
        drafts.prepareModeDrafts(trainingId, seriesId, previousMethod)
        val old = drafts.seriesValue(trainingId, "$seriesId/input").orEmpty()
        val (start, end) = drafts.caret(trainingId, seriesId, old.length)
        mutableStateOf(TextFieldValue(old, TextRange(start, end)))
    }
    val text = input.text
    val annotationMethod = if (method == InputMethod.Camera) InputMethod.Photo else method
    val auxiliaryKey = "$seriesId/${annotationMethod.name}/input"
    var auxiliary by remember(seriesId, method) {
        mutableStateOf(drafts.seriesValue(trainingId, auxiliaryKey).orEmpty())
    }
    val loaded by remember(dao, seriesId) { dao.observeResults(seriesId) }.collectAsState(initial = null)
    val results = loaded.orEmpty()
    var submission by remember(seriesId) { mutableStateOf(drafts.pendingScores(trainingId, seriesId)) }
    var retry by remember { mutableStateOf(0) }
    var submitFailed by remember { mutableStateOf(false) }
    val selectionKey = "$seriesId/selection"
    var selectedId by remember(trainingId, seriesId) {
        mutableStateOf(drafts.seriesValue(trainingId, selectionKey))
    }
    fun selectCell(id: String?) {
        if (drafts.putSeriesValue(trainingId, selectionKey, id)) selectedId = id
    }
    fun activeCell(): String? = selectedId?.takeIf { id -> results.any { it.id == id } }
    val padQueue = remember(trainingId, seriesId) { PadQueue(drafts, trainingId, seriesId) }
    var padFailed by remember { mutableStateOf(false) }
    var padRetry by remember { mutableStateOf(0) }
    val nextTap = padQueue.taps.firstOrNull()
    val undo by remember(dao, seriesId) { dao.observeUndo(seriesId) }.collectAsState(initial = null)
    val historyScope = rememberCoroutineScope()
    var editingHistory by remember(seriesId) { mutableStateOf(false) }
    var historyFailed by remember(seriesId) { mutableStateOf(false) }
    val editable = loaded != null && submission == null && nextTap == null && !editingHistory

    val canClose = !editingHistory && (nextTap == null || padFailed) && (submission == null || submitFailed)

    fun changeHistory(change: suspend () -> String?) {
        if (submission != null || padQueue.taps.isNotEmpty() || editingHistory) return
        editingHistory = true
        historyFailed = false
        historyScope.launch {
            try {
                selectCell(change())
            } catch (cancelled: CancellationException) {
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
            if (!padFailed) drafts.noteInputUsed(trainingId, seriesId, InputMethod.Cells)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            padFailed = true
        }
    }

    fun enterScore(score: Int) {
        if (submission != null || padFailed || editingHistory) return
        val currentResults = loaded ?: return
        val current = currentResults.indexOfFirst { it.id == selectedId }
        val target = currentResults.getOrNull(current)?.id
        val next = if (current >= 0) currentResults.getOrNull(current + 1)?.id else null
        if (padQueue.enqueue(target, score, next)) selectedId = next
    }

    fun editText(value: TextFieldValue) {
        if (!editable) return
        if ((value.text == input.text && value.selection == input.selection) ||
            drafts.putKeyboardDraft(trainingId, seriesId, value.text, value.selection.start, value.selection.end)) {
            input = value
        }
    }

    LaunchedEffect(submission, retry) {
        val request = submission ?: return@LaunchedEffect
        submitFailed = false
        try {
            val target = request.cell
            val nextCell = if (target == null) {
                dao.appendSubmission(seriesId, request.values, request.id)
                null
            } else {
                check(dao.replaceResult(seriesId, target, request.values.single()) == 1)
                val ordered = dao.results(seriesId)
                val index = ordered.indexOfFirst { it.id == target }
                ordered.getOrNull(index + 1)?.id
            }
            if (drafts.finishScores(trainingId, seriesId, nextCell)) {
                selectedId = nextCell
                input = TextFieldValue()
                submission = null
                drafts.noteInputUsed(trainingId, seriesId, InputMethod.Keyboard)
            } else {
                submitFailed = true
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            submitFailed = true
        }
    }

    Dialog(onDismissRequest = { if (canClose) onClose() }, properties = DialogProperties(
        usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
    )) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 680.dp).fillMaxSize()) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        IconButton(enabled = canClose, onClick = onClose) {
                            Icon(painterResource(R.drawable.ic_history_arrow), stringResource(R.string.back_to_training),
                                Modifier.rotate(180f))
                        }
                        Text(label, Modifier.padding(horizontal = 6.dp), style = MaterialTheme.typography.headlineSmall)
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.input_mode), Modifier.weight(1f),
                            style = MaterialTheme.typography.labelLarge)
                        Box {
                            var choosing by remember(seriesId) { mutableStateOf(false) }
                            TextButton(enabled = editable, onClick = { choosing = true }) {
                                Text(stringResource(method.label))
                                Icon(painterResource(R.drawable.ic_history_forward), null,
                                    Modifier.size(20.dp).rotate(90f))
                            }
                            DropdownMenu(expanded = choosing, onDismissRequest = { choosing = false }) {
                                InputMethod.entries.forEach { option ->
                                    DropdownMenuItem(text = { Text(stringResource(option.label)) },
                                        modifier = Modifier.semantics { selected = method == option },
                                        trailingIcon = { if (option == method) SelectedCheck() },
                                        onClick = {
                                            if (drafts.putSeriesValue(trainingId, "$seriesId/method", option.name)) method = option
                                            choosing = false
                                        })
                                }
                            }
                        }
                    }
                    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                        val scroll = androidx.compose.runtime.key(method) { rememberScrollState() }
                        Column(Modifier.fillMaxWidth().verticalScroll(scroll)
                            .heightIn(min = maxHeight).padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (method == InputMethod.Keyboard) {
                                ResultCells(results, activeCell()) { if (editable) selectCell(it) }
                                KeyboardScoreEntry(input, ::editText, editable, activeCell() != null) { values ->
                                    if (submission == null && text.isNotBlank()) {
                                        val target = activeCell().takeIf { values.size == 1 }
                                        submission = drafts.beginScores(trainingId, seriesId, values, target)
                                    }
                                }
                            } else if (method == InputMethod.Cells) {
                                val selectedIndex = results.indexOfFirst { it.id == selectedId }
                                Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
                                    color = MaterialTheme.colorScheme.surfaceContainerLow) {
                                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(if (selectedIndex < 0) stringResource(R.string.pad_append_next)
                                            else stringResource(R.string.pad_replace_selected, selectedIndex + 1),
                                            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                                        ResultCells(results, activeCell(), ::selectCell)
                                    }
                                }
                                Spacer(Modifier.weight(1f))
                                NumberPad(::enterScore)
                            } else {
                                when (method) {
                                    InputMethod.Photo, InputMethod.Camera -> PhotoAttachment(dao, seriesId,
                                        useCamera = method == InputMethod.Camera,
                                        onInputUsed = { drafts.noteInputUsed(trainingId, seriesId, method) })
                                    InputMethod.Sheet -> BlankSheetEntry(dao, seriesId,
                                        onInputUsed = { drafts.noteInputUsed(trainingId, seriesId, InputMethod.Sheet) },
                                        onDone = onClose)
                                    else -> Unit
                                }
                                OutlinedTextField(auxiliary, { value ->
                                    if (drafts.putSeriesValue(trainingId, auxiliaryKey, value)) auxiliary = value
                                }, enabled = editable, label = {
                                    Text(stringResource(R.string.series_draft))
                                })
                            }
                            if (method == InputMethod.Keyboard || method == InputMethod.Cells) {
                                TextButton(enabled = editable && undo != null, onClick = {
                                    undo?.let { action -> changeHistory { dao.undoLast(seriesId, action.operationId) } }
                                }) { Text(stringResource(R.string.score_undo)) }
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
                            if (method != InputMethod.Cells && method != InputMethod.Keyboard && results.isNotEmpty()) {
                                Text(stringResource(R.string.scores_saved, results.size), style = MaterialTheme.typography.labelLarge)
                                Text(results.joinToString(" · ") { it.value.replace('.', ',') })
                            }
                        }
                    }
                }
            }
        }
    }
}
