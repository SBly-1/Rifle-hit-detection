package journal.training

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import java.text.NumberFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

data class DailyResults(val date: String, val average: Double, val shots: Long)

@Composable
internal fun DailyGroupAreaChart(range: ProgressRange, days: List<DailyGroupArea>?) {
    val colors = MaterialTheme.colorScheme
    val locale = LocalConfiguration.current.locales[0]
    val lastIndex = (range.endExclusive.toEpochDay() - range.first.toEpochDay()).toInt() - 1
    val dayLabel = remember(locale, lastIndex) {
        DateTimeFormatter.ofPattern(if (lastIndex == 6) "EE" else "d", locale)
    }
    val points = remember(days, range) {
        days.orEmpty().map { day ->
            val offset = (LocalDate.parse(day.date).toEpochDay() - range.first.toEpochDay()).toInt()
            offset to day.averageAreaMm2.toFloat()
        }
    }
    val maximum = remember(days) {
        val peak = days?.maxOfOrNull { it.averageAreaMm2 } ?: 1.0
        (kotlin.math.ceil(peak * 10.0) / 10.0).coerceAtLeast(1.0).toFloat()
    }
    val description = remember(days, locale) {
        val format = NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 2 }
        val dateFormat = DateTimeFormatter.ofPattern("d MMM", locale)
        days.orEmpty().joinToString("; ") {
            "${LocalDate.parse(it.date).format(dateFormat)}: ${format.format(it.averageAreaMm2)}"
        }
    }
    val valueFormat = remember(locale) {
        NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 1 }
    }
    val measure = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = colors.onSurfaceVariant)
    Surface(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), shape = MaterialTheme.shapes.medium,
        color = colors.surfaceContainerLow) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.progress_daily_group_area), style = MaterialTheme.typography.titleMedium)
            Box(Modifier.fillMaxWidth().height(174.dp), contentAlignment = Alignment.Center) {
                if (days == null) return@Box
                if (days.isEmpty()) {
                    Text(stringResource(R.string.progress_no_groups), color = colors.onSurfaceVariant)
                    return@Box
                }
                Canvas(Modifier.fillMaxSize().semantics { contentDescription = description }) {
                    val maxValue = maximum
                    val yLabels = listOf(0f, maxValue / 2f, maxValue).distinct().map {
                        it to measure.measure(valueFormat.format(it), labelStyle)
                    }
                    val xLabels = (0..lastIndex).map { measure.measure(range.first.plusDays(it.toLong()).format(dayLabel), labelStyle) }
                    val widest = xLabels.maxOf { it.size.width }
                    val left = maxOf(yLabels.maxOf { it.second.size.width } + 8.dp.toPx(), widest / 2f)
                    val right = size.width - maxOf(widest / 2f, 4.dp.toPx())
                    val top = yLabels.last().second.size.height / 2f
                    val bottom = size.height - xLabels.maxOf { it.size.height } - 8.dp.toPx()
                    if (right <= left || bottom <= top) return@Canvas
                    val dayWidth = (right - left) / (lastIndex + 1)
                    fun x(day: Int) = left + (day + .5f) * dayWidth
                    fun y(value: Float) = bottom - (bottom - top) * (value / maxValue)
                    for ((value, label) in yLabels) {
                        val level = y(value)
                        drawLine(colors.outlineVariant, Offset(left, level), Offset(right, level), 1.dp.toPx())
                        drawText(label, topLeft = Offset(0f, level - label.size.height / 2f))
                    }
                    val maxIntervals = ((right - left) / (widest + 8.dp.toPx())).toInt()
                    val intervals = minOf(lastIndex, 6, maxIntervals.coerceAtLeast(1))
                    for (tick in 0..intervals) {
                        val day = (tick * lastIndex.toFloat() / intervals).roundToInt()
                        val label = xLabels[day]
                        drawText(label, topLeft = Offset(x(day) - label.size.width / 2f, bottom + 8.dp.toPx()))
                    }
                    var previous: Offset? = null
                    for ((day, area) in points) {
                        val point = Offset(x(day), y(area))
                        previous?.let { drawLine(colors.primary, it, point, 2.dp.toPx(), StrokeCap.Round) }
                        drawCircle(colors.primary, 3.5.dp.toPx(), point)
                        previous = point
                    }
                }
            }
        }
    }
}

