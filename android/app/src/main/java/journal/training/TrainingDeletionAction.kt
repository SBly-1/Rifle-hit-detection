package journal.training

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val deletionDateFormat = DateTimeFormatter.ofPattern("dd.MM.uuuu")

@Composable
internal fun TrainingDeletionAction(
    drafts: TrainingDraftStore,
    training: TrainingRow?,
    enabled: Boolean,
    onRequested: () -> Unit,
) {
    var confirm by rememberSaveable(training?.id) { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    if (training == null) return

    TextButton(onClick = {
        failed = false
        confirm = true
    }, enabled = enabled) {
        Text(stringResource(R.string.delete_training_action), color = MaterialTheme.colorScheme.error)
    }

    if (confirm) {
        AlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text(stringResource(R.string.delete_training_question)) },
            text = {
                Column {
                    val date = LocalDate.parse(training.date).format(deletionDateFormat)
                    val title = training.title.ifBlank { stringResource(R.string.delete_training_untitled) }
                    Text(stringResource(R.string.delete_training_details, title, date))
                    if (failed) {
                        Text(stringResource(R.string.delete_training_error), color = MaterialTheme.colorScheme.error)
                    }
                }
            },
            confirmButton = {
                TextButton(enabled = enabled, onClick = {
                    if (drafts.requestDeletion(training.id)) {
                        confirm = false
                        onRequested()
                    } else {
                        failed = true
                    }
                }) {
                    Text(stringResource(R.string.delete_training_confirm), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirm = false }, enabled = enabled) {
                    Text(stringResource(R.string.delete_training_cancel))
                }
            },
        )
    }
}
