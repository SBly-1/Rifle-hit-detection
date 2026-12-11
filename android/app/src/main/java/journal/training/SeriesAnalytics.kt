package journal.training

import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate

data class SeriesScoreRow(
    val seriesId: String,
    val trainingId: String,
    val exercise: String,
    val date: String,
    val time: String?,
    val completed: Boolean,
    val position: Int,
    val seriesName: String?,
    val value: String?,
)

internal data class SeriesScores(
    val series: SeriesScoreRow,
    val count: Int,
    val total: BigDecimal,
) {
    val average: BigDecimal?
        get() = if (count == 0) null else total.divide(count.toBigDecimal(), 2, RoundingMode.HALF_UP)
}

internal fun summarizeSeries(rows: List<SeriesScoreRow>): List<SeriesScores> =
    rows.groupBy { it.seriesId }.values.map { group ->
        val scores = group.mapNotNull { it.value?.toBigDecimal() }
        SeriesScores(group.first(), scores.size, scores.fold(BigDecimal.ZERO, BigDecimal::add))
    }

internal fun seriesInPeriod(records: List<SeriesScores>, range: ProgressRange, exercise: String?): List<SeriesScores> =
    records.filter { item ->
        val date = LocalDate.parse(item.series.date)
        item.series.completed && item.series.exercise == exercise && item.count > 0 &&
            date >= range.first && date < range.endExclusive
    }.sortedWith(compareBy({ it.series.date }, { it.series.time }, { it.series.trainingId }, { it.series.position }))

internal fun medianSeriesTotal(series: List<SeriesScores>): BigDecimal? {
    if (series.isEmpty()) return null
    val totals = series.map { it.total }.sorted()
    val midpoint = totals.size / 2
    return if (totals.size % 2 == 0) {
        totals[midpoint - 1].add(totals[midpoint]).divide(BigDecimal.valueOf(2))
    } else totals[midpoint]
}
