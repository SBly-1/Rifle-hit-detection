package journal.training

import android.app.Application
import android.net.Uri
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal sealed interface ImportState {
    data object Idle : ImportState
    data object Reading : ImportState
    data object Writing : ImportState
    data class Failed(val message: Int) : ImportState
    data class Preview(val total: Int, val conflicts: Set<String>) : ImportState
    data class Done(val result: ImportResult) : ImportState
}

internal class BackupImportModel(app: Application) : AndroidViewModel(app) {
    val state = MutableStateFlow<ImportState>(ImportState.Idle)
    private val importer = ArchiveImporter(app, JournalDatabase.get(app))
    private var archive: VerifiedArchive? = null

    fun read(uri: Uri) {
        if (state.value == ImportState.Reading || state.value == ImportState.Writing) return
        closeArchive()
        state.value = ImportState.Reading
        viewModelScope.launch {
            try {
                val app = getApplication<Application>()
                val checked = withContext(Dispatchers.IO) {
                    requireNotNull(app.contentResolver.openInputStream(uri)).use { verifyArchive(app.cacheDir, it) }
                }
                archive = checked
                state.value = ImportState.Preview(checked.data.trainingIds.size, importer.conflicts(checked))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                closeArchive(); state.value = ImportState.Failed(storageErrorMessage(failure, R.string.import_failed))
            }
        }
    }

    fun restore(policy: ConflictPolicy) {
        val preview = state.value as? ImportState.Preview ?: return
        val source = archive ?: return
        state.value = ImportState.Writing
        viewModelScope.launch {
            try {
                state.value = ImportState.Done(importer.restore(source, policy, preview.conflicts))
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                state.value = ImportState.Failed(storageErrorMessage(failure, R.string.import_failed))
            } finally { closeArchive() }
        }
    }

    fun dismiss() { closeArchive(); state.value = ImportState.Idle }
    private fun closeArchive() { archive?.close(); archive = null }
    override fun onCleared() { if (state.value != ImportState.Writing) closeArchive() }
}

@Composable
internal fun ImportBackupAction() {
    val owner = LocalActivity.current as ViewModelStoreOwner
    val model = remember(owner) { ViewModelProvider(owner)[BackupImportModel::class.java] }
    val state by model.state.collectAsState()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(model::read) }
    OutlinedButton(onClick = { picker.launch(arrayOf("application/zip", "application/x-zip-compressed", "application/octet-stream")) }) {
        Text(stringResource(R.string.backup_import))
    }
    when (val current = state) {
        ImportState.Idle -> Unit
        ImportState.Reading, ImportState.Writing -> AlertDialog(onDismissRequest = {}, confirmButton = {}, text = {
            Text(stringResource(if (current == ImportState.Reading) R.string.import_checking else R.string.import_writing))
        })
        is ImportState.Preview -> AlertDialog(onDismissRequest = model::dismiss, title = { Text(stringResource(R.string.backup_import)) },
            text = { Text(stringResource(R.string.import_preview, current.total, current.conflicts.size)) },
            confirmButton = {
                Column {
                    TextButton(onClick = { model.restore(ConflictPolicy.Skip) }) {
                        Text(stringResource(if (current.conflicts.isEmpty()) R.string.import_confirm else R.string.import_skip))
                    }
                    if (current.conflicts.isNotEmpty()) TextButton(onClick = { model.restore(ConflictPolicy.Replace) }) {
                        Text(stringResource(R.string.import_replace))
                    }
                }
            }, dismissButton = { TextButton(onClick = model::dismiss) { Text(stringResource(android.R.string.cancel)) } })
        is ImportState.Failed -> Text(stringResource(current.message))
        is ImportState.Done -> Text(stringResource(R.string.import_done, current.result.added, current.result.replaced, current.result.skipped))
    }
}
