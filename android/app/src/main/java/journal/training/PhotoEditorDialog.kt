package journal.training

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val viewSaver = listSaver<PhotoView, Float>(
    save = { listOf(it.zoom, it.center.x, it.center.y) },
    restore = { PhotoView(it[0], Offset(it[1], it[2])) },
)

@Composable
internal fun PhotoEditorDialog(
    file: File?,
    onClose: () -> Unit,
    overlay: @Composable (PhotoFrame, Boolean) -> Unit = { _, _ -> },
    controls: @Composable (Boolean) -> Unit = {},
    fallbackToSheet: Boolean = false,
) {
    var editing by rememberSaveable(file?.path) { mutableStateOf(file == null || fallbackToSheet) }
    var view by rememberSaveable(file?.path, stateSaver = viewSaver) { mutableStateOf(PhotoView()) }
    var retry by remember { mutableIntStateOf(0) }
    var loading by remember(file, retry) { mutableStateOf(file != null) }
    val photo by produceState<DecodedPhoto?>(null, file, retry) {
        value = file?.let { withContext(Dispatchers.IO) { readPhotoOrNull(it, 2048) } }
        loading = false
    }
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    val squareSheet = file == null || fallbackToSheet
    val showSheet = file == null || (fallbackToSheet && !loading && photo == null)
    val source = when {
        loading -> null
        squareSheet -> IntSize(1, 1)
        else -> photo?.sourceSize
    }
    val enabled = source != null && viewport.width > 0 && viewport.height > 0
    fun zoomBy(factor: Float) {
        if (source != null && enabled) {
            val center = Offset(viewport.width / 2f, viewport.height / 2f)
            view = view.transform(source, viewport, center, Offset.Zero, factor)
        }
    }

    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(modifier = Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = onClose) { Text(stringResource(R.string.back_to_training_series)) }
                    FilterChip(selected = !editing, onClick = { editing = false },
                        label = { Text(stringResource(R.string.photo_view_mode)) })
                    FilterChip(selected = editing, onClick = { editing = true },
                        label = { Text(stringResource(R.string.photo_edit_mode)) })
                }
                ResponsivePhotoWorkspace(
                    viewport = { viewportModifier ->
                        val background = MaterialTheme.colorScheme.surfaceContainerHighest
                        val gesture = if (!editing && enabled) {
                            Modifier.pointerInput(source, viewport) {
                                detectTransformGestures { centroid, pan, scale, _ ->
                                    view = view.transform(source, viewport, centroid, pan, scale)
                                }
                            }
                        } else Modifier
                        Box(viewportModifier.clipToBounds().background(background)
                            .onSizeChanged { viewport = it }.then(gesture)) {
                            if (enabled) {
                                val frame = view.frame(source, viewport)
                                val image = remember(photo) { photo?.bitmap?.asImageBitmap() }
                                // Temporary images sit on the same square page as the saved notes.
                                val imageFrame = if (squareSheet) photo?.let { frame.containing(it.sourceSize) } ?: frame else frame
                                val description = stringResource(if (showSheet) R.string.photo_blank else R.string.series_photo)
                                Canvas(Modifier.fillMaxSize().semantics { contentDescription = description }) {
                                    if (squareSheet) drawRect(Color.White, Offset(frame.left, frame.top), Size(frame.width, frame.height))
                                    if (image != null) {
                                        withTransform({
                                            translate(imageFrame.left, imageFrame.top)
                                            scale(imageFrame.width / image.width, imageFrame.height / image.height, pivot = Offset.Zero)
                                        }) { drawImage(image) }
                                    }
                                }
                                overlay(frame, editing)
                            } else if (loading) {
                                CircularProgressIndicator(Modifier.align(Alignment.Center))
                            } else if (source == null) {
                                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(stringResource(R.string.photo_read_error))
                                    TextButton(onClick = { retry++ }) { Text(stringResource(R.string.photo_retry)) }
                                }
                            }
                        }
                    },
                    tools = {
                        if (file != null && showSheet) {
                            Text(stringResource(R.string.temporary_photo_missing), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceEvenly) {
                            val out = stringResource(R.string.photo_zoom_out)
                            val into = stringResource(R.string.photo_zoom_in)
                            TextButton(onClick = { zoomBy(.5f) }, enabled = enabled && view.zoom > 1f,
                                modifier = Modifier.semantics { contentDescription = out }) { Text("−") }
                            TextButton(onClick = { view = PhotoView() }, enabled = enabled) {
                                Text(stringResource(R.string.photo_fit))
                            }
                            TextButton(onClick = { zoomBy(2f) }, enabled = enabled && view.zoom < PhotoView.MAX_ZOOM,
                                modifier = Modifier.semantics { contentDescription = into }) { Text("+") }
                        }
                        if (enabled) controls(editing)
                    },
                )
            }
        }
    }
}

internal fun PhotoFrame.containing(image: IntSize): PhotoFrame {
    val scale = minOf(width / image.width, height / image.height)
    val imageWidth = image.width * scale
    val imageHeight = image.height * scale
    return PhotoFrame(left + (width - imageWidth) / 2, top + (height - imageHeight) / 2, imageWidth, imageHeight)
}

/** Keep the image and the editor usable together, including short windows and large text. */
@Composable
private fun ResponsivePhotoWorkspace(
    viewport: @Composable (Modifier) -> Unit,
    tools: @Composable () -> Unit,
) {
    val scroll = rememberScrollState()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth >= 560.dp && maxWidth > maxHeight) {
            val panelWidth = (maxWidth * 0.4f).coerceAtMost(320.dp)
            Row(Modifier.fillMaxSize()) {
                viewport(Modifier.weight(1f).fillMaxHeight())
                Column(Modifier.width(panelWidth).fillMaxHeight()
                    .verticalScroll(scroll).padding(horizontal = 8.dp)) { tools() }
            }
        } else {
            val maxPanelHeight = maxHeight * 0.45f
            Column(Modifier.fillMaxSize()) {
                viewport(Modifier.weight(1f).fillMaxWidth())
                Column(Modifier.fillMaxWidth().heightIn(max = maxPanelHeight)
                    .verticalScroll(scroll).padding(horizontal = 8.dp)) { tools() }
            }
        }
    }
}
