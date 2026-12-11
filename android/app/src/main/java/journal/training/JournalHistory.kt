package journal.training

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.room.Embedded
import androidx.compose.ui.platform.LocalConfiguration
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

@Composable
internal fun JournalHome(
    dao: JournalDao,
    entries: List<HistoryEntry>,
    modifier: Modifier,
    filter: HistoryFilter,
    onFilterChange: (HistoryFilter) -> Unit,
    onAdd: () -> Unit,
    onOpen: (String) -> Unit,
    onProgress: () -> Unit,
    onDelete: (String) -> Unit,
    analyticsOpen: Boolean = false,
    onCloseAnalytics: () -> Unit = {},
) {
    val focus = LocalFocusManager.current
    var profileOpen by rememberSaveable { mutableStateOf(false) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val tabs = rememberSaveableStateHolder()
    BackHandler(enabled = profileOpen && !settingsOpen) { profileOpen = false }
    Box(modifier, contentAlignment = Alignment.TopCenter) {
        Scaffold(
            modifier = Modifier.widthIn(max = 680.dp).fillMaxSize(),
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                Box(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))) {
                    JournalBottomBar(profileOpen, analyticsOpen,
                        onRecords = { profileOpen = false; onCloseAnalytics() },
                        onAnalytics = { focus.clearFocus(); profileOpen = false; onProgress() },
                        onSettings = { focus.clearFocus(); settingsOpen = true },
                        onProfile = { focus.clearFocus(); onCloseAnalytics(); profileOpen = true },
                    )
                }
            },
            floatingActionButton = {
                if (!profileOpen && !analyticsOpen) FloatingActionButton(
                    onClick = { focus.clearFocus(); onAdd() },
                    shape = CircleShape, containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                ) {
                    Icon(painterResource(R.drawable.ic_history_plus), stringResource(R.string.add_training))
                }
            },
        ) { padding ->
            if (analyticsOpen) {
                tabs.SaveableStateProvider("analytics") {
                    PeriodProgressScreen(dao, entries, Modifier.fillMaxSize().padding(padding),
                        onBack = onCloseAnalytics, onOpen = onOpen)
                }
            } else if (profileOpen) {
                Box(Modifier.padding(padding)) { JournalProfile(entries) }
            } else {
                HistoryFeed(entries, filter, onFilterChange, onOpen, onProgress, onDelete, listState,
                    bottomPadding = padding.calculateBottomPadding() + 86.dp)
            }
        }
    }
    if (settingsOpen) JournalSettingsDialog(dao) { settingsOpen = false }
}

@Composable
private fun HistoryFeed(
    entries: List<HistoryEntry>, filter: HistoryFilter, onFilterChange: (HistoryFilter) -> Unit,
    onOpen: (String) -> Unit, onProgress: () -> Unit, onDelete: (String) -> Unit, listState: LazyListState, bottomPadding: Dp,
) {
    val visibleEntries = remember(entries, filter) { entries.filter { filter.matches(it.training) } }
    val days = remember(visibleEntries) { historyByDate(visibleEntries) }
    val locale = LocalConfiguration.current.locales[0]
    val historyDate = remember(locale) { DateTimeFormatter.ofPattern("d MMMM yyyy · EEEE", locale) }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val controlsMaxHeight = maxHeight * .55f
        val controlsScroll = rememberScrollState()
        Column(Modifier.fillMaxSize().padding(horizontal = 20.dp)) {
            Column(
                Modifier.fillMaxWidth().heightIn(max = controlsMaxHeight)
                    .verticalScroll(controlsScroll, enabled = controlsScroll.maxValue > 0).padding(top = 14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                HistoryControls(filter, onFilterChange)
                if (!filter.active) WeekOverview(entries, onProgress)
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        stringResource(R.string.history_section),
                        Modifier.semantics { heading() },
                        style = MaterialTheme.typography.headlineSmall,
                    )
                    if (filter.active && visibleEntries.isNotEmpty()) {
                        Text(
                            stringResource(R.string.history_results_count, visibleEntries.size),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                if (filter.active) IconButton(onClick = onProgress) {
                    Icon(painterResource(R.drawable.ic_history_progress), stringResource(R.string.period_progress))
                }
            }
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f), state = listState,
                contentPadding = PaddingValues(bottom = bottomPadding),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (days.isEmpty()) item(key = "empty") {
                    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(stringResource(if (filter.active) R.string.history_no_matches else R.string.empty_journal),
                                style = MaterialTheme.typography.titleMedium)
                            if (!filter.active) Text(stringResource(R.string.history_empty_hint),
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                for ((date, dayEntries) in days) {
                    stickyHeader(key = "day/$date", contentType = "day") {
                        Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.background).padding(vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(date.format(historyDate), Modifier.semantics { heading() },
                                style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant)
                        }
                    }
                    items(dayEntries, key = { "training/${it.training.id}" }, contentType = { "training" }) { entry ->
                        SwipeToRevealDelete(Modifier.animateItem(), onOpen = { onOpen(entry.training.id) },
                            onDelete = { onDelete(entry.training.id) }) { modifier, shape, onClick ->
                            HistoryCard(entry, modifier, shape, onClick)
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal fun JournalSettingsDialog(dao: JournalDao, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.history_tools)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                JournalAppearancePicker()
                HorizontalDivider()
                JournalAccentPicker()
                HorizontalDivider()
                JournalLanguagePicker()
                HorizontalDivider()
                BackupActions(dao)
                PrivacyPolicyAction()
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.ok)) } },
    )
}

@Composable
private fun HistoryCard(entry: HistoryEntry, modifier: Modifier, shape: Shape, onClick: () -> Unit) {
    val row = entry.training
    val colors = MaterialTheme.colorScheme
    Surface(onClick = onClick, modifier = modifier.fillMaxWidth(),
        shape = shape, color = colors.surfaceContainerLowest, contentColor = colors.onSurface,
        border = BorderStroke(1.dp, colors.outlineVariant)) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(row.title.ifBlank { stringResource(R.string.training_untitled) },
                    style = MaterialTheme.typography.titleLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), itemVerticalAlignment = Alignment.CenterVertically) {
                    val count = stringResource(R.string.history_series_count, entry.seriesCount)
                    Text(row.time?.let { stringResource(R.string.history_time_and_count, it, count) } ?: count,
                        style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
                    Surface(shape = CircleShape,
                        color = if (row.completed) colors.primaryContainer else colors.tertiaryContainer,
                        contentColor = if (row.completed) colors.onPrimaryContainer else colors.onTertiaryContainer) {
                        Text(stringResource(if (row.completed) R.string.training_completed else R.string.training_draft),
                            Modifier.padding(horizontal = 8.dp, vertical = 3.dp), style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
            Icon(painterResource(R.drawable.ic_history_forward), null, Modifier.size(16.dp), tint = colors.onSurfaceVariant)
        }
    }
}
