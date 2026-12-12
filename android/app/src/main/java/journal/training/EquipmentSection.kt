package journal.training

import android.content.SharedPreferences
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import java.util.UUID

@Composable
internal fun EquipmentSection(prefs: SharedPreferences, kind: EquipmentKind) {
    val store = remember(prefs, kind) { EquipmentCards(prefs, kind) }
    var cards by remember(store) { mutableStateOf(store.read()) }
    DisposableEffect(store) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == null || key == kind.cardsKey || key == kind.legacyKey) cards = store.read()
        }
        prefs.registerOnSharedPreferenceChangeListener(listener)
        cards = store.read()
        onDispose { prefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    var adding by rememberSaveable { mutableStateOf(false) }
    var editingId by rememberSaveable { mutableStateOf<String?>(null) }

    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
            Text(stringResource(kind.title), Modifier.padding(vertical = 6.dp).semantics { heading() },
                style = MaterialTheme.typography.titleLarge)
            EquipmentList(cards) { editingId = it.id }
            TextButton(onClick = { adding = true }) {
                Icon(painterResource(R.drawable.ic_history_plus), null, Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(kind.addLabel))
            }
        }
    }

    val existing = cards.firstOrNull { it.id == editingId }
    if (adding || existing != null) {
        fun close() {
            adding = false
            editingId = null
        }
        EquipmentEditor(kind, existing, onDismiss = ::close, onSave = {
            store.save(it, adding)
            close()
        }, onDelete = {
            if (existing != null) store.delete(existing.id)
            close()
        })
    }
}

private const val visibleEquipmentRows = 3

// Keep the remainder of an inner swipe or fling from moving the profile at either end of the list.
private object EquipmentScrollBoundary : NestedScrollConnection {
    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) =
        Offset(0f, available.y)

    override suspend fun onPostFling(consumed: Velocity, available: Velocity) = Velocity(0f, available.y)
}

private fun Modifier.equipmentScrollbar(
    state: LazyListState, rowHeight: Dp, count: Int, track: Color, thumb: Color,
) = drawWithContent {
    drawContent()
    val width = 4.dp.toPx()
    val x = if (layoutDirection == LayoutDirection.Ltr) size.width - width else 0f
    val radius = CornerRadius(width / 2)
    val thumbHeight = (size.height * visibleEquipmentRows / count).coerceAtLeast(18.dp.toPx()).coerceAtMost(size.height)
    val firstRow = state.firstVisibleItemIndex + state.firstVisibleItemScrollOffset / rowHeight.toPx()
    val fraction = (firstRow / (count - visibleEquipmentRows)).coerceIn(0f, 1f)
    drawRoundRect(track, Offset(x, 0f), Size(width, size.height), radius)
    drawRoundRect(thumb, Offset(x, fraction * (size.height - thumbHeight)), Size(width, thumbHeight), radius)
}

@Composable
private fun EquipmentList(cards: List<EquipmentCard>, onOpen: (EquipmentCard) -> Unit) {
    if (cards.isEmpty()) return
    val style = MaterialTheme.typography.bodyLarge
    val rowHeight = with(LocalDensity.current) {
        maxOf(48.dp, style.lineHeight.toDp() + 16.dp).roundToPx().toDp()
    }
    val scrollable = cards.size > visibleEquipmentRows
    val state = rememberLazyListState()
    val colors = MaterialTheme.colorScheme
    val listModifier = if (scrollable) {
        Modifier.nestedScroll(EquipmentScrollBoundary).equipmentScrollbar(
            state, rowHeight, cards.size,
            track = colors.outlineVariant.copy(alpha = 0.45f),
            thumb = colors.outline.copy(alpha = 0.72f),
        )
    } else Modifier
    LazyColumn(
        modifier = Modifier.fillMaxWidth().height(rowHeight * minOf(cards.size, visibleEquipmentRows)).then(listModifier),
        state = state,
        userScrollEnabled = scrollable,
    ) {
        items(cards, key = { it.id }) { card ->
            Box(Modifier.fillMaxWidth().height(rowHeight).clickable(role = Role.Button) { onOpen(card) }
                .padding(end = if (scrollable) 12.dp else 0.dp),
                contentAlignment = Alignment.CenterStart) {
                Text(card.name, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
                HorizontalDivider(Modifier.align(Alignment.BottomCenter), color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

@Composable
internal fun EquipmentEditor(
    kind: EquipmentKind, existing: EquipmentCard?, onDismiss: () -> Unit,
    onSave: (EquipmentCard) -> Unit, onDelete: (() -> Unit)? = null,
) {
    val id = rememberSaveable(existing?.id) { existing?.id ?: UUID.randomUUID().toString() }
    var draft by rememberSaveable(id) { mutableStateOf(HashMap(existing?.values.orEmpty())) }
    val shape = AlertDialogDefaults.shape
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.journalGlass(shape),
        shape = shape,
        containerColor = Color.Transparent,
        tonalElevation = 0.dp,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(if (existing == null) kind.addLabel else kind.cardLabel), Modifier.weight(1f))
                if (existing != null && onDelete != null) IconButton(onClick = onDelete) {
                    Icon(painterResource(R.drawable.ic_history_delete), stringResource(kind.deleteLabel),
                        tint = MaterialTheme.colorScheme.error)
                }
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (field in kind.fields) {
                    val notes = field == EquipmentField.Notes
                    OutlinedTextField(
                        value = draft[field].orEmpty(),
                        onValueChange = { value ->
                            draft = HashMap(draft).apply {
                                put(field, if (notes) value else value.replace('\n', ' ').replace('\r', ' '))
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(field.label)) },
                        singleLine = !notes, minLines = if (notes) 2 else 1,
                        keyboardOptions = KeyboardOptions(keyboardType = field.keyboard),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(enabled = !draft[EquipmentField.Name].isNullOrBlank(), onClick = {
                onSave(EquipmentCard(id, draft.mapValues { it.value.trim() }))
            }) { Text(stringResource(if (existing == null) R.string.profile_add else R.string.series_save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.series_cancel)) } },
    )
}
