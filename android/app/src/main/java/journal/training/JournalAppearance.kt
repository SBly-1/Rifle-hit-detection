package journal.training

import android.content.Context
import android.content.res.Configuration
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

private fun appearancePreferences(context: Context) =
    context.getSharedPreferences("journal-appearance", Context.MODE_PRIVATE)

internal enum class JournalAppearance(val label: Int, val icon: Int, val nightMode: Int?) {
    Light(R.string.theme_light, R.drawable.ic_theme_light, Configuration.UI_MODE_NIGHT_NO),
    Dark(R.string.theme_dark, R.drawable.ic_theme_dark, Configuration.UI_MODE_NIGHT_YES),
    System(R.string.theme_system, R.drawable.ic_theme_system, null);

    fun save(context: Context) {
        appearancePreferences(context).edit().putString("theme", name).apply()
    }

    companion object {
        fun read(context: Context): JournalAppearance {
            val saved = appearancePreferences(context).getString("theme", null)
            return entries.firstOrNull { it.name == saved } ?: System
        }
    }
}

internal enum class JournalThemeColor(val label: Int, val hue: Float?, val pickerStyle: Int,
    private val systemLaunch: Int, private val lightLaunch: Int, private val darkLaunch: Int,
) {
    Coffee(R.string.accent_coffee, null, R.style.JournalPickerDialog,
        R.style.LaunchCoffeeSystem, R.style.LaunchCoffeeLight, R.style.LaunchCoffeeDark),
    Red(R.string.accent_red, 2f, R.style.JournalRedPicker,
        R.style.LaunchRedSystem, R.style.LaunchRedLight, R.style.LaunchRedDark),
    Orange(R.string.accent_orange, null, R.style.JournalOrangePicker,
        R.style.LaunchOrangeSystem, R.style.LaunchOrangeLight, R.style.LaunchOrangeDark),
    Green(R.string.accent_green, 148f, R.style.JournalGreenPicker,
        R.style.LaunchGreenSystem, R.style.LaunchGreenLight, R.style.LaunchGreenDark),
    Blue(R.string.accent_blue, 212f, R.style.JournalBluePicker,
        R.style.LaunchBlueSystem, R.style.LaunchBlueLight, R.style.LaunchBlueDark),
    Plum(R.string.accent_plum, 307f, R.style.JournalPlumPicker,
        R.style.LaunchPlumSystem, R.style.LaunchPlumLight, R.style.LaunchPlumDark),
    Graphite(R.string.accent_graphite, 215f, R.style.JournalGraphitePicker,
        R.style.LaunchGraphiteSystem, R.style.LaunchGraphiteLight, R.style.LaunchGraphiteDark);

    fun launchStyle(mode: JournalAppearance): Int = when (mode) {
        JournalAppearance.System -> systemLaunch
        JournalAppearance.Light -> lightLaunch
        JournalAppearance.Dark -> darkLaunch
    }

    fun save(context: Context) {
        appearancePreferences(context).edit().putString("accent", name).apply()
    }

    companion object {
        fun read(context: Context): JournalThemeColor {
            // Keep the existing key and values so saved color choices carry over.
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
        Row(Modifier.horizontalScroll(rememberScrollState()).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (option in JournalAppearance.entries) {
                AppearanceOption(option.label, option == selected, onClick = {
                    if (option != selected && activity != null) {
                        option.save(context)
                        activity.recreate()
                    }
                }) {
                    Icon(painterResource(option.icon), null, Modifier.size(24.dp))
                }
            }
        }
    }
}

@Composable
internal fun JournalThemeColorPicker() {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val selected = JournalThemeColor.read(context)
    val dark = isSystemInDarkTheme()
    Column {
        Text(stringResource(R.string.appearance_theme_color), Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleMedium)
        Row(
            Modifier.horizontalScroll(rememberScrollState()).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            for (option in JournalThemeColor.entries) {
                val swatch = remember(option, dark) {
                    val palette = option.scheme(dark)
                    if (option == JournalThemeColor.Orange && !dark) palette.primaryContainer else palette.primary
                }
                AppearanceOption(option.label, option == selected, onClick = {
                    if (option != selected && activity != null) {
                        option.save(context)
                        activity.recreate()
                    }
                }) {
                    Box(Modifier.size(28.dp).background(swatch, CircleShape))
                }
            }
        }
    }
}

@Composable
internal fun AppearanceOption(label: Int, selected: Boolean, onClick: () -> Unit, content: @Composable () -> Unit) {
    val description = stringResource(label)
    val shape = MaterialTheme.shapes.small
    Box(
        Modifier.size(48.dp).clip(shape)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Box(Modifier.size(38.dp).border(2.dp, MaterialTheme.colorScheme.onSurface, shape))
        content()
    }
}
