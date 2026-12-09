package journal.training

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import java.math.BigDecimal

private val scorePattern = Regex("""(?:[0-9]+|[0-9]*[.,][0-9]+)""")
private val maximumScore = BigDecimal.TEN

internal fun parseScore(token: String): String? {
    val trimmed = token.trim()
    if (!scorePattern.matches(trimmed)) return null
    val score = trimmed.replace(',', '.').toBigDecimalOrNull() ?: return null
    return score.takeIf { it <= maximumScore }?.stripTrailingZeros()?.toPlainString()
}

@Composable
internal fun KeyboardScoreEntry(
    text: String,
    onTextChange: (String) -> Unit,
    enabled: Boolean,
    onSubmit: (List<String>) -> Unit,
) {
    val score = parseScore(text)
    val invalid = text.isNotBlank() && score == null
    fun submit() {
        if (enabled && score != null) onSubmit(listOf(score))
    }

    OutlinedTextField(
        value = text,
        onValueChange = onTextChange,
        modifier = Modifier.fillMaxWidth().onPreviewKeyEvent { event ->
            val enter = event.key == Key.Enter || event.key == Key.NumPadEnter
            if (enter && event.type == KeyEventType.KeyUp) submit()
            enter
        },
        enabled = enabled,
        label = { Text(stringResource(R.string.score_label)) },
        supportingText = {
            Text(stringResource(if (invalid) R.string.score_invalid else R.string.score_range))
        },
        isError = invalid,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { submit() }),
    )
    Button(enabled = enabled && score != null, onClick = ::submit) {
        Text(stringResource(R.string.score_add))
    }
}
