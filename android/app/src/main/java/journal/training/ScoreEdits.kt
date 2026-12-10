package journal.training

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow
import org.json.JSONArray
import java.util.UUID

enum class ScoreChange { Append, Replace, Delete }

@Entity(
    tableName = "score_undo",
    foreignKeys = [ForeignKey(SeriesRow::class, ["id"], ["seriesId"], onDelete = ForeignKey.CASCADE)],
)
data class ScoreUndo(
    @PrimaryKey val seriesId: String,
    val operationId: String,
    val change: ScoreChange,
    val appendedCount: Int = 0,
    val resultId: String? = null,
    val previousValue: String? = null,
    val position: Int? = null,
    val linkedMarks: String? = null,
)

/** One durable undo per series. JournalDao appends and records its undo in the same transaction. */
abstract class ScoreEdits {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    protected abstract suspend fun rememberUndo(action: ScoreUndo)

    @Query("SELECT * FROM score_undo WHERE seriesId = :seriesId")
    abstract fun observeUndo(seriesId: String): Flow<ScoreUndo?>

    @Query("SELECT * FROM score_undo WHERE seriesId = :seriesId AND operationId = :id")
    protected abstract suspend fun undoAction(seriesId: String, id: String): ScoreUndo?

    @Query("DELETE FROM score_undo WHERE seriesId = :seriesId")
    protected abstract suspend fun clearUndo(seriesId: String)

    @Query("SELECT * FROM results WHERE id = :id")
    protected abstract suspend fun resultById(id: String): ResultRow?

    @Insert abstract suspend fun insertResult(row: ResultRow)

    @Query("UPDATE results SET value = :value WHERE seriesId = :seriesId AND id = :id")
    protected abstract suspend fun setValue(seriesId: String, id: String, value: String): Int

    @Query("SELECT id FROM marks WHERE seriesId = :seriesId AND resultId = :id")
    protected abstract suspend fun linkedMarks(seriesId: String, id: String): List<String>

    @Query("UPDATE marks SET resultId = NULL WHERE seriesId = :seriesId AND resultId IN (:ids)")
    protected abstract suspend fun detachMarks(seriesId: String, ids: List<String>)

    @Query("DELETE FROM results WHERE seriesId = :seriesId AND id IN (:ids)")
    protected abstract suspend fun removeResults(seriesId: String, ids: List<String>)

    @Query("UPDATE marks SET resultId = :resultId WHERE seriesId = :seriesId AND resultId IS NULL AND id IN (:ids)")
    protected abstract suspend fun reattachMarks(seriesId: String, resultId: String, ids: List<String>)

    @Transaction
    open suspend fun replaceResult(seriesId: String, id: String, value: String): Int {
        val old = resultById(id)?.takeIf { it.seriesId == seriesId } ?: return 0
        val parsed = requireNotNull(parseScore(value))
        if (old.value != parsed) {
            setValue(seriesId, id, parsed)
            rememberUndo(ScoreUndo(seriesId, UUID.randomUUID().toString(), ScoreChange.Replace,
                resultId = id, previousValue = old.value))
        }
        return 1
    }

    @Transaction
    open suspend fun deleteResult(seriesId: String, id: String) {
        val old = resultById(id)?.takeIf { it.seriesId == seriesId } ?: return
        val marks = linkedMarks(seriesId, id)
        detachMarks(seriesId, listOf(id))
        removeResults(seriesId, listOf(id))
        rememberUndo(ScoreUndo(seriesId, UUID.randomUUID().toString(), ScoreChange.Delete,
            resultId = id, previousValue = old.value, position = old.position,
            linkedMarks = JSONArray(marks).toString()))
    }

    @Transaction
    open suspend fun undoLast(seriesId: String, expectedActionId: String): String? {
        // A duplicated or outdated UI event must not undo the next edit.
        val undo = undoAction(seriesId, expectedActionId) ?: return null
        when (undo.change) {
            ScoreChange.Append -> {
                // Appended result IDs are stable across retries of the same submission.
                (0 until undo.appendedCount).asSequence().map { "${undo.operationId}/$it" }
                    .chunked(500).forEach { ids ->
                        detachMarks(seriesId, ids)
                        removeResults(seriesId, ids)
                    }
            }
            ScoreChange.Replace -> setValue(seriesId, checkNotNull(undo.resultId), checkNotNull(undo.previousValue))
            ScoreChange.Delete -> {
                val id = checkNotNull(undo.resultId)
                insertResult(ResultRow(id, seriesId, checkNotNull(undo.position), checkNotNull(undo.previousValue)))
                val marks = JSONArray(checkNotNull(undo.linkedMarks))
                (0 until marks.length()).asSequence().map { marks.getString(it) }.chunked(500)
                    .forEach { ids -> reattachMarks(seriesId, id, ids) }
            }
        }
        clearUndo(seriesId)
        return undo.resultId
    }
}
