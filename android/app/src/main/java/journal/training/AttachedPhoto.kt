package journal.training

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun AttachedPhoto(dao: JournalDao, seriesId: String, file: File) {
    var open by rememberSaveable(seriesId, file.path) { mutableStateOf(false) }
    val thumbnail by produceState<DecodedPhoto?>(null, file) {
        value = withContext(Dispatchers.IO) { readPhotoOrNull(file, 640) }
    }
    Text(stringResource(R.string.photo_attached))
    thumbnail?.let {
        Image(it.bitmap.asImageBitmap(), stringResource(R.string.series_photo),
            modifier = Modifier.fillMaxWidth().heightIn(max = 200.dp))
    }
    OutlinedButton(onClick = { open = true }) { Text(stringResource(R.string.photo_open)) }
    if (open) MarkEditorDialog(dao, seriesId, file, onClose = { open = false })
}
