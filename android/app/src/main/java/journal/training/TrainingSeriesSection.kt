package journal.training

import android.database.sqlite.SQLiteException
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

@Composable
fun TrainingSeriesSection(dao: JournalDao, trainingId: String, completed: Boolean) {
    key(trainingId) {
        val series by remember(dao, trainingId) { dao.observeSeriesWithScores(trainingId) }
            .collectAsState(initial = null)
        val context = LocalContext.current
        val drafts = remember(context) { TrainingDraftStore(context) }
        var activeSeries by remember { mutableStateOf(drafts.seriesValue(trainingId, "active")) }
        fun activate(id: String?) {
            if (drafts.putSeriesValue(trainingId, "active", id)) activeSeries = id
        }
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

        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
            series?.let { TrainingSummary(it, completed) }
            FlowRow(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                Text(stringResource(R.string.series_heading), Modifier.semantics { heading() },
                    style = MaterialTheme.typography.headlineSmall)
                TextButton(enabled = !pending, onClick = { save { dao.addSeries(trainingId, null) } }) {
                    Text(stringResource(R.string.add_series))
                }
            }
            series.orEmpty().forEachIndexed { index, item ->
                val row = item.series
                key(row.id) {
                    val number = stringResource(R.string.series_number, index + 1)
                    val label = row.name?.takeIf { it.isNotBlank() }?.let { "$number · $it" } ?: number
                    val renameKey = "${row.id}/rename"
                    var proposedName by remember { mutableStateOf(drafts.seriesValue(trainingId, renameKey)) }
                    fun editName(value: String?) {
                        if (drafts.putSeriesValue(trainingId, renameKey, value)) proposedName = value
                    }
                    SeriesCard(
                        label = label,
                        name = row.name.orEmpty(),
                        proposedName = proposedName,
                        onEditName = ::editName,
                        count = item.scores.size,
                        sheetEntries = item.sheetEntries,
                        photoEntries = item.photoEntries,
                        photo = item.photo,
                        dao = dao,
                        onContinue = { activate(row.id) },
                        enabled = !pending,
                        onRename = { name ->
                            save {
                                dao.renameSeries(row.id, name)
                                editName(null)
                            }
                        },
                        onRemove = { save {
                            dao.deleteSeries(row.id)
                            drafts.clearSeries(trainingId, row.id)
                        } },
                    )
                    if (activeSeries == row.id) {
                        SeriesInputDialog(dao, drafts, trainingId, row.id, label, onClose = { activate(null) })
                    }
                }
            }
            if (writeError) {
                Text(stringResource(R.string.series_write_error), color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

@Composable
private fun SeriesCard(
    label: String,
    name: String,
    proposedName: String?,
    onEditName: (String?) -> Unit,
    count: Int,
    sheetEntries: Int,
    photoEntries: Int,
    photo: AttachmentRow?,
    dao: JournalDao,
    enabled: Boolean,
    onContinue: () -> Unit,
    onRename: (String?) -> Unit,
    onRemove: () -> Unit,
) {
    var removing by rememberSaveable { mutableStateOf(false) }

    var actionsOpen by remember { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        HorizontalDivider(color = colors.outlineVariant)
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(label, style = MaterialTheme.typography.titleLarge, modifier = Modifier.semantics { heading() })
                Text(stringResource(R.string.series_count, count), style = MaterialTheme.typography.bodyMedium,
                    color = colors.onSurfaceVariant)
                if (sheetEntries + photoEntries > 0) {
                    Text(
                        stringResource(R.string.series_manual_entries, sheetEntries, photoEntries),
                        style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                    )
                }
            }
            Box {
                val actionsLabel = stringResource(R.string.series_actions_for, label)
                IconButton(enabled = enabled, onClick = { actionsOpen = true },
                    modifier = Modifier.semantics { contentDescription = actionsLabel }) {
                    Text("⋯", Modifier.clearAndSetSemantics { }, style = MaterialTheme.typography.titleLarge)
                }
                DropdownMenu(expanded = actionsOpen, onDismissRequest = { actionsOpen = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.series_rename)) }, onClick = {
                        actionsOpen = false
                        onEditName(name)
                    })
                    DropdownMenuItem(text = { Text(stringResource(R.string.series_remove), color = colors.error) }, onClick = {
                        actionsOpen = false
                        removing = true
                    })
                }
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
            OutlinedButton(onClick = onContinue, enabled = enabled, shape = MaterialTheme.shapes.medium,
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
                Text(stringResource(R.string.series_continue))
            }
            photo?.let { attachment ->
                val context = LocalContext.current
                val file = remember(context, attachment) { SeriesPhotos(context.filesDir).file(attachment) }
                var open by rememberSaveable(attachment.id) { mutableStateOf(false) }
                TextButton(onClick = { open = true }) { Text(stringResource(R.string.photo_open)) }
                if (open) MarkEditorDialog(dao, attachment.seriesId, file) { open = false }
            }
        }
    }

    if (proposedName != null) {
        AlertDialog(
            onDismissRequest = { if (enabled) onEditName(null) },
            title = { Text(label) },
            text = {
                OutlinedTextField(
                    value = proposedName,
                    onValueChange = onEditName,
                    enabled = enabled,
                    label = { Text(stringResource(R.string.series_name)) },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(enabled = enabled, onClick = {
                    onRename(proposedName.trim().ifEmpty { null })
                }) { Text(stringResource(R.string.series_save)) }
            },
            dismissButton = {
                TextButton(enabled = enabled, onClick = { onEditName(null) }) { Text(stringResource(R.string.series_cancel)) }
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
