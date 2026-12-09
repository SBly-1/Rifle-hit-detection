package journal.training

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.room.Embedded
import java.time.LocalDate
import java.time.format.DateTimeFormatter

data class HistoryEntry(@Embedded val training: TrainingRow, val seriesCount: Int)

/** A local edit can change the date of a draft; its series count still belongs to the stored ID. */
internal fun mergeJournalHistory(persisted: List<HistoryEntry>, drafts: List<TrainingRow>): List<HistoryEntry> {
    val entries = persisted.associateByTo(mutableMapOf()) { it.training.id }
    for (draft in drafts) {
        val existing = entries[draft.id]
        if (existing?.training?.completed != true) {
            entries[draft.id] = HistoryEntry(draft, existing?.seriesCount ?: 0)
        }
    }
    return entries.values.sortedWith(
        compareByDescending<HistoryEntry> { it.training.date }
            .thenByDescending { it.training.time }
            .thenBy { it.training.id },
    )
}

internal fun historyByDate(entries: List<HistoryEntry>): Map<LocalDate, List<HistoryEntry>> =
    entries.groupBy { LocalDate.parse(it.training.date) }

private val historyDate = DateTimeFormatter.ofPattern("dd.MM.uuuu")

@Composable
internal fun HistoryList(
    entries: List<HistoryEntry>,
    modifier: Modifier,
    filter: HistoryFilter,
    onFilterChange: (HistoryFilter) -> Unit,
    onAdd: () -> Unit,
    onOpen: (String) -> Unit,
    onProgress: () -> Unit,
    additionalActions: @Composable () -> Unit = {},
) {
    val days = remember(entries, filter) { historyByDate(entries.filter { filter.matches(it.training) }) }
    LazyColumn(
        modifier = modifier,
        contentPadding = PaddingValues(24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.app_name), modifier = Modifier.weight(1f), style = MaterialTheme.typography.headlineLarge)
                PrivacyPolicyAction()
            }
        }
        item { HistoryControls(filter, onFilterChange) }
        item { Button(onClick = onAdd) { Text(stringResource(R.string.add_training)) } }
        if (days.isEmpty()) {
            item { Text(stringResource(if (filter.active) R.string.history_no_matches else R.string.empty_journal), style = MaterialTheme.typography.bodyLarge) }
        }
        item {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedButton(onClick = onProgress) { Text(stringResource(R.string.period_progress)) }
                additionalActions()
            }
        }
        for ((date, dayEntries) in days) {
            item(key = "day/$date", contentType = "day") {
                Text(
                    date.format(historyDate),
                    modifier = Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleMedium,
                )
            }
            items(dayEntries, key = { "training/${it.training.id}" }, contentType = { "training" }) { entry ->
                HistoryCard(entry, onOpen)
            }
        }
    }
}

@Composable
private fun HistoryCard(entry: HistoryEntry, onOpen: (String) -> Unit) {
    val row = entry.training
    Surface(
        onClick = { onOpen(row.id) },
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(row.title.ifBlank { stringResource(R.string.training_untitled) }, style = MaterialTheme.typography.titleLarge)
            Text(
                stringResource(R.string.history_time_and_count,
                    row.time ?: stringResource(R.string.history_time_unknown), entry.seriesCount),
                style = MaterialTheme.typography.bodyMedium,
            )
            Text(
                stringResource(if (row.completed) R.string.training_completed else R.string.training_draft),
                style = MaterialTheme.typography.labelMedium,
            )
            TextButton(onClick = { onOpen(row.id) }) {
                Text(stringResource(if (row.completed) R.string.edit_completed_training else R.string.continue_training))
            }
        }
    }
}
