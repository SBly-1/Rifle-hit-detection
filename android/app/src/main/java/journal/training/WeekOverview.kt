package journal.training

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private val chartInk = Color(0xFF143D30)
private val chartAccent = Color(0xFFD8F4A8)
private val weekday = DateTimeFormatter.ofPattern("EE", Locale.forLanguageTag("ru"))

@Composable
internal fun WeekOverview(entries: List<HistoryEntry>, onProgress: () -> Unit) {
    val today = LocalDate.now()
    val range = ProgressPeriod.Week.range(today)
    val first = range.first
    val counts = remember(entries, range) { periodActivity(entries, range).daily }
    Surface(onClick = onProgress, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp),
        color = chartInk, contentColor = Color.White) {
        Column(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Text(stringResource(R.string.history_week_completed), style = MaterialTheme.typography.labelLarge,
                color = Color(0xFFCCE2D2))
            val total: @Composable () -> Unit = {
                Text(counts.sum().toString(), fontWeight = FontWeight.Bold, fontSize = 48.sp,
                    lineHeight = 52.sp, color = chartAccent)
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
            HorizontalDivider(color = Color(0xFF416451))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.period_progress), Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                Icon(painterResource(R.drawable.ic_history_arrow), null, Modifier.size(20.dp), tint = chartAccent)
            }
        }
    }
}

@Composable
private fun WeekBars(first: LocalDate, today: LocalDate, counts: List<Int>, modifier: Modifier) {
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
                        .background(if (count == 0) Color(0xFF507160) else chartAccent, RoundedCornerShape(5.dp)))
                }
                Text(date.format(weekday),
                    style = MaterialTheme.typography.labelSmall,
                    color = if (date == today) chartAccent else Color(0xFFC9DED1))
            }
        }
    }
}
