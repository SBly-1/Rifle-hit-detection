package journal.training

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

private const val step = 0.005

internal enum class MarkAxis {
    X, Y;

    fun value(mark: MarkRow): Double = if (this == X) mark.x else mark.y

    fun at(mark: MarkRow, position: Double): MarkRow {
        val clamped = position.coerceIn(0.0, 1.0)
        return if (this == X) mark.copy(x = clamped) else mark.copy(y = clamped)
    }
}

@Composable
internal fun MarkPositionControls(
    mark: MarkRow,
    enabled: Boolean,
    onPreview: (Offset?) -> Unit,
    onMove: (Double, Double) -> Unit,
) {
    val preview by rememberUpdatedState(onPreview)
    DisposableEffect(mark.id) { onDispose { preview(null) } }
    key(mark.id) {
        for (axis in MarkAxis.entries) {
            PositionAxis(
                axis = axis.name, position = axis.value(mark), enabled = enabled,
                onPreview = { position ->
                    val point = position?.let { axis.at(mark, it) }
                    preview(point?.let { Offset(it.x.toFloat(), it.y.toFloat()) })
                },
                commit = { position ->
                    val point = axis.at(mark, position)
                    onMove(point.x, point.y)
                },
            )
        }
    }
}

@Composable
private fun PositionAxis(
    axis: String, position: Double, enabled: Boolean, onPreview: (Double?) -> Unit, commit: (Double) -> Unit,
) {
    var sliding by remember(position) { mutableStateOf<Double?>(null) }
    val shown = sliding ?: position
    val axisLabel = stringResource(R.string.mark_axis, axis)
    val decrease = stringResource(R.string.mark_step_minus, axis)
    val increase = stringResource(R.string.mark_step_plus, axis)
    Column {
        Text(stringResource(R.string.mark_axis_value, axis, shown * 100), style = MaterialTheme.typography.labelLarge)
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TextButton(
                enabled = enabled && position > 0.0,
                onClick = { commit((position - step).coerceAtLeast(0.0)) },
                contentPadding = PaddingValues(horizontal = 4.dp),
                modifier = Modifier.semantics { contentDescription = decrease },
            ) { Text("−") }
            val change: (Float) -> Unit = {
                sliding = it.toDouble()
                onPreview(sliding)
            }
            val finish: () -> Unit = {
                sliding?.let { if (it != position) commit(it) }
                sliding = null
                onPreview(null)
            }
            if (axis == "Y") {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    VerticalPositionSlider(shown.toFloat(), change, finish, enabled, axisLabel)
                }
            } else {
                Slider(
                    value = shown.toFloat(), onValueChange = change, onValueChangeFinished = finish,
                    enabled = enabled,
                    modifier = Modifier.weight(1f).semantics { contentDescription = axisLabel },
                )
            }
            TextButton(
                enabled = enabled && position < 1.0,
                onClick = { commit((position + step).coerceAtMost(1.0)) },
                contentPadding = PaddingValues(horizontal = 4.dp),
                modifier = Modifier.semantics { contentDescription = increase },
            ) { Text("+") }
        }
    }
}

/** Rotate the Material slider and its hit region together. Its logical start is the top edge. */
@Composable
private fun VerticalPositionSlider(
    value: Float, onChange: (Float) -> Unit, onFinish: () -> Unit, enabled: Boolean, label: String,
) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Layout(
            modifier = Modifier.width(48.dp).height(116.dp),
            content = {
                Slider(value = value, onValueChange = onChange, onValueChangeFinished = onFinish,
                    enabled = enabled, modifier = Modifier.semantics { contentDescription = label })
            },
        ) { measurables, bounds ->
            val slider = measurables.single().measure(Constraints.fixed(bounds.maxHeight, bounds.maxWidth))
            layout(bounds.maxWidth, bounds.maxHeight) {
                slider.placeWithLayer(0, 0) {
                    transformOrigin = TransformOrigin(0f, 0f)
                    rotationZ = 90f
                    translationX = bounds.maxWidth.toFloat()
                }
            }
        }
    }
}
