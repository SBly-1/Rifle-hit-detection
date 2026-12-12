package journal.training

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.roundToInt

/** The square is a cropped view of the paper. Ring proportions match config/target_10m_air_rifle.json. */
internal object AirRifleTarget {
    private const val viewWidthMm = 52.0
    private const val pelletRadiusMm = 2.25
    val pelletRadiusFraction = (pelletRadiusMm / viewWidthMm).toFloat()
    private fun diameter(ring: Int) = 0.5 + (10 - ring) * 5.0
    fun radius(ring: Int): Float = (diameter(ring) / (2 * viewWidthMm)).toFloat()

    fun scoreMarkerRadius(score: Int): Double = when (score) {
        0 -> 0.49
        10 -> 0.02
        else -> (radius(score) + radius(score + 1)) / 2.0 + pelletRadiusFraction
    }

    fun score(x: Double, y: Double): Int {
        val distance = hypot(x - 0.5, y - 0.5) * viewWidthMm
        return (10 downTo 1).firstOrNull { distance <= diameter(it) / 2 + pelletRadiusMm + 1e-9 } ?: 0
    }

    fun groupCenter(points: List<Pair<Double, Double>>): Pair<Double, Double>? {
        val boundary = groupBoundary(points)
        if (boundary.isEmpty()) return null
        if (boundary.size == 1) return boundary.first()

        var twiceArea = 0.0
        var cx = 0.0
        var cy = 0.0
        for (i in boundary.indices) {
            val a = boundary[i]
            val b = boundary[(i + 1) % boundary.size]
            val cross = a.first * b.second - b.first * a.second
            twiceArea += cross
            cx += (a.first + b.first) * cross
            cy += (a.second + b.second) * cross
        }
        if (kotlin.math.abs(twiceArea) < 1e-12) {
            return boundary.fold(0.0 to 0.0) { sum, point ->
                sum.first + point.first / boundary.size to sum.second + point.second / boundary.size
            }
        }
        cx /= 3.0 * twiceArea
        cy /= 3.0 * twiceArea
        return cx to cy
    }

    fun groupBoundary(points: List<Pair<Double, Double>>): List<Pair<Double, Double>> {
        if (points.isEmpty()) return emptyList()
        val expanded = points.flatMap { (x, y) ->
            (0 until 24).map { index ->
                val angle = index * 2.0 * Math.PI / 24.0
                (x + pelletRadiusFraction * kotlin.math.cos(angle)) to
                    (y + pelletRadiusFraction * kotlin.math.sin(angle))
            }
        }.distinct()
        val sorted = expanded.sortedWith(compareBy<Pair<Double, Double>> { it.first }.thenBy { it.second })
        val lower = mutableListOf<Pair<Double, Double>>()
        for (point in sorted) {
            while (lower.size >= 2 && cross(lower[lower.size - 2], lower.last(), point) <= 0.0) lower.removeAt(lower.lastIndex)
            lower.add(point)
        }
        val upper = mutableListOf<Pair<Double, Double>>()
        for (point in sorted.asReversed()) {
            while (upper.size >= 2 && cross(upper[upper.size - 2], upper.last(), point) <= 0.0) upper.removeAt(upper.lastIndex)
            upper.add(point)
        }
        lower.removeAt(lower.lastIndex)
        upper.removeAt(upper.lastIndex)
        return lower + upper
    }

    fun groupAreaMm2(points: List<Pair<Double, Double>>): Double {
        val boundary = groupBoundary(points)
        if (boundary.isEmpty()) return 0.0
        var twiceArea = 0.0
        for (i in boundary.indices) {
            val a = boundary[i]
            val b = boundary[(i + 1) % boundary.size]
            twiceArea += a.first * b.second - b.first * a.second
        }
        return kotlin.math.abs(twiceArea) / 2.0 * viewWidthMm * viewWidthMm
    }

    private fun cross(a: Pair<Double, Double>, b: Pair<Double, Double>, c: Pair<Double, Double>): Double =
        (b.first - a.first) * (c.second - a.second) -
            (b.second - a.second) * (c.first - a.first)
}

private const val touchZoom = 1.75f
private val targetInk = Color(0xFF302C28)
private val markColor = Color(0xFFCC532F)

