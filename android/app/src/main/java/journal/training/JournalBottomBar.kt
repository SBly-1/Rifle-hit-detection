package journal.training

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp

@Composable
internal fun JournalBottomBar(
    profileOpen: Boolean, analyticsOpen: Boolean, onRecords: () -> Unit, onAnalytics: () -> Unit,
    onSettings: () -> Unit, onProfile: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
        shape = CircleShape, color = colors.surfaceContainerHigh,
        border = BorderStroke(1.dp, colors.outlineVariant)) {
        Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
            BarItem(R.drawable.ic_nav_book, R.string.nav_records, onRecords, selected = !profileOpen && !analyticsOpen)
            BarItem(R.drawable.ic_history_progress, R.string.nav_analytics, onAnalytics, selected = analyticsOpen)
            BarItem(R.drawable.ic_nav_settings, R.string.nav_settings, onSettings)
            BarItem(R.drawable.ic_nav_profile, R.string.nav_profile, onProfile, selected = profileOpen)
        }
    }
}

@Composable
private fun RowScope.BarItem(icon: Int, label: Int, onClick: () -> Unit, selected: Boolean? = null) {
    val colors = MaterialTheme.colorScheme
    val active = selected == true
    val foreground = if (active) colors.onPrimaryContainer else colors.onSurface
    val action = if (selected == null) Modifier.clickable(role = Role.Button, onClick = onClick)
        else Modifier.selectable(selected = selected, role = Role.Tab, onClick = onClick)
    val showLabel = LocalDensity.current.fontScale <= 1.3f
    Column(Modifier.weight(1f).clip(CircleShape)
        .background(if (active) colors.primaryContainer else Color.Transparent)
        .then(action).heightIn(min = 48.dp).padding(vertical = 5.dp),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(painterResource(icon), if (showLabel) null else stringResource(label),
            Modifier.size(22.dp), tint = foreground)
        if (showLabel) Text(stringResource(label), maxLines = 1, style = MaterialTheme.typography.labelSmall,
            color = foreground)
    }
}
