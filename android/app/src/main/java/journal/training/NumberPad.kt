package journal.training

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

@Composable
internal fun ResultCells(results: List<ResultRow>, selectedId: String?, onSelect: (String?) -> Unit) {
    val list = rememberLazyListState()
    LaunchedEffect(results.size, selectedId) {
        val selected = results.indexOfFirst { it.id == selectedId }
        list.scrollToItem(if (selected < 0) results.size else selected)
    }
    LazyRow(state = list, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        itemsIndexed(results, key = { _, row -> row.id }) { index, row ->
            val displayValue = row.value.replace('.', ',')
            val label = stringResource(R.string.pad_cell_value, index + 1, displayValue)
            FilterChip(
                selected = row.id == selectedId,
                onClick = { onSelect(row.id) },
                modifier = Modifier.widthIn(min = 60.dp).heightIn(min = 48.dp)
                    .semantics { contentDescription = label },
                label = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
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
                modifier = Modifier.heightIn(min = 48.dp).semantics { contentDescription = label },
                label = { Text("+") },
            )
        }
    }
}

@Composable
internal fun NumberPad(
    results: List<ResultRow>,
    selectedId: String?,
    onSelect: (String?) -> Unit,
    onValue: (Int) -> Unit,
) {
    ResultCells(results, selectedId, onSelect)
    for (scores in (0..10).chunked(4)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            for (score in scores) {
                val label = stringResource(R.string.pad_enter_value, score)
                Button(
                    onClick = { onValue(score) },
                    modifier = Modifier.weight(1f).heightIn(min = 48.dp)
                        .semantics { contentDescription = label },
                    shape = MaterialTheme.shapes.medium,
                    contentPadding = PaddingValues(horizontal = 2.dp),
                ) {
                    Text(score.toString(), style = MaterialTheme.typography.titleMedium)
                }
            }
            repeat(4 - scores.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}
