package journal.training

import android.content.Context
import android.content.res.Configuration
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

internal enum class JournalAppearance(val label: Int, val nightMode: Int?) {
    System(R.string.theme_system, null),
    Light(R.string.theme_light, Configuration.UI_MODE_NIGHT_NO),
    Dark(R.string.theme_dark, Configuration.UI_MODE_NIGHT_YES);

    fun save(context: Context) {
        preferences(context).edit().putString("theme", name).apply()
    }

    companion object {
        private fun preferences(context: Context) =
            context.getSharedPreferences("journal-appearance", Context.MODE_PRIVATE)

        fun read(context: Context): JournalAppearance {
            val saved = preferences(context).getString("theme", null)
            return entries.firstOrNull { it.name == saved } ?: System
        }
    }
}

@Composable
internal fun JournalAppearancePicker() {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val selected = JournalAppearance.read(context)
    Column {
        Text(stringResource(R.string.appearance_theme), Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleMedium)
        Column(Modifier.selectableGroup()) {
            for (option in JournalAppearance.entries) {
                SettingsChoice(option.label, option == selected) {
                    if (option != selected && activity != null) {
                        option.save(context)
                        activity.recreate()
                    }
                }
            }
        }
    }
}

@Composable
internal fun SettingsChoice(label: Int, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(stringResource(label), style = MaterialTheme.typography.bodyLarge)
    }
}
