package journal.training

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
internal fun JournalProfile(entries: List<HistoryEntry>) {
    val context = LocalContext.current
    val profile = remember(context) { context.getSharedPreferences("journal-profile", Context.MODE_PRIVATE) }
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(stringResource(R.string.nav_profile), Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineMedium)
        Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerLow) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.profile_training_count, entries.size), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.history_series_count, entries.sumOf { it.seriesCount }))
            }
        }
        Text(stringResource(R.string.profile_equipment), Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleLarge)
        ProfileField(profile, "equipment-type", R.string.profile_equipment_type)
        ProfileField(profile, "rifles", R.string.profile_rifles, singleLine = false)
        ProfileField(profile, "targets", R.string.profile_targets, singleLine = false)
        ProfileField(profile, "pellets", R.string.profile_pellets, singleLine = false)
        ProfileField(profile, "notes", R.string.profile_equipment_notes, singleLine = false)
    }
}

@Composable
private fun ProfileField(profile: SharedPreferences, key: String, label: Int, singleLine: Boolean = true) {
    var value by remember(profile, key) { mutableStateOf(profile.getString(key, null).orEmpty()) }
    OutlinedTextField(
        value = value,
        onValueChange = { updated ->
            value = updated
            profile.edit().putString(key, updated).apply()
        },
        modifier = Modifier.fillMaxWidth(),
        label = { Text(stringResource(label)) },
        singleLine = singleLine,
        maxLines = if (singleLine) 1 else 4,
    )
}
