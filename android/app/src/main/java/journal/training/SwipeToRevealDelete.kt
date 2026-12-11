package journal.training

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.foundation.gestures.DraggableAnchors
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.anchoredDraggable
import androidx.compose.foundation.gestures.animateTo
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@Composable
internal fun SwipeToRevealDelete(
    modifier: Modifier, closeRevealedRows: MutableList<() -> Unit>, onOpen: () -> Unit, onDelete: () -> Unit,
    content: @Composable (Modifier, Shape, onClick: () -> Unit) -> Unit,
) {
    val label = stringResource(R.string.delete_training_confirm)
    val reveal = stringResource(R.string.show_training_delete)
    val textStyle = MaterialTheme.typography.labelLarge
    val labelWidth = rememberTextMeasurer().measure(label, textStyle).size.width
    val density = LocalDensity.current
    val width = with(density) { maxOf(80.dp, labelWidth.toDp() + 24.dp) }
    val widthPx = with(density) { width.toPx() }
    val state = remember(widthPx) {
        AnchoredDraggableState(false, DraggableAnchors {
            false at 0f
            true at -widthPx
        })
    }
    val scope = rememberCoroutineScope()
    val exposed by remember(state) { derivedStateOf { state.requireOffset() < 0f } }
    fun close() {
        scope.launch { state.animateTo(false) }
    }
    if (exposed) DisposableEffect(closeRevealedRows, state) {
        val dismiss = { close() }
        closeRevealedRows.add(dismiss)
        onDispose { closeRevealedRows.remove(dismiss) }
    }
    val outline = RoundedCornerShape(18.dp)
    Box(modifier.fillMaxWidth().clip(outline)
        .background(if (exposed) MaterialTheme.colorScheme.errorContainer else Color.Transparent)
        .anchoredDraggable(state, reverseDirection = false, orientation = Orientation.Horizontal)) {
        if (exposed) {
            Box(Modifier.matchParentSize(), contentAlignment = AbsoluteAlignment.CenterRight) {
                Surface(Modifier.width(width).fillMaxHeight(), color = MaterialTheme.colorScheme.errorContainer,
                    contentColor = MaterialTheme.colorScheme.onErrorContainer) {
                    Column(Modifier.clickable(enabled = state.settledValue, role = Role.Button, onClick = onDelete),
                        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(painterResource(R.drawable.ic_history_delete), null, Modifier.size(22.dp))
                        Text(label, style = textStyle)
                    }
                }
            }
        }
        val card = Modifier.absoluteOffset { IntOffset(state.requireOffset().roundToInt(), 0) }.semantics {
            if (!state.settledValue) customActions = listOf(CustomAccessibilityAction(reveal) {
                scope.launch { state.animateTo(true) }
                true
            })
        }
        content(card, if (exposed) RectangleShape else outline) {
            if (exposed) close() else onOpen()
        }
    }
}
