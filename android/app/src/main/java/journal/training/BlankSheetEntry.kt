package journal.training

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp

@Composable
internal fun BlankSheetEntry(
    dao: JournalDao, seriesId: String, modifier: Modifier = Modifier,
    onInputUsed: () -> Unit = {}, onDone: (() -> Unit)? = null,
) {
    var expanded by rememberSaveable(seriesId) { mutableStateOf(false) }
    MarkEditor(dao, seriesId, MarkPage.Sheet, file = null,
        modifier = modifier, embedded = !expanded,
        onExpand = { expanded = true }, onInputUsed = onInputUsed, onDone = onDone,
        onClose = { expanded = false })
}

@Composable
internal fun InlineSheet(overlay: @Composable (PhotoFrame, Boolean) -> Unit) {
    val density = LocalDensity.current
    val windowHeight = with(density) { LocalWindowInfo.current.containerSize.height.toDp() }
    val description = stringResource(R.string.photo_blank)
    val shape = MaterialTheme.shapes.medium
    var size by remember { mutableStateOf(IntSize.Zero) }
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val side = minOf(maxWidth, (windowHeight * .52f).coerceIn(144.dp, 460.dp))
        Box(Modifier.size(side).clip(shape).background(Color.White)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .semantics { contentDescription = description }.onSizeChanged { size = it }) {
            if (size.width > 0 && size.height > 0) {
                overlay(PhotoFrame(0f, 0f, size.width.toFloat(), size.height.toFloat()), true)
            }
        }
    }
}
