package journal.training

import androidx.room.Query
import androidx.room.Transaction

data class BackupSnapshot(
    val trainings: List<TrainingRow>,
    val series: List<SeriesRow>,
    val results: List<ResultRow>,
    val attachments: List<AttachmentRow>,
    val marks: List<MarkRow>,
    val scoreUndo: List<ScoreUndo>,
    val markUndo: List<MarkUndo>,
    val drafts: Map<String, *>,
)

abstract class BackupQueries : MarkEdits() {
    @Query("SELECT * FROM trainings ORDER BY id")
    protected abstract suspend fun backupTrainings(): List<TrainingRow>

    @Query("SELECT * FROM series ORDER BY trainingId, position")
    protected abstract suspend fun backupSeries(): List<SeriesRow>

    @Query("SELECT * FROM results ORDER BY seriesId, position")
    protected abstract suspend fun backupResults(): List<ResultRow>

    @Query("SELECT * FROM attachments ORDER BY id")
    protected abstract suspend fun backupAttachments(): List<AttachmentRow>

    @Query("SELECT * FROM marks ORDER BY seriesId, page, position")
    protected abstract suspend fun backupMarks(): List<MarkRow>

    @Query("SELECT * FROM score_undo ORDER BY seriesId")
    protected abstract suspend fun backupScoreUndo(): List<ScoreUndo>

    @Query("SELECT * FROM mark_undo ORDER BY seriesId, page")
    protected abstract suspend fun backupMarkUndo(): List<MarkUndo>

    // SharedPreferences.all returns one consistent copy while this transaction blocks Room writes.
    @Transaction
    open suspend fun readBackupSnapshot(readDrafts: () -> Map<String, *>): BackupSnapshot =
        BackupSnapshot(backupTrainings(), backupSeries(), backupResults(), backupAttachments(),
            backupMarks(), backupScoreUndo(), backupMarkUndo(), readDrafts())
}
