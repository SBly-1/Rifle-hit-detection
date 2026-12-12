package journal.training

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
internal fun JournalProfile(
    loadImage: @Composable (String?, Int) -> ProfileImage? = { uri, size -> profileImage(uri, size) },
) {
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("journal-profile", Context.MODE_PRIVATE) }
    var identity by remember(prefs) { mutableStateOf(ProfileIdentity.read(prefs)) }
    val scroll = rememberScrollState()
    val photo = loadImage(identity.photo, profilePhotoMaxSide)
    val cover = loadImage(identity.cover, 1280)
    if (photo == null || cover == null) return

    Column(
        Modifier.fillMaxWidth().verticalScroll(scroll).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        EditableProfileHeader(identity, photo.bitmap, cover.bitmap) { updated ->
            updated.save(context.contentResolver, prefs, identity)
            identity = updated
        }
        EquipmentSection(prefs, EquipmentKind.Weapon)
        EquipmentSection(prefs, EquipmentKind.Pellets)
    }
}

@Composable
internal fun ProfileHeader(
    name: String, photo: Bitmap?, cover: Bitmap?, onEdit: (ProfileAction) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val foreground = if (cover == null) colors.onPrimaryContainer else Color.White
    Box(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.extraLarge).background(colors.primaryContainer)) {
        val coverLabel = stringResource(R.string.profile_choose_cover)
        Box(Modifier.matchParentSize().clickable(role = Role.Button) { onEdit(ProfileAction.Cover) }
            .semantics { contentDescription = coverLabel }) {
            if (cover != null) {
                Image(cover.asImageBitmap(), null, Modifier.matchParentSize(), contentScale = ContentScale.Crop)
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(
                    listOf(Color.Transparent, Color.Black.copy(alpha = 0.84f)))))
            }
        }
        Column(Modifier.fillMaxWidth().padding(20.dp)) {
            val photoLabel = stringResource(R.string.profile_photo)
            Box(Modifier.size(124.dp).clip(CircleShape).background(colors.secondaryContainer)
                .border(2.dp, colors.surface, CircleShape)
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.profile_choose_photo)) {
                    onEdit(ProfileAction.Photo)
                }.semantics { contentDescription = photoLabel }, contentAlignment = Alignment.Center) {
                if (photo == null) Icon(painterResource(R.drawable.ic_nav_profile), null,
                    Modifier.size(66.dp), tint = colors.onSecondaryContainer)
                else Image(photo.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            }
            Spacer(Modifier.height(8.dp))
            Box(Modifier.clickable(role = Role.Button, onClickLabel = stringResource(R.string.profile_change_name)) {
                onEdit(ProfileAction.Name)
            }.sizeIn(minWidth = 48.dp, minHeight = 48.dp), contentAlignment = Alignment.CenterStart) {
                Text(name.ifBlank { stringResource(R.string.profile_enter_name) }, Modifier.semantics { heading() },
                    color = foreground, style = MaterialTheme.typography.headlineMedium)
            }
        }
    }
}
