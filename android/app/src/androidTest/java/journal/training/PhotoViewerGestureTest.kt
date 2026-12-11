package journal.training

import android.graphics.Rect
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.SideEffect
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PhotoViewerGestureTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext.withJournalLanguage()

    @Test fun pinchZoomsInViewModeAndScaleControlsRemainAccessible() {
        val frame = AtomicReference<PhotoFrame>()
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    MaterialTheme {
                        PhotoEditorDialog(file = null, onClose = {}, overlay = { geometry, _ ->
                            SideEffect { frame.set(geometry) }
                        })
                    }
                }
            }
            clickLabel(context.getString(R.string.photo_view_mode))
            val bounds = Rect()
            waitFor {
                val node = findLabel(context.getString(R.string.photo_blank))
                node?.getBoundsInScreen(bounds)
                node != null && !bounds.isEmpty && frame.get() != null
            }
            val fit = frame.get().width
            pinch(bounds)
            waitFor { frame.get().width > fit * 1.15f }
            clickLabel(context.getString(R.string.photo_fit))
            waitFor { kotlin.math.abs(frame.get().width - fit) < 1f }
            clickLabel(context.getString(R.string.photo_zoom_in))
            waitFor { frame.get().width >= fit * 1.9f }
            clickLabel(context.getString(R.string.photo_zoom_out))
            waitFor { kotlin.math.abs(frame.get().width - fit) < 1f }
        }
    }

    private fun findLabel(text: String): AccessibilityNodeInfo? {
        fun find(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
            node ?: return null
            if (node.text?.toString() == text || node.contentDescription?.toString() == text) return node
            for (i in 0 until node.childCount) find(node.getChild(i))?.let { return it }
            return null
        }
        return find(instrumentation.uiAutomation.rootInActiveWindow)
    }

    private fun clickLabel(text: String) {
        waitFor {
            var node = findLabel(text)
            while (node != null && !node.isClickable) node = node.parent
            node?.performAction(AccessibilityNodeInfo.ACTION_CLICK) == true
        }
        instrumentation.waitForIdleSync()
    }

    private fun waitFor(condition: () -> Boolean) {
        val deadline = SystemClock.uptimeMillis() + 8_000L
        while (SystemClock.uptimeMillis() < deadline) {
            if (condition()) return
            SystemClock.sleep(60)
        }
        assertTrue("Viewer did not reach the expected accessibility or geometry state", condition())
    }

    private fun pinch(bounds: Rect) {
        val started = SystemClock.uptimeMillis()
        val cx = bounds.exactCenterX()
        val cy = bounds.exactCenterY()
        val properties = Array(2) { index -> MotionEvent.PointerProperties().apply {
            id = index
            toolType = MotionEvent.TOOL_TYPE_FINGER
        } }
        fun send(action: Int, count: Int, gap: Float) {
            val coords = Array(2) { index -> MotionEvent.PointerCoords().apply {
                x = cx + if (index == 0) -gap else gap
                y = cy
                pressure = 1f
                size = 1f
            } }
            val event = MotionEvent.obtain(started, SystemClock.uptimeMillis(), action, count,
                properties, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
            try {
                instrumentation.sendPointerSync(event)
            } finally {
                event.recycle()
            }
        }
        val step = bounds.width() * .025f
        val secondPointer = 1 shl MotionEvent.ACTION_POINTER_INDEX_SHIFT
        send(MotionEvent.ACTION_DOWN, 1, 2 * step)
        send(MotionEvent.ACTION_POINTER_DOWN or secondPointer, 2, 2 * step)
        for (i in 3..9) {
            SystemClock.sleep(16)
            send(MotionEvent.ACTION_MOVE, 2, i * step)
        }
        send(MotionEvent.ACTION_POINTER_UP or secondPointer, 2, 9 * step)
        send(MotionEvent.ACTION_UP, 1, 9 * step)
    }
}
