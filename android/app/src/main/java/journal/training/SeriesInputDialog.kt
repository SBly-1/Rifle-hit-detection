package journal.training

import android.database.sqlite.SQLiteException
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

@Composable
internal fun SeriesInputDialog(
    dao: JournalDao,
    drafts: TrainingDraftStore,
    trainingId: String,
    seriesId: String,
    label: String,
    onClose: () -> Unit,
) {
    val marks by remember(dao, seriesId) { dao.observeMarks(seriesId, MarkPage.Target) }.collectAsState(initial = null)
    val scores by remember(dao, seriesId) { dao.observeResults(seriesId) }.collectAsState(initial = null)
    val oldSheet by remember(dao, seriesId) { dao.observeMarks(seriesId, MarkPage.Sheet) }.collectAsState(initial = emptyList())
    var viewingSheet by rememberSaveable(seriesId) { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val writes = remember(seriesId) { Mutex() }
    var writing by remember(seriesId) { mutableIntStateOf(0) }
    var writeFailed by remember(seriesId) { mutableStateOf(false) }
    var ready by remember(seriesId) { mutableStateOf(false) }
    var retry by remember(seriesId) { mutableIntStateOf(0) }
    LaunchedEffect(dao, seriesId, retry) {
        try {
            drafts.finishPendingScoreWrites(dao, trainingId, seriesId)
            ready = true
            writeFailed = false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            writeFailed = true
        }
    }

    fun save(change: suspend () -> Unit) {
        // Serialize rapid releases. Once accepted, finish the local transaction across rotation.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            writing++
            try {
                withContext(NonCancellable) {
                    writes.withLock { change() }
                }
            } catch (_: SQLiteException) {
                writeFailed = true
            } finally {
                writing--
            }
        }
    }

    Dialog(onDismissRequest = { if (writing == 0) onClose() }, properties = DialogProperties(
        usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
    )) {
        val colors = MaterialTheme.colorScheme
        Surface(Modifier.fillMaxSize(), color = colors.background) {
            Column(Modifier.fillMaxSize().safeDrawingPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.widthIn(max = 860.dp).fillMaxWidth().padding(8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    IconButton(enabled = writing == 0, onClick = onClose) {
                        Icon(painterResource(R.drawable.ic_history_arrow), stringResource(R.string.back_to_training),
                            Modifier.rotate(180f))
                    }
                    Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
                        Text(label, style = MaterialTheme.typography.headlineSmall)
                        Text(stringResource(R.string.target_title), style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant)
                    }
                }
                HorizontalDivider()
                BoxWithConstraints(Modifier.widthIn(max = 860.dp).fillMaxSize().padding(vertical = 12.dp)) {
                    val landscape = maxWidth > maxHeight
                    val board: @Composable (Modifier) -> Unit = { modifier ->
                        AirRifleTargetBoard(marks.orEmpty(), ready && marks != null && scores != null,
                            onPlace = { p ->
                                writeFailed = false
                                save { dao.recordTargetPoint(seriesId, p.x.toDouble(), p.y.toDouble()) }
                            }, modifier = modifier)
                    }
                    val details: @Composable () -> Unit = {
                        Text(stringResource(R.string.target_hint), style = MaterialTheme.typography.bodyMedium,
                            color = colors.onSurfaceVariant)
                        val last = marks?.lastOrNull()
                        OutlinedButton(modifier = Modifier.fillMaxWidth(), enabled = ready && last != null && writing == 0, onClick = {
                            if (last != null) {
                                writeFailed = false
                                save { dao.removeLastTargetPoint(seriesId, last.id) }
                            }
                        }) { Text(stringResource(R.string.target_undo)) }
                        if (oldSheet.isNotEmpty()) {
                            TextButton(onClick = { viewingSheet = true }) { Text(stringResource(R.string.target_old_sheet)) }
                        }
                        if (writeFailed) {
                            Text(stringResource(R.string.series_write_error), color = colors.error)
                            if (!ready) TextButton(onClick = { retry++ }) { Text(stringResource(R.string.photo_retry)) }
                        }
                    }
                    if (landscape) {
                        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                            board(Modifier.weight(1.3f).fillMaxHeight())
                            Column(Modifier.weight(1f).padding(end = 12.dp).verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                TargetScores(scores.orEmpty())
                                details()
                            }
                        }
                    } else {
                        val panelLimit = maxHeight * .42f
                        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Box(Modifier.padding(horizontal = 12.dp)) { TargetScores(scores.orEmpty()) }
                            board(Modifier.fillMaxWidth().weight(1f))
                            Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp).heightIn(max = panelLimit).verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(8.dp)) { details() }
                        }
                    }
                }
            }
        }
    }
    if (viewingSheet) MarkEditorDialog(dao, seriesId, file = null, readOnly = true) { viewingSheet = false }
}

@Composable
private fun TargetScores(scores: List<ResultRow>) {
    val sum = remember(scores) { scores.sumOf { it.value.toBigDecimal() }.stripTrailingZeros().toPlainString() }
        .localizedScore()
    val colors = MaterialTheme.colorScheme
    val summary = stringResource(R.string.target_totals, scores.size, sum)
    Surface(modifier = Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium,
        color = colors.primaryContainer, contentColor = colors.onPrimaryContainer) {
        FlowRow(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = summary }
            .padding(horizontal = 16.dp, vertical = 10.dp), horizontalArrangement = Arrangement.SpaceBetween,
            itemVerticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.series_count, scores.size), Modifier.padding(end = 12.dp),
                style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(R.string.target_sum, sum), style = MaterialTheme.typography.titleLarge)
        }
    }
    val list = rememberLazyListState()
    LaunchedEffect(scores.lastOrNull()?.id) {
        if (scores.isNotEmpty()) list.scrollToItem(scores.lastIndex)
    }
    val scoreHeight = with(androidx.compose.ui.platform.LocalDensity.current) {
        MaterialTheme.typography.labelLarge.lineHeight.toDp() + 12.dp
    }
    LazyRow(modifier = Modifier.heightIn(min = scoreHeight), state = list,
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        itemsIndexed(scores, key = { _, row -> row.id }) { index, row ->
            val value = row.value.localizedScore()
            val description = stringResource(R.string.pad_cell_value, index + 1, value)
            Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.secondaryContainer) {
                Text(value, Modifier.clearAndSetSemantics { contentDescription = description }
                    .padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.labelLarge)
            }
        }
    }
}
