package journal.training

import android.content.ContentResolver
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class ProfileIdentity(val name: String, val photo: String?, val cover: String?) {
    companion object {
        fun read(prefs: SharedPreferences) = ProfileIdentity(
            prefs.getString("name", "").orEmpty(),
            prefs.getString("photo", null), prefs.getString("cover", null),
        )
    }

    fun save(resolver: ContentResolver, prefs: SharedPreferences, previous: ProfileIdentity) {
        val oldImages = setOfNotNull(previous.photo, previous.cover)
        val newImages = setOfNotNull(photo, cover)
        val mode = Intent.FLAG_GRANT_READ_URI_PERMISSION
        val acquired = mutableListOf<Uri>()
        try {
            for (value in newImages - oldImages) {
                val uri = Uri.parse(value)
                resolver.takePersistableUriPermission(uri, mode)
                acquired.add(uri)
            }
        } catch (e: SecurityException) {
            acquired.forEach { resolver.releasePersistableUriPermission(it, mode) }
            throw e
        }
        prefs.edit().putString("name", name)
            .putString("photo", photo).putString("cover", cover).apply()
        for (value in oldImages - newImages) {
            try {
                resolver.releasePersistableUriPermission(Uri.parse(value), mode)
            } catch (_: SecurityException) {
                // The provider may already have revoked access to the old image.
            }
        }
    }
}

internal data class ProfileImage(val bitmap: Bitmap? = null, val failed: Boolean = false)

@Composable
internal fun profileImage(uri: String?, maxSide: Int): ProfileImage {
    val resolver = LocalContext.current.contentResolver
    return key(uri, maxSide) {
        val result by produceState(ProfileImage(), resolver) {
            if (uri != null) value = withContext(Dispatchers.IO) {
                try {
                    ProfileImage(decodePhoto(maxSide) {
                        resolver.openInputStream(Uri.parse(uri)) ?: throw IOException("Image unavailable")
                    }.bitmap)
                } catch (_: IOException) {
                    ProfileImage(failed = true)
                } catch (_: SecurityException) {
                    ProfileImage(failed = true)
                } catch (_: IllegalArgumentException) {
                    ProfileImage(failed = true)
                }
            }
        }
        result
    }
}

internal const val profilePhotoMaxSide = 640

internal enum class ProfileAction(val label: Int) {
    Photo(R.string.profile_choose_photo),
    Cover(R.string.profile_choose_cover),
    Name(R.string.profile_change_name),
}

@Composable
internal fun EditableProfileHeader(identity: ProfileIdentity, onSave: (ProfileIdentity) -> Unit) {
    var action by rememberSaveable { mutableStateOf<ProfileAction?>(null) }
    var selectedUri by rememberSaveable { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        selectedUri = uri?.toString()
        if (uri == null) action = null
    }
    fun closeEditor() {
        action = null
        selectedUri = null
    }

    val colors = MaterialTheme.colorScheme
    val photo = profileImage(identity.photo, profilePhotoMaxSide)
    val cover = profileImage(identity.cover, 1280)
    ProfileHeader(identity.name, photo.bitmap, cover.bitmap) { target ->
        action = target
        if (target != ProfileAction.Name) picker.launch(arrayOf("image/*"))
    }

    when (val choice = action) {
        ProfileAction.Name -> {
            var name by rememberSaveable { mutableStateOf(identity.name) }
            AlertDialog(onDismissRequest = ::closeEditor,
                title = { Text(stringResource(choice.label)) },
                text = {
                    val focus = remember { FocusRequester() }
                    OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth().focusRequester(focus),
                        label = { Text(stringResource(R.string.profile_name)) }, singleLine = true)
                    LaunchedEffect(Unit) { focus.requestFocus() }
                },
                confirmButton = { TextButton(onClick = {
                    onSave(identity.copy(name = name.trim()))
                    closeEditor()
                }) { Text(stringResource(R.string.series_save)) } },
                dismissButton = { TextButton(onClick = ::closeEditor) { Text(stringResource(R.string.series_cancel)) } },
            )
        }
        ProfileAction.Photo, ProfileAction.Cover -> selectedUri?.let { uri ->
            val isPhoto = choice == ProfileAction.Photo
            val preview = profileImage(uri, if (isPhoto) profilePhotoMaxSide else 1280)
            var saveFailed by rememberSaveable(uri) { mutableStateOf(false) }
            AlertDialog(onDismissRequest = ::closeEditor,
                title = { Text(stringResource(choice.label)) },
                text = {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                        preview.bitmap?.let { bitmap ->
                            val frame = if (isPhoto) Modifier.size(124.dp).clip(CircleShape)
                                else Modifier.fillMaxWidth().height(160.dp).clip(MaterialTheme.shapes.medium)
                            Image(bitmap.asImageBitmap(), null, frame, contentScale = ContentScale.Crop)
                        }
                        if (saveFailed || preview.failed) Text(stringResource(R.string.photo_import_failed), color = colors.error)
                        else if (preview.bitmap == null) CircularProgressIndicator()
                    }
                },
                confirmButton = { TextButton(enabled = preview.bitmap != null, onClick = {
                    try {
                        onSave(if (isPhoto) identity.copy(photo = uri) else identity.copy(cover = uri))
                        closeEditor()
                    } catch (_: SecurityException) {
                        saveFailed = true
                    }
                }) { Text(stringResource(R.string.series_save)) } },
                dismissButton = { TextButton(onClick = ::closeEditor) { Text(stringResource(R.string.series_cancel)) } },
            )
        }
        null -> Unit
    }
}
