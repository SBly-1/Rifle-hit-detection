package journal.training

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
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
        if (!training.completed) continue
        val offset = LocalDate.parse(training.date).toEpochDay() - start
        if (offset >= 0 && offset < daily.size) daily[offset.toInt()]++
    }
    return PeriodActivity(daily.toList())
}

// A completed training counts once, including a training with no scores.
internal fun periodCounts(history: List<HistoryEntry>, range: ProgressRange): PeriodCounts =
    periodActivity(history, range).totals

private val dateFormat = DateTimeFormatter.ofPattern("dd.MM.uuuu")

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun PeriodProgressScreen(
    dao: JournalDao,
    history: List<HistoryEntry>,
    modifier: Modifier,
    onBack: () -> Unit,
    onOpen: (String) -> Unit,
) {
    var period by rememberSaveable { mutableStateOf(ProgressPeriod.Week) }
    var anchor by rememberSaveable { mutableStateOf(LocalDate.now().toString()) }
    var preferredExercise by rememberSaveable { mutableStateOf<String?>(null) }
    val range = remember(period, anchor) { period.range(LocalDate.parse(anchor)) }
    val activity = remember(history, range) { periodActivity(history, range) }
    val exercises = remember(history) {
        history.map { it.training }.filter { it.completed }.map { it.title }.distinct().sorted()
    }
    val exercise = preferredExercise?.takeIf { it in exercises } ?: exercises.firstOrNull()
    val scores: List<PeriodScore>? = if (exercise == null) emptyList() else key(dao, range, exercise) {
        remember { dao.observePeriodScores(range.first.toString(), range.endExclusive.toString(), exercise) }
            .collectAsState(initial = null).value
    }
    val grouped = remember(scores) { scores?.groupBy { it.date }.orEmpty() }
    val locale = LocalConfiguration.current.locales[0]
    val historyDate = remember(locale) { DateTimeFormatter.ofPattern("d MMMM · EEEE", locale) }

    BackHandler(onBack = onBack)
    LazyColumn(
        modifier, contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            TextButton(onClick = onBack) { Text(stringResource(R.string.back_to_journal)) }
            Text(stringResource(R.string.period_progress), style = MaterialTheme.typography.headlineLarge,
                fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth().padding(top = 14.dp)) {
                for ((index, choice) in ProgressPeriod.entries.withIndex()) {
                    SegmentedButton(
                        selected = period == choice, onClick = { period = choice },
                        shape = SegmentedButtonDefaults.itemShape(index, ProgressPeriod.entries.size),
                    ) { Text(stringResource(if (choice == ProgressPeriod.Week) R.string.progress_week else R.string.progress_month)) }
                }
            }
        }
        stickyHeader {
            Row(modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background),
                verticalAlignment = Alignment.CenterVertically) {
                PeriodArrow(false) { anchor = period.shift(range.first, -1).toString() }
                Text(stringResource(R.string.progress_dates, range.first.format(dateFormat),
                    range.endExclusive.minusDays(1).format(dateFormat)), modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center, style = MaterialTheme.typography.titleSmall)
                PeriodArrow(true) { anchor = period.shift(range.first, 1).toString() }
            }
        }
        item { ActivityCard(range, activity) }
        item {
            Column(Modifier.fillMaxWidth().padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.progress_scores), style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold, modifier = Modifier.semantics { heading() })
                if (exercise != null) ExercisePicker(exercises, exercise) { preferredExercise = it }
            }
        }
        item(key = "series-analytics") {
            SeriesAnalyticsPanel(dao, range, exercise, history, onOpenTraining = onOpen)
        }
        when {
            scores == null -> item { Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
            scores.isEmpty() -> item {
                Text(stringResource(if (activity.totals.trainings == 0) R.string.progress_no_trainings else R.string.progress_no_scores),
                    Modifier.padding(vertical = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> for ((date, dayScores) in grouped) {
                item(key = "d/$date") {
                    Text(LocalDate.parse(date).format(historyDate), Modifier.padding(top = 6.dp).semantics { heading() },
                        style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                items(dayScores, key = { "r/${it.resultId}" }) { score ->
                    Surface(onClick = { onOpen(score.trainingId) }, modifier = Modifier.fillMaxWidth(),
                        color = MaterialTheme.colorScheme.surfaceContainer, shape = MaterialTheme.shapes.medium) {
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(stringResource(R.string.progress_score, score.value.localizedScore()),
                                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                                val detail = listOfNotNull(score.time, score.seriesName?.takeIf(String::isNotBlank)).joinToString(" · ")
                                if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Chevron(true, MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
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

@Composable
private fun ActivityCard(range: ProgressRange, activity: PeriodActivity) {
    val locale = LocalConfiguration.current.locales[0]
    val shortDate = remember(locale) { DateTimeFormatter.ofPattern("d MMM", locale) }
    val palette = MaterialTheme.colorScheme
    val totals = activity.totals
    val summary = stringResource(R.string.progress_counts, totals.trainings, totals.days)
    Surface(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp),
        color = palette.primaryContainer, contentColor = palette.onPrimaryContainer) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            BoxWithConstraints(Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = summary }) {
                val metrics = listOf(totals.trainings to R.string.progress_training_total, totals.days to R.string.progress_active_days)
                if (maxWidth < 245.dp * LocalDensity.current.fontScale) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        for ((count, label) in metrics) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text(count.toString(), style = MaterialTheme.typography.headlineMedium)
                                Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        for ((count, label) in metrics) {
                            Column(Modifier.weight(1f)) {
                                Text(count.toString(), style = MaterialTheme.typography.headlineLarge)
                                Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(stringResource(R.string.progress_daily), style = MaterialTheme.typography.labelLarge)
                val description = activity.daily.mapIndexedNotNull { i, n ->
                    if (n == 0) null else stringResource(R.string.progress_day_count, range.first.plusDays(i.toLong()).format(shortDate), n)
                }.joinToString(". ").ifEmpty { stringResource(R.string.progress_no_trainings) }
                Canvas(Modifier.fillMaxWidth().height(38.dp).semantics { contentDescription = description }) {
                    val step = size.width / activity.daily.size
                    val barWidth = minOf(step * .68f, 27.dp.toPx())
                    val maximum = maxOf(activity.daily.maxOrNull() ?: 0, 1)
                    for ((i, n) in activity.daily.withIndex()) {
                        val height = if (n > 0) maxOf(size.height * n / maximum, 2.dp.toPx()) else 2.dp.toPx()
                        drawRoundRect(if (n > 0) palette.onPrimaryContainer else palette.onPrimaryContainer.copy(alpha = .38f),
                            Offset(step * (i + .5f) - barWidth / 2, size.height - height), Size(barWidth, height), CornerRadius(2.dp.toPx()))
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    for (day in listOf(range.first, range.endExclusive.minusDays(1))) {
                        Text(day.format(shortDate), style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
}

@Composable
private fun ExercisePicker(exercises: List<String>, current: String, onChange: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.progress_exercise, current), modifier = Modifier.weight(1f))
            Text("▾", modifier = Modifier.clearAndSetSemantics {})
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (exercise in exercises) {
                DropdownMenuItem(text = { Text(exercise) }, onClick = { onChange(exercise); open = false })
            }
        }
    }
}
