package journal.training

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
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
    val sheetEntries: Int,
    val photoEntries: Int,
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
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = if (completed) colors.primaryContainer else colors.surfaceContainerLow,
        contentColor = if (completed) colors.onPrimaryContainer else colors.onSurface,
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                stringResource(if (completed) R.string.training_summary else R.string.draft_summary),
                modifier = Modifier.semantics { heading() }, style = type.titleLarge,
            )
            HorizontalDivider(color = colors.outlineVariant)
            if (totals.average != null) {
                Text(
                    stringResource(R.string.summary_values, totals.sum.displayValue(), totals.average.displayValue()),
                    style = type.headlineSmall,
                )
            }
            Text(stringResource(R.string.summary_counts, series.size, series.count { it.photo != null }, totals.count),
                style = type.bodyMedium)
            if (totals.average == null) {
                Text(stringResource(R.string.summary_no_scores), style = type.bodyMedium)
            }
        }
    }
}
