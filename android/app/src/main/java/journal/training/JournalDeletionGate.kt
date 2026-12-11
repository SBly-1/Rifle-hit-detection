package journal.training

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first

/** Keep requested rows hidden until both Room and the editing buffers reflect the deletion. */
@Composable
internal fun JournalDeletionGate(
    dao: JournalDao,
    drafts: TrainingDraftStore,
    history: State<List<HistoryEntry>?>,
    content: @Composable (pending: Set<String>, refreshRequests: () -> Unit) -> Unit,
) {
    var pending by remember(drafts) { mutableStateOf(drafts.pendingDeletions().toSet()) }
    var retry by remember { mutableIntStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    val id = pending.firstOrNull()
    LaunchedEffect(id, retry) {
        if (id == null) return@LaunchedEffect
        failed = false
        try {
            dao.deleteTraining(id)
            check(drafts.finishDeletion(id))
            snapshotFlow { history.value }.first { rows -> rows != null && rows.none { it.training.id == id } }
            pending = pending - id
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }

    content(pending) { pending = pending + drafts.pendingDeletions() }
    if (failed) AlertDialog(
        onDismissRequest = {},
        text = { Text(stringResource(R.string.delete_training_error)) },
        confirmButton = {
            TextButton(onClick = { retry++ }) { Text(stringResource(R.string.retry_training_deletion)) }
        },
    )
}
