package journal.training

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

internal data class ScoreToken(val typed: String, val score: String?)

private val separators = Regex("[\\s\\p{Zs}]+")

internal fun parseScoreTokens(text: String): List<ScoreToken> = text
    .split(separators)
    .filter(String::isNotEmpty)
    .map { ScoreToken(it, parseScore(it)) }

/** One invalid token blocks the entire write and leaves the input available for correction. */
internal fun List<ScoreToken>.confirmedScores(): List<String>? {
    if (isEmpty()) return null
    return map { it.score ?: return null }
}

@Composable
internal fun ScoreBatchPreview(tokens: List<ScoreToken>) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            stringResource(R.string.batch_preview_count, tokens.size),
            style = MaterialTheme.typography.titleSmall,
        )
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 144.dp)) {
            itemsIndexed(tokens) { index, token ->
                val valid = token.score != null
                Text(
                    text = stringResource(
                        if (valid) R.string.batch_valid_token else R.string.batch_invalid_token,
                        index + 1,
                        token.typed,
                    ),
                    color = if (valid) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
    }
}
