package journal.training

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
internal fun AttachedPhoto(dao: JournalDao, seriesId: String, file: File) {
    val thumbnail by produceState<android.graphics.Bitmap?>(initialValue = null, file) {
        value = withContext(Dispatchers.IO) { sampledPhoto(file, 640) }
    }
    Text(stringResource(R.string.photo_attached))
    thumbnail?.let {
        Image(it.asImageBitmap(), stringResource(R.string.series_photo),
            modifier = Modifier.fillMaxWidth().heightIn(max = 200.dp))
    }
}
