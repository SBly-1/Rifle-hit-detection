package journal.training

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import java.util.UUID

@Entity(tableName = "trainings")
data class TrainingRow(
    @PrimaryKey val id: String,
    val date: String,
    val title: String,
    val time: String? = null,
    val note: String? = null,
    // Retained for compatibility with existing Room databases and exported archives.
    val completed: Boolean = true,
    val weaponName: String? = null,
    val pelletName: String? = null,
    val targetType: String? = null,
    val plannedSeries: Int? = null,
    val shotsPerSeries: Int? = null,
)

@Entity(
    tableName = "series",
    foreignKeys = [ForeignKey(TrainingRow::class, ["id"], ["trainingId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["trainingId", "position"], unique = true)],
)
data class SeriesRow(
    @PrimaryKey val id: String,
    val trainingId: String,
    val position: Int,
    val name: String? = null,
    val centerX: Double? = null,
    val centerY: Double? = null,
)

@Entity(
    tableName = "results",
    foreignKeys = [ForeignKey(SeriesRow::class, ["id"], ["seriesId"], onDelete = ForeignKey.CASCADE)],
    indices = [
        Index(value = ["seriesId", "position"], unique = true),
        Index(value = ["seriesId", "id"], unique = true),
    ],
)
data class ResultRow(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val seriesId: String,
    val position: Int,
    // Preserve the decimal representation through a database round-trip.
    val value: String,
)

@Entity(
    tableName = "attachments",
    foreignKeys = [ForeignKey(SeriesRow::class, ["id"], ["seriesId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index(value = ["seriesId"], unique = true)],
)
data class AttachmentRow(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val seriesId: String,
    val fileRef: String,
)

enum class MarkPage { Photo, Sheet, Target }

@Entity(
    tableName = "marks",
    foreignKeys = [
        ForeignKey(SeriesRow::class, ["id"], ["seriesId"], onDelete = ForeignKey.CASCADE),
        ForeignKey(ResultRow::class, ["seriesId", "id"], ["seriesId", "resultId"]),
    ],
    indices = [
        Index(value = ["seriesId", "page", "position"], unique = true),
        Index(value = ["seriesId", "resultId"]),
    ],
)
data class MarkRow(
    @PrimaryKey val id: String = UUID.randomUUID().toString(),
    val seriesId: String,
    val position: Int,
    val x: Double,
    val y: Double,
    val value: String? = null,
    val resultId: String? = null,
    @ColumnInfo(defaultValue = "'Photo'") val page: MarkPage = MarkPage.Photo,
) {
    init {
        require(x in 0.0..1.0 && y in 0.0..1.0)
    }
}

sealed interface MarkScoreChoice {
    data object Empty : MarkScoreChoice
    data class Existing(val resultId: String) : MarkScoreChoice
    data class Entered(val value: String) : MarkScoreChoice
}
