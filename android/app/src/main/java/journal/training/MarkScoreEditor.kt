package journal.training

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType

private enum class ScoreMode(val label: Int) {
    Empty(R.string.mark_no_score), Entered(R.string.mark_enter_score), Existing(R.string.mark_existing_score)
}

@Composable
internal fun MarkScoreEditor(
    mark: MarkRow, scores: List<ResultRow>, enabled: Boolean, saveFailed: Boolean,
    onSave: (MarkScoreChoice, () -> Unit) -> Unit,
) {
    var open by rememberSaveable(mark.id) { mutableStateOf(false) }
    val linkedIndex = scores.indexOfFirst { it.id == mark.resultId }
    val linked = scores.getOrNull(linkedIndex)
    val value = (linked?.value ?: mark.value)?.replace('.', ',')
    OutlinedButton(onClick = { open = true }, enabled = enabled) {
        Text(value?.let { stringResource(R.string.mark_score_value, it) } ?: stringResource(R.string.mark_score_empty))
    }
    if (!open) return

    var mode by rememberSaveable(mark.id) { mutableStateOf(when {
        linked != null -> ScoreMode.Existing
        mark.value != null -> ScoreMode.Entered
        else -> ScoreMode.Empty
    }) }
    var text by rememberSaveable(mark.id) { mutableStateOf(value.orEmpty()) }
    var resultId by rememberSaveable(mark.id) { mutableStateOf(linked?.id) }
    var menuOpen by remember { mutableStateOf(false) }
    val index = scores.indexOfFirst { it.id == resultId }
    val choice = when (mode) {
        ScoreMode.Empty -> MarkScoreChoice.Empty
        ScoreMode.Entered -> parseScore(text)?.let { MarkScoreChoice.Entered(it) }
        ScoreMode.Existing -> scores.getOrNull(index)?.let { MarkScoreChoice.Existing(it.id) }
    }

    AlertDialog(
        onDismissRequest = { if (enabled) open = false },
        title = { Text(stringResource(R.string.mark_score_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                for (option in ScoreMode.entries) {
                    val available = enabled && (option != ScoreMode.Existing || scores.isNotEmpty())
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(mode == option, enabled = available,
                            role = Role.RadioButton, onClick = { mode = option }),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        RadioButton(selected = mode == option, enabled = available, onClick = null)
                        Text(stringResource(option.label))
                    }
                }
                when (mode) {
                    ScoreMode.Empty -> if (linked != null) Text(stringResource(R.string.mark_unlink_info))
                    ScoreMode.Entered -> {
                        OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), enabled = enabled,
                            singleLine = true, label = { Text(stringResource(R.string.score_label)) },
                            isError = text.isNotBlank() && choice == null,
                            supportingText = { Text(stringResource(R.string.score_range)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal))
                        if (linked != null) Text(stringResource(R.string.mark_edits_cell, linkedIndex + 1))
                    }
                    ScoreMode.Existing -> Box {
                        OutlinedButton(onClick = { menuOpen = true }, enabled = enabled && scores.isNotEmpty()) {
                            Text(if (index < 0) stringResource(R.string.mark_pick_cell)
                                else stringResource(R.string.mark_cell_label, index + 1, scores[index].value.replace('.', ',')))
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            scores.forEachIndexed { at, row ->
                                DropdownMenuItem(text = {
                                    Text(stringResource(R.string.mark_cell_label, at + 1, row.value.replace('.', ',')))
                                }, onClick = { resultId = row.id; menuOpen = false })
                            }
                        }
                    }
                }
                if (saveFailed) Text(stringResource(R.string.mark_write_error), color = MaterialTheme.colorScheme.error)
            }
        },
        confirmButton = {
            TextButton(enabled = enabled && choice != null, onClick = {
                if (choice != null) onSave(choice) { open = false }
            }) { Text(stringResource(R.string.series_save)) }
        },
        dismissButton = {
            TextButton(onClick = { open = false }, enabled = enabled) { Text(stringResource(R.string.series_cancel)) }
        },
    )
}
