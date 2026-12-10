package journal.training

import android.app.Application
import android.net.Uri
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewModelScope
import java.io.IOException
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

internal class BackupExportModel(app: Application) : AndroidViewModel(app) {
    val status = MutableStateFlow<Int?>(null)

    fun export(dao: JournalDao, destination: Uri) {
        if (status.value == R.string.backup_writing) return
        status.value = R.string.backup_writing
        viewModelScope.launch {
            val app = getApplication<Application>()
            try {
                exportJournal(dao, SeriesPhotos(app.filesDir), app.cacheDir, TrainingDraftStore(app)::backupValues) {
                    app.contentResolver.openOutputStream(destination, "wt") ?: throw IOException("Cannot open document")
                }
                status.value = R.string.backup_written
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                status.value = storageErrorMessage(failure, R.string.backup_failed)
            }
        }
    }
}

@Composable
internal fun BackupActions(dao: JournalDao) {
    val owner = LocalActivity.current as ViewModelStoreOwner
    val export = remember(owner) { ViewModelProvider(owner)[BackupExportModel::class.java] }
    val status by export.status.collectAsState()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) export.export(dao, uri)
    }
    OutlinedButton(enabled = status != R.string.backup_writing, onClick = {
        export.status.value = null
        picker.launch("journal-${LocalDate.now()}.zip")
    }) { Text(stringResource(R.string.backup_export)) }
    status?.let { Text(stringResource(it)) }
    ImportBackupAction()
}
