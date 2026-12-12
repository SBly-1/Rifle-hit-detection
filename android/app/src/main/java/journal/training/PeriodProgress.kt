package journal.training

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.key
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters

data class PeriodScore(
    val resultId: String,
    val trainingId: String,
    val date: String,
    val time: String?,
    val seriesName: String?,
    val value: String,
)

data class TargetGroupPoint(
    val date: String,
    val seriesId: String,
    val trainingId: String,
    val x: Double,
    val y: Double,
)

data class TargetTrainingOption(
    val id: String,
    val date: String,
    val title: String,
)

data class TrainingHotspotPoint(val x: Double, val y: Double)

data class TrainingHotspot(val x: Double, val y: Double, val intensity: Float, val shots: Int)

data class DailyGroupArea(val date: String, val averageAreaMm2: Double, val groups: Int)

internal fun trainingHotspot(points: List<TrainingHotspotPoint>): TrainingHotspot? {
    if (points.isEmpty()) return null
    val sigma = AirRifleTarget.pelletRadiusFraction.toDouble()
    val variance = 2.0 * sigma * sigma
    val steps = 100
    var maxDensity = -1.0
    var centerX = .5
    var centerY = .5
    for (yi in 0..steps) {
        val y = yi.toDouble() / steps
        for (xi in 0..steps) {
            val x = xi.toDouble() / steps
            val density = points.sumOf { shot ->
                val dx = x - shot.x
                val dy = y - shot.y
                kotlin.math.exp(-(dx * dx + dy * dy) / variance)
            }
            if (density > maxDensity) {
                maxDensity = density
                centerX = x
                centerY = y
            }
        }
    }
    return TrainingHotspot(centerX, centerY, (1.0 - kotlin.math.exp(-maxDensity)).toFloat(), points.size)
}

internal fun dailyGroupAreas(points: List<TargetGroupPoint>, range: ProgressRange): List<DailyGroupArea> {
    val areasByDay = linkedMapOf<String, MutableList<Double>>()
    val start = range.first.toEpochDay()
    val end = range.endExclusive.toEpochDay()
    points.groupBy { it.date }.forEach { (date, dayPoints) ->
        val epoch = LocalDate.parse(date).toEpochDay()
        if (epoch < start || epoch >= end) return@forEach
        val areas = areasByDay.getOrPut(date) { mutableListOf() }
        dayPoints.groupBy { it.seriesId }.values.forEach { seriesPoints ->
            areas += AirRifleTarget.groupAreaMm2(seriesPoints.map { it.x to it.y })
        }
    }
    return areasByDay.map { (date, areas) ->
        DailyGroupArea(date, areas.average(), areas.size)
    }.sortedBy { it.date }
}

internal data class ProgressRange(val first: LocalDate, val endExclusive: LocalDate)

internal enum class ProgressPeriod {
    Week, Month;

    fun range(anchor: LocalDate): ProgressRange {
        val first = when (this) {
            Week -> anchor.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            Month -> anchor.withDayOfMonth(1)
        }
        return ProgressRange(first, shift(first, 1))
    }

    fun shift(anchor: LocalDate, steps: Long): LocalDate = when (this) {
        Week -> anchor.plusWeeks(steps)
        Month -> anchor.plusMonths(steps)
    }
}

internal data class PeriodCounts(val trainings: Int, val days: Int)

internal data class PeriodActivity(val daily: List<Int>) {
    val totals = PeriodCounts(daily.sum(), daily.count { it > 0 })
}

internal fun periodActivity(history: List<HistoryEntry>, range: ProgressRange): PeriodActivity {
    val start = range.first.toEpochDay()
    val daily = IntArray((range.endExclusive.toEpochDay() - start).toInt())
    for ((training) in history) {
        val offset = LocalDate.parse(training.date).toEpochDay() - start
        if (offset >= 0 && offset < daily.size) daily[offset.toInt()]++
    }
    return PeriodActivity(daily.toList())
}

// A training counts once, including a training with no scores.
internal fun periodCounts(history: List<HistoryEntry>, range: ProgressRange): PeriodCounts =
    periodActivity(history, range).totals

private val dateFormat = DateTimeFormatter.ofPattern("dd.MM.uuuu")

