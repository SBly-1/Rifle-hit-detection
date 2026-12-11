package journal.training

import android.graphics.Rect
import android.content.res.Configuration
import android.os.Bundle
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityNodeInfo
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.room.Room
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class JournalAccessibilityTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext.withJournalLanguage()

    private fun expectedDecimal(value: String): String =
        if (context.resources.configuration.locales[0].language == "en") value else value.replace('.', ',')

    private fun assertLauncherPalette(choice: JournalAppearance) {
        val intent = android.content.Intent(android.content.Intent.ACTION_MAIN)
            .addCategory(android.content.Intent.CATEGORY_LAUNCHER).setPackage(context.packageName)
        val info = context.packageManager.queryIntentActivities(intent, 0).single().activityInfo
        assertEquals("journal.training.${choice.name}Launcher", info.name)
        for (systemNight in listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES)) {
            val resources = context.createConfigurationContext(Configuration().apply { uiMode = systemNight }).resources
            val icon = resources.getDrawable(info.iconResource, null) as android.graphics.drawable.AdaptiveIconDrawable
            val isDark = (choice.nightMode ?: systemNight) == Configuration.UI_MODE_NIGHT_YES
            val paper = if (isDark) android.graphics.Color.BLACK else android.graphics.Color.WHITE
            val ink = if (isDark) android.graphics.Color.WHITE else android.graphics.Color.BLACK
            val bitmap = android.graphics.Bitmap.createBitmap(108, 108, android.graphics.Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(bitmap)
            for (layer in listOf(icon.background, icon.foreground)) {
                layer.setBounds(0, 0, 108, 108)
                layer.draw(canvas)
            }
            assertEquals("$choice / uiMode=$systemNight background", paper, bitmap.getPixel(8, 54))
            assertEquals("$choice / uiMode=$systemNight rings", ink, bitmap.getPixel(54, 54))
            bitmap.recycle()
        }
    }

    @Test fun coffeeThemesSwitchFromSettingsAndSurviveRelaunch() {
        val original = JournalAppearance.read(context)
        val choices = if (original == JournalAppearance.Light) listOf(JournalAppearance.Dark, JournalAppearance.Light)
            else listOf(JournalAppearance.Light, JournalAppearance.Dark)
        fun assertChoice(scenario: ActivityScenario<MainActivity>, choice: JournalAppearance) {
            awaitNode(context.getString(choice.label)) { node ->
                generateSequence(node) { it.parent }.any { it.isSelected || it.isChecked }
            }
            scenario.onActivity { activity ->
                val system = context.applicationContext.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
                assertEquals(choice.nightMode ?: system, activity.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK)
                assertEquals(choice, JournalAppearance.read(activity))
                assertLauncherPalette(choice)
            }
        }
        try {
            ActivityScenario.launch<MainActivity>(requireNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName))).use { scenario ->
                click(context.getString(R.string.nav_settings))
                for (choice in choices) {
                    click(context.getString(choice.label))
                    assertChoice(scenario, choice)
                }
            }
            ActivityScenario.launch<MainActivity>(requireNotNull(context.packageManager.getLaunchIntentForPackage(context.packageName))).use { scenario ->
                click(context.getString(R.string.nav_settings))
                assertChoice(scenario, choices.last())
                click(context.getString(R.string.theme_system))
                assertChoice(scenario, JournalAppearance.System)
            }
        } finally {
            original.save(context)
        }
    }

    @Test fun accentChangesInSettingsAndSurvivesRelaunch() {
        val original = JournalAccent.read(context)
        val next = if (original == JournalAccent.Green) JournalAccent.Blue else JournalAccent.Green
        val accentLabel = context.getString(next.label)
        try {
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                click(context.getString(R.string.nav_profile))
                assertFalse(nodes().any { matches(it, context.getString(R.string.appearance_theme)) })
                click(context.getString(R.string.nav_settings))
                click(accentLabel, scroll = true)
                awaitNode(accentLabel, scroll = true) { node ->
                    generateSequence(node) { it.parent }.any { it.isSelected || it.isChecked }
                }
                scenario.onActivity { assertEquals(next, JournalAccent.read(it)) }
                instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                awaitNode(context.getString(R.string.profile_equipment))
                assertFalse(nodes().any { matches(it, context.getString(R.string.add_training)) })
                click(context.getString(R.string.nav_records))
                awaitNode(context.getString(R.string.add_training))
            }
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { assertEquals(next, JournalAccent.read(it)) }
            }
        } finally {
            original.save(context)
        }
    }

    @Test fun settingsDefaultToRussianAndRetainEnglishAcrossLaunches() {
        val prefs = context.getSharedPreferences("journal-appearance", android.content.Context.MODE_PRIVATE)
        val original = prefs.getString("language", null)
        try {
            prefs.edit().remove("language").commit()
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                click("Настройки")
                awaitNode("Язык")
                assertFalse(nodes().any { matches(it, "Добавить тренировку") })
                click("English")
                awaitNode("Language")
                scenario.onActivity { assertEquals("en", it.resources.configuration.locales[0].language) }
                instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                awaitNode("History")
            }
            ActivityScenario.launch(MainActivity::class.java).use {
                click("Settings")
                awaitNode("Language")
                click("Русский")
                awaitNode("Язык")
                click("Записи")
                awaitNode("История")
            }
        } finally {
            prefs.edit().putString("language", original).commit()
        }
    }

    @Test fun historyScrollsBehindTheBarAndLastCardClearsThePlus() {
        val entries = (1..7).map {
            val day = when (it) {
                1 -> "2026-01-03"
                7 -> "2026-01-01"
                else -> "2026-01-02"
            }
            HistoryEntry(TrainingRow(it.toString(), day, "Карточка $it"), seriesCount = 1)
        }
        val opened = AtomicInteger()
        withScreen({
            JournalHome(JournalDatabase.get(context).journalDao(), entries, Modifier.size(320.dp, 600.dp),
                HistoryFilter(query = "Карточка"), {}, {}, { opened.set(it.toInt()) }, {}, {})
        }, fontScale = 1f) { activity ->
            fun bounds(node: AccessibilityNodeInfo) = Rect().also(node::getBoundsInScreen)
            fun listFor(label: AccessibilityNodeInfo) = generateSequence(label) { it.parent }.first { it.isScrollable }
            val first = entries.first().training.title
            val list = listFor(awaitNode(first))
            val listBounds = bounds(list)
            val heading = activity.getString(R.string.history_section)
            val headingBounds = bounds(awaitNode(heading))
            val formatter = java.time.format.DateTimeFormatter.ofPattern("d MMMM yyyy · EEEE", activity.resources.configuration.locales[0])
            fun dayLabel(entry: HistoryEntry) = java.time.LocalDate.parse(entry.training.date).format(formatter)
            val firstDay = dayLabel(entries.first())
            val dateBounds = bounds(awaitNode(firstDay))
            assertTrue("Дата должна находиться над областью прокрутки", dateBounds.bottom <= listBounds.top)
            val tab = bounds(awaitNode(activity.getString(R.string.nav_records)))
            assertTrue("Список должен продолжаться за панелью", listBounds.bottom >= tab.bottom)

            val swipeArea = Rect(listBounds).apply { bottom = tab.top }
            val last = entries.last().training
            val plusTop = bounds(awaitNode(activity.getString(R.string.add_training))).top
            val middleDate = dayLabel(entries[1])
            val lastDate = dayLabel(entries.last())
            fun pinnedDate() = nodes().single { node ->
                listOf(firstDay, middleDate, lastDate).any { matches(node, it) } && bounds(node).top == dateBounds.top
            }
            val divider = bounds(awaitNode(middleDate))
            assertTrue(divider.top >= bounds(awaitNode(first)).bottom)
            assertTrue(divider.bottom <= bounds(awaitNode(entries[1].training.title)).top)
            assertTrue(matches(pinnedDate(), firstDay))
            scrollHistoryUntil(swipeArea, forward = true) { matches(pinnedDate(), middleDate) }
            scrollHistoryUntil(swipeArea, forward = true) {
                matches(pinnedDate(), lastDate) && cardClearsPlus(last.title, plusTop)
            }
            awaitNode(last.title) { label ->
                val card = generateSequence(label) { it.parent }.first { it.isClickable }
                bounds(card).bottom <= plusTop
            }
            val nextDay = awaitNode(lastDate)
            assertEquals(dateBounds.top, bounds(nextDay).top)
            assertEquals(headingBounds, bounds(awaitNode(heading)))
            click(last.title)
            assertEquals(last.id.toInt(), opened.get())

            scrollHistoryUntil(swipeArea, forward = false) { nodes().any { matches(it, first) && it.isVisibleToUser } }
            awaitNode(firstDay) { bounds(it).top == dateBounds.top }
            assertEquals(headingBounds, bounds(awaitNode(heading)))
        }
    }

    @Test fun swipeRevealsDeleteAndTapRemovesOnlyThatTraining() {
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        val dao = db.journalDao()
        val drafts = TrainingDraftStore(context)
        val prefix = "Свайп-" + UUID.randomUUID().toString().take(6)
        fun row(name: String) = TrainingRow(UUID.randomUUID().toString(), "2026-01-01", "$prefix $name")
        val saved = row("А")
        val draft = row("Б")
        val keep = row("В")
        val earlierInList = (1..12).map { row("Запись $it").copy(date = "2026-01-02") }
        fun cardBounds(title: String): Rect {
            val label = awaitNode(title, scroll = true)
            val card = generateSequence(label) { it.parent }.first { it.isClickable }
            return Rect().also(card::getBoundsInScreen)
        }
        fun swipe(rect: Rect, left: Boolean) {
            val start = rect.left + rect.width() * (if (left) .85f else .15f)
            val end = rect.left + rect.width() * (if (left) .15f else .85f)
            swipeScreen(Offset(start, rect.exactCenterY()), Offset(end, rect.exactCenterY()))
        }
        try {
            runBlocking {
                dao.insertTraining(saved)
                dao.addSeries(saved.id, null)
                dao.insertTraining(keep)
                earlierInList.forEach { dao.insertTraining(it) }
            }
            assertTrue(drafts.putCard(draft))
            withScreen({ TrainingJournal(dao) }, fontScale = 1f) { activity ->
                val delete = activity.getString(R.string.delete_training_confirm)
                awaitNode(activity.getString(R.string.history_calendar))
                val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, prefix) }
                assertTrue(nodes().first { it.isEditable }.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
                awaitNode(activity.getString(R.string.history_results_count, earlierInList.size + 3))
                val tab = awaitNode(activity.getString(R.string.nav_records))
                val newest = earlierInList.minBy { it.id }
                val list = generateSequence(awaitNode(newest.title)) { it.parent }.first { it.isScrollable }
                val plusTop = Rect().also(awaitNode(activity.getString(R.string.add_training))::getBoundsInScreen).top
                fun showLastOf(rows: List<TrainingRow>) {
                    val lastTitle = rows.maxBy { it.id }.title
                    scrollHistoryUntil(Rect().also(list::getBoundsInScreen), forward = true) { cardClearsPlus(lastTitle, plusTop) }
                    instrumentation.uiAutomation.waitForIdle(600, 5_000)
                }
                showLastOf(listOf(saved, draft, keep))
                val savedBounds = cardBounds(saved.title)
                swipe(savedBounds, left = true)
                awaitNode(delete) { node ->
                    generateSequence(node) { it.parent }.firstOrNull { it.isClickable }?.isEnabled == true
                }
                swipe(savedBounds, left = false)
                awaitNode(saved.title) { nodes().none { matches(it, delete) } }
                swipe(cardBounds(saved.title), left = true)
                awaitNode(delete)
                swipe(cardBounds(draft.title), left = true)
                instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                awaitNode(saved.title) { nodes().none { matches(it, delete) } }

                val beforeScroll = cardBounds(saved.title)
                swipe(beforeScroll, left = true)
                awaitNode(delete)
                val start = Offset(beforeScroll.exactCenterX(), beforeScroll.exactCenterY())
                swipeScreen(start, start + Offset(0f, beforeScroll.height() * .45f))
                awaitNode(saved.title) { nodes().none { matches(it, delete) } }
                for (target in listOf(saved, draft)) {
                    showLastOf(if (target == saved) listOf(saved, draft, keep) else listOf(draft, keep))
                    swipe(cardBounds(target.title), left = true)
                    click(delete)
                    awaitNode(keep.title) { nodes().none { matches(it, target.title) } }
                    assertEquals("Панель пересоздалась при удалении", tab, awaitNode(activity.getString(R.string.nav_records)))
                    assertFalse("Список вернулся к первым тренировкам", nodes().any { matches(it, newest.title) && it.isVisibleToUser })
                }
                val remaining = runBlocking {
                    withTimeout(5_000) { dao.observeTrainings().first { rows -> rows.none { it.id == saved.id } } }
                }
                assertEquals((earlierInList + keep).map { it.id }.toSet(), remaining.map { it.id }.toSet())
                assertTrue(runBlocking { dao.observeSeries(saved.id).first() }.isEmpty())
                assertNull(drafts.card(draft.id))
            }
        } finally {
            drafts.finishDeletion(draft.id)
            drafts.finishDeletion(saved.id)
            db.close()
        }
    }

    @Test fun digitKeysHaveReachable48DpTargetsAndSpokenCellSelection() {
        val chosen = AtomicInteger(-1)
        val cell = ResultRow("existing", "s", 0, "4.5")
        withScreen({
            var active by remember { mutableStateOf<String?>(cell.id) }
            Column(Modifier.width(208.dp)) {
                ResultCells(listOf(cell), active) { active = it }
                NumberPad(chosen::set)
            }
        }) {
            val existing = context.getString(R.string.pad_cell_value, 1, expectedDecimal("4.5"))
            assertSelected(existing)
            val newCell = context.getString(R.string.pad_new_cell)
            click(newCell)
            assertSelected(newCell)
            val minPixels = (48 * context.resources.displayMetrics.density).roundToInt() - 1
            for (score in 0..10) {
                val label = context.getString(R.string.pad_enter_value, score)
                val node = awaitNode(label)
                val bounds = Rect().also(node::getBoundsInScreen)
                assertTrue("$label $bounds", bounds.width() >= minPixels && bounds.height() >= minPixels)
                click(label)
                assertEquals(score, chosen.get())
            }
        }
    }

    @Test fun legacySeriesOpensTargetAndSavesOnePointPerRelease() {
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        val training = UUID.randomUUID().toString()
        val drafts = TrainingDraftStore(context)
        try {
            val dao = db.journalDao()
            val series = runBlocking {
                dao.insertTraining(TrainingRow(training, "2025-03-16", "Баланс"))
                dao.addSeries(training, null).also { id ->
                    dao.appendResults(id, listOf("7.5"))
                    dao.addMark(id, MarkPage.Sheet, .1, .9)
                    drafts.putSeriesValue(training, "$id/method", "Cells")
                    drafts.beginScores(training, id, listOf("3"), null)
                }
            }
            val screen = @Composable { SeriesInputDialog(dao, drafts, training, series, "Серия 1", onClose = {}) }
            fun targetPoints(count: Int) = runBlocking {
                withTimeout(5_000) { dao.observeMarks(series, MarkPage.Target).first { it.size == count } }
            }
            val board = context.getString(R.string.target_board)
            withScreen(screen, fontScale = 1f) {
                val bounds = Rect().also(awaitNode(board)::getBoundsInScreen)
                awaitNode(context.getString(R.string.target_totals, 2, expectedDecimal("10.5")))
                for (id in listOf(R.string.mode_keyboard, R.string.mode_cells, R.string.mode_photo, R.string.mode_sheet)) {
                    assertFalse(nodes().any { matches(it, context.getString(id)) })
                }
                val x = bounds.exactCenterX()
                val y = bounds.exactCenterY()
                fun point(endX: Float, cancel: Boolean = false) {
                    val down = SystemClock.uptimeMillis()
                    fun send(action: Int, atX: Float) {
                        val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, atX, y, 0)
                        event.source = InputDevice.SOURCE_TOUCHSCREEN
                        try { instrumentation.sendPointerSync(event) } finally { event.recycle() }
                    }
                    send(MotionEvent.ACTION_DOWN, x)
                    send(MotionEvent.ACTION_MOVE, endX)
                    send(if (cancel) MotionEvent.ACTION_CANCEL else MotionEvent.ACTION_UP, endX)
                }
                point(x + bounds.width() * .25f, cancel = true)
                point(x)
                point(x + bounds.width() * .25f)
                val marks = targetPoints(2)
                assertEquals(.5, marks[0].x, .003)
                assertEquals(.75, marks[1].x, .003)
                assertEquals(listOf("7.5", "3", "10", "5"), runBlocking { dao.results(series) }.map { it.value })
                assertEquals(marks.map { it.resultId }, runBlocking { dao.results(series) }.takeLast(2).map { it.id })
            }
            withScreen(screen, fontScale = 1f) {
                awaitNode(context.getString(R.string.target_totals, 4, expectedDecimal("25.5")))
                click(context.getString(R.string.target_undo))
                targetPoints(1)
                awaitNode(context.getString(R.string.target_totals, 3, expectedDecimal("20.5")))
                click(context.getString(R.string.target_old_sheet))
                awaitNode(context.getString(R.string.photo_blank))
                assertFalse(nodes().any { matches(it, context.getString(R.string.photo_edit_mode)) })
                assertEquals(1, runBlocking { dao.observeMarks(series, MarkPage.Sheet).first() }.size)
            }
        } finally {
            drafts.finishDeletion(training)
            db.close()
        }
    }

    @Test fun targetHasEqualMarginsInTallAndWidePanes() {
        val paneDescription = "Область мишени"
        for ((width, height) in listOf(216.dp to 380.dp, 308.dp to 182.dp)) {
            withScreen({
                AirRifleTargetBoard(emptyList(), true, {}, Modifier.size(width, height)
                    .semantics { contentDescription = paneDescription })
            }, fontScale = 1f) {
                val pane = Rect().also(awaitNode(paneDescription)::getBoundsInScreen)
                val board = Rect().also(awaitNode(context.getString(R.string.target_board))::getBoundsInScreen)
                assertTrue("board=$board pane=$pane", pane.contains(board) && board.width() > 0)
                if (width < height) assertTrue("board=$board pane=$pane", board.width() >= pane.width() * .82f)
                assertEquals(board.width(), board.height())
                assertEquals(pane.exactCenterX(), board.exactCenterX(), .5f)
                assertEquals(pane.exactCenterY(), board.exactCenterY(), .5f)
            }
        }
    }

    @Test fun targetPreviewFollowsTheFingerAboveAndRightAtBothCorners() {
        val saved = java.util.concurrent.atomic.AtomicReference<Offset>()
        withScreen({ AirRifleTargetBoard(emptyList(), true, saved::set, Modifier.fillMaxSize()) }, fontScale = 1f) {
            val bounds = Rect().also(awaitNode(context.getString(R.string.target_board))::getBoundsInScreen)
            val downTime = SystemClock.uptimeMillis()
            fun send(action: Int, at: Offset) {
                val event = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, at.x, at.y, 0)
                event.source = InputDevice.SOURCE_TOUCHSCREEN
                try { instrumentation.sendPointerSync(event) } finally { event.recycle() }
            }
            val start = Offset(bounds.exactCenterX(), bounds.exactCenterY())
            val topRight = Offset(bounds.right - 2f, bounds.top + 2f)
            val bottomLeft = Offset(bounds.left + 2f, bounds.bottom - 2f)
            send(MotionEvent.ACTION_DOWN, start)
            try {
                val first = previewBounds(start)
                val offset = Offset(first.exactCenterX(), first.exactCenterY()) - start
                assertTrue("Preview clears the finger", offset.getDistance() > first.width() / 2f)
                for (finger in listOf(topRight, bottomLeft)) {
                    send(MotionEvent.ACTION_MOVE, finger)
                    val ring = previewBounds(finger)
                    assertEquals(first.width().toDouble(), ring.width().toDouble(), 2.0)
                    assertEquals(first.height().toDouble(), ring.height().toDouble(), 2.0)
                    assertEquals(offset.x, ring.exactCenterX() - finger.x, 2f)
                    assertEquals(offset.y, ring.exactCenterY() - finger.y, 2f)
                }
                assertNull(saved.get())
                send(MotionEvent.ACTION_UP, bottomLeft)
            } finally {
                if (saved.get() == null) send(MotionEvent.ACTION_CANCEL, bottomLeft)
            }
            val end = checkNotNull(saved.get())
            assertEquals(2f / bounds.width(), end.x, .002f)
            assertEquals(1f - 2f / bounds.height(), end.y, .002f)
        }
    }

    // Measure the rendered ring independently of the gesture's coordinate transform.
    private fun previewBounds(finger: Offset): Rect {
        val until = SystemClock.uptimeMillis() + 4_000
        while (SystemClock.uptimeMillis() < until) {
            instrumentation.waitForIdleSync()
            val image = instrumentation.uiAutomation.takeScreenshot()
            val ring = Rect()
            try {
                val pixels = IntArray(image.width * image.height)
                image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
                for (y in 0 until image.height step 2) {
                    for (x in 0 until image.width step 2) {
                        if (pixels[y * image.width + x] == 0xFFCC532F.toInt()) ring.union(x, y, x + 1, y + 1)
                    }
                }
            } finally {
                image.recycle()
            }
            if (!ring.isEmpty && ring.exactCenterX() > finger.x && ring.exactCenterY() < finger.y &&
                ring.exactCenterX() - finger.x < ring.width() && finger.y - ring.exactCenterY() < ring.height()) return ring
            SystemClock.sleep(40)
        }
        throw AssertionError("Нет кружка выше и правее касания в $finger")
    }

    @Test fun selectedPointIsAnnouncedAndChangesViaMenu() {
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        try {
            val dao = db.journalDao()
            val series = runBlocking {
                dao.insertTraining(TrainingRow("t", "2025-03-16", "Баланс"))
                dao.addSeries("t", null).also { id ->
                    dao.addMark(id, MarkPage.Sheet, .2, .4)
                    dao.addMark(id, MarkPage.Sheet, .7, .6)
                }
            }
            withScreen({ MarkEditorDialog(dao, series, file = null, onClose = {}) }) {
                click(context.getString(R.string.mark_count, 2))
                val second = context.getString(R.string.mark_number, 2)
                click(second)
                assertSelected(second)
                click(second)
                val first = context.getString(R.string.mark_number, 1)
                click(first)
                assertSelected(first)
                awaitNode(context.getString(R.string.confirm_mark_page), scroll = true)
            }
        } finally {
            db.close()
        }
    }

    @Test fun saveTrainingAfterEnteringTitleAtLargeFontAndNarrowWidth() {
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        val title = "Баланс ${UUID.randomUUID()}"
        try {
            val dao = db.journalDao()
            withScreen({ TrainingJournal(dao) }) {
                click(context.getString(R.string.add_training), scroll = true)
                awaitNode(context.getString(R.string.new_training))
                fun titleField() = nodes().filter { it.isEditable }.minBy { node ->
                    Rect().also(node::getBoundsInScreen).top
                }
                val edit = titleField()
                val args = Bundle().apply {
                    putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, title)
                }
                check(edit.performAction(AccessibilityNodeInfo.ACTION_CLICK))
                instrumentation.waitForIdleSync()
                check(titleField().performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
                instrumentation.waitForIdleSync()
                val deadline = SystemClock.uptimeMillis() + 5000
                while (TrainingDraftStore(context).cards().none { it.title == title } && SystemClock.uptimeMillis() < deadline) SystemClock.sleep(60)
                assertTrue("Название не передано в форму", TrainingDraftStore(context).cards().any { it.title == title })
                click(context.getString(R.string.save_training), scroll = true)
                awaitNode(context.getString(R.string.add_training), scroll = true)
                val row = runBlocking { dao.observeTrainings().first() }.single()
                assertEquals(title, row.title)
                assertTrue(row.completed)
                assertTrue(runBlocking { dao.observeSeries(row.id).first() }.isEmpty())
            }
        } finally {
            val drafts = TrainingDraftStore(context)
            drafts.cards().filter { it.title == title }.forEach { drafts.finishDeletion(it.id) }
            db.close()
        }
    }

    @Test fun legacyTrainingsCanBeRenamedAndExtendedAfterReopening() {
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        val dao = db.journalDao()
        val store = TrainingDraftStore(context)
        val rows = listOf(false, true).map { oldStatus ->
            val id = UUID.randomUUID().toString()
            TrainingRow(id, java.time.LocalDate.now().toString(), "Запись ${id.take(6)}", completed = oldStatus)
        }
        try {
            runBlocking { for (row in rows) dao.insertTraining(row) }
            withScreen({ TrainingJournal(dao) }, fontScale = 1f) {
                for (row in rows) {
                    click(row.title, scroll = true)
                    awaitNode(context.getString(R.string.edit_training))
                    val renamed = "${row.title} (дополнена)"
                    val field = nodes().first { it.isEditable && it.text?.contains(row.title) == true }
                    val args = Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, renamed)
                    }
                    check(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
                    instrumentation.waitForIdleSync()
                    click(context.getString(R.string.save_training))
                    awaitNode(context.getString(R.string.history_section))
                    click(renamed, scroll = true)
                    awaitNode(context.getString(R.string.summary_counts, 0, 0, 0), scroll = true)
                    click(context.getString(R.string.add_series), scroll = true)
                    click(context.getString(R.string.back_to_training))
                    click(context.getString(R.string.save_training))
                    awaitNode(renamed, scroll = true)
                    runBlocking {
                        assertEquals(renamed, dao.observeTrainings().first().single { it.id == row.id }.title)
                        assertEquals(1, dao.observeSeries(row.id).first().size)
                    }
                }
            }
        } finally {
            rows.forEach { store.finishDeletion(it.id) }
            db.close()
        }
    }

    @Test fun startFirstSeriesRollsBackOnFailureAndOpensEditorOnRetry() {
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        val drafts = TrainingDraftStore(context)
        val id = UUID.randomUUID().toString()
        val row = TrainingRow(id, java.time.LocalDate.now().toString(), "Баланс ${id.take(8)}")
        try {
            check(drafts.putCard(row))
            val dao = db.journalDao()
            val sql = db.openHelper.writableDatabase
            sql.execSQL("CREATE TRIGGER reject_series BEFORE INSERT ON series BEGIN SELECT RAISE(ABORT, 'test'); END")
            withScreen({ TrainingJournal(dao) }, fontScale = 1f) {
                click(row.title, scroll = true)
                val start = context.getString(R.string.start_first_series)
                click(start, scroll = true)
                awaitNode(context.getString(R.string.save_failed))
                assertTrue(runBlocking { dao.observeTrainings().first() }.isEmpty())
                assertTrue(drafts.firstSeriesRequested(id))
                sql.execSQL("DROP TRIGGER reject_series")
                click(start, scroll = true)
                awaitNode(context.getString(R.string.back_to_training))
                awaitNode(context.getString(R.string.target_board))
                val seriesId = runBlocking {
                    // Repeating the operation after commit must reopen the same series.
                    val repeated = dao.startFirstSeries(row)
                    assertEquals(row, dao.observeTrainings().first().single())
                    assertEquals(repeated, dao.observeSeries(id).first().single().id)
                    repeated
                }
                assertEquals(seriesId, drafts.seriesValue(id, "active"))
                assertNull(drafts.card(id))
            }
        } finally {
            drafts.finishDeletion(id)
            db.close()
        }
    }

    private fun assertSelected(label: String) {
        val expected = context.getString(R.string.journal_selected)
        val deadline = SystemClock.uptimeMillis() + 6_000
        while (SystemClock.uptimeMillis() < deadline) {
            val node = nodes().find { matches(it, label) }
            if (generateSequence(node) { it.parent }.any {
                AccessibilityNodeInfoCompat.wrap(it).stateDescription?.toString() == expected
            }) return
            SystemClock.sleep(60)
        }
        throw AssertionError("Для «$label» отсутствует состояние «$expected»")
    }

    private fun withScreen(screen: @Composable () -> Unit, fontScale: Float = 2f, check: (MainActivity) -> Unit) {
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            lateinit var testActivity: MainActivity
            scenario.onActivity { activity ->
                testActivity = activity
                activity.setContent {
                    val density = Density(LocalDensity.current.density, fontScale = fontScale)
                    CompositionLocalProvider(LocalDensity provides density) {
                        MaterialTheme { Box(Modifier.width(320.dp)) { screen() } }
                    }
                }
            }
            instrumentation.waitForIdleSync()
            instrumentation.uiAutomation.waitForIdle(300, 5_000)
            check(testActivity)
        }
    }

    private fun cardClearsPlus(title: String, plusTop: Int): Boolean {
        val label = nodes().firstOrNull { matches(it, title) && it.isVisibleToUser } ?: return false
        val card = generateSequence(label) { it.parent }.first { it.isClickable }
        return Rect().also(card::getBoundsInScreen).bottom <= plusTop
    }

    private fun scrollHistoryUntil(rect: Rect, forward: Boolean, ready: () -> Boolean) {
        val x = rect.left + rect.width() * .35f
        val top = rect.top + rect.height() * .20f
        val bottom = rect.top + rect.height() * .65f
        val start = if (forward) bottom else top
        val end = if (forward) top else bottom
        repeat(24) {
            if (ready()) return
            swipeScreen(Offset(x, start), Offset(x, end))
            SystemClock.sleep(500)
        }
        fail("Список не дошёл до края")
    }

    private fun swipeScreen(start: Offset, end: Offset) {
        val down = SystemClock.uptimeMillis()
        for (step in 0..10) {
            val action = when (step) {
                0 -> MotionEvent.ACTION_DOWN
                10 -> MotionEvent.ACTION_UP
                else -> MotionEvent.ACTION_MOVE
            }
            val at = start + (end - start) * (step / 10f)
            val event = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, at.x, at.y, 0)
            event.source = InputDevice.SOURCE_TOUCHSCREEN
            try { instrumentation.sendPointerSync(event) } finally { event.recycle() }
            SystemClock.sleep(16)
        }
        instrumentation.uiAutomation.waitForIdle(300, 5_000)
    }

    private fun click(label: String, scroll: Boolean = false) {
        instrumentation.uiAutomation.waitForIdle(150, 5_000)
        awaitNode(label, scroll) { node ->
            generateSequence(node) { it.parent }.any { target ->
                target.isEnabled && target.isClickable && target.performAction(AccessibilityNodeInfo.ACTION_CLICK)
            }
        }
        instrumentation.waitForIdleSync()
    }

    private fun nodes(): List<AccessibilityNodeInfo> = buildList {
        fun visit(node: AccessibilityNodeInfo?) {
            node ?: return
            add(node)
            for (index in 0 until node.childCount) visit(node.getChild(index))
        }
        visit(instrumentation.uiAutomation.rootInActiveWindow)
    }

    private fun matches(node: AccessibilityNodeInfo, label: String) =
        node.text?.lines()?.contains(label) == true || node.contentDescription?.lines()?.contains(label) == true

    private fun awaitNode(
        label: String,
        scroll: Boolean = false,
        ready: (AccessibilityNodeInfo) -> Boolean = { true },
    ): AccessibilityNodeInfo {
        val deadline = SystemClock.uptimeMillis() + 10_000
        var next = SystemClock.uptimeMillis() + 650
        while (SystemClock.uptimeMillis() < deadline) {
            val tree = nodes()
            val visible = tree.firstOrNull { it.isVisibleToUser && matches(it, label) }
            if (visible != null && ready(visible)) return visible
            if (visible == null && scroll && SystemClock.uptimeMillis() >= next) {
                tree.filter { it.isScrollable }.any { it.performAction(AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) }
                next = SystemClock.uptimeMillis() + 650
            }
            SystemClock.sleep(60)
        }
        throw AssertionError("В дереве доступности нет «$label». Видны ${nodes().mapNotNull { it.text ?: it.contentDescription }}")
    }
}
