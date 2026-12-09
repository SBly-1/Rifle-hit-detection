package journal.training

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScoreBatchTest {
    @Test
    fun previewKeepsPositionsAndRejectsWholePasteUntilCorrected() {
        val invalid = parseScoreTokens("  8\nошибка   9,5\t0  ")
        assertEquals(listOf("8", "ошибка", "9,5", "0"), invalid.map { it.typed })
        assertNull(invalid[1].score)
        assertNull(invalid.confirmedScores())

        val corrected = parseScoreTokens("8\n8\u00a09,5\t0")
        assertEquals(listOf("8", "8", "9.5", "0"), corrected.confirmedScores())
        assertNull(parseScoreTokens(" \n\t ").confirmedScores())
    }
}