@Composable
internal fun PeriodProgressScreen(
    dao: JournalDao, history: List<HistoryEntry>, modifier: Modifier, onBack: () -> Unit, onOpen: (String) -> Unit,
) {
    var period by rememberSaveable { mutableStateOf(ProgressPeriod.Week) }
    var anchor by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    val range = remember(period, anchor) { period.range(LocalDate.parse(anchor)) }

    BackHandler(onBack = onBack)
    Column(modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp)) {
        Text(stringResource(R.string.period_progress), style = MaterialTheme.typography.headlineLarge,
            fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 14.dp)) {
            for ((index, choice) in ProgressPeriod.entries.withIndex()) {
                SegmentedButton(
                    selected = period == choice, onClick = { period = choice }, icon = {},
                    shape = SegmentedButtonDefaults.itemShape(index, ProgressPeriod.entries.size),
                ) { Text(stringResource(if (choice == ProgressPeriod.Week) R.string.progress_week else R.string.progress_month)) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            PeriodArrow(false) { anchor = period.shift(range.first, -1).toString() }
            Text(stringResource(R.string.progress_dates, range.first.format(dateFormat),
                range.endExclusive.minusDays(1).format(dateFormat)), modifier = Modifier.weight(1f),
                textAlign = TextAlign.Center, style = MaterialTheme.typography.titleSmall)
            PeriodArrow(true) { anchor = period.shift(range.first, 1).toString() }
        }
        JournalAssistant(history, range, onOpen)
        key(dao, range) {
            val days by remember { dao.observeDailyResults(range.first.toString(), range.endExclusive.toString()) }
                .collectAsState(initial = null)
            val targetPoints by remember {
                dao.observeTargetGroupPoints(range.first.toString(), range.endExclusive.toString())
            }.collectAsState(initial = null)
            val groups = remember(targetPoints, range) {
                targetPoints?.let { dailyGroupAreas(it, range) }
            }
            DailyResultsChart(range, days, showShotCounts = false)
            DailyResultsChart(range, days, showShotCounts = true)
            DailyGroupAreaChart(range, groups)
        }
        TrainingHotspotCard(dao)
    }
}

@Composable
private fun TrainingHotspotCard(dao: JournalDao) {
    val trainings by remember(dao) { dao.observeTargetTrainingOptions() }.collectAsState(initial = null)
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val options = trainings.orEmpty()
    val selected = options.firstOrNull { it.id == selectedId } ?: options.firstOrNull()
    Surface(
        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.progress_training_hotspot), style = MaterialTheme.typography.titleMedium)
            TrainingPicker(trainings, selected) { selectedId = it }
            val hotspot = if (selected == null) null else key(dao, selected.id) {
                val points by remember { dao.observeTrainingHotspotPoints(selected.id) }.collectAsState(initial = emptyList())
                remember(points) { trainingHotspot(points) }
            }
            // Keep the card at its measured height while either Room query loads.
            if (trainings == null || selected != null) TargetHotspotBoard(hotspot)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TrainingPicker(
    options: List<TargetTrainingOption>?,
    selected: TargetTrainingOption?,
    onSelect: (String) -> Unit,
) {
    val canChoose = (options?.size ?: 0) > 1
    val chooseLabel = stringResource(R.string.progress_choose_training)
    val colors = MaterialTheme.colorScheme
    JournalDropdown(enabled = canChoose, anchor = { modifier, expanded ->
        Surface(
            modifier = modifier.semantics {
                if (canChoose) onClick(label = chooseLabel, action = null) else disabled()
            },
            shape = MaterialTheme.shapes.medium, color = Color.Transparent, contentColor = colors.onSurface,
            border = if (expanded) BorderStroke(2.dp, colors.primary) else BorderStroke(1.dp, colors.outline),
        ) {
            Row(Modifier.heightIn(min = 56.dp).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (selected != null) TrainingOptionLabel(selected, Modifier.weight(1f))
                else Text(if (options == null) "" else stringResource(R.string.empty_journal), Modifier.weight(1f))
                ExposedDropdownMenuDefaults.TrailingIcon(expanded)
            }
        }
    }) { rowHeight, dismiss ->
        for (training in options.orEmpty()) {
            if (training.id == selected?.id) continue
            DropdownMenuItem(
                modifier = Modifier.height(rowHeight),
                text = { TrainingOptionLabel(training) },
                onClick = {
                    onSelect(training.id)
                    dismiss()
                },
            )
        }
    }
}

@Composable
private fun TrainingOptionLabel(training: TargetTrainingOption, modifier: Modifier = Modifier) {
    val date = remember(training.date) { LocalDate.parse(training.date).format(dateFormat) }
    Row(modifier.clearAndSetSemantics { text = AnnotatedString("${training.title} $date") },
        verticalAlignment = Alignment.CenterVertically) {
        Text(training.title, Modifier.weight(1f, fill = false), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(" $date", maxLines = 1)
    }
}

@Composable
private fun PeriodArrow(forward: Boolean, onClick: () -> Unit) {
    val label = stringResource(if (forward) R.string.progress_next else R.string.progress_previous)
    IconButton(onClick, modifier = Modifier.semantics { contentDescription = label }) {
        Chevron(forward, MaterialTheme.colorScheme.primary)
    }
}

@Composable
private fun Chevron(forward: Boolean, color: Color) {
    Canvas(Modifier.size(20.dp)) {
        val direction = if (forward) 1 else -1
        val tip = Offset(center.x + size.width * .16f * direction, center.y)
        val edge = center.x - size.width * .12f * direction
        drawLine(color, Offset(edge, size.height * .25f), tip, 2.dp.toPx(), StrokeCap.Round)
        drawLine(color, tip, Offset(edge, size.height * .75f), 2.dp.toPx(), StrokeCap.Round)
    }
}
