package journal.training

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.room.Embedded
import androidx.room.Relation
import java.math.BigDecimal
import java.math.RoundingMode

data class SeriesWithScores(
    @Embedded val series: SeriesRow,
    @Relation(parentColumn = "id", entityColumn = "seriesId", entity = ResultRow::class, projection = ["value"])
    val scores: List<String>,
    @Relation(parentColumn = "id", entityColumn = "seriesId")
    val photo: AttachmentRow?,
)

internal data class TrainingTotals(val count: Int, val sum: BigDecimal, val average: BigDecimal?)

internal fun trainingTotals(series: List<SeriesWithScores>): TrainingTotals {
    var count = 0
    var sum = BigDecimal.ZERO
    for (item in series) {
        for (score in item.scores) {
            sum += score.toBigDecimal()
            count++
        }
    }
    val average = if (count > 0) sum.divide(count.toBigDecimal(), 2, RoundingMode.HALF_UP) else null
    return TrainingTotals(count, sum, average)
}

private fun BigDecimal.displayValue(): String = stripTrailingZeros().toPlainString().replace('.', ',')

@Composable
internal fun TrainingSummary(series: List<SeriesWithScores>, completed: Boolean) {
    val totals = remember(series) { trainingTotals(series) }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(if (completed) R.string.training_summary else R.string.draft_summary),
                style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.summary_counts, series.size, series.count { it.photo != null }, totals.count))
            if (totals.average == null) {
                Text(stringResource(R.string.summary_no_scores))
            } else {
                Text(stringResource(R.string.summary_values, totals.sum.displayValue(), totals.average.displayValue()),
                    style = MaterialTheme.typography.titleMedium)
            }
        }
    }
}
