package journal.training

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

private fun appearancePreferences(context: Context) =
    context.getSharedPreferences("journal-appearance", Context.MODE_PRIVATE)

internal enum class JournalAppearance(val label: Int, val nightMode: Int?) {
    System(R.string.theme_system, null),
    Light(R.string.theme_light, Configuration.UI_MODE_NIGHT_NO),
    Dark(R.string.theme_dark, Configuration.UI_MODE_NIGHT_YES);

    fun save(context: Context) {
        appearancePreferences(context).edit().putString("theme", name).apply()
        syncLauncherIcon(context)
    }

    fun syncLauncherIcon(context: Context) {
        val manager = context.packageManager
        // Enable the selected launcher first on versions without atomic component updates.
        val changes = (listOf(this) + entries.filter { it != this }).mapNotNull { mode ->
            val alias = ComponentName(context, "journal.training.${mode.name}Launcher")
            val enabled = when (manager.getComponentEnabledSetting(alias)) {
                PackageManager.COMPONENT_ENABLED_STATE_DEFAULT -> mode == System
                PackageManager.COMPONENT_ENABLED_STATE_ENABLED -> true
                else -> false
            }
            when {
                enabled == (mode == this) -> null
                mode == this -> alias to PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                else -> alias to PackageManager.COMPONENT_ENABLED_STATE_DISABLED
            }
        }
        if (changes.isEmpty()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            manager.setComponentEnabledSettings(changes.map { (alias, state) ->
                PackageManager.ComponentEnabledSetting(alias, state, PackageManager.DONT_KILL_APP)
            })
        } else {
            for ((alias, state) in changes) {
                manager.setComponentEnabledSetting(alias, state, PackageManager.DONT_KILL_APP)
            }
        }
    }

    companion object {
        fun read(context: Context): JournalAppearance {
            val saved = appearancePreferences(context).getString("theme", null)
            return entries.firstOrNull { it.name == saved } ?: System
        }
    }
}

private data class AccentColors(
    val primary: Color,
    val onPrimary: Color,
    val container: Color,
    val onContainer: Color,
)

internal enum class JournalAccent(
    val label: Int,
    private val light: AccentColors?,
    private val dark: AccentColors?,
) {
    Coffee(R.string.accent_coffee, null, null),
    Green(
        R.string.accent_green,
        AccentColors(Color(0xFF235E47), Color.White, Color(0xFFCEEEDD), Color(0xFF103C2C)),
        AccentColors(Color(0xFF9AD7B8), Color(0xFF123928), Color(0xFF295440), Color(0xFFD4F7E5)),
    ),
    Blue(
        R.string.accent_blue,
        AccentColors(Color(0xFF2C5685), Color.White, Color(0xFFD7E8FC), Color(0xFF16395F)),
        AccentColors(Color(0xFFA8CCF6), Color(0xFF132E4E), Color(0xFF274A73), Color(0xFFDCEAFF)),
    ),
    Plum(
        R.string.accent_plum,
        AccentColors(Color(0xFF734768), Color.White, Color(0xFFF3DEF0), Color(0xFF4F2A46)),
        AccentColors(Color(0xFFF0B7DF), Color(0xFF47233F), Color(0xFF643E5B), Color(0xFFFCE1F5)),
    );

    fun applyTo(base: ColorScheme, darkTheme: Boolean): ColorScheme {
        val colors = (if (darkTheme) dark else light) ?: return base
        val inverse = (if (darkTheme) light else dark)?.primary ?: base.inversePrimary
        return base.copy(
            primary = colors.primary,
            onPrimary = colors.onPrimary,
            primaryContainer = colors.container,
            onPrimaryContainer = colors.onContainer,
            inversePrimary = inverse,
            surfaceTint = colors.primary,
        )
    }

    fun preview(darkTheme: Boolean): Color =
        (if (darkTheme) dark else light)?.primary ?: Color(if (darkTheme) 0xFFF2C097 else 0xFF573521)

    fun save(context: Context) {
        appearancePreferences(context).edit().putString("accent", name).apply()
    }

    companion object {
        fun read(context: Context): JournalAccent {
            val saved = appearancePreferences(context).getString("accent", null)
            return entries.firstOrNull { it.name == saved } ?: Coffee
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
internal fun JournalAccentPicker() {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val selected = JournalAccent.read(context)
    val dark = isSystemInDarkTheme()
    Column {
        Text(stringResource(R.string.appearance_accent), Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleMedium)
        Column(Modifier.selectableGroup()) {
            for (option in JournalAccent.entries) {
                SettingsChoice(option.label, option == selected, swatch = option.preview(dark)) {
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
internal fun SettingsChoice(label: Int, selected: Boolean, swatch: Color? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected = selected, onClick = null)
        Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        if (swatch != null) Box(Modifier.size(20.dp).background(swatch, CircleShape))
    }
}
