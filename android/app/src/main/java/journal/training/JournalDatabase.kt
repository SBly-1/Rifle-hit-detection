package journal.training

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import java.util.UUID

@Database(
    entities = [TrainingRow::class, SeriesRow::class, ResultRow::class, AttachmentRow::class, MarkRow::class, ScoreUndo::class, MarkUndo::class, ImportDraftBatch::class],
    version = 4,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3, spec = AssignMarkPages::class), AutoMigration(from = 3, to = 4)],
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

class AssignMarkPages : AutoMigrationSpec {
    override fun onPostMigrate(db: SupportSQLiteDatabase) {
        // Existing marks used the series photo when one existed and the blank sheet otherwise.
        db.execSQL("UPDATE marks SET page = 'Sheet' WHERE NOT EXISTS (SELECT 1 FROM attachments WHERE attachments.seriesId = marks.seriesId)")
    }
}

@Dao
abstract class JournalDao : ImportQueries() {
    @Query("SELECT * FROM trainings ORDER BY date DESC, time DESC, id")
    abstract fun observeTrainings(): Flow<List<TrainingRow>>

    @Query("""
        SELECT t.*, (SELECT COUNT(*) FROM series AS s WHERE s.trainingId = t.id) AS seriesCount
        FROM trainings AS t
    """)
    abstract fun observeHistory(): Flow<List<HistoryEntry>>

    @Query("""
        SELECT r.id AS resultId, t.id AS trainingId, t.date AS date, t.time AS time,
               s.name AS seriesName, r.value AS value
        FROM results AS r
        JOIN series AS s ON s.id = r.seriesId
        JOIN trainings AS t ON t.id = s.trainingId
        WHERE t.completed = 1 AND t.date >= :firstDay AND t.date < :endExclusive
          AND t.title = :exercise
        ORDER BY t.date, t.time, t.id, s.position, r.position
    """)
    abstract fun observePeriodScores(firstDay: String, endExclusive: String, exercise: String): Flow<List<PeriodScore>>

    @Query("""
        SELECT s.id AS seriesId, s.trainingId, t.title AS exercise, t.date, t.time,
               t.completed, (SELECT COUNT(*) FROM series AS earlier
                 WHERE earlier.trainingId = s.trainingId AND earlier.position < s.position) AS position,
               s.name AS seriesName, r.value
        FROM series AS s
        JOIN trainings AS t ON t.id = s.trainingId
        LEFT JOIN results AS r ON r.seriesId = s.id
        ORDER BY t.date DESC, t.time DESC, t.id, s.position, r.position
    """)
    abstract fun observeSeriesScoreRows(): Flow<List<SeriesScoreRow>>

    @Insert abstract suspend fun insertTraining(row: TrainingRow)
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    protected abstract suspend fun insertTrainingIfMissing(row: TrainingRow)
    @Update abstract suspend fun updateTraining(row: TrainingRow)

    @Query("DELETE FROM trainings WHERE id = :id")
    abstract suspend fun deleteTraining(id: String)

    @Query("SELECT * FROM series WHERE trainingId = :trainingId ORDER BY position")
    abstract fun observeSeries(trainingId: String): Flow<List<SeriesRow>>

    @Transaction
    @Query("SELECT * FROM series WHERE trainingId = :trainingId ORDER BY position")
    abstract fun observeSeriesWithScores(trainingId: String): Flow<List<SeriesWithScores>>

    @Query("SELECT COALESCE(MAX(position), -1) + 1 FROM series WHERE trainingId = :trainingId")
    protected abstract suspend fun nextPosition(trainingId: String): Int

    @Insert protected abstract suspend fun insertSeries(row: SeriesRow)

    @Query("SELECT id FROM series WHERE trainingId = :trainingId ORDER BY position LIMIT 1")
    protected abstract suspend fun firstSeriesId(trainingId: String): String?

    @Transaction
    open suspend fun startFirstSeries(training: TrainingRow): String {
        insertTrainingIfMissing(training)
        return firstSeriesId(training.id) ?: addSeries(training.id, null)
    }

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

