package journal.training

import android.database.sqlite.SQLiteException
import androidx.activity.compose.LocalActivity
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun SeriesTarget(
    dao: JournalDao, drafts: TrainingDraftStore, card: TrainingRow, seriesId: String, modifier: Modifier,
    previous: () -> Unit, next: () -> Unit, hasPrevious: Boolean, hasNext: Boolean,
) {
    val marks by remember(dao, seriesId) { dao.observeMarks(seriesId, MarkPage.Target) }.collectAsState(initial = null)
    val scores by remember(dao, seriesId) { dao.observeResults(seriesId) }.collectAsState(initial = null)
    val seriesRow by remember(dao, seriesId) { dao.observeSeriesRow(seriesId) }.collectAsState(initial = null)
    val scoresWithoutDirection = remember(scores, marks) {
        if (marks == null) emptyList() else {
            val placed = marks.orEmpty().mapNotNullTo(hashSetOf()) { it.resultId }
            scores.orEmpty().filterNot { it.id in placed }.mapNotNull { it.value.toIntOrNull() }.distinct()
        }
    }
    val previousSum by remember(dao, seriesId) {
        dao.observeEarlierSeriesValues(seriesId).distinctUntilChanged().map { values ->
            values.sumOf { it.toBigDecimal() }
        }
    }.collectAsState(initial = null)
    val scope = rememberCoroutineScope()
    val owner = LocalActivity.current as ViewModelStoreOwner
    val history = remember(owner) { ViewModelProvider(owner)[TargetEditHistory::class.java] }
    var ready by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    LaunchedEffect(dao, seriesId, retry) {
        try {
            drafts.finishPendingScoreWrites(dao, card.id, seriesId)
            dao.refreshTargetCenter(seriesId)
            ready = true
            failed = false
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }

    fun edit(action: suspend () -> Unit) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                withContext(NonCancellable) { action() }
                failed = false
            } catch (_: SQLiteException) { failed = true }
        }
    }

    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f, fill = false), contentAlignment = Alignment.TopCenter) {
            val arrowWidth = 48.dp
            val side = minOf(maxWidth - arrowWidth * 2, TargetViewport.maxSheetHeight(maxHeight)).coerceAtLeast(0.dp)
            val boardHeight = TargetViewport.heightForSheet(side)
            Box(Modifier.size(side + arrowWidth * 2, boardHeight)) {
                val results = scores.orEmpty()
                val limit = card.shotsPerSeries
                AirRifleTargetBoard(marks.orEmpty(), ready && marks != null && scores != null && (limit == null || results.size < limit),
                    onPlace = { point -> edit { history.record(dao, seriesId, point.x.toDouble(), point.y.toDouble()) } },
                    modifier = Modifier.fillMaxSize(), sideInset = arrowWidth, scoresWithoutDirection = scoresWithoutDirection,
                    groupCenter = seriesRow?.let { row ->
                        row.centerX?.let { x -> row.centerY?.let { y -> Offset(x.toFloat(), y.toFloat()) } }
                    })

                val list = rememberLazyListState()
                LaunchedEffect(results.lastOrNull()?.id) {
                    if (results.isNotEmpty()) list.scrollToItem(results.lastIndex)
                }
                LazyColumn(Modifier.align(Alignment.TopStart).padding(top = (boardHeight - side) / 2)
                    .width(arrowWidth).heightIn(max = (side / 2 - 24.dp).coerceAtLeast(0.dp)),
                    state = list, horizontalAlignment = Alignment.CenterHorizontally, contentPadding = PaddingValues(vertical = 6.dp)) {
                    itemsIndexed(results, key = { _, result -> result.id }) { i, result ->
                        val score = result.value.localizedScore()
                        val label = stringResource(R.string.pad_cell_value, i + 1, score)
                        Text(score, Modifier.clearAndSetSemantics { contentDescription = label }.padding(vertical = 3.dp),
                            style = MaterialTheme.typography.titleMedium)
                    }
                }
                IconButton(onClick = previous, enabled = hasPrevious, modifier = Modifier.align(Alignment.CenterStart)) {
                    Icon(painterResource(R.drawable.ic_history_forward), stringResource(R.string.previous_series), Modifier.rotate(180f))
                }
                IconButton(onClick = next, enabled = hasNext, modifier = Modifier.align(Alignment.CenterEnd)) {
                    Icon(painterResource(R.drawable.ic_history_forward), stringResource(R.string.next_series))
                }
                if (failed) Row(Modifier.align(Alignment.BottomCenter), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.series_write_error), color = MaterialTheme.colorScheme.error)
                    if (!ready) TextButton(onClick = { retry++ }) { Text(stringResource(R.string.photo_retry)) }
                }
            }
        }
        val last = marks?.lastOrNull()
        val redo = history.nextRedo(seriesId)
        val roomForResult = card.shotsPerSeries?.let { scores.orEmpty().size < it } ?: true
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconButton(enabled = ready && last != null, onClick = { last?.let { edit { history.undo(dao, it) } } }) {
                Icon(painterResource(R.drawable.ic_undo), stringResource(R.string.target_undo))
            }
            IconButton(enabled = ready && marks != null && scores != null && redo != null &&
                redo.previousMarkId == last?.id && (redo.removedResult == null || roomForResult),
                onClick = { redo?.let { edit { history.redo(dao, it) } } }) {
                Icon(painterResource(R.drawable.ic_undo), stringResource(R.string.target_redo), Modifier.scale(-1f, 1f))
            }
        }
        val sum = remember(scores) { scores?.sumOf { it.value.toBigDecimal() } }
        val average = sum?.averageScore(scores.orEmpty().size)
        val runningTotal = sum?.let { previousSum?.add(it) }
        val sumText = stringResource(R.string.target_sum, sum?.displayValue() ?: "—")
        val averageText = stringResource(R.string.target_average, average?.displayValue() ?: "—")
        val style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum")
        Column(Modifier.widthIn(max = 360.dp).fillMaxWidth().padding(horizontal = 16.dp)) {
            Text(sumText, Modifier.fillMaxWidth(), style = style)
            Text(averageText, Modifier.fillMaxWidth(), style = style)
            Text(stringResource(R.string.target_running_total, runningTotal?.displayValue() ?: "—"),
                Modifier.fillMaxWidth(), style = style)
            if (scoresWithoutDirection.isNotEmpty()) Text(stringResource(R.string.voice_unplaced_scores),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
