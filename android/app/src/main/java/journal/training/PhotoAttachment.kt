package journal.training

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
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
    var confirmFor by rememberSaveable(seriesId) { mutableStateOf<String?>(null) }
    var expectedId by rememberSaveable(seriesId) { mutableStateOf<String?>(null) }
    var picking by rememberSaveable(seriesId) { mutableStateOf(false) }
    var importing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<Int?>(null) }
    val cameraDir = File(context.cacheDir, "series-camera")

    fun importPhoto(cameraFile: File?, oldId: String?, source: () -> InputStream) {
        importing = true
        error = null
        scope.launch {
            try {
                if (!photos.attach(dao, seriesId, oldId, source)) {
                    error = if (oldId == null) R.string.photo_sheet_used else R.string.photo_replacement_stale
                }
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
        val oldId = expectedId
        expectedId = null
        picking = false
        if (uri != null) importPhoto(null, oldId) {
            context.contentResolver.openInputStream(uri) ?: throw IOException("Photo unavailable")
        }
    }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
        val file = cameraName?.let { File(cameraDir, it) }
        val oldId = expectedId
        expectedId = null
        cameraName = null
        if (file != null) {
            if (success) importPhoto(file, oldId) { file.inputStream() } else file.delete()
        }
    }

    fun chooseGallery(oldId: String?) {
        expectedId = oldId
        picking = true
        error = null
        try {
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        } catch (_: RuntimeException) {
            picking = false
            expectedId = null
            error = R.string.photo_import_failed
        }
    }

    fun takePhoto(oldId: String?) {
        expectedId = oldId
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
            expectedId = null
            error = R.string.photo_import_failed
        }
    }

    val enabled = !importing && !picking && cameraName == null
    val existing = attachment
    if (existing == null) {
        OutlinedButton(enabled = enabled, onClick = { chooseGallery(null) }) { Text(stringResource(R.string.photo_picker)) }
        OutlinedButton(enabled = enabled, onClick = { takePhoto(null) }) { Text(stringResource(R.string.photo_camera)) }
    } else {
        key(existing.id) { AttachedPhoto(dao, seriesId, photos.file(existing)) }
        OutlinedButton(enabled = enabled, onClick = { confirmFor = existing.id }) {
            Text(stringResource(R.string.photo_replace))
        }
    }

    confirmFor?.let { oldId ->
        AlertDialog(
            onDismissRequest = { confirmFor = null },
            title = { Text(stringResource(R.string.photo_replace_question)) },
            text = {
                Column {
                    Text(stringResource(R.string.photo_replace_effect))
                    OutlinedButton(onClick = { confirmFor = null; chooseGallery(oldId) }) {
                        Text(stringResource(R.string.photo_picker))
                    }
                    OutlinedButton(onClick = { confirmFor = null; takePhoto(oldId) }) {
                        Text(stringResource(R.string.photo_camera))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { confirmFor = null }) { Text(stringResource(R.string.series_cancel)) }
            },
        )
    }
    if (importing) CircularProgressIndicator()
    error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
}
