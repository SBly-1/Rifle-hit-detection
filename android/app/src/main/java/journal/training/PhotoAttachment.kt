package journal.training

import android.net.Uri
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.core.content.FileProvider
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.CancellationException

class SeriesCameraProvider : FileProvider()

@Composable
internal fun PhotoAttachment(
    dao: JournalDao,
    seriesId: String,
    useCamera: Boolean = false,
    onInputUsed: () -> Unit = {},
) {
    val context = LocalContext.current
    val existing by remember(dao, seriesId) { dao.observeAttachment(seriesId) }.collectAsState(initial = null)
    val used by rememberUpdatedState(onInputUsed)

    key(seriesId, useCamera) {
        val activity = LocalActivity.current
        val sessionId = rememberSaveable { UUID.randomUUID().toString() }
        val cache = remember(context, sessionId) { TemporaryPhotoBackground(context.cacheDir, sessionId) }
        var pending by rememberSaveable { mutableStateOf<String?>(null) }
        var importing by rememberSaveable { mutableStateOf(false) }
        var choosing by rememberSaveable { mutableStateOf(false) }
        var editor by rememberSaveable { mutableStateOf(false) }
        var error by rememberSaveable { mutableStateOf<Int?>(null) }

        DisposableEffect(cache, activity) {
            onDispose { if (activity?.isChangingConfigurations != true) cache.dispose() }
        }

        fun abandon() {
            pending = null
            importing = false
            error = null
            cache.clear()
        }

        val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
            choosing = false
            if (uri != null) {
                pending = uri.toString()
                importing = true
            } else abandon()
        }
        val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { success ->
            choosing = false
            if (success) {
                pending = "camera"
                importing = true
            } else abandon()
        }

        LaunchedEffect(pending, importing) {
            val source = pending ?: return@LaunchedEffect
            if (!importing) return@LaunchedEffect
            try {
                if (useCamera) cache.fromCamera() else cache.fromGallery {
                    context.contentResolver.openInputStream(Uri.parse(source)) ?: throw IOException("Photo unavailable")
                }
                pending = null
                importing = false
                editor = true
                used()
            } catch (_: TemporaryPhotoBackground.CaptureEvicted) {
                pending = null
                importing = false
                editor = true
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                importing = false
                error = storageErrorMessage(failure, R.string.photo_import_failed)
            }
        }

        Text(stringResource(R.string.photo_temporary_hint), style = MaterialTheme.typography.bodyMedium)
        OutlinedButton(enabled = !choosing && !importing && !editor, onClick = {
            abandon()
            choosing = true
            try {
                if (useCamera) {
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.camera", cache.cameraDestination())
                    camera.launch(uri)
                } else picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            } catch (failure: Exception) {
                abandon()
                choosing = false
                error = storageErrorMessage(failure, R.string.photo_import_failed)
            }
        }) { Text(stringResource(if (useCamera) R.string.photo_camera else R.string.photo_picker)) }
        if (pending != null && !importing) {
            OutlinedButton(onClick = { error = null; importing = true }) { Text(stringResource(R.string.photo_retry_save)) }
            TextButton(onClick = ::abandon) { Text(stringResource(R.string.series_cancel)) }
        }
        if (importing) CircularProgressIndicator()
        error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }

        if (editor) {
            MarkEditorDialog(dao, seriesId, file = cache.image, page = MarkPage.Sheet, onClose = {
                editor = false
                abandon()
            })
        }
    }

    existing?.let { old ->
        val file = remember(context, old) { SeriesPhotos(context.filesDir).file(old) }
        key(old.id) { AttachedPhoto(dao, seriesId, file) }
    }
}
