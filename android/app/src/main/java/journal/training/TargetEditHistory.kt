package journal.training

import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class RemovedTargetPoint(val mark: MarkRow, val removedResult: ResultRow?, val previousMarkId: String?)

internal class TargetEditHistory : ViewModel() {
    private val undone = mutableStateMapOf<String, SnapshotStateList<RemovedTargetPoint>>()
    private val writes = Mutex()

    fun nextRedo(seriesId: String) = undone[seriesId]?.lastOrNull()

    suspend fun record(dao: JournalDao, seriesId: String, x: Double, y: Double): Unit = writes.withLock {
        if (dao.recordTargetPoint(seriesId, x, y)) undone.remove(seriesId)
    }

    suspend fun undo(dao: JournalDao, mark: MarkRow): Unit = writes.withLock {
        val edit = dao.removeLastTargetPoint(mark.seriesId, mark.id) ?: return@withLock
        undone.getOrPut(mark.seriesId) { mutableStateListOf() }.add(edit)
    }

    suspend fun redo(dao: JournalDao, edit: RemovedTargetPoint): Unit = writes.withLock {
        val seriesId = edit.mark.seriesId
        val stack = undone[seriesId] ?: return@withLock
        if (stack.lastOrNull() == edit && dao.restoreTargetPoint(edit)) {
            stack.removeAt(stack.lastIndex)
            if (stack.isEmpty()) undone.remove(seriesId)
        }
    }
}