@Composable
internal fun DailyResultsChart(range: ProgressRange, days: List<DailyResults>?, showShotCounts: Boolean) {
    val colors = MaterialTheme.colorScheme
    val locale = LocalConfiguration.current.locales[0]
    val lastIndex = (range.endExclusive.toEpochDay() - range.first.toEpochDay()).toInt() - 1
    val dayLabel = remember(locale, lastIndex) {
        DateTimeFormatter.ofPattern(if (lastIndex == 6) "EE" else "d", locale)
    }
    val points = remember(days, range, showShotCounts) {
        days.orEmpty().map { day ->
            val offset = (LocalDate.parse(day.date).toEpochDay() - range.first.toEpochDay()).toInt()
            offset to if (showShotCounts) day.shots.toFloat() else day.average.toFloat()
        }
    }
    val maximum = if (showShotCounts) days?.maxOfOrNull { it.shots } ?: 1L else 10L
    val description = remember(days, locale, showShotCounts) {
        val format = NumberFormat.getNumberInstance(locale).apply { maximumFractionDigits = 2 }
        val dateFormat = DateTimeFormatter.ofPattern("d MMM", locale)
        days.orEmpty().joinToString("; ") {
            val value = if (showShotCounts) format.format(it.shots) else format.format(it.average)
            "${LocalDate.parse(it.date).format(dateFormat)}: $value"
        }
    }
    val measure = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = colors.onSurfaceVariant)
    Surface(modifier = Modifier.fillMaxWidth().padding(top = 8.dp), shape = MaterialTheme.shapes.medium,
        color = colors.surfaceContainerLow) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(if (showShotCounts) R.string.progress_daily_shots else R.string.progress_daily_average), style = MaterialTheme.typography.titleMedium)
            Box(Modifier.fillMaxWidth().height(174.dp), contentAlignment = Alignment.Center) {
                if (days == null) return@Box
                if (days.isEmpty()) {
                    Text(stringResource(if (showShotCounts) R.string.progress_no_shots else R.string.progress_empty_chart), color = colors.onSurfaceVariant)
                    return@Box
                }
                Canvas(Modifier.fillMaxSize().semantics { contentDescription = description }) {
                    val yLabels = listOf(0L, maximum / 2, maximum).distinct().map { it to measure.measure(it.toString(), labelStyle) }
                    val xLabels = (0..lastIndex).map { measure.measure(range.first.plusDays(it.toLong()).format(dayLabel), labelStyle) }
                    val widest = xLabels.maxOf { it.size.width }
                    val left = maxOf(yLabels.maxOf { it.second.size.width } + 8.dp.toPx(), widest / 2f)
                    val right = size.width - maxOf(widest / 2f, 4.dp.toPx())
                    val top = yLabels.last().second.size.height / 2f
                    val bottom = size.height - xLabels.maxOf { it.size.height } - 8.dp.toPx()
                    if (right <= left || bottom <= top) return@Canvas
                    val dayWidth = (right - left) / (lastIndex + 1)
                    fun x(day: Int) = if (showShotCounts) left + (day + .5f) * dayWidth else left + (right - left) * day / lastIndex
                    fun y(value: Float) = bottom - (bottom - top) * (value / maximum.toFloat())
                    for ((score, label) in yLabels) {
                        val level = y(score.toFloat())
                        drawLine(colors.outlineVariant, Offset(left, level), Offset(right, level), 1.dp.toPx())
                        drawText(label, topLeft = Offset(0f, level - label.size.height / 2f))
                    }
                    val maxIntervals = ((right - left) / (widest + 8.dp.toPx())).toInt()
                    val intervals = minOf(lastIndex, 6, maxIntervals.coerceAtLeast(1))
                    for (tick in 0..intervals) {
                        val day = (tick * lastIndex.toFloat() / intervals).roundToInt()
                        val label = xLabels[day]
                        drawText(label, topLeft = Offset(x(day) - label.size.width / 2f, bottom + 8.dp.toPx()))
                    }
                    if (showShotCounts) {
                        val barWidth = minOf(22.dp.toPx(), dayWidth * .64f)
                        for ((day, count) in points) {
                            val level = y(count)
                            drawRect(colors.primary, Offset(x(day) - barWidth / 2, level), Size(barWidth, bottom - level))
                        }
                        return@Canvas
                    }
                    var previous: Offset? = null
                    for ((day, score) in points) {
                        val point = Offset(x(day), y(score))
                        previous?.let { drawLine(colors.primary, it, point, 2.dp.toPx(), StrokeCap.Round) }
                        drawCircle(colors.primary, 3.5.dp.toPx(), point)
                        previous = point
                    }
                }
            }
        }
    }
}
