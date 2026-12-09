package journal.training

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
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

// Stored dates are local ISO calendar dates. Each completed card counts once even without scores.
internal fun periodCounts(history: List<HistoryEntry>, range: ProgressRange): PeriodCounts {
    val first = range.first.toString()
    val end = range.endExclusive.toString()
    val dates = history.map { it.training }
        .filter { it.completed && it.date >= first && it.date < end }
        .map { it.date }
    return PeriodCounts(dates.size, dates.distinct().size)
}

private val dateFormat = DateTimeFormatter.ofPattern("dd.MM.uuuu")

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
    val counts = remember(history, range) { periodCounts(history, range) }
    val exercises = remember(history) {
        history.map { it.training }.filter { it.completed }.map { it.title }.distinct().sorted()
    }
    val exercise = preferredExercise?.takeIf { it in exercises } ?: exercises.firstOrNull()
    val scores: List<PeriodScore>? = if (exercise == null) emptyList() else key(dao, range, exercise) {
        remember { dao.observePeriodScores(range.first.toString(), range.endExclusive.toString(), exercise) }
            .collectAsState(initial = null).value
    }

    BackHandler(onBack = onBack)
    LazyColumn(
        modifier, contentPadding = PaddingValues(24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item { TextButton(onClick = onBack) { Text(stringResource(R.string.back_to_journal)) } }
        item { Text(stringResource(R.string.period_progress), style = MaterialTheme.typography.headlineMedium) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (choice in ProgressPeriod.entries) {
                    FilterChip(selected = period == choice, onClick = { period = choice }, label = {
                        Text(stringResource(if (choice == ProgressPeriod.Week) R.string.progress_week else R.string.progress_month))
                    })
                }
            }
        }
        item {
            Text(stringResource(R.string.progress_dates,
                range.first.format(dateFormat), range.endExclusive.minusDays(1).format(dateFormat)),
                style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = { anchor = period.shift(range.first, -1).toString() }) {
                    Text(stringResource(R.string.progress_previous))
                }
                TextButton(onClick = { anchor = period.shift(range.first, 1).toString() }) {
                    Text(stringResource(R.string.progress_next))
                }
            }
        }
        item { Text(stringResource(R.string.progress_counts, counts.trainings, counts.days)) }
        item {
            Text(stringResource(R.string.progress_scores), style = MaterialTheme.typography.titleLarge)
            if (exercise != null) ExercisePicker(exercises, exercise) { preferredExercise = it }
        }
        when {
            scores == null -> item { CircularProgressIndicator() }
            scores.isEmpty() -> item {
                Text(stringResource(if (counts.trainings == 0) R.string.progress_no_trainings else R.string.progress_no_scores))
            }
            else -> items(scores, key = { it.resultId }) { score ->
                Surface(
                    onClick = { onOpen(score.trainingId) }, modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Column(Modifier.padding(14.dp)) {
                        Text(stringResource(R.string.progress_score, score.value.replace('.', ',')),
                            style = MaterialTheme.typography.titleMedium)
                        Text(listOfNotNull(LocalDate.parse(score.date).format(dateFormat), score.time,
                            score.seriesName?.takeIf(String::isNotBlank)).joinToString(" · "))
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
        OutlinedButton(onClick = { open = true }) { Text(stringResource(R.string.progress_exercise, current)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (exercise in exercises) {
                DropdownMenuItem(text = { Text(exercise) }, onClick = { onChange(exercise); open = false })
            }
        }
    }
}
