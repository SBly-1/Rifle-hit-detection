package journal.training

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource

@Composable
internal fun TrainingSeriesSection(dao: JournalDao, trainingId: String) {
    var editing by rememberSaveable(trainingId) { mutableStateOf(false) }
    var seriesName by rememberSaveable(trainingId) { mutableStateOf("") }
    OutlinedButton(onClick = { editing = true }) { Text(stringResource(R.string.add_series)) }
    if (editing) {
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text(stringResource(R.string.edit_series)) },
            text = {
                OutlinedTextField(seriesName, { seriesName = it },
                    label = { Text(stringResource(R.string.series_name)) }, singleLine = true)
            },
            confirmButton = {
                TextButton(onClick = { editing = false }) { Text(stringResource(R.string.back_to_training)) }
            },
        )
    }
}
