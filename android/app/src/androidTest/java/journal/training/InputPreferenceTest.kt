package journal.training

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InputPreferenceTest {
    @Test fun defaultsFollowDistinctRecentSeriesAndExistingSeriesKeepTheirMode() {
        val app = InstrumentationRegistry.getInstrumentation().targetContext
        val prefix = UUID.randomUUID().toString()
        val context = object : ContextWrapper(app) {
            override fun getApplicationContext(): Context = this
            override fun getSharedPreferences(name: String, mode: Int) = app.getSharedPreferences(prefix + name, mode)
        }
        try {
            val store = TrainingDraftStore(context)
            assertEquals(InputMethod.Sheet, store.inputMethod("t", "1"))
            store.noteInputUsed("t", "1", InputMethod.Camera)
            store.noteInputUsed("t", "3", InputMethod.Cells)
            assertEquals(InputMethod.Cells, store.inputMethod("new", "4"))
            store.noteInputUsed("t", "2", InputMethod.Camera)
            repeat(8) { store.noteInputUsed("t", "3", InputMethod.Cells) }
            val reopened = TrainingDraftStore(context)
            assertEquals(InputMethod.Camera, reopened.inputMethod("new", "4"))
            assertEquals(InputMethod.Cells, reopened.inputMethod("t", "3"))
            reopened.putSeriesValue("t", "4/method", "Photo") // Opened gallery, then cancelled.
            assertEquals(InputMethod.Camera, reopened.inputMethod("other", "5"))
            reopened.noteInputUsed("t", "2", InputMethod.Cells)
            assertEquals(InputMethod.Cells, reopened.inputMethod("other", "5"))
            assertEquals(InputMethod.Photo, reopened.inputMethod("t", "4"))
            assertTrue(reopened.backupValues().keys.all { it.startsWith("series/t/") })
            // More recent regularly used modes displace older habits.
            repeat(12) { reopened.noteInputUsed("next", "sheet-$it", InputMethod.Sheet) }
            assertEquals(InputMethod.Sheet, reopened.inputMethod("next", "13"))
        } finally {
            app.deleteSharedPreferences(prefix + "journal-input-preferences")
            app.deleteSharedPreferences(prefix + "journal-editing")
        }
    }
}
