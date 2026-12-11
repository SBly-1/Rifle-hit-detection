package journal.training

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

private enum class SeriesView { Trend, Compare, Summary }

@Composable
internal fun SeriesAnalyticsPanel(
    dao: JournalDao,
    range: ProgressRange,
    exercise: String?,
    history: List<HistoryEntry>,
    onOpenTraining: (String) -> Unit,
) {
    var view by rememberSaveable { mutableStateOf<SeriesView?>(null) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = view == SeriesView.Trend,
                onClick = { view = if (view == SeriesView.Trend) null else SeriesView.Trend },
                label = { Text(stringResource(R.string.analytics_series_trend)) })
            FilterChip(selected = view == SeriesView.Compare,
                onClick = { view = if (view == SeriesView.Compare) null else SeriesView.Compare },
                label = { Text(stringResource(R.string.analytics_compare)) })
            FilterChip(selected = view == SeriesView.Summary,
                onClick = { view = if (view == SeriesView.Summary) null else SeriesView.Summary },
                label = { Text(stringResource(R.string.analytics_session_summary)) })
        }
        if (view != null) {
            val stored by remember(dao) {
                dao.observeSeriesScoreRows().map(::summarizeSeries).flowOn(Dispatchers.Default)
            }.collectAsState(initial = null)
            val items = remember(stored, history) {
                val visibleTrainings = history.mapTo(mutableSetOf()) { it.training.id }
                stored?.filter { it.series.trainingId in visibleTrainings }
            }
            when {
                items == null -> CircularProgressIndicator()
                view == SeriesView.Trend -> SeriesTrend(items, range, exercise, onOpenTraining)
                view == SeriesView.Summary -> SessionComparison(history, items, range, exercise, onOpenTraining)
                else -> SeriesComparison(items, onOpenTraining)
            }
        }
    }
}

@Composable
private fun SessionComparison(
    history: List<HistoryEntry>, scores: List<SeriesScores>, range: ProgressRange, exercise: String?,
    onOpen: (String) -> Unit,
) {
    val sessions = remember(history, range, exercise) {
        history.map { it.training }.filter {
            it.completed && it.title == exercise && it.date >= range.first.toString() &&
                it.date < range.endExclusive.toString()
        }.sortedWith(compareByDescending<TrainingRow> { it.date }.thenByDescending { it.time }.thenBy { it.id })
            .take(2)
    }
    if (sessions.size < 2) {
        Text(stringResource(R.string.analytics_need_sessions))
        return
    }
    val bySession = remember(scores) { scores.groupBy { it.series.trainingId } }
    val latest = bySession[sessions.first().id].orEmpty()
    val previous = bySession[sessions.last().id].orEmpty()
    val recentScores = latest.sumOf { it.count }
    val previousScores = previous.sumOf { it.count }
    Text(stringResource(R.string.analytics_recent_sessions,
        latest.size, recentScores, previous.size, previousScores))
    sessions.forEach { session ->
        val date = listOfNotNull(seriesDate(session.date), session.time).joinToString(" · ")
        TextButton(onClick = { onOpen(session.id) }) {
            Text(stringResource(R.string.analytics_open_dated_session, date))
        }
    }
}

