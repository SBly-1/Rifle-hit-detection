package journal.training

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.snapping.rememberSnapFlingBehavior
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import java.time.LocalTime
import kotlin.math.abs
import kotlinx.coroutines.launch

// Start well inside the repeated sequence so both wheels can wrap in either direction.
private const val wheelCycles = 10_001

private fun LazyListState.centerIndex(): Int {
    val layout = layoutInfo
    val center = (layout.viewportStartOffset + layout.viewportEndOffset) / 2
    return layout.visibleItemsInfo.minByOrNull { abs(it.offset + it.size / 2 - center) }?.index
        ?: firstVisibleItemIndex
}

@Composable
internal fun TrainingTimeDialog(initial: LocalTime, onDismiss: () -> Unit, onConfirm: (LocalTime) -> Unit) {
    val hours = rememberLazyListState(wheelCycles / 2 * 24 + initial.hour)
    val minutes = rememberLazyListState(wheelCycles / 2 * 60 + initial.minute)
    Dialog(onDismissRequest = onDismiss) {
        val shape = MaterialTheme.shapes.extraLarge
        Surface(modifier = Modifier.widthIn(max = 360.dp).fillMaxWidth().journalGlass(shape),
            shape = shape, color = Color.Transparent, contentColor = MaterialTheme.colorScheme.onSurface) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(R.string.training_clock_title), Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleLarge)
                BoxWithConstraints(Modifier.weight(1f, fill = false)) {
                    val density = LocalDensity.current
                    val rowHeight = with(density) { maxOf(48.dp, MaterialTheme.typography.displaySmall.lineHeight.toDp()) }
                    val labelHeight = with(density) { MaterialTheme.typography.labelLarge.lineHeight.toDp() }
                    val rows = when {
                        maxHeight >= rowHeight * 5 + labelHeight -> 5
                        maxHeight >= rowHeight * 3 + labelHeight -> 3
                        else -> 1
                    }
                    Row(Modifier.fillMaxWidth()) {
                        TimeWheel(hours, 24, stringResource(R.string.training_clock_hours), rowHeight, rows, Modifier.weight(1f))
                        TimeWheel(minutes, 60, stringResource(R.string.training_clock_minutes), rowHeight, rows, Modifier.weight(1f))
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    val dark = isSystemInDarkTheme()
                    val palette = MaterialTheme.colorScheme
                    FilledTonalButton(onClick = onDismiss, modifier = Modifier.weight(1f), shape = MaterialTheme.shapes.medium,
                        colors = if (dark) ButtonDefaults.filledTonalButtonColors() else ButtonDefaults.filledTonalButtonColors(
                            containerColor = Color.Transparent, contentColor = palette.onSurfaceVariant),
                        border = if (dark) null else BorderStroke(1.dp, palette.outline.copy(alpha = 0.45f))) {
                        Text(stringResource(android.R.string.cancel))
                    }
                    Button(onClick = { onConfirm(LocalTime.of(hours.centerIndex() % 24, minutes.centerIndex() % 60)) },
                        modifier = Modifier.weight(1f), shape = MaterialTheme.shapes.medium,
                        colors = if (dark) ButtonDefaults.buttonColors() else ButtonDefaults.buttonColors(
                            containerColor = lerp(palette.surfaceBright, palette.primary, 0.18f),
                            contentColor = palette.onSurface)) {
                        Text(stringResource(R.string.training_clock_done))
                    }
                }
            }
        }
    }
}

@Composable
private fun TimeWheel(
    state: LazyListState, count: Int, label: String, rowHeight: Dp, rows: Int, modifier: Modifier,
) {
    val scope = rememberCoroutineScope()
    val center by remember(state) { derivedStateOf { state.centerIndex() } }
    val colors = MaterialTheme.colorScheme
    Column(modifier, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
        LazyColumn(state = state, flingBehavior = rememberSnapFlingBehavior(state),
            modifier = Modifier.fillMaxWidth().height(rowHeight * rows).semantics { contentDescription = label },
            contentPadding = PaddingValues(vertical = rowHeight * (rows / 2))) {
            items(wheelCycles * count) { index ->
                val distance = abs(index - center)
                val digits = (index % count).toString().padStart(2, '0')
                Box(Modifier.fillMaxWidth().height(rowHeight)
                    .selectable(selected = distance == 0, role = Role.RadioButton, onClick = {
                        scope.launch { state.animateScrollToItem(index) }
                    }).semantics { contentDescription = "$label $digits" }, contentAlignment = Alignment.Center) {
                    Text(digits, style = if (distance == 0) MaterialTheme.typography.displaySmall else MaterialTheme.typography.headlineMedium.copy(
                        fontFamily = MaterialTheme.typography.bodyLarge.fontFamily, fontWeight = MaterialTheme.typography.bodyLarge.fontWeight),
                        maxLines = 1, color = when (distance) {
                            0 -> colors.onSurface
                            1 -> colors.onSurfaceVariant.copy(alpha = 0.75f)
                            else -> colors.onSurfaceVariant.copy(alpha = 0.48f)
                        })
                }
            }
        }
    }
}
