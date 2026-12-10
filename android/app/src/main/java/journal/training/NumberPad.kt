package journal.training

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp

@Composable
internal fun ResultCells(results: List<ResultRow>, selectedId: String?, onSelect: (String?) -> Unit) {
    val list = rememberLazyListState()
    val selectedState = stringResource(R.string.journal_selected)
    LaunchedEffect(results.size, selectedId) {
        val selected = results.indexOfFirst { it.id == selectedId }
        list.scrollToItem(if (selected < 0) results.size else selected)
    }
    LazyRow(state = list, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        itemsIndexed(results, key = { _, row -> row.id }) { index, row ->
            val displayValue = row.value.replace('.', ',')
            val label = stringResource(R.string.pad_cell_value, index + 1, displayValue)
            val active = row.id == selectedId
            FilterChip(
                selected = active,
                onClick = { onSelect(row.id) },
                modifier = Modifier.widthIn(min = 60.dp).heightIn(min = 48.dp)
                    .semantics { contentDescription = label; if (active) stateDescription = selectedState },
                leadingIcon = if (active) ({ SelectedCheck() }) else null,
                label = {
                    Column(modifier = Modifier.clearAndSetSemantics {}, horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(stringResource(R.string.pad_cell_number, index + 1), style = MaterialTheme.typography.labelSmall)
                        Text(displayValue, style = MaterialTheme.typography.titleMedium)
                    }
                },
            )
        }
        item(key = "new-result-slot") {
            val label = stringResource(R.string.pad_new_cell)
            FilterChip(
                selected = selectedId == null,
                onClick = { onSelect(null) },
                modifier = Modifier.heightIn(min = 48.dp).semantics {
                    contentDescription = label
                    if (selectedId == null) stateDescription = selectedState
                },
                leadingIcon = if (selectedId == null) ({ SelectedCheck() }) else null,
                label = { Text("+", Modifier.clearAndSetSemantics {}) },
            )
        }
    }
}

@Composable
internal fun SelectedCheck() {
    Text("✓", Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.labelLarge)
}

@Composable
internal fun NumberPad(onValue: (Int) -> Unit) {
    val textSize = MaterialTheme.typography.titleMedium.fontSize
    val minKeyWidth = with(LocalDensity.current) { (textSize.toDp() * 1.8f + 4.dp).coerceAtLeast(48.dp) }
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val columns = ((maxWidth + 4.dp) / (minKeyWidth + 4.dp)).toInt().coerceIn(1, 4)
        Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            for (scores in (0..10).chunked(columns)) {
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (score in scores) {
                        val label = stringResource(R.string.pad_enter_value, score)
                        Button(
                            onClick = { onValue(score) },
                            modifier = Modifier.weight(1f).heightIn(min = 56.dp)
                                .semantics { contentDescription = label },
                            colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                contentColor = MaterialTheme.colorScheme.onSurface),
                            shape = MaterialTheme.shapes.medium,
                            contentPadding = PaddingValues(horizontal = 2.dp),
                        ) {
                            Text(score.toString(), Modifier.clearAndSetSemantics {}, style = MaterialTheme.typography.titleMedium)
                        }
                    }
                    repeat(columns - scores.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}
