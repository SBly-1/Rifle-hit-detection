package journal.training

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.Upsert
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow
import java.util.UUID

@Database(
    entities = [TrainingRow::class, SeriesRow::class, ResultRow::class, AttachmentRow::class, MarkRow::class, ScoreUndo::class, MarkUndo::class, ImportDraftBatch::class],
    version = 6,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3, spec = AssignMarkPages::class), AutoMigration(from = 3, to = 4), AutoMigration(from = 4, to = 5), AutoMigration(from = 5, to = 6)],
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
        SELECT t.date, AVG(r.value) AS average, COUNT(*) AS shots
        FROM trainings t
        JOIN series s ON s.trainingId = t.id
        JOIN results r ON r.seriesId = s.id
        WHERE t.date >= :firstDay AND t.date < :endExclusive
        GROUP BY t.date ORDER BY t.date
    """)
    abstract fun observeDailyResults(firstDay: String, endExclusive: String): Flow<List<DailyResults>>

    @Query("""
        SELECT r.id AS resultId, t.id AS trainingId, t.date AS date, t.time AS time,
               s.name AS seriesName, r.value AS value
        FROM results AS r
        JOIN series AS s ON s.id = r.seriesId
        JOIN trainings AS t ON t.id = s.trainingId
        WHERE t.date >= :firstDay AND t.date < :endExclusive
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
    @Upsert abstract suspend fun saveTraining(row: TrainingRow)
    @Update abstract suspend fun updateTraining(row: TrainingRow)

    @Query("DELETE FROM trainings WHERE id = :id")
    abstract suspend fun deleteTraining(id: String)

    @Query("SELECT * FROM series WHERE trainingId = :trainingId ORDER BY position")
    abstract fun observeSeries(trainingId: String): Flow<List<SeriesRow>>

    @Query("SELECT * FROM series WHERE id = :seriesId")
    abstract fun observeSeriesRow(seriesId: String): Flow<SeriesRow?>

    open suspend fun refreshTargetCenter(seriesId: String) {
        recalculateTargetCenter(seriesId)
    }

    @Transaction
    @Query("SELECT * FROM series WHERE trainingId = :trainingId ORDER BY position")
    abstract fun observeSeriesWithScores(trainingId: String): Flow<List<SeriesWithScores>>

    @Query("SELECT COALESCE(MAX(position), -1) + 1 FROM series WHERE trainingId = :trainingId")
    protected abstract suspend fun nextPosition(trainingId: String): Int

    @Insert protected abstract suspend fun insertSeries(row: SeriesRow)

    @Query("SELECT position FROM series WHERE trainingId = :trainingId")
    protected abstract suspend fun seriesPositions(trainingId: String): List<Int>

    @Insert protected abstract suspend fun insertSeries(rows: List<SeriesRow>)

    @Transaction
    open suspend fun prepareTrainingSeries(training: TrainingRow) {
        saveTraining(training)
        ensureTrainingSeries(training)
    }

    @Transaction
    open suspend fun ensureTrainingSeries(training: TrainingRow) {
        val existing = seriesPositions(training.id).toHashSet()
        val count = training.plannedSeries ?: if (existing.isEmpty()) 1 else 0
        (0 until count).asSequence().filterNot(existing::contains).chunked(128).forEach { positions ->
            insertSeries(positions.map { SeriesRow(UUID.randomUUID().toString(), training.id, it) })
        }
    }

    @Transaction
    open suspend fun addSeries(trainingId: String, name: String?, minPosition: Int = 0): String {
        val id = UUID.randomUUID().toString()
        insertSeries(SeriesRow(id, trainingId, maxOf(minPosition, nextPosition(trainingId)), name))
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

    @Query("""
        SELECT r.value FROM series AS selected
        JOIN series AS earlier ON earlier.trainingId = selected.trainingId AND earlier.position < selected.position
        JOIN results AS r ON r.seriesId = earlier.id
        WHERE selected.id = :seriesId
    """)
    abstract fun observeEarlierSeriesValues(seriesId: String): Flow<List<String>>

    @Query("""
        SELECT t.date AS date, m.seriesId AS seriesId, t.id AS trainingId, m.x AS x, m.y AS y
        FROM marks AS m
        JOIN series AS s ON s.id = m.seriesId
        JOIN trainings AS t ON t.id = s.trainingId
        WHERE m.page = 'Target' AND t.date >= :firstDay AND t.date < :endExclusive
        ORDER BY t.date, m.seriesId, m.position
    """)
    abstract fun observeTargetGroupPoints(firstDay: String, endExclusive: String): Flow<List<TargetGroupPoint>>

    @Query("""
        SELECT DISTINCT t.id AS id, t.date AS date, t.time AS time, t.title AS title
        FROM trainings AS t
        JOIN series AS s ON s.trainingId = t.id
        JOIN marks AS m ON m.seriesId = s.id AND m.page = 'Target'
        ORDER BY t.date DESC, t.time DESC, t.id
    """)
    abstract fun observeTargetTrainingOptions(): Flow<List<TargetTrainingOption>>

    @Query("""
        SELECT m.x AS x, m.y AS y
        FROM marks AS m
        JOIN series AS s ON s.id = m.seriesId
        WHERE s.trainingId = :trainingId AND m.page = 'Target'
        ORDER BY s.position, m.position
    """)
    abstract fun observeTrainingHotspotPoints(trainingId: String): Flow<List<TrainingHotspotPoint>>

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

    @Query("SELECT * FROM trainings WHERE id = :id")
    protected abstract suspend fun voiceTraining(id: String): TrainingRow?

    @Query("""
        SELECT s.* FROM series s WHERE trainingId = :id AND
          (:perSeries IS NULL OR (SELECT COUNT(*) FROM results WHERE seriesId = s.id) < :perSeries)
        ORDER BY position LIMIT 1
    """)
    protected abstract suspend fun nextVoiceSeries(id: String, perSeries: Int?): SeriesRow?

    @Query("""
        SELECT r.* FROM results r JOIN series s ON s.id = r.seriesId WHERE s.trainingId = :id
        ORDER BY s.position DESC, r.position DESC LIMIT 1
    """)
    protected abstract suspend fun lastVoiceResult(id: String): ResultRow?

    @Query("""
        SELECT * FROM results WHERE seriesId = (
            SELECT s.id FROM series s WHERE s.trainingId = :id
              AND EXISTS (SELECT 1 FROM results WHERE seriesId = s.id)
            ORDER BY s.position DESC LIMIT 1
        ) ORDER BY position
    """)
    abstract fun observeLastVoiceSeriesResults(id: String): Flow<List<ResultRow>>

    @Transaction
    internal open suspend fun recordVoicePhrase(seed: TrainingRow, phrase: VoicePhrase) {
        val existing = voiceTraining(seed.id)
        if (phrase.undo) {
            val result = lastVoiceResult(seed.id) ?: return
            linkedMarks(result.seriesId, result.id).forEach { removeMark(it) }
            removeResults(result.seriesId, listOf(result.id))
            recalculateTargetCenter(result.seriesId)
            return
        }
        phrase.previousHour?.let { hour ->
            val result = lastVoiceResult(seed.id)
            val point = result?.value?.toIntOrNull()?.let { VoiceShot(it, hour).point() }
            if (result != null && point != null) {
                val markId = linkedMarks(result.seriesId, result.id).firstOrNull()
                if (markId != null) setCoordinates(markId, point.first, point.second)
                else insertVoiceMark(result, point)
                if (markId != null) recalculateTargetCenter(result.seriesId)
            }
            if (phrase.shots.isEmpty() && phrase.series == null && phrase.perSeries == null && phrase.title == null) return
        }
        val base = existing ?: seed
        // A plan can arrive in several utterances, even after the first score.
        val planned = base.plannedSeries ?: phrase.series?.let { requested ->
            if (existing == null) requested else maxOf(requested, nextPosition(base.id))
        }
        val training = base.copy(title = phrase.title ?: base.title, plannedSeries = planned,
            shotsPerSeries = base.shotsPerSeries ?: phrase.perSeries)
        if (existing != training) prepareTrainingSeries(training)
        for (shot in phrase.shots) {
            val seriesId = nextVoiceSeries(training.id, training.shotsPerSeries)?.id
                ?: if (training.plannedSeries == null) addSeries(training.id, null) else break
            val result = ResultRow(seriesId = seriesId, position = nextResultPosition(seriesId),
                value = shot.score.toString())
            insertResult(result)
            shot.point()?.let { insertVoiceMark(result, it) }
        }
    }

    private suspend fun insertVoiceMark(result: ResultRow, point: Pair<Double, Double>) {
        insertMark(MarkRow(seriesId = result.seriesId, page = MarkPage.Target,
            position = nextMarkPosition(result.seriesId, MarkPage.Target), x = point.first, y = point.second,
            resultId = result.id))
        recalculateTargetCenter(result.seriesId)
    }

    @Query("""
        SELECT EXISTS(SELECT 1 FROM series s JOIN trainings t ON s.trainingId = t.id
            WHERE s.id = :seriesId AND (t.shotsPerSeries IS NULL OR
                (SELECT COUNT(*) FROM results WHERE seriesId = s.id) < t.shotsPerSeries))
    """)
    protected abstract suspend fun canRecordTargetPoint(seriesId: String): Boolean

    @Transaction
    open suspend fun recordTargetPoint(seriesId: String, x: Double, y: Double): Boolean {
        if (!canRecordTargetPoint(seriesId)) return false
        val result = ResultRow(seriesId = seriesId, position = nextResultPosition(seriesId),
            value = AirRifleTarget.score(x, y).toString())
        insertResult(result)
        insertMark(MarkRow(seriesId = seriesId, page = MarkPage.Target,
            position = nextMarkPosition(seriesId, MarkPage.Target), x = x, y = y, resultId = result.id))
        recalculateTargetCenter(seriesId)
        return true
    }

    @Query("SELECT * FROM marks WHERE seriesId = :seriesId AND page = 'Target' ORDER BY position DESC LIMIT 1")
    protected abstract suspend fun lastTargetPoint(seriesId: String): MarkRow?

    @Transaction
    open suspend fun removeLastTargetPoint(seriesId: String, expectedId: String): RemovedTargetPoint? {
        val last = lastTargetPoint(seriesId)?.takeIf { it.id == expectedId } ?: return null
        removeMark(last.id)
        val removedResult = last.resultId?.takeIf { linkedMarks(seriesId, it).isEmpty() }?.let { id ->
            resultById(id)?.also { removeResults(seriesId, listOf(id)) }
        }
        recalculateTargetCenter(seriesId)
        return RemovedTargetPoint(last, removedResult, lastTargetPoint(seriesId)?.id)
    }

    @Transaction
    open suspend fun restoreTargetPoint(edit: RemovedTargetPoint): Boolean {
        val point = edit.mark
        if (lastTargetPoint(point.seriesId)?.id != edit.previousMarkId) return false
        val result = edit.removedResult
        if (result != null) {
            if (!canRecordTargetPoint(point.seriesId)) return false
            insertResult(result)
        } else if (point.resultId != null && resultById(point.resultId)?.seriesId != point.seriesId) {
            return false
        }
        insertMark(point)
        recalculateTargetCenter(point.seriesId)
        return true
    }

    @Query("SELECT * FROM attachments WHERE seriesId = :seriesId")
    abstract suspend fun attachment(seriesId: String): AttachmentRow?

    @Query("SELECT * FROM marks WHERE seriesId = :seriesId ORDER BY position")
    abstract suspend fun marks(seriesId: String): List<MarkRow>
}
