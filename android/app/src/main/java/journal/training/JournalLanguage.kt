package journal.training

import android.content.Context
import android.content.res.Configuration
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.util.Locale

@Composable
internal fun String.localizedScore(): String =
    if (LocalConfiguration.current.locales[0].language == "ru") replace('.', ',') else this

internal enum class JournalLanguage(val label: Int, val code: String, val locale: Locale) {
    Russian(R.string.language_russian, "RU", Locale.forLanguageTag("ru")),
    English(R.string.language_english, "EN", Locale.ENGLISH);

    fun save(context: Context) {
        preferences(context).edit().putString("language", name).apply()
    }

    companion object {
        private fun preferences(context: Context) =
            context.getSharedPreferences("journal-appearance", Context.MODE_PRIVATE)

        fun read(context: Context): JournalLanguage {
            val saved = preferences(context).getString("language", null)
            if (saved == "System") {
                val language = if (context.resources.configuration.locales[0].language == "en") English else Russian
                language.save(context)
                return language
            }
            return entries.firstOrNull { it.name == saved } ?: Russian
        }
    }
}

internal fun Context.withJournalLanguage(): Context {
    val locale = JournalLanguage.read(this).locale
    return createConfigurationContext(Configuration().apply { setLocale(locale) })
}

@Composable
internal fun JournalLanguagePicker() {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val selected = JournalLanguage.read(context)
    Column {
        Text(stringResource(R.string.appearance_language), Modifier.semantics { heading() },
            style = MaterialTheme.typography.titleMedium)
        Row(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (option in JournalLanguage.entries) {
                AppearanceOption(option.label, option == selected, onClick = {
                    if (option != selected && activity != null) {
                        option.save(context)
                        activity.recreate()
                    }
                }) {
                    Text(option.code, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}
