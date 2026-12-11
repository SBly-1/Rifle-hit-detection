package journal.training

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@Composable
internal fun WeekOverview(entries: List<HistoryEntry>, onProgress: () -> Unit) {
    val today = LocalDate.now()
    val range = ProgressPeriod.Week.range(today)
    val first = range.first
    val counts = remember(entries, range) { periodActivity(entries, range).daily }
    val colors = MaterialTheme.colorScheme
    Surface(onClick = onProgress, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp),
        color = colors.primaryContainer, contentColor = colors.onPrimaryContainer) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text(stringResource(R.string.history_week_completed), style = MaterialTheme.typography.labelLarge,
                color = colors.onPrimaryContainer)
            val total: @Composable () -> Unit = {
                Text(counts.sum().toString(), fontWeight = FontWeight.Medium, fontSize = 48.sp,
                    lineHeight = 52.sp, color = colors.onPrimaryContainer)
            }
            if (LocalDensity.current.fontScale > 1.5f) {
                total()
                WeekBars(first, today, counts, Modifier.fillMaxWidth())
            } else {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    total()
                    WeekBars(first, today, counts, Modifier.weight(1f))
                }
            }
            HorizontalDivider(color = colors.onPrimaryContainer.copy(alpha = .32f))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.period_progress), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                Icon(painterResource(R.drawable.ic_history_arrow), null, Modifier.size(20.dp), tint = colors.onPrimaryContainer)
            }
        }
    }
}

@Composable
private fun WeekBars(first: LocalDate, today: LocalDate, counts: List<Int>, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val locale = LocalConfiguration.current.locales[0]
    val weekday = remember(locale) { DateTimeFormatter.ofPattern("EE", locale) }
    val spoken = counts.mapIndexed { i, n ->
        stringResource(R.string.history_day_total, first.plusDays(i.toLong()).format(weekday), n)
    }.joinToString(", ")
    Row(modifier.clearAndSetSemantics { contentDescription = spoken },
        horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        val peak = counts.max().coerceAtLeast(1)
        counts.forEachIndexed { index, count ->
            val date = first.plusDays(index.toLong())
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.fillMaxWidth().height(36.dp), contentAlignment = Alignment.BottomCenter) {
                    Box(Modifier.widthIn(max = 22.dp).fillMaxWidth()
                        .height(if (count == 0) 3.dp else 8.dp + 28.dp * (count.toFloat() / peak))
                        .background(if (count == 0) colors.onPrimaryContainer.copy(alpha = .38f) else colors.onPrimaryContainer, RoundedCornerShape(5.dp)))
                }
                Text(date.format(weekday),
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = if (date == today) FontWeight.Bold else FontWeight.Normal,
                    color = colors.onPrimaryContainer)
            }
        }
    }
}
