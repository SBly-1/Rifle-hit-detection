package journal.training

import org.junit.Assert.assertEquals
import org.junit.Test

class MarkAxisTest {
    @Test
    fun changesOnlySelectedAxisAndStopsAtEdges() {
        val mark = MarkRow(seriesId = "s", position = 1, x = 0.123456789012, y = 0.999)
        assertEquals(mark.copy(x = 0.31), MarkAxis.X.at(mark, .31))
        assertEquals(mark.copy(y = 1.0), MarkAxis.Y.at(mark, MarkAxis.Y.value(mark) + .005))
        assertEquals(mark.copy(x = 0.0), MarkAxis.X.at(mark, -.001))
        assertEquals(mark, MarkAxis.Y.at(mark, MarkAxis.Y.value(mark)))
    }
}
