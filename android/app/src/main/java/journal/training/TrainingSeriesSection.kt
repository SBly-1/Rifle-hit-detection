package journal.training

import android.database.sqlite.SQLiteException
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
fun TrainingSeriesSection(dao: JournalDao, trainingId: String) {
    key(trainingId) {
        val series by remember(dao, trainingId) { dao.observeSeries(trainingId) }
            .collectAsState(initial = emptyList())
        val scope = rememberCoroutineScope()
        var pending by remember { mutableStateOf(false) }
        var writeError by remember { mutableStateOf(false) }

        fun save(change: suspend () -> Unit) {
            if (pending) return
            pending = true
            writeError = false
            scope.launch {
                try {
                    change()
                } catch (_: SQLiteException) {
                    writeError = true
                } finally {
                    pending = false
                }
            }
        }

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.series_heading), style = MaterialTheme.typography.titleLarge)
            series.forEachIndexed { index, row ->
                key(row.id) {
                    val count by remember(dao, row.id) { dao.observeResultCount(row.id) }
                        .collectAsState(initial = 0)
                    val number = stringResource(R.string.series_number, index + 1)
                    val label = row.name?.takeIf { it.isNotBlank() }?.let { "$number · $it" } ?: number
                    SeriesCard(
                        label = label,
                        name = row.name.orEmpty(),
                        count = count,
                        enabled = !pending,
                        onRename = { name ->
                            save { dao.renameSeries(row.id, name) }
                        },
                        onRemove = { save { dao.deleteSeries(row.id) } },
                    )
                }
            }
            if (writeError) {
                Text(stringResource(R.string.series_write_error), color = MaterialTheme.colorScheme.error)
            }
            OutlinedButton(
                enabled = !pending,
                onClick = { save { dao.addSeries(trainingId, null) } },
            ) { Text(stringResource(R.string.add_series)) }
        }
    }
}

@Composable
private fun SeriesCard(
    label: String,
    name: String,
    count: Int,
    enabled: Boolean,
    onRename: (String?) -> Unit,
    onRemove: () -> Unit,
) {
    var editing by rememberSaveable { mutableStateOf(false) }
    var removing by rememberSaveable { mutableStateOf(false) }
    var draftName by rememberSaveable { mutableStateOf("") }

    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(12.dp)) {
            Text(label, style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.series_count, count), style = MaterialTheme.typography.bodyMedium)
            Row {
                TextButton(enabled = enabled, onClick = {
                    draftName = name
                    editing = true
                }) { Text(stringResource(R.string.series_rename)) }
                TextButton(enabled = enabled, onClick = { removing = true }) {
                    Text(stringResource(R.string.series_remove))
                }
            }
        }
    }

    if (editing) {
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text(label) },
            text = {
                OutlinedTextField(
                    value = draftName,
                    onValueChange = { draftName = it },
                    label = { Text(stringResource(R.string.series_name)) },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(enabled = enabled, onClick = {
                    onRename(draftName.trim().ifEmpty { null })
                    editing = false
                }) { Text(stringResource(R.string.series_save)) }
            },
            dismissButton = {
                TextButton(onClick = { editing = false }) { Text(stringResource(R.string.series_cancel)) }
            },
        )
    }

    if (removing) {
        AlertDialog(
            onDismissRequest = { removing = false },
            title = { Text(stringResource(R.string.series_remove_question, label)) },
            text = { Text(stringResource(R.string.series_remove_details)) },
            confirmButton = {
                TextButton(enabled = enabled, onClick = {
                    removing = false
                    onRemove()
                }) {
                    Text(stringResource(R.string.series_remove), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { removing = false }) { Text(stringResource(R.string.series_cancel)) }
            },
        )
    }
}
