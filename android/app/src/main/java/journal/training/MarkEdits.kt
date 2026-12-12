package journal.training

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow
import java.util.UUID

enum class MarkChange { Add, Move, Delete }

@Entity(
    tableName = "mark_undo",
    primaryKeys = ["seriesId", "page"],
    foreignKeys = [ForeignKey(SeriesRow::class, ["id"], ["seriesId"], onDelete = ForeignKey.CASCADE)],
)
data class MarkUndo(
    val seriesId: String,
    val page: MarkPage,
    val operationId: String,
    val change: MarkChange,
    val markId: String,
    val position: Int,
    val x: Double,
    val y: Double,
    val value: String?,
    val resultId: String?,
)

abstract class MarkEdits : ScoreEdits() {
    @Query("SELECT * FROM marks WHERE seriesId = :seriesId AND page = :page ORDER BY position")
    abstract fun observeMarks(seriesId: String, page: MarkPage): Flow<List<MarkRow>>

    @Query("SELECT * FROM mark_undo WHERE seriesId = :seriesId AND page = :page")
    abstract fun observeMarkUndo(seriesId: String, page: MarkPage): Flow<MarkUndo?>

    @Query("SELECT * FROM marks WHERE seriesId = :seriesId AND page = :page AND id = :id")
    protected abstract suspend fun mark(seriesId: String, page: MarkPage, id: String): MarkRow?

    @Query("SELECT COALESCE(MAX(position), -1) + 1 FROM marks WHERE seriesId = :seriesId AND page = :page")
    protected abstract suspend fun nextMarkPosition(seriesId: String, page: MarkPage): Int

    @Insert abstract suspend fun insertMark(row: MarkRow)

    @Query("UPDATE marks SET x = :x, y = :y WHERE id = :id")
    protected abstract suspend fun setCoordinates(id: String, x: Double, y: Double)

    @Query("DELETE FROM marks WHERE id = :id")
    protected abstract suspend fun removeMark(id: String)

    @Query("SELECT * FROM marks WHERE seriesId = :seriesId AND page = 'Target'")
    protected abstract suspend fun targetPoints(seriesId: String): List<MarkRow>

    @Query("UPDATE series SET centerX = :x, centerY = :y WHERE id = :id")
    protected abstract suspend fun updateSeriesCenter(id: String, x: Double?, y: Double?)

    protected suspend fun recalculateTargetCenter(seriesId: String) {
        val points = targetPoints(seriesId)
        if (points.isEmpty()) {
            updateSeriesCenter(seriesId, null, null)
        } else {
            val center = AirRifleTarget.groupCenter(points.map { it.x to it.y })
            updateSeriesCenter(seriesId, center?.first, center?.second)
        }
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun rememberMarkUndo(undo: MarkUndo)

    @Query("SELECT * FROM mark_undo WHERE seriesId = :seriesId AND page = :page AND operationId = :operation")
    protected abstract suspend fun markUndo(seriesId: String, page: MarkPage, operation: String): MarkUndo?

    @Query("DELETE FROM mark_undo WHERE seriesId = :seriesId AND page = :page")
    protected abstract suspend fun clearMarkUndo(seriesId: String, page: MarkPage)

    private suspend fun record(row: MarkRow, change: MarkChange) {
        rememberMarkUndo(MarkUndo(row.seriesId, row.page, UUID.randomUUID().toString(), change,
            row.id, row.position, row.x, row.y, row.value, row.resultId))
    }

    @Transaction
    open suspend fun addMark(seriesId: String, page: MarkPage, x: Double, y: Double): String {
        val row = MarkRow(seriesId = seriesId, page = page, position = nextMarkPosition(seriesId, page), x = x, y = y)
        insertMark(row)
        record(row, MarkChange.Add)
        if (page == MarkPage.Target) recalculateTargetCenter(seriesId)
        return row.id
    }

    @Transaction
    open suspend fun moveMark(seriesId: String, page: MarkPage, id: String, x: Double, y: Double) {
        require(x in 0.0..1.0 && y in 0.0..1.0)
        val old = mark(seriesId, page, id) ?: return
        if (old.x == x && old.y == y) return
        setCoordinates(id, x, y)
        record(old, MarkChange.Move)
        if (page == MarkPage.Target) recalculateTargetCenter(seriesId)
    }

    @Transaction
    open suspend fun deleteMark(seriesId: String, page: MarkPage, id: String) {
        val old = mark(seriesId, page, id) ?: return
        removeMark(id)
        record(old, MarkChange.Delete)
        if (page == MarkPage.Target) recalculateTargetCenter(seriesId)
    }

    @Transaction
    open suspend fun undoMark(seriesId: String, page: MarkPage, operation: String): String? {
        val undo = markUndo(seriesId, page, operation) ?: return null
        when (undo.change) {
            MarkChange.Add -> removeMark(undo.markId)
            MarkChange.Move -> setCoordinates(undo.markId, undo.x, undo.y)
            MarkChange.Delete -> {
                val link = undo.resultId?.let { resultById(it) }?.takeIf { it.seriesId == seriesId }?.id
                insertMark(MarkRow(undo.markId, seriesId, undo.position, undo.x, undo.y, undo.value, link, page))
            }
        }
        clearMarkUndo(seriesId, page)
        if (page == MarkPage.Target) recalculateTargetCenter(seriesId)
        return undo.markId.takeUnless { undo.change == MarkChange.Add }
    }
}
