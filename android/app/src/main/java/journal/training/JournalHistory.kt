package journal.training

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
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

internal val newestTrainingFirst = compareByDescending<HistoryEntry> { it.training.date }
    .thenByDescending { it.training.time }
    .thenBy { it.training.id }

/** Show saved details until the next save, and keep locally recovered new cards accessible. */
internal fun mergeJournalHistory(persisted: List<HistoryEntry>, drafts: List<TrainingRow>): List<HistoryEntry> {
    val entries = persisted.associateByTo(mutableMapOf()) { it.training.id }
    for (card in drafts) entries.putIfAbsent(card.id, HistoryEntry(card, 0))
    return entries.values.sortedWith(newestTrainingFirst)
}

private val historyCardMinHeight = 72.dp
private val historyCardSpacing = 10.dp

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
    onVoice: () -> Unit = {},
    voiceBar: (@Composable () -> Unit)? = null,
) {
    val focus = LocalFocusManager.current
    var profileOpen by rememberSaveable { mutableStateOf(false) }
    var settingsOpen by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val tabs = rememberSaveableStateHolder()
    val tab = when {
        settingsOpen -> JournalTab.Settings
        analyticsOpen -> JournalTab.Analytics
        profileOpen -> JournalTab.Profile
        else -> JournalTab.Records
    }
    BackHandler(enabled = tab == JournalTab.Settings) { settingsOpen = false }
    BackHandler(enabled = tab == JournalTab.Profile) { profileOpen = false }
    Box(modifier, contentAlignment = Alignment.TopCenter) {
        Scaffold(
            modifier = Modifier.widthIn(max = 680.dp).fillMaxSize(),
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            bottomBar = {
                Box(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Bottom))) {
                    if (voiceBar != null) voiceBar() else JournalBottomBar(tab,
                        onRecords = { settingsOpen = false; profileOpen = false; onCloseAnalytics() },
                        onAnalytics = { focus.clearFocus(); settingsOpen = false; profileOpen = false; onProgress() },
                        onSettings = { focus.clearFocus(); settingsOpen = true },
                        onProfile = { focus.clearFocus(); settingsOpen = false; onCloseAnalytics(); profileOpen = true },
                    )
                }
            },
            floatingActionButton = {
                if (tab == JournalTab.Records && voiceBar == null) Column(horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SmallFloatingActionButton(onClick = { focus.clearFocus(); onVoice() }, shape = CircleShape,
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer) {
                        Icon(painterResource(R.drawable.ic_microphone), stringResource(R.string.voice_training))
                    }
                    FloatingActionButton(
                        onClick = { focus.clearFocus(); onAdd() },
                        shape = CircleShape, containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    ) {
                        Icon(painterResource(R.drawable.ic_history_plus), stringResource(R.string.add_training))
                    }
                }
            },
        ) { padding ->
            tabs.SaveableStateProvider(tab.name) {
                when (tab) {
                    JournalTab.Settings -> JournalSettingsScreen(dao, Modifier.fillMaxSize().padding(padding))
                    JournalTab.Analytics -> PeriodProgressScreen(
                        dao, entries, Modifier.fillMaxSize().padding(padding),
                        onBack = onCloseAnalytics, onOpen = onOpen,
                    )
                    JournalTab.Profile -> Box(Modifier.padding(padding)) { JournalProfile() }
                    JournalTab.Records -> HistoryFeed(entries, filter, onFilterChange, onOpen, onProgress, onDelete, listState,
                        bottomPadding = padding.calculateBottomPadding() + if (voiceBar == null) 144.dp else 12.dp)
                }
            }
        }
    }
}