@Composable
private fun SeriesTrend(
    records: List<SeriesScores>, range: ProgressRange, exercise: String?, onOpenTraining: (String) -> Unit,
) {
    val inPeriod = remember(records, range, exercise) { seriesInPeriod(records, range, exercise) }
    if (inPeriod.isEmpty()) {
        Text(stringResource(R.string.analytics_no_series))
        return
    }
    val counts = remember(inPeriod) { inPeriod.map { it.count }.distinct().sorted() }
    var preferredCount by rememberSaveable(exercise) { mutableStateOf<Int?>(null) }
    val count = preferredCount?.takeIf { it in counts } ?: counts.first()
    val visible = remember(inPeriod, count) { inPeriod.filter { it.count == count } }
    val median = remember(visible) { requireNotNull(medianSeriesTotal(visible)) }
    var countMenu by remember { mutableStateOf(false) }
    var detail by rememberSaveable { mutableStateOf<String?>(null) }
    Box {
        OutlinedButton(onClick = { countMenu = true }, enabled = counts.size > 1) {
            Text(stringResource(R.string.analytics_entries_per_series, count))
        }
        DropdownMenu(expanded = countMenu, onDismissRequest = { countMenu = false }) {
            for (option in counts) DropdownMenuItem(
                text = { Text(stringResource(R.string.analytics_entries_per_series, option)) },
                onClick = { preferredCount = option; countMenu = false },
            )
        }
    }
    Text(stringResource(R.string.analytics_period_summary, visible.size, median.stripTrailingZeros().toPlainString().localizedScore()),
        style = MaterialTheme.typography.titleMedium)
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        LazyRow(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(visible, key = { it.series.seriesId }) { item ->
                Surface(
                    onClick = { detail = item.series.seriesId }, modifier = Modifier.width(92.dp),
                    shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Column(Modifier.padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(item.total.stripTrailingZeros().toPlainString().localizedScore())
                        Box(Modifier.height(64.dp), contentAlignment = Alignment.BottomCenter) {
                            val ratio = (item.total.toDouble() / (10.0 * count)).toFloat().coerceIn(0f, 1f)
                            Box(Modifier.width(20.dp).height((64f * ratio).coerceAtLeast(2f).dp)
                                .background(MaterialTheme.colorScheme.primary, MaterialTheme.shapes.extraSmall))
                        }
                        Text(seriesDate(item.series.date), style = MaterialTheme.typography.labelSmall)
                        Text(stringResource(R.string.series_number, item.series.position + 1),
                            style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
    }
    visible.firstOrNull { it.series.seriesId == detail }?.let { item ->
        AlertDialog(
            onDismissRequest = { detail = null }, title = { Text(seriesLabel(item.series)) },
            text = { SeriesScoreCard(item) },
            confirmButton = { TextButton(onClick = { detail = null; onOpenTraining(item.series.trainingId) }) {
                Text(stringResource(R.string.analytics_open_training))
            } },
            dismissButton = { TextButton(onClick = { detail = null }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
}

@Composable
private fun SeriesComparison(records: List<SeriesScores>, onOpenTraining: (String) -> Unit) {
    if (records.size < 2) {
        Text(stringResource(R.string.analytics_need_two))
        return
    }
    var firstId by rememberSaveable { mutableStateOf<String?>(null) }
    var secondId by rememberSaveable { mutableStateOf<String?>(null) }
    var picker by rememberSaveable { mutableStateOf<Int?>(null) }
    val first = records.firstOrNull { it.series.seriesId == firstId }
    val second = records.firstOrNull { it.series.seriesId == secondId }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = { picker = 1 }) { Text(stringResource(R.string.analytics_choose_first)) }
            first?.let { SeriesScoreCard(it, onOpenTraining) }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = { picker = 2 }) { Text(stringResource(R.string.analytics_choose_second)) }
            second?.let { SeriesScoreCard(it, onOpenTraining) }
        }
    }
    if (first != null && second != null && (first.count != second.count || first.series.exercise != second.series.exercise)) {
        Text(stringResource(R.string.analytics_comparison_context), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    picker?.let { slot ->
        val excluded = if (slot == 1) secondId else firstId
        AlertDialog(
            onDismissRequest = { picker = null },
            title = { Text(stringResource(if (slot == 1) R.string.analytics_choose_first else R.string.analytics_choose_second)) },
            text = {
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 440.dp)) {
                    items(records.filterNot { it.series.seriesId == excluded }, key = { it.series.seriesId }) { item ->
                        TextButton(onClick = {
                            if (slot == 1) firstId = item.series.seriesId else secondId = item.series.seriesId
                            picker = null
                        }) {
                            Column {
                                Text(item.series.exercise)
                                Text(seriesLabel(item.series))
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { picker = null }) { Text(stringResource(android.R.string.cancel)) } },
        )
    }
}

@Composable
private fun SeriesScoreCard(item: SeriesScores, onOpen: ((String) -> Unit)? = null) {
    Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainerLow) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(item.series.exercise, style = MaterialTheme.typography.titleMedium)
            Text(seriesLabel(item.series), style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(if (item.series.completed) R.string.training_completed else R.string.training_draft),
                style = MaterialTheme.typography.labelMedium)
            SeriesScoreMetrics(item.count, item.total, item.average)
            if (onOpen != null) TextButton(onClick = { onOpen(item.series.trainingId) }) {
                Text(stringResource(R.string.analytics_open_training))
            }
        }
    }
}

@Composable
internal fun SeriesScoreMetrics(count: Int, total: BigDecimal, average: BigDecimal?) {
    Text(stringResource(R.string.analytics_score_count, count))
    if (average == null) {
        Text(stringResource(R.string.summary_no_scores))
    } else {
        Text(stringResource(R.string.summary_values,
            total.stripTrailingZeros().toPlainString().localizedScore(),
            average.stripTrailingZeros().toPlainString().localizedScore()))
    }
}

@Composable
private fun seriesLabel(row: SeriesScoreRow): String {
    val number = stringResource(R.string.series_number, row.position + 1)
    return listOfNotNull(seriesDate(row.date), row.time, number, row.seriesName?.takeIf(String::isNotBlank)).joinToString(" · ")
}

@Composable
private fun seriesDate(date: String): String {
    val locale = LocalConfiguration.current.locales[0]
    val format = remember(locale) { DateTimeFormatter.ofLocalizedDate(FormatStyle.SHORT).withLocale(locale) }
    return LocalDate.parse(date).format(format)
}
