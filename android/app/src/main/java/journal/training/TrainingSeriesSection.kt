package journal.training

import android.database.sqlite.SQLiteException
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.lerp
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@Composable
internal fun TrainingSeriesScreen(
    dao: JournalDao, card: TrainingRow, modifier: Modifier, onEditDetails: () -> Unit, onJournal: () -> Unit,
) {
    val context = LocalContext.current
    val drafts = remember(context) { TrainingDraftStore(context) }
    val rows by remember(dao, card.id) { dao.observeSeries(card.id) }.collectAsState(initial = null)
    val all = rows ?: return
    val planned = card.plannedSeries
    val series = remember(all, planned) { if (planned == null) all else all.filter { it.position < planned } }
    var initFailed by remember(card.id) { mutableStateOf(false) }
    var attempt by remember(card.id) { mutableIntStateOf(0) }
    LaunchedEffect(dao, card.id, attempt) {
        // Older journal entries may predate automatic series creation.
        if (series.isEmpty() || (planned != null && series.size < planned)) {
            try {
                dao.ensureTrainingSeries(card)
                initFailed = false
            } catch (_: SQLiteException) { initFailed = true }
        }
    }
    var selectedId by remember(card.id) { mutableStateOf(drafts.seriesValue(card.id, "active")) }
    val index = series.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)
    val current = series.getOrNull(index)
    fun select(id: String) {
        selectedId = id
        drafts.setActiveSeries(card.id, id)
    }

    val strip = rememberLazyListState(initialFirstVisibleItemIndex = index)
    var addedId by remember(card.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(current?.id) {
        if (current == null) return@LaunchedEffect
        val revealIndex = if (current.id == addedId) series.size else index
        addedId = null
        val layout = strip.layoutInfo
        if (layout.visibleItemsInfo.none {
            it.index == revealIndex && it.offset >= layout.viewportStartOffset && it.offset + it.size <= layout.viewportEndOffset
        }) strip.animateScrollToItem(revealIndex)
    }

    var adding by remember { mutableStateOf(false) }
    var addFailed by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val colors = MaterialTheme.colorScheme
    Column(modifier.padding(top = 28.dp, bottom = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = 860.dp).fillMaxWidth().padding(horizontal = 8.dp)) {
            val circleSlot = 52.dp
            LazyRow(Modifier.fillMaxWidth(), state = strip,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                itemsIndexed(series, key = { _, row -> row.id }) { i, row ->
                    val selected = i == index
                    val number = if (planned == null) i + 1 else row.position + 1
                    val label = stringResource(R.string.series_number, number)
                    Box(Modifier.animateItem(fadeInSpec = tween(180)).size(circleSlot)
                        .selectable(selected, role = Role.Tab, onClick = { select(row.id) })
                        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
                        val emphasis by animateFloatAsState(if (selected) 1f else 0f, tween(180), label = "seriesSelection")
                        val circle = Modifier.size(36.dp + 12.dp * emphasis)
                            .background(colors.primary.copy(alpha = emphasis), CircleShape)
                            .border(1.dp, lerp(colors.outlineVariant, colors.primary, emphasis), CircleShape)
                        Box(circle, contentAlignment = Alignment.Center) {
                            Text(number.toString(),
                                style = lerp(MaterialTheme.typography.labelLarge, MaterialTheme.typography.titleMedium, emphasis),
                                color = lerp(colors.onSurface, colors.onPrimary, emphasis))
                        }
                    }
                }
                if (planned == null) item(key = "add") {
                    IconButton(modifier = Modifier.animateItem(placementSpec = tween(200)).size(circleSlot), onClick = {
                        if (!adding) {
                            adding = true
                            addFailed = false
                            scope.launch {
                                try {
                                    val id = dao.addSeries(card.id, null)
                                    // Keep the previous selection until Room publishes the new circle.
                                    snapshotFlow { rows }.first { items -> items?.any { it.id == id } == true }
                                    addedId = id
                                    select(id)
                                }
                                catch (_: SQLiteException) { addFailed = true }
                                finally { adding = false }
                            }
                        }
                    }) {
                        Box(Modifier.size(36.dp).border(1.dp, colors.outlineVariant, CircleShape), contentAlignment = Alignment.Center) {
                            Icon(painterResource(R.drawable.ic_history_plus), stringResource(R.string.add_series), Modifier.size(18.dp))
                        }
                    }
                }
            }
            val ink = colors.onSurfaceVariant.copy(alpha = .65f)
            Canvas(Modifier.fillMaxWidth().height(12.dp).padding(horizontal = 4.dp)) {
                val shaft = minOf(size.width * .2f, 64.dp.toPx())
                val head = 5.dp.toPx()
                fun drawArrow(tip: Float, direction: Float) {
                    val point = Offset(tip, center.y)
                    fun line(dx: Float, dy: Float) = drawLine(ink, point,
                        Offset(tip + direction * dx, center.y + dy), 1.dp.toPx(), StrokeCap.Round)
                    line(shaft, 0f)
                    line(head, -head * .65f)
                    line(head, head * .65f)
                }
                drawArrow(1.dp.toPx(), 1f)
                drawArrow(size.width - 1.dp.toPx(), -1f)
            }

        }
        if (initFailed) {
            Text(stringResource(R.string.series_write_error), color = colors.error)
            TextButton(onClick = { attempt++ }) { Text(stringResource(R.string.photo_retry)) }
        }
        if (addFailed) Text(stringResource(R.string.series_write_error), color = colors.error)
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val paneHeight = maxHeight
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                horizontalAlignment = Alignment.CenterHorizontally) {
                if (current != null) key(current.id) {
                    SeriesTarget(dao, drafts, card, current.id,
                        Modifier.widthIn(max = 860.dp).fillMaxWidth().heightIn(max = paneHeight),
                        previous = { series.getOrNull(index - 1)?.let { select(it.id) } },
                        next = { series.getOrNull(index + 1)?.let { select(it.id) } },
                        hasPrevious = index > 0, hasNext = index < series.lastIndex)
                }
                Column(Modifier.widthIn(max = 360.dp).fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val buttonSize = Modifier.fillMaxWidth().heightIn(min = 50.dp)
                    val shape = MaterialTheme.shapes.medium
                    val labelStyle = MaterialTheme.typography.titleMedium
                    OutlinedButton(onClick = onEditDetails, modifier = buttonSize, shape = shape) {
                        Text(stringResource(R.string.edit_training_details), style = labelStyle, textAlign = TextAlign.Center)
                    }
                    Button(onClick = onJournal, modifier = buttonSize, shape = shape) {
                        Text(stringResource(R.string.return_to_journal), style = labelStyle, textAlign = TextAlign.Center)
                    }
                }
            }
        }
    }
}
