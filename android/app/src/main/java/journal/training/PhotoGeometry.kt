package journal.training

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.unit.IntSize
import kotlin.math.min

/** Bounds of the visible sheet in viewport pixels, including parts outside the viewport. */
internal data class PhotoFrame(val left: Float, val top: Float, val width: Float, val height: Float) {
    fun toScreen(normalized: Offset) =
        Offset(left + normalized.x * width, top + normalized.y * height)

    fun toSheet(screen: Offset): Offset? {
        val point = relativeToSheet(screen)
        return point.takeIf { it.x in 0f..1f && it.y in 0f..1f }
    }

    fun clampToSheet(screen: Offset): Offset {
        val point = relativeToSheet(screen)
        return Offset(point.x.coerceIn(0f, 1f), point.y.coerceIn(0f, 1f))
    }

    internal fun relativeToSheet(screen: Offset) = Offset((screen.x - left) / width, (screen.y - top) / height)
}

internal data class PhotoView(val zoom: Float = 1f, val center: Offset = Offset(.5f, .5f)) {
    fun frame(source: IntSize, viewport: IntSize): PhotoFrame {
        val scale = min(viewport.width.toFloat() / source.width, viewport.height.toFloat() / source.height) * zoom
        val w = source.width * scale
        val h = source.height * scale
        fun origin(pixels: Int, extent: Float, focus: Float): Float =
            if (extent <= pixels) (pixels - extent) / 2f
            else (pixels / 2f - focus * extent).coerceIn(pixels - extent, 0f)
        return PhotoFrame(origin(viewport.width, w, center.x), origin(viewport.height, h, center.y), w, h)
    }

    fun transform(source: IntSize, viewport: IntSize, anchor: Offset, pan: Offset, scale: Float): PhotoView {
        val focus = frame(source, viewport).relativeToSheet(anchor)
        val newZoom = (zoom * scale).coerceIn(1f, MAX_ZOOM)
        val size = PhotoView(newZoom).frame(source, viewport)
        val viewportCenter = Offset(viewport.width / 2f, viewport.height / 2f)
        val delta = viewportCenter - (anchor + pan)
        val next = PhotoView(newZoom, Offset(focus.x + delta.x / size.width, focus.y + delta.y / size.height))
        // Store the actual center after clamping so reversing a swipe starts moving immediately.
        return next.copy(center = next.frame(source, viewport).relativeToSheet(viewportCenter))
    }

    companion object { const val MAX_ZOOM = 8f }
}
