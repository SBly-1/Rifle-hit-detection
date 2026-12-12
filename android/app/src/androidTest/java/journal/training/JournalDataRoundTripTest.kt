package journal.training

import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.math.BigDecimal
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class JournalDataRoundTripTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun keyboardPadPhotoAndSheetKeepScoresDatesAndLinksAfterTwoImports(): Unit = runBlocking {
        val token = UUID.randomUUID().toString()
        val root = File(context.cacheDir, "data-check-$token").apply { check(mkdir()) }
        val source = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        val targetFile = File(root, "restored.db")
        fun openTarget() = Room.databaseBuilder(context, JournalDatabase::class.java, targetFile.absolutePath).build()
        val srcPrefs = context.getSharedPreferences("$token-input", Context.MODE_PRIVATE)
        val dstPrefs = context.getSharedPreferences("$token-restored", Context.MODE_PRIVATE)
        val testContext = object : ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String?, mode: Int) = srcPrefs
        }
        try {
            val dao = source.journalDao()
            val card = TrainingRow("main", "2024-12-31", "Баланс", "10:00", completed = true,
                weaponName = "A", pelletName = "B", targetType = "Paper", plannedSeries = 4, shotsPerSeries = 7)
            val later = TrainingRow("later", "2025-01-01", "Растяжка")
            val earlier = card.copy(id = "early", time = "08:00")
            listOf(earlier, later, card).forEach { dao.insertTraining(it) }
            val first = dao.addSeries(card.id, "Первая")
            val second = dao.addSeries(card.id, "Вторая")
            assertEquals("10", parseScore("10,0"))
            for (bad in listOf("", " ", "-0,1", "10.1", "abc", "8 11")) {
                assertNull(bad, parseScoreTokens(bad).confirmedScores())
            }
            assertTrue(dao.results(first).isEmpty())
            val eight = dao.appendResults(first, checkNotNull(parseScoreTokens("8").confirmedScores())).single()
            val queue = PadQueue(TrainingDraftStore(testContext), card.id, second)
            assertTrue(queue.enqueue(null, 0, null))
            val tap = queue.taps.single()
            val zero = dao.appendSubmission(second, listOf(tap.score), tap.id).single()
            assertTrue(queue.acknowledge(tap))

            val image = ByteArrayOutputStream().use { out ->
                val bitmap = Bitmap.createBitmap(3, 2, Bitmap.Config.ARGB_8888)
                try { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) } finally { bitmap.recycle() }
                out.toByteArray()
            }
            val sourcePhotos = SeriesPhotos(File(root, "source"))
            val targetPhotos = SeriesPhotos(File(root, "target"))
            assertTrue(sourcePhotos.attach(dao, first) { image.inputStream() })
            val linked = dao.addMark(first, MarkPage.Photo, .25, .75)
            val blank = dao.addMark(second, MarkPage.Sheet, .5, .5)
            assertTrue(dao.confirmMarkScore(first, MarkPage.Photo, linked, MarkScoreChoice.Existing(eight.id)))
            assertTrue(dao.confirmMarkScore(second, MarkPage.Sheet, blank, MarkScoreChoice.Empty))
            assertTotals(dao, card.id, "8", "4")
            assertEquals(1, dao.replaceResult(first, eight.id, "7,5"))
            assertTotals(dao, card.id, "7.5", "3.75")

            val targetSeries = dao.addSeries(later.id, null)
            dao.recordTargetPoint(targetSeries, .5, .5)
            val targetMark = dao.marks(targetSeries).single()
            val archiveFile = File(root, "journal.zip")
            exportJournal(dao, sourcePhotos, root, { srcPrefs.all }, archiveFile::outputStream)
            val target = openTarget()
            try {
                val importer = ArchiveImporter(testContext, target, dstPrefs, targetPhotos)
                suspend fun restore(file: File, policy: ConflictPolicy = ConflictPolicy.Skip): ImportResult = file.inputStream().use { input ->
                    verifyArchive(root, input).use { archive ->
                        val conflicts = importer.conflicts(archive)
                        assertTrue("Свежая и идентичная копии не требуют решения конфликта", conflicts.isEmpty())
                        importer.restore(archive, policy, conflicts)
                    }
                }
                assertEquals(ImportResult(3, 0, 0), restore(archiveFile))
                val snapshot = target.journalDao().readBackupSnapshot { dstPrefs.all }
                assertEquals(ImportResult(0, 0, 3), restore(archiveFile, ConflictPolicy.Replace))
                assertEquals(snapshot, target.journalDao().readBackupSnapshot { dstPrefs.all })
                val damaged = File(root, "damaged.zip").apply { writeBytes(archiveFile.readBytes().copyOf(20)) }
                val rejected = runCatching { restore(damaged) }.exceptionOrNull()
                assertTrue("Повреждённая копия должна отклоняться: $rejected",
                    rejected is IOException || rejected is IllegalArgumentException || rejected is IllegalStateException)
                assertEquals(snapshot, target.journalDao().readBackupSnapshot { dstPrefs.all })
            } finally {
                target.close()
            }

            val reopened = openTarget()
            try {
                val restored = reopened.journalDao()
                assertEquals(targetMark, restored.marks(targetSeries).single())
                assertEquals("10", restored.results(targetSeries).single().value)
                assertEquals(targetMark.resultId, restored.results(targetSeries).single().id)
                val history = mergeJournalHistory(restored.observeHistory().first(), emptyList())
                assertEquals(listOf(later, card, earlier), history.map { it.training })
                assertEquals(listOf(eight.copy(value = "7.5")), restored.results(first))
                assertEquals(listOf(zero), restored.results(second))
                assertEquals(listOf(linked to eight.id), restored.marks(first).map { it.id to it.resultId })
                assertEquals(listOf(blank to null), restored.marks(second).map { it.id to it.resultId })
                assertEquals(MarkPage.Sheet, restored.marks(second).single().page)
                val point = restored.marks(first).single()
                assertEquals(MarkPage.Photo, point.page)
                assertEquals(.25, point.x, 0.0)
                assertEquals(.75, point.y, 0.0)
                assertArrayEquals(image, targetPhotos.file(checkNotNull(restored.attachment(first))).readBytes())
                assertTotals(restored, card.id, "7.5", "3.75")
            } finally {
                reopened.close()
            }
        } finally {
            source.close()
            context.deleteSharedPreferences("$token-input")
            context.deleteSharedPreferences("$token-restored")
            root.deleteRecursively()
        }
    }

    private suspend fun assertTotals(dao: JournalDao, id: String, sum: String, average: String) {
        val series = dao.observeSeriesWithScores(id).first()
        assertEquals(2, series.size)
        assertEquals(1, series.count { it.photo != null })
        val totals = trainingTotals(series)
        assertEquals(2, totals.count)
        assertEquals(0, totals.sum.compareTo(BigDecimal(sum)))
        assertEquals(0, checkNotNull(totals.average).compareTo(BigDecimal(average)))
    }
}