@Composable
internal fun TargetHotspotBoard(hotspot: TrainingHotspot?, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val shape = MaterialTheme.shapes.medium
    val targetPaper = if (isSystemInDarkTheme()) Color(0xFFB7A99A) else Color(0xFFF4EBDF)
    val description = stringResource(if (hotspot == null) R.string.target_board else R.string.target_hotspot)
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val side = minOf(maxWidth, 360.dp)
        val sidePx = with(density) { side.toPx() }
        val labelSize = with(density) { (sidePx * .032f).toSp() }
        val labels = remember(measurer, labelSize) {
            (1..8).map { measurer.measure(it.toString(), TextStyle(fontSize = labelSize)) }
        }
        Canvas(
            Modifier.size(side).clip(shape).border(1.dp, MaterialTheme.colorScheme.outline, shape)
                .semantics { contentDescription = description },
        ) {
            drawRect(targetPaper)
            drawTarget(size.width, emptyList(), emptyList(), null, targetPaper, labels)
            if (hotspot == null) return@Canvas
            val center = Offset(hotspot.x.toFloat() * size.width, hotspot.y.toFloat() * size.height)
            val radius = size.width * AirRifleTarget.pelletRadiusFraction * 3f
            val alpha = hotspot.intensity.coerceIn(.35f, .82f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(markColor.copy(alpha = alpha), markColor.copy(alpha = alpha * .65f), markColor.copy(alpha = 0f)),
                    center = center,
                    radius = radius,
                ),
                radius = radius,
                center = center,
            )
        }
    }
}

// Size the centered square so that its margins also fit the preview at every edge.
internal class TargetViewport(width: Int, height: Int, clearance: Float, sideInset: Float) {
    companion object {
        val maxClearance = 18.dp
        private val zoomedRadiusFraction = AirRifleTarget.pelletRadiusFraction * touchZoom
        private val previewHeightFactor = 1f + 4f * zoomedRadiusFraction
        private val verticalAllowance = (maxClearance + 1.dp) * 2

        fun maxSheetHeight(height: Dp) = (height - verticalAllowance) / previewHeightFactor
        fun heightForSheet(side: Dp) = side * previewHeightFactor + verticalAllowance
    }

    private val rightShift = clearance * .3f
    // At the right edge the margin must fit the shift and one radius. At the top
    // it must fit the finger clearance and the entire diameter. Allow a pixel for rounding.
    private val side = floor(minOf(
        width - 2f * sideInset,
        (width - 2f * (rightShift + 1f)) / (1f + 2f * zoomedRadiusFraction),
        (height - 2f * (clearance + 1f)) / previewHeightFactor,
    )).coerceAtLeast(0f)
    private val previewRadius = side * zoomedRadiusFraction
    private val offset = Offset(rightShift, -(previewRadius + minOf(clearance, previewRadius * .6f)))
    private val left = ((width - side) / 2).roundToInt()
    private val top = ((height - side) / 2).roundToInt()
    val sheet = PhotoFrame(left.toFloat(), top.toFloat(), side, side)

    fun zoomedOrigin(point: Offset) = sheet.toScreen(point) + offset - point * (side * touchZoom)
}

@Composable
internal fun AirRifleTargetBoard(
    marks: List<MarkRow>, enabled: Boolean, onPlace: (Offset) -> Unit, modifier: Modifier = Modifier,
    sideInset: Dp = 0.dp, scoresWithoutDirection: List<Int> = emptyList(), groupCenter: Offset? = null,
) {
    val place by rememberUpdatedState(onPlace)
    val description = stringResource(R.string.target_board)
    val targetPaper = if (isSystemInDarkTheme()) Color(0xFFB7A99A) else Color(0xFFF4EBDF)
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val shape = MaterialTheme.shapes.medium
    BoxWithConstraints(modifier) {
        val width = constraints.maxWidth
        val height = constraints.maxHeight
        val clearance = minOf(with(density) { TargetViewport.maxClearance.toPx() }, minOf(width, height) * .05f)
        val inset = with(density) { sideInset.toPx() }
        val viewport = remember(width, height, clearance, inset) { TargetViewport(width, height, clearance, inset) }
        val side = viewport.sheet.width
        if (side <= 0f) return@BoxWithConstraints
        var touch by remember(viewport) { mutableStateOf<Offset?>(null) }
        val labelSize = with(density) { (side * .032f).toSp() }
        val labels = remember(measurer, labelSize) {
            (1..8).map { measurer.measure(it.toString(), TextStyle(fontSize = labelSize)) }
        }

        Canvas(Modifier.align(Alignment.Center)
            .size(with(density) { side.toDp() })
            .semantics { contentDescription = description }
            .pointerInput(enabled, viewport) {
                if (!enabled) return@pointerInput
                val localSheet = PhotoFrame(0f, 0f, side, side)
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val start = localSheet.toSheet(down.position) ?: return@awaitEachGesture
                    down.consume()
                    touch = start
                    try {
                        do {
                            val change = awaitPointerEvent().changes.singleOrNull() ?: break
                            if (change.id != down.id || change.isConsumed) break
                            val point = localSheet.toSheet(change.position)
                            touch = point
                            change.consume()
                            if (!change.pressed && point != null) place(point)
                        } while (change.pressed)
                    } finally {
                        touch = null
                    }
                }
            }.clip(shape).border(1.dp, MaterialTheme.colorScheme.outline, shape)) {
            drawRect(targetPaper)
            drawTarget(side, marks, scoresWithoutDirection, null, targetPaper, labels, groupCenter)
        }
        // This layer draws outside the touchable square and never intercepts the drag.
        Canvas(Modifier.matchParentSize().clip(shape)) {
            val point = touch ?: return@Canvas
            drawRect(targetPaper)
            val origin = viewport.zoomedOrigin(point)
            withTransform({
                translate(origin.x, origin.y)
                scale(touchZoom, touchZoom, pivot = Offset.Zero)
            }) { drawTarget(side, marks, scoresWithoutDirection, point, targetPaper, labels, groupCenter) }
        }
    }
}

