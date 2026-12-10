package journal.training

import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource

@Composable
internal fun BlankSheetEntry(dao: JournalDao, seriesId: String) {
    var open by rememberSaveable(seriesId) { mutableStateOf(false) }
    OutlinedButton(onClick = { open = true }) { Text(stringResource(R.string.sheet_open)) }
    if (open) MarkEditorDialog(dao, seriesId, file = null, onClose = { open = false })
}
