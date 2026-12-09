package journal.training

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.io.InputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class SeriesCameraProvider : FileProvider()

@Composable
internal fun PhotoAttachment(dao: JournalDao, seriesId: String) {
    val context = LocalContext.current
    val photos = remember(context) { SeriesPhotos(context.filesDir) }
    val attachment by remember(dao, seriesId) { dao.observeAttachment(seriesId) }.collectAsState(initial = null)
    val scope = rememberCoroutineScope()
    var cameraName by rememberSaveable(seriesId) { mutableStateOf<String?>(null) }
    var importing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    val cameraDir = File(context.cacheDir, "series-camera")

    fun importPhoto(cameraFile: File?, source: () -> InputStream) {
        importing = true
        error = null
        scope.launch {
            try {
                if (!photos.attach(dao, seriesId, source)) error = R.string.photo_sheet_used
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = R.string.photo_import_failed
            } finally {
                cameraFile?.delete()
                importing = false
            }
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri != null) importPhoto(null) {
            context.contentResolver.openInputStream(uri) ?: throw IOException("Photo unavailable")
        }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val file = cameraName?.let { File(cameraDir, it) }
        cameraName = null
        if (file != null) {
            if (success) importPhoto(file) { file.inputStream() } else file.delete()
        }
    }

    val existing = attachment
    if (existing != null) {
        AttachedPhoto(dao, seriesId, photos.file(existing))
    } else {
        OutlinedButton(enabled = !importing && cameraName == null, onClick = {
            error = null
            try {
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            } catch (_: RuntimeException) {
                error = R.string.photo_import_failed
            }
        }) { Text(stringResource(R.string.photo_picker)) }
        OutlinedButton(enabled = !importing && cameraName == null, onClick = {
            error = null
            try {
                cameraDir.mkdirs()
                val output = File.createTempFile("photo-", ".jpg", cameraDir)
                cameraName = output.name
                val uri = FileProvider.getUriForFile(context, "${context.packageName}.camera", output)
                camera.launch(uri)
            } catch (_: Exception) {
                cameraName?.let { File(cameraDir, it).delete() }
                cameraName = null
                error = R.string.photo_import_failed
            }
        }) { Text(stringResource(R.string.photo_camera)) }
        if (importing) CircularProgressIndicator()
    }
    error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
}