    @Query("UPDATE marks SET resultId = :resultId, value = NULL WHERE id = :id")
    protected abstract suspend fun setMarkResult(id: String, resultId: String?)

    /** Score values are stored once in results. Unlinking a mark preserves the journal entry. */
    @Transaction
    open suspend fun confirmMarkScore(
        seriesId: String, page: MarkPage, markId: String, choice: MarkScoreChoice,
    ): Boolean {
        val point = mark(seriesId, page, markId) ?: return false
        val link = when (choice) {
            MarkScoreChoice.Empty -> null
            is MarkScoreChoice.Existing -> {
                val target = resultById(choice.resultId) ?: return false
                if (target.seriesId != seriesId) return false
                target.id
            }
            is MarkScoreChoice.Entered -> {
                val value = parseScore(choice.value) ?: return false
                if (point.resultId == null) {
                    appendResults(seriesId, listOf(value)).single().id
                } else {
                    if (replaceResult(seriesId, point.resultId, value) != 1) return false
                    point.resultId
                }
            }
        }
        if (link != point.resultId || point.value != null) setMarkResult(markId, link)
        return true
    }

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

    @Query("SELECT EXISTS(SELECT 1 FROM marks WHERE seriesId = :seriesId AND page = :page)")
    protected abstract suspend fun pageHasMarks(seriesId: String, page: MarkPage): Boolean

    @Transaction
    open suspend fun attachFirstPhoto(row: AttachmentRow): Boolean {
        if (attachment(row.seriesId) != null || pageHasMarks(row.seriesId, MarkPage.Photo)) return false
        insertAttachment(row)
        return true
    }

    @Query("UPDATE attachments SET id = :newId, fileRef = :fileRef WHERE seriesId = :seriesId AND id = :expectedId")
    protected abstract suspend fun swapAttachment(seriesId: String, expectedId: String, newId: String, fileRef: String): Int

    @Query("DELETE FROM marks WHERE seriesId = :seriesId AND page = :page")
    protected abstract suspend fun clearPageMarks(seriesId: String, page: MarkPage)

    @Transaction
    open suspend fun replacePhoto(row: AttachmentRow, expectedId: String): Boolean {
        if (swapAttachment(row.seriesId, expectedId, row.id, row.fileRef) != 1) return false
        clearPageMarks(row.seriesId, MarkPage.Photo)
        clearMarkUndo(row.seriesId, MarkPage.Photo)
        return true
    }

    @Insert abstract suspend fun insertAttachment(row: AttachmentRow)

    @Query("SELECT * FROM results WHERE seriesId = :seriesId ORDER BY position")
    abstract suspend fun results(seriesId: String): List<ResultRow>

    @Transaction
    open suspend fun recordTargetPoint(seriesId: String, x: Double, y: Double) {
        val result = ResultRow(seriesId = seriesId, position = nextResultPosition(seriesId),
            value = AirRifleTarget.score(x, y).toString())
        insertResult(result)
        insertMark(MarkRow(seriesId = seriesId, page = MarkPage.Target,
            position = nextMarkPosition(seriesId, MarkPage.Target), x = x, y = y, resultId = result.id))
    }

    @Query("SELECT * FROM marks WHERE seriesId = :seriesId AND page = 'Target' ORDER BY position DESC LIMIT 1")
    protected abstract suspend fun lastTargetPoint(seriesId: String): MarkRow?

    @Transaction
    open suspend fun removeLastTargetPoint(seriesId: String, expectedId: String) {
        val last = lastTargetPoint(seriesId)?.takeIf { it.id == expectedId } ?: return
        removeMark(last.id)
        last.resultId?.let { id ->
            if (linkedMarks(seriesId, id).isEmpty()) removeResults(seriesId, listOf(id))
        }
    }

    @Query("SELECT * FROM attachments WHERE seriesId = :seriesId")
    abstract suspend fun attachment(seriesId: String): AttachmentRow?

    @Query("SELECT * FROM marks WHERE seriesId = :seriesId ORDER BY position")
    abstract suspend fun marks(seriesId: String): List<MarkRow>
}
