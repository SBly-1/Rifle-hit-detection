package journal.training

import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query

// A committed Room transaction is authoritative even if Android stops before prefs.commit().
@Entity(tableName = "import_draft_batch")
data class ImportDraftBatch(@PrimaryKey val id: Int = 1, val patch: String)

abstract class ImportQueries : BackupQueries() {
    @Insert abstract suspend fun restoreSeries(rows: List<SeriesRow>)
    @Insert abstract suspend fun restoreResults(rows: List<ResultRow>)
    @Insert abstract suspend fun restoreAttachments(rows: List<AttachmentRow>)
    @Insert abstract suspend fun restoreMarks(rows: List<MarkRow>)
    @Insert abstract suspend fun restoreScoreUndo(rows: List<ScoreUndo>)
    @Insert abstract suspend fun restoreMarkUndo(rows: List<MarkUndo>)
    @Insert abstract suspend fun restoreTrainings(rows: List<TrainingRow>)
    @Insert abstract suspend fun enqueueImportedDrafts(row: ImportDraftBatch)
    @Query("SELECT * FROM import_draft_batch WHERE id = 1") abstract suspend fun importedDrafts(): ImportDraftBatch?
    @Query("DELETE FROM import_draft_batch WHERE id = 1") abstract suspend fun finishImportedDrafts()
}
