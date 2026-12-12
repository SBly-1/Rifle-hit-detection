package journal.training

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewModelScope
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class ReportStatus(val trainingId: String, val message: Int)

internal class TrainingReportModel(application: Application) : AndroidViewModel(application) {
    val status = MutableStateFlow<ReportStatus?>(null)

    fun export(dao: JournalDao, card: TrainingRow, destination: Uri, configuration: Configuration) {
        if (status.value?.message == R.string.report_writing) return
        status.value = ReportStatus(card.id, R.string.report_writing)
        viewModelScope.launch {
            val app = getApplication<Application>()
            try {
                val series = dao.observeSeriesWithScores(card.id).first()
                withContext(Dispatchers.IO) {
                    val context = app.createConfigurationContext(configuration)
                    val staging = File.createTempFile("training-report-", ".pdf", app.cacheDir)
                    try {
                        staging.outputStream().use { writeTrainingReport(context, card, series, it) }
                        val output = app.contentResolver.openOutputStream(destination, "wt")
                            ?: throw IOException("Cannot open report destination")
                        output.use { stream -> staging.inputStream().use { it.copyTo(stream) } }
                    } finally {
                        staging.delete()
                    }
                }
                status.value = ReportStatus(card.id, R.string.report_saved)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                status.value = ReportStatus(card.id, storageErrorMessage(failure, R.string.report_failed))
            }
        }
    }
}

@Composable
internal fun TrainingReportAction(dao: JournalDao, card: TrainingRow) {
    val owner = LocalActivity.current as? ViewModelStoreOwner ?: return
    val context = LocalContext.current
    val model = remember(owner) { ViewModelProvider(owner)[TrainingReportModel::class.java] }
    val status by model.status.collectAsState()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        if (uri != null) model.export(dao, card, uri, Configuration(context.resources.configuration))
    }
    OutlinedButton(
        enabled = status?.message != R.string.report_writing,
        onClick = { picker.launch("training-${card.date}.pdf") },
    ) { Text(stringResource(R.string.report_save_pdf)) }
    status?.takeIf { it.trainingId == card.id }?.let { Text(stringResource(it.message)) }
}

internal fun writeTrainingReport(
    context: Context, card: TrainingRow, series: List<SeriesWithScores>, output: OutputStream,
) {
    val locale = context.resources.configuration.locales[0]
    fun display(value: BigDecimal): String {
        val decimal = value.stripTrailingZeros().toPlainString()
        return if (locale.language == "ru") decimal.replace('.', ',') else decimal
    }
    val format = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale)
    val photos = SeriesPhotos(context.filesDir)
    val result = trainingTotals(series)
    val document = PdfDocument()
    val pages = TrainingReportPages(document)
    try {
        pages.text(card.title.ifBlank { context.getString(R.string.training_untitled) }, 24f, bold = true)
        pages.text(listOfNotNull(LocalDate.parse(card.date).format(format), card.time).joinToString(" · "))
        pages.text(context.getString(R.string.summary_counts, series.size, series.count { it.photo != null }, result.count))
        pages.text(result.average?.let {
            context.getString(R.string.summary_values, display(result.sum), display(it))
        } ?: context.getString(R.string.summary_no_scores))
        card.note?.takeIf(String::isNotBlank)?.let {
            pages.text(context.getString(R.string.training_note), 16f, bold = true)
            pages.text(it)
        }
        if (result.count > 0) pages.text(context.getString(R.string.report_average_by_series), 16f, bold = true)
        for ((index, item) in series.withIndex()) {
            val position = if (card.plannedSeries != null) item.series.position else index
            val number = context.getString(R.string.series_number, position + 1)
            pages.text(listOfNotNull(number, item.series.name?.takeIf(String::isNotBlank)).joinToString(" · "), 16f, bold = true)
            val totals = trainingTotals(listOf(item))
            pages.text(context.getString(R.string.analytics_score_count, totals.count))
            val average = totals.average
            if (average == null) {
                pages.text(context.getString(R.string.summary_no_scores))
            } else {
                pages.text(context.getString(R.string.summary_values, display(totals.sum), display(average)))
                pages.bar(average.toFloat() / 10f)
            }
            item.photo?.let { attachment ->
                val photo = readPhotoOrNull(photos.file(attachment), 1024)
                if (photo == null) pages.text(context.getString(R.string.report_photo_unavailable))
                else pages.photo(photo)
            }
        }
        pages.finishPage()
        document.writeTo(output)
    } finally {
        pages.finishPage()
        document.close()
    }
}

private class TrainingReportPages(private val document: PdfDocument) {
    private val width = 595
    private val height = 842
    private val inset = 40
    private val contentWidth = width - 2 * inset
    private val basePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private var page: PdfDocument.Page? = null
    private var number = 0
    private var y = inset

    fun finishPage() {
        page?.let(document::finishPage)
        page = null
    }

    private fun canvas(requiredHeight: Int): android.graphics.Canvas {
        if (page == null || y + requiredHeight > height - inset) {
            finishPage()
            page = document.startPage(PdfDocument.PageInfo.Builder(width, height, ++number).create())
            y = inset
        }
        return requireNotNull(page).canvas
    }

    fun text(value: String, size: Float = 12f, bold: Boolean = false) {
        if (value.isBlank()) return
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = size
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        val layout = StaticLayout.Builder.obtain(value, 0, value.length, paint, contentWidth)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL).build()
        var firstLine = 0
        while (firstLine < layout.lineCount) {
            val top = layout.getLineTop(firstLine)
            val target = canvas(layout.getLineTop(firstLine + 1) - top)
            var endLine = firstLine + 1
            while (endLine < layout.lineCount && y + layout.getLineTop(endLine + 1) - top <= height - inset) {
                endLine++
            }
            val sliceHeight = layout.getLineTop(endLine) - top
            target.save()
            target.clipRect(inset, y, width - inset, y + sliceHeight)
            target.translate(inset.toFloat(), (y - top).toFloat())
            layout.draw(target)
            target.restore()
            y += sliceHeight
            firstLine = endLine
        }
        y += 7
    }

    fun bar(ratio: Float) {
        val target = canvas(12)
        basePaint.color = Color.rgb(229, 229, 229)
        target.drawRect(inset.toFloat(), y.toFloat(), (width - inset).toFloat(), (y + 6).toFloat(), basePaint)
        basePaint.color = Color.rgb(39, 78, 124)
        target.drawRect(inset.toFloat(), y.toFloat(), inset + contentWidth * ratio.coerceIn(0f, 1f),
            (y + 6).toFloat(), basePaint)
        y += 12
    }

    fun photo(photo: DecodedPhoto) {
        val bitmap = photo.bitmap
        val scale = minOf(contentWidth.toFloat() / bitmap.width, 290f / bitmap.height)
        val photoWidth = bitmap.width * scale
        val photoHeight = bitmap.height * scale
        val target = canvas(kotlin.math.ceil(photoHeight).toInt() + 8)
        basePaint.color = Color.WHITE
        target.drawBitmap(bitmap, null, RectF(inset.toFloat(), y.toFloat(), inset + photoWidth, y + photoHeight), basePaint)
        y += kotlin.math.ceil(photoHeight).toInt() + 8
    }
}
