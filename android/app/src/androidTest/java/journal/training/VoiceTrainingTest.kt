package journal.training

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VoiceTrainingTest {
    @Test fun recognizesBothLanguagesAndKeepsScoresWhenDirectionsAreMissing() {
        val example = VoicePhrase(10, 2, listOf(VoiceShot(10, null), VoiceShot(8, 12)))
        assertEquals(example, parseVoicePhrase("Тренировка, десять серий по два выстрела. Десять, восемь на двенадцать часов"))
        assertEquals(example, parseVoicePhrase("10 серий по 2 выстрела, 10, 8 на 12:00"))
        assertEquals(example, parseVoicePhrase("Ten series of two shots, ten, eight at twelve o’clock"))
        val eight = VoicePhrase(shots = listOf(VoiceShot(8, null)))
        assertEquals(eight, parseVoicePhrase("8 на"))
        assertEquals(eight, parseVoicePhrase("8 на 13 часов"))
        assertNull(parseVoicePhrase("Сегодня в 8 на тренировку"))
        assertNull(parseVoicePhrase("0 серий по 2 выстрела"))
    }

    @Test fun ordinarySpeechCanMixPlanShotLabelsAndResultsWithoutGivingATitle() {
        val expected = VoicePhrase(10, 2, listOf(
            VoiceShot(10, null), VoiceShot(8, 12), VoiceShot(5, 6), VoiceShot(2, 3)))
        val ru = "Запиши, пожалуйста, 10 серий по два выстрела. Первая серия, первый выстрел — десятка, " +
            "потом восьмёрка на двенадцати часах. Серия номер 2, пятёрка на 6:00, и ещё два очка на три часа."
        assertEquals(expected, parseVoicePhrase(ru))
        assertEquals(VoicePhrase(shots = expected.shots), parseVoicePhrase("Десятка, 8×12, пять шесть часов, двойка на 3"))
        assertEquals(VoicePhrase(shots = listOf(VoiceShot(10, null), VoiceShot(8, 12))),
            parseVoicePhrase("первая серия десятка восьмерка на двенадцать"))
        assertEquals(VoicePhrase(shots = listOf(VoiceShot(9, 3), VoiceShot(8, 12), VoiceShot(6, 3))),
            parseVoicePhrase("1-й выстрел — попал в девятку на три. 8:00 на 12:00. 6:03"))
        assertEquals(VoicePhrase(10, 2, listOf(VoiceShot(8, 12))),
            parseVoicePhrase("10 серий, 2 выстрела, восьмёрка на двенадцать"))
        assertEquals(VoicePhrase(shots = listOf(VoiceShot(9, 3)), title = "Утро"),
            parseVoicePhrase("Тренировка под названием Утро. Выстрел девять баллов на три часа"))
        assertEquals(VoicePhrase(2, 2, listOf(VoiceShot(8, 12)), title = "Morning"),
            parseVoicePhrase("Workout called Morning, two sets of two shots. Next shot eight at twelve o'clock"))
    }

    @Test fun recognizerAlternativesAndPartialRevisionsProduceOneInterpretation() {
        val session = VoiceDictation()
        assertEquals("восьмёрка на три часа", bestVoiceTranscript(listOf("восемь", "восьмёрка на три часа")))
        assertEquals("девять", bestVoiceTranscript(listOf("девять", "десять")))
        assertEquals(VoicePhrase(shots = listOf(VoiceShot(8, null))), session.accept("восьмерка на", "семерка"))
        assertEquals(VoicePhrase(previousHour = 12), session.accept(null, "двенадцать часов"))
        val full = "три серии по два выстрела, десятка"
        assertEquals(parseVoicePhrase(full), session.accept("три серии по два выстрела", full))
        assertNull(session.accept("посторонний разговор", ""))
    }

    @Test fun dictationCreatesRegularSeriesAndSupportsUndoAcrossBoundaries() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        try {
            val dao = db.journalDao()
            val seed = TrainingRow("voice", "2026-12-12", "Тренировка", weaponName = "A")
            suspend fun say(line: String) = dao.recordVoicePhrase(seed, requireNotNull(parseVoicePhrase(line)))
            say("отмени последний")
            assertTrue(dao.observeHistory().first().isEmpty())
            say("тренировка 2 серии по 2 выстрела")
            say("десять, восемь на двенадцать часов, пять на шесть часов, два на три часа")
            val series = dao.observeSeries(seed.id).first()
            assertEquals(2, series.size)
            val first = series[0].id
            val second = series[1].id
            assertEquals(listOf("10", "8"), dao.results(first).map { it.value })
            val points = dao.marks(first)
            assertEquals(0.5, points[0].x, 0.0001)
            assertTrue(points[1].y < 0.5)
            assertTrue(dao.marks(second)[0].y > 0.5)
            assertTrue(dao.marks(second)[1].x > 0.5)
            say("девять")
            assertEquals(listOf("5", "2"), dao.results(second).map { it.value })
            repeat(3) { say("отмени последний") }
            say("семь, ноль")
            assertEquals(listOf("10", "7"), dao.results(first).map { it.value })
            assertEquals(listOf("0"), dao.results(second).map { it.value })
            assertEquals(1, dao.marks(first).size)
            assertTrue(dao.marks(second).isEmpty())
            say("на три часа")
            assertEquals(1, dao.results(second).size)
            assertTrue(dao.marks(second).single().x > 0.5)
            assertEquals("A", dao.observeHistory().first().single().training.weaponName)
        } finally { db.close() }
    }

    @Test fun startWithAScoreAndFillInThePlanLater() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        try {
            val dao = db.journalDao()
            val seed = TrainingRow("quick", "2026-12-12", context.getString(R.string.voice_default_title))
            suspend fun say(line: String) = dao.recordVoicePhrase(seed, requireNotNull(parseVoicePhrase(line)))
            say("на 3 часа, восемь очков на 12:00")
            assertEquals(seed, dao.observeHistory().first().single().training)
            say("три серии")
            say("по два выстрела, девятка")
            // Repeating a different header must not roll back the results spoken after it.
            say("четыре серии по три выстрела, пятёрка на шесть")
            val rows = dao.observeSeries(seed.id).first()
            assertEquals(3, rows.size)
            assertEquals(listOf("8", "9"), dao.results(rows[0].id).map { it.value })
            assertEquals(listOf("5"), dao.results(rows[1].id).map { it.value })
            assertEquals(dao.results(rows[1].id).single().id, dao.marks(rows[1].id).single().resultId)
        } finally { db.close() }
    }
}
