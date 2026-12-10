package journal.training

import android.database.sqlite.SQLiteException
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun MarkEditorDialog(
    dao: JournalDao, seriesId: String, file: File?,
    page: MarkPage = if (file == null) MarkPage.Sheet else MarkPage.Photo,
    onClose: () -> Unit,
) {
    MarkEditor(dao, seriesId, page, file, onClose = onClose)
}

@Composable
internal fun MarkEditor(
    dao: JournalDao, seriesId: String, page: MarkPage, file: File?,
    modifier: Modifier = Modifier, embedded: Boolean = false, onExpand: () -> Unit = {},
    onInputUsed: () -> Unit = {}, onDone: (() -> Unit)? = null, onClose: () -> Unit,
) {
    val marks by remember(dao, seriesId, page) { dao.observeMarks(seriesId, page) }.collectAsState(initial = null)
    val scores by remember(dao, seriesId) { dao.observeResults(seriesId) }.collectAsState(initial = null)
    val undo by remember(dao, seriesId, page) { dao.observeMarkUndo(seriesId, page) }.collectAsState(initial = null)
    val rows = marks.orEmpty()
    var selectedId by rememberSaveable(seriesId, page) { mutableStateOf<String?>(null) }
    val selected = rows.find { it.id == selectedId }
    var sliderPreview by remember(selected) { mutableStateOf<Offset?>(null) }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }

    fun write(change: suspend () -> Unit) {
        if (busy) return
        busy = true
        failed = false
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                // The user can switch from the inline sheet while a Room write is in flight.
                withContext(NonCancellable) { change() }
            } catch (_: SQLiteException) {
                failed = true
            } finally {
                busy = false
            }
        }
    }

    fun move(id: String, x: Double, y: Double) = write {
        dao.moveMark(seriesId, page, id, x, y)
        onInputUsed()
    }

    val overlay: @Composable (PhotoFrame, Boolean) -> Unit = { frame, editing ->
        MarkOverlay(
            frame = frame, rows = rows, selectedId = selected?.id,
            sliderPreview = sliderPreview.takeIf { editing },
            editable = editing && !busy && marks != null && sliderPreview == null,
            scrollOnEmptyDrag = embedded,
            onSelect = { selectedId = it },
            onAdd = { point -> write {
                selectedId = dao.addMark(seriesId, page, point.x.toDouble(), point.y.toDouble())
                onInputUsed()
            } },
            onMove = { id, point -> selectedId = id; move(id, point.x.toDouble(), point.y.toDouble()) },
        )
    }
    val controls: @Composable (Boolean) -> Unit = { editing ->
        scores?.let { values ->
            if (marks != null) Text(
                stringResource(R.string.mark_page_counts, rows.size, values.size),
                style = MaterialTheme.typography.labelLarge,
            )
        }
        if (editing) {
            var menuOpen by remember { mutableStateOf(false) }
            val selectedState = stringResource(R.string.journal_selected)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box {
                    TextButton(enabled = rows.isNotEmpty(), onClick = { menuOpen = true }, modifier = Modifier.semantics {
                        if (selected != null) stateDescription = selectedState
                    }) {
                        if (selected != null) SelectedCheck()
                        Text(if (selected == null) stringResource(R.string.mark_count, rows.size)
                            else stringResource(R.string.mark_number, rows.indexOf(selected) + 1))
                    }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        rows.forEachIndexed { index, row ->
                            DropdownMenuItem(text = { Text(stringResource(R.string.mark_number, index + 1)) },
                                modifier = Modifier.semantics { this.selected = row.id == selectedId },
                                onClick = { selectedId = row.id; menuOpen = false })
                        }
                    }
                }
                TextButton(enabled = selected != null && !busy, onClick = {
                    selected?.let { row -> write {
                        dao.deleteMark(seriesId, page, row.id)
                        selectedId = null
                    } }
                }) { Text(stringResource(R.string.mark_delete)) }
                TextButton(enabled = undo != null && !busy, onClick = {
                    undo?.let { action -> write { selectedId = dao.undoMark(seriesId, page, action.operationId) } }
                }) { Text(stringResource(R.string.mark_undo)) }
            }
            selected?.let { row ->
                scores?.let { values ->
                    MarkScoreEditor(row, values, !busy, failed) { choice, close ->
                        write {
                            if (dao.confirmMarkScore(seriesId, page, row.id, choice)) close() else failed = true
                        }
                    }
                }
                MarkPositionControls(
                    mark = row, enabled = !busy,
                    onPreview = { sliderPreview = it },
                    onMove = { x, y -> move(row.id, x, y) },
                )
            }
            if (!embedded) {
                TextButton(onClick = onClose, enabled = !busy && marks != null && scores != null) {
                    Text(stringResource(R.string.confirm_mark_page))
                }
            }
        }
        if (failed) Text(stringResource(R.string.mark_write_error), color = MaterialTheme.colorScheme.error)
    }
    if (embedded) {
        Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(R.string.sheet_first_entry), style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            InlineSheet(overlay)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedButton(onClick = onExpand, enabled = !busy) { Text(stringResource(R.string.sheet_open)) }
                if (onDone != null) {
                    TextButton(onClick = onDone, enabled = !busy && marks != null && scores != null) {
                        Text(stringResource(R.string.confirm_mark_page))
                    }
                }
            }
            controls(true)
        }
    } else {
        PhotoEditorDialog(file = file, onClose = { if (!busy) onClose() },
            fallbackToSheet = file != null && page == MarkPage.Sheet, overlay = overlay, controls = controls)
    }
}

