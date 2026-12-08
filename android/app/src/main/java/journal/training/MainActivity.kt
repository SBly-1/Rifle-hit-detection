package journal.training

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val colors = if (isSystemInDarkTheme()) {
                darkColorScheme(primary = Color(0xFF8DD6C3), background = Color(0xFF121C1A))
            } else {
                lightColorScheme(primary = Color(0xFF17685F), background = Color(0xFFF9FAF6))
            }
            MaterialTheme(colorScheme = colors) {
                TrainingJournal()
            }
        }
    }
}

private enum class Screen { Journal, Training, Series }

@Composable
private fun TrainingJournal() {
    var screen by rememberSaveable { mutableStateOf(Screen.Journal) }
    var title by rememberSaveable { mutableStateOf("") }
    var seriesName by rememberSaveable { mutableStateOf("") }

    fun goBack() {
        screen = if (screen == Screen.Series) Screen.Training else Screen.Journal
    }

    BackHandler(enabled = screen != Screen.Journal) { goBack() }
    Scaffold { insets ->
        Column(
            modifier = Modifier.fillMaxSize().padding(insets)
                .verticalScroll(rememberScrollState()).padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            when (screen) {
                Screen.Journal -> {
                    Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineLarge)
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.extraLarge,
                        color = MaterialTheme.colorScheme.surfaceContainer,
                    ) {
                        Column(
                            modifier = Modifier.padding(24.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp),
                        ) {
                            Text(stringResource(R.string.empty_journal), style = MaterialTheme.typography.titleLarge)
                            Button(onClick = {
                                title = ""
                                seriesName = ""
                                screen = Screen.Training
                            }) { Text(stringResource(R.string.add_training)) }
                        }
                    }
                }
                Screen.Training -> {
                    BackLink(R.string.back_to_journal, ::goBack)
                    Text(stringResource(R.string.new_training), style = MaterialTheme.typography.headlineLarge)
                    OutlinedTextField(
                        value = title,
                        onValueChange = { title = it },
                        label = { Text(stringResource(R.string.training_title)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(onClick = { screen = Screen.Series }) {
                        Text(seriesName.ifBlank { stringResource(R.string.add_series) })
                    }
                }
                Screen.Series -> {
                    BackLink(R.string.back_to_training, ::goBack)
                    Text(stringResource(R.string.edit_series), style = MaterialTheme.typography.headlineLarge)
                    OutlinedTextField(
                        value = seriesName,
                        onValueChange = { seriesName = it },
                        label = { Text(stringResource(R.string.series_name)) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun BackLink(label: Int, onClick: () -> Unit) {
    TextButton(onClick = onClick, contentPadding = PaddingValues(horizontal = 4.dp)) {
        Text(stringResource(label))
    }
}