private fun DrawScope.drawTarget(
    side: Float, marks: List<MarkRow>, scoresWithoutDirection: List<Int>, preview: Offset?,
    targetPaper: Color, labels: List<TextLayoutResult>, groupCenter: Offset? = null,
) {
    val middle = Offset(side / 2, side / 2)
    drawCircle(targetInk, side * AirRifleTarget.radius(4), middle)
    for (ring in 1..10) {
        val ink = if (ring > 4) targetPaper else targetInk
        val radius = side * AirRifleTarget.radius(ring)
        if (ring == 10) drawCircle(targetPaper, radius, middle)
        else drawCircle(ink, radius, middle, style = Stroke(width = side * .002f))
    }
    for ((index, label) in labels.withIndex()) {
        val ring = index + 1
        val distance = side * (AirRifleTarget.radius(ring) + AirRifleTarget.radius(ring + 1)) / 2
        val ink = if (ring >= 4) targetPaper else targetInk
        val half = Offset(label.size.width / 2f, label.size.height / 2f)
        for (axis in labelDirections) drawText(label, color = ink, topLeft = middle + axis * distance - half)
    }
    val markRadius = side * AirRifleTarget.pelletRadiusFraction
    for (score in scoresWithoutDirection) {
        val distance = if (score == 10) 0f else AirRifleTarget.scoreMarkerRadius(score).toFloat() * side
        val point = middle - Offset(0f, distance)
        drawCircle(targetPaper, markRadius, point, style = Stroke(side * .008f))
        drawCircle(markColor, markRadius, point, style = Stroke(side * .004f))
    }
    for (mark in marks) {
        val point = Offset(mark.x.toFloat(), mark.y.toFloat()) * side
        drawCircle(targetInk, markRadius, point)
        drawCircle(targetPaper, markRadius - side * .002f, point)
        drawCircle(markColor, markRadius - side * .006f, point)
    }
    if (groupCenter != null && marks.isNotEmpty()) {
        val point = groupCenter * side
        val boundary = AirRifleTarget.groupBoundary(marks.map { it.x to it.y })
        if (boundary.size >= 3) {
            val path = Path()
            boundary.forEachIndexed { index, (x, y) ->
                val boundaryPoint = Offset(x.toFloat(), y.toFloat()) * side
                if (index == 0) path.moveTo(boundaryPoint.x, boundaryPoint.y)
                else path.lineTo(boundaryPoint.x, boundaryPoint.y)
            }
            path.close()
            drawPath(path, markColor.copy(alpha = .22f))
            drawPath(path, markColor.copy(alpha = .8f), style = Stroke(side * .004f))
        }
        val cross = side * .018f
        drawLine(targetPaper, Offset(point.x - cross, point.y), Offset(point.x + cross, point.y),
            side * .012f)
        drawLine(targetPaper, Offset(point.x, point.y - cross), Offset(point.x, point.y + cross),
            side * .012f)
        drawLine(markColor, Offset(point.x - cross, point.y), Offset(point.x + cross, point.y),
            side * .004f)
        drawLine(markColor, Offset(point.x, point.y - cross), Offset(point.x, point.y + cross),
            side * .004f)
    }
    if (preview != null) {
        val point = preview * side
        val border = side * .004f
        drawCircle(targetPaper, markRadius - border / 2, point, style = Stroke(border))
        drawCircle(markColor, markRadius - border * 1.5f, point, style = Stroke(border))
        drawCircle(markColor, side * .0035f, point)
    }
}

private val labelDirections = listOf(Offset(-1f, 0f), Offset(1f, 0f), Offset(0f, -1f), Offset(0f, 1f))
