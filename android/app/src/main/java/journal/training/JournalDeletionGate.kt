package journal.training

import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.CancellationException

/** Replay committed deletion requests before exposing editable cards, including after process death. */
@Composable
internal fun JournalDeletionGate(
    dao: JournalDao,
    drafts: TrainingDraftStore,
    content: @Composable (refreshRequests: () -> Unit) -> Unit,
) {
    var pending by remember(drafts) { mutableStateOf(drafts.pendingDeletions()) }
    var retry by remember { mutableStateOf(0) }
    var failed by remember { mutableStateOf(false) }
    val screens = rememberSaveableStateHolder()
    if (pending.isEmpty()) {
        screens.SaveableStateProvider("journal") { content { pending = drafts.pendingDeletions() } }
        return
    }

    LaunchedEffect(pending, retry) {
        failed = false
        try {
            for (id in pending) {
                dao.deleteTraining(id)
                check(drafts.finishDeletion(id))
            }
            pending = drafts.pendingDeletions()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            failed = true
        }
    }
    Column(Modifier.safeDrawingPadding()) {
        if (failed) {
            Text(stringResource(R.string.delete_training_error))
            TextButton(onClick = { retry++ }) { Text(stringResource(R.string.retry_training_deletion)) }
        } else {
            CircularProgressIndicator()
        }
    }
}