private fun MarkRow.point() = Offset(x.toFloat(), y.toFloat())

internal fun nearestMark(frame: PhotoFrame, rows: List<MarkRow>, point: Offset, radius: Float): MarkRow? {
    val nearest = rows.minByOrNull { (frame.toScreen(it.point()) - point).getDistanceSquared() } ?: return null
    return nearest.takeIf { (frame.toScreen(it.point()) - point).getDistanceSquared() <= radius * radius }
}

@Composable
private fun MarkOverlay(
    frame: PhotoFrame,
    rows: List<MarkRow>,
    selectedId: String?,
    sliderPreview: Offset?,
    editable: Boolean,
    scrollOnEmptyDrag: Boolean,
    onSelect: (String) -> Unit,
    onAdd: (Offset) -> Unit,
    onMove: (String, Offset) -> Unit,
) {
    val currentRows by rememberUpdatedState(rows)
    val select by rememberUpdatedState(onSelect)
    val add by rememberUpdatedState(onAdd)
    val move by rememberUpdatedState(onMove)
    var preview by remember(frame, editable) { mutableStateOf<Pair<String, Offset>?>(null) }
    val gestures = if (!editable) Modifier else Modifier.pointerInput(frame, scrollOnEmptyDrag) {
        awaitEachGesture {
            val down = awaitFirstDown()
            if (frame.toSheet(down.position) == null) return@awaitEachGesture
            val hit = nearestMark(frame, currentRows, down.position, 24.dp.toPx())
            val reserveForScroll = scrollOnEmptyDrag && hit == null
            if (!reserveForScroll) down.consume()
            var dragged = false
            try {
                do {
                    val event = awaitPointerEvent()
                    if (event.changes.size != 1) break
                    val touch = event.changes.single()
                    if (touch.isConsumed || touch.id != down.id) break
                    val delta = touch.position - down.position
                    if (delta.getDistance() >= viewConfiguration.touchSlop) dragged = true
                    if (!touch.pressed) {
                        if (dragged && hit != null) {
                            val end = frame.clampToSheet(frame.toScreen(hit.point()) + delta)
                            move(hit.id, end)
                        } else if (!dragged && hit != null) {
                            select(hit.id)
                        } else if (!dragged) {
                            frame.toSheet(touch.position)?.let(add)
                        }
                    } else if (dragged && hit != null) {
                        preview = hit.id to frame.clampToSheet(frame.toScreen(hit.point()) + delta)
                    }
                    if (!reserveForScroll || !touch.pressed && !dragged) touch.consume()
                } while (touch.pressed)
            } finally {
                preview = null
            }
        }
    }
    Canvas(Modifier.fillMaxSize().then(gestures)) {
        clipRect(frame.left, frame.top, frame.left + frame.width, frame.top + frame.height) {
            rows.forEach { row ->
                val moving = preview?.takeIf { it.first == row.id }
                val adjusted = sliderPreview.takeIf { row.id == selectedId }
                val center = frame.toScreen(moving?.second ?: adjusted ?: row.point())
                val active = row.id == selectedId || moving != null
                val radius = if (active) 9.dp.toPx() else 6.dp.toPx()
                drawCircle(Color.Black, radius + 1.dp.toPx(), center)
                drawCircle(if (active) Color(0xFFFFB74D) else Color(0xFF61D8C6), radius, center)
                drawCircle(Color.White, radius, center, style = Stroke(width = 1.5.dp.toPx()))
                if (active) {
                    drawCircle(Color.Black, radius + 4.dp.toPx(), center, style = Stroke(width = 2.dp.toPx()))
                }
            }
        }
    }
}