@Composable
private fun HistoryFeed(
    entries: List<HistoryEntry>, filter: HistoryFilter, onFilterChange: (HistoryFilter) -> Unit,
    onOpen: (String) -> Unit, onProgress: () -> Unit, onDelete: (String) -> Unit, listState: LazyListState, bottomPadding: Dp,
) {
    val visibleEntries = remember(entries, filter) { entries.filter { filter.matches(it.training) } }
    val days = remember(visibleEntries) { visibleEntries.groupBy { it.training.date } }
    val datesByRow = remember(days) {
        buildList<String> {
            for ((date, trainings) in days) {
                // Keep the previous date pinned while the divider is still scrolling into place.
                if (isNotEmpty()) add(last())
                repeat(trainings.size) { add(date) }
            }
        }
    }
    val currentDate by remember(datesByRow, listState) {
        derivedStateOf {
            val first = listState.firstVisibleItemIndex.coerceAtMost(datesByRow.lastIndex)
            datesByRow.getOrNull(first)
        }
    }
    val lastDaySize = visibleEntries.lastOrNull()?.let { days.getValue(it.training.date).size } ?: 0
    val locale = LocalConfiguration.current.locales[0]
    val historyDate = remember(locale) { DateTimeFormatter.ofPattern("d MMMM yyyy · EEEE", locale) }
    val closeRevealedRows = remember { mutableStateListOf<() -> Unit>() }
    fun dismissRevealedRows() = closeRevealedRows.toList().forEach { it() }
    BackHandler(enabled = closeRevealedRows.isNotEmpty()) { dismissRevealedRows() }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val controlsMaxHeight = maxHeight * .55f
        val controlsScroll = rememberScrollState()
        LaunchedEffect(listState, controlsScroll) {
            snapshotFlow { listState.isScrollInProgress || controlsScroll.isScrollInProgress }
                .collect { scrolling -> if (scrolling) dismissRevealedRows() }
        }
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
                        style = MaterialTheme.typography.titleLarge,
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
            currentDate?.let { date ->
                HistoryDateHeading(date, historyDate, Modifier.padding(bottom = historyCardSpacing))
            }
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                // Even a final day with just one training must be able to reach the date heading.
                val tailPadding = if (lastDaySize in 1 until visibleEntries.size) {
                    val lastDayHeight = historyCardMinHeight * lastDaySize + historyCardSpacing * (lastDaySize - 1)
                    maxOf(bottomPadding, maxHeight - lastDayHeight)
                } else bottomPadding
                LazyColumn(
                    Modifier.fillMaxSize(), state = listState,
                    contentPadding = PaddingValues(bottom = tailPadding),
                    verticalArrangement = Arrangement.spacedBy(historyCardSpacing),
                ) {
                    if (visibleEntries.isEmpty()) item(key = "empty") {
                        Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerLow) {
                            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(stringResource(if (filter.active) R.string.history_no_matches else R.string.empty_journal),
                                    style = MaterialTheme.typography.titleMedium)
                                if (!filter.active) Text(stringResource(R.string.history_empty_hint),
                                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                    days.forEach { (date, trainings) ->
                        if (date != visibleEntries.first().training.date) {
                            item(key = "day/$date", contentType = "date") {
                                HistoryDateHeading(date, historyDate, Modifier)
                            }
                        }
                        items(trainings, key = { "training/${it.training.id}" }, contentType = { "training" }) { entry ->
                            SwipeToRevealDelete(Modifier.animateItem(), closeRevealedRows, onOpen = { onOpen(entry.training.id) },
                                onDelete = { onDelete(entry.training.id) }) { modifier, shape, onClick ->
                                HistoryCard(entry, modifier, shape, onClick)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HistoryDateHeading(date: String, formatter: DateTimeFormatter, modifier: Modifier) {
    Row(modifier.fillMaxWidth().padding(vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(LocalDate.parse(date).format(formatter), Modifier.semantics { heading() },
            style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        HorizontalDivider(Modifier.weight(1f), color = MaterialTheme.colorScheme.outlineVariant)
    }
}

@Composable
private fun JournalSettingsScreen(dao: JournalDao, modifier: Modifier) {
    Column(modifier.verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Text(stringResource(R.string.nav_settings), Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineMedium)
        JournalLanguagePicker()
        HorizontalDivider()
        JournalAppearancePicker()
        HorizontalDivider()
        JournalThemeColorPicker()
        HorizontalDivider()
        BackupActions(dao)
        PrivacyPolicyAction()
        SelectionContainer {
            Text(stringResource(R.string.settings_support, stringResource(R.string.support_email)),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun HistoryCard(entry: HistoryEntry, modifier: Modifier, shape: Shape, onClick: () -> Unit) {
    val row = entry.training
    val colors = MaterialTheme.colorScheme
    Surface(onClick = onClick, modifier = modifier.fillMaxWidth().heightIn(min = historyCardMinHeight),
        shape = shape, color = colors.surfaceContainerLowest, contentColor = colors.onSurface,
        border = BorderStroke(1.dp, colors.outlineVariant)) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(row.title.ifBlank { stringResource(R.string.training_untitled) },
                    style = MaterialTheme.typography.titleLarge)
                Text(stringResource(R.string.history_series_count, entry.seriesCount),
                    style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            }
            Icon(painterResource(R.drawable.ic_history_forward), null, Modifier.size(16.dp), tint = colors.onSurfaceVariant)
        }
    }
}
