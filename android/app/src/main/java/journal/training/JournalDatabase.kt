package journal.training

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import java.util.UUID

@Database(
    entities = [TrainingRow::class, SeriesRow::class, ResultRow::class, AttachmentRow::class, MarkRow::class, ScoreUndo::class],
    version = 2,
    autoMigrations = [AutoMigration(from = 1, to = 2)],
)
abstract class JournalDatabase : RoomDatabase() {
    abstract fun journalDao(): JournalDao

    companion object {
        @Volatile private var instance: JournalDatabase? = null

        fun get(context: Context): JournalDatabase = instance ?: synchronized(this) {
            instance ?: Room.databaseBuilder(context.applicationContext, JournalDatabase::class.java, "journal.db")
                .build().also { instance = it }
        }
    }
}

@Dao
abstract class JournalDao : ScoreEdits() {
    @Query("SELECT * FROM trainings ORDER BY date DESC, time DESC, id")
    abstract fun observeTrainings(): Flow<List<TrainingRow>>

    @Insert abstract suspend fun insertTraining(row: TrainingRow)
    @Update abstract suspend fun updateTraining(row: TrainingRow)

    @Query("DELETE FROM trainings WHERE id = :id")
    abstract suspend fun deleteTraining(id: String)

    @Query("SELECT * FROM series WHERE trainingId = :trainingId ORDER BY position")
    abstract fun observeSeries(trainingId: String): Flow<List<SeriesRow>>

    @Query("SELECT COALESCE(MAX(position), -1) + 1 FROM series WHERE trainingId = :trainingId")
    protected abstract suspend fun nextPosition(trainingId: String): Int

    @Insert protected abstract suspend fun insertSeries(row: SeriesRow)

    @Transaction
    open suspend fun addSeries(trainingId: String, name: String?): String {
        val id = UUID.randomUUID().toString()
        insertSeries(SeriesRow(id, trainingId, nextPosition(trainingId), name))
        return id
    }

    @Query("UPDATE series SET name = :name WHERE id = :id")
    abstract suspend fun renameSeries(id: String, name: String?)

    @Query("DELETE FROM series WHERE id = :id")
    abstract suspend fun deleteSeries(id: String)

    @Query("SELECT COUNT(*) FROM results WHERE seriesId = :seriesId")
    abstract fun observeResultCount(seriesId: String): Flow<Int>

    @Query("SELECT * FROM results WHERE seriesId = :seriesId ORDER BY position")
    abstract fun observeResults(seriesId: String): Flow<List<ResultRow>>

    @Query("SELECT COALESCE(MAX(position), -1) + 1 FROM results WHERE seriesId = :seriesId")
    protected abstract suspend fun nextResultPosition(seriesId: String): Int

    suspend fun appendResults(seriesId: String, values: List<String>): List<ResultRow> =
        appendSubmission(seriesId, values, UUID.randomUUID().toString())

    // The operation ID survives retries, including a process restart after the Room commit.
    @Transaction
    open suspend fun appendSubmission(seriesId: String, values: List<String>, operationId: String): List<ResultRow> {
        require(values.isNotEmpty())
        val canonical = values.map { requireNotNull(parseScore(it)) }
        val firstId = "$operationId/0"
        if (resultById(firstId) != null) {
            return canonical.mapIndexed { index, value ->
                checkNotNull(resultById("$operationId/$index")).also {
                    check(it.seriesId == seriesId && it.value == value)
                }
            }
        }
        val firstPosition = nextResultPosition(seriesId)
        val rows = canonical.mapIndexed { index, value ->
            ResultRow("$operationId/$index", seriesId, firstPosition + index, value)
        }
        insertResults(rows)
        rememberUndo(ScoreUndo(seriesId, operationId, ScoreChange.Append, appendedCount = rows.size))
        return rows
    }

    @Insert protected abstract suspend fun insertResults(rows: List<ResultRow>)

    @Query("SELECT * FROM attachments WHERE seriesId = :seriesId")
    abstract fun observeAttachment(seriesId: String): Flow<AttachmentRow?>

    @Query("SELECT fileRef FROM attachments")
    abstract fun observePhotoRefs(): Flow<List<String>>

    @Query("SELECT fileRef FROM attachments")
    abstract suspend fun photoRefs(): List<String>

    @Query("SELECT EXISTS(SELECT 1 FROM marks WHERE seriesId = :seriesId)")
    protected abstract suspend fun sheetHasMarks(seriesId: String): Boolean

    @Transaction
    open suspend fun attachToEmptySheet(row: AttachmentRow): Boolean {
        if (attachment(row.seriesId) != null || sheetHasMarks(row.seriesId)) return false
        insertAttachment(row)
        return true
    }

    @Insert abstract suspend fun insertAttachment(row: AttachmentRow)
    @Insert abstract suspend fun insertMark(row: MarkRow)

    @Query("SELECT * FROM results WHERE seriesId = :seriesId ORDER BY position")
    abstract suspend fun results(seriesId: String): List<ResultRow>

    @Query("SELECT * FROM attachments WHERE seriesId = :seriesId")
    abstract suspend fun attachment(seriesId: String): AttachmentRow?

    @Query("SELECT * FROM marks WHERE seriesId = :seriesId ORDER BY position")
    abstract suspend fun marks(seriesId: String): List<MarkRow>
}
