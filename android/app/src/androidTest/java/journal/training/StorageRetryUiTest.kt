package journal.training

import android.content.ContextWrapper
import android.graphics.Bitmap
import android.net.Uri
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.setContent
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.ActivityOptionsCompat
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class StorageRetryUiTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun retryOpensTemporaryBackgroundOnceAndClosingRemovesTheFile(): Unit = runBlocking {
        val root = File(context.cacheDir, "photo-retry-${UUID.randomUUID()}").apply { check(mkdir()) }
        val destination = File(root, "series-camera").apply { check(createNewFile()) }
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        try {
            val source = File(root, "source.png")
            val bitmap = Bitmap.createBitmap(4, 3, Bitmap.Config.ARGB_8888)
            try {
                source.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally { bitmap.recycle() }
            val launches = AtomicInteger()
            val used = AtomicInteger()
            val picker = object : ActivityResultRegistryOwner {
                override val activityResultRegistry = object : ActivityResultRegistry() {
                    override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>,
                        input: I, options: ActivityOptionsCompat?) {
                        check(contract is ActivityResultContracts.PickVisualMedia)
                        launches.incrementAndGet()
                        dispatchResult(requestCode, Uri.fromFile(source))
                    }
                }
            }
            val dao = db.journalDao()
            dao.insertTraining(TrainingRow("card", "2026-12-09", "Тест"))
            val series = dao.addSeries("card", null)
            dao.addMark(series, MarkPage.Sheet, .2, .8)
            val existingMarks = dao.marks(series)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { activity ->
                    val files = object : ContextWrapper(activity) { override fun getCacheDir(): File = root }
                    activity.setContent {
                        CompositionLocalProvider(LocalContext provides files, LocalActivityResultRegistryOwner provides picker) {
                            MaterialTheme { Column { PhotoAttachment(dao, series, onInputUsed = { used.incrementAndGet() }) } }
                        }
                    }
                }
                click(R.string.photo_picker)
                label(R.string.photo_import_failed)
                label(R.string.photo_retry_save)
                assertEquals(1, launches.get())
                assertEquals(0, used.get())
                assertNull(dao.attachment(series))
                assertTrue(destination.delete())
                click(R.string.photo_retry_save)
                label(R.string.back_to_training_series)
                val image = destination.walkTopDown().filter { it.isFile }.single()
                assertArrayEquals(source.readBytes(), image.readBytes())
                assertEquals(1, used.get())
                assertTrue(dao.photoRefs().isEmpty())
                click(R.string.back_to_training_series)
                label(R.string.photo_picker)
                assertFalse(image.exists())
                assertEquals(existingMarks, dao.marks(series))
                assertEquals(1, launches.get())
            }
        } finally {
            db.close()
            root.deleteRecursively()
        }
    }

    private fun click(id: Int) {
        val button = generateSequence(label(id)) { it.parent }.first { it.isClickable }
        check(button.performAction(AccessibilityNodeInfo.ACTION_CLICK))
    }

    private fun descendants(node: AccessibilityNodeInfo): Sequence<AccessibilityNodeInfo> = sequence {
        yield(node)
        for (index in 0 until node.childCount) node.getChild(index)?.let { yieldAll(descendants(it)) }
    }

    private fun label(id: Int): AccessibilityNodeInfo {
        val text = context.getString(id)
        val deadline = SystemClock.uptimeMillis() + 8_000
        while (SystemClock.uptimeMillis() < deadline) {
            instrumentation.uiAutomation.rootInActiveWindow?.let(::descendants)
                ?.firstOrNull { it.text?.lines()?.contains(text) == true }?.let { return it }
            SystemClock.sleep(60)
        }
        val visible = instrumentation.uiAutomation.rootInActiveWindow?.let(::descendants)?.mapNotNull { it.text }?.joinToString()
        throw AssertionError("Экран не показал «$text». Видны $visible")
    }
}
