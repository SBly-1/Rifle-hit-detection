package journal.training

import android.content.ContextWrapper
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
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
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
        assertEquals(MainActivity::class.java.name, info.name)
        for (systemNight in listOf(Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES)) {
            val resources = context.createConfigurationContext(Configuration().apply { uiMode = systemNight }).resources
            val icon = resources.getDrawable(info.iconResource, null) as android.graphics.drawable.AdaptiveIconDrawable
            val bitmap = android.graphics.Bitmap.createBitmap(108, 108, android.graphics.Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(bitmap)
            for (layer in listOf(icon.background, icon.foreground)) {
                layer.setBounds(0, 0, 108, 108)
                layer.draw(canvas)
            }
            assertEquals("$choice / uiMode=$systemNight background", android.graphics.Color.WHITE, bitmap.getPixel(8, 54))
            assertEquals("$choice / uiMode=$systemNight rings", android.graphics.Color.BLACK, bitmap.getPixel(54, 54))
            bitmap.recycle()
        }
    }

    @Test fun splashPaletteMatchesJournalForEveryModeAndSystemConfiguration() {
        for (systemDark in listOf(false, true)) {
            val night = if (systemDark) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
            val themedContext = context.createConfigurationContext(Configuration().apply { uiMode = night })
            for (color in JournalThemeColor.entries) for (mode in JournalAppearance.entries) {
                val theme = themedContext.resources.newTheme().apply { applyStyle(color.launchStyle(mode), true) }
                val palette = color.scheme((mode.nightMode ?: night) == Configuration.UI_MODE_NIGHT_YES)
                val attributes = theme.obtainStyledAttributes(intArrayOf(R.attr.launchBackground, R.attr.launchInk))
                try {
                    assertEquals("$color/$mode/$night background", palette.background.toArgb(), attributes.getColor(0, 0))
                    assertEquals("$color/$mode/$night ink", palette.onBackground.toArgb(), attributes.getColor(1, 0))
                } finally { attributes.recycle() }
            }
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
                val icons = listOf(JournalAppearance.Light, JournalAppearance.Dark, JournalAppearance.System).map { option ->
                    val node = awaitNode(context.getString(option.label))
                    assertTrue(node.text.isNullOrEmpty())
                    Rect().also(node::getBoundsInScreen)
                }
                assertTrue(icons.zipWithNext().all { (left, right) ->
                    left.right <= right.left && left.centerY() == right.centerY()
                })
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

    @Test fun themeColorChangesInSettingsAndSurvivesRelaunch() {
        val original = JournalThemeColor.read(context)
        val originalMode = JournalAppearance.read(context)
        val colors = listOf(JournalThemeColor.Red, JournalThemeColor.Orange, JournalThemeColor.Graphite)
        assertEquals(listOf(JournalThemeColor.Coffee, JournalThemeColor.Red, JournalThemeColor.Orange),
            JournalThemeColor.entries.take(3))
        fun assertPalette(selected: JournalThemeColor, dark: Boolean) {
            val swatches = JournalThemeColor.entries.map { option ->
                val node = awaitNode(context.getString(option.label), scroll = true)
                assertTrue(node.text.isNullOrEmpty())
                Rect().also(node::getBoundsInScreen)
            }
            assertTrue(swatches.zipWithNext().all { (left, right) ->
                left.right <= right.left && left.centerY() == right.centerY()
            })
            instrumentation.waitForIdleSync()
            val image = instrumentation.uiAutomation.takeScreenshot()
            try {
                val first = swatches.first()
                assertEquals(selected.scheme(dark).background.toArgb(), image.getPixel(first.left / 2, first.centerY()))
                for ((option, bounds) in JournalThemeColor.entries.zip(swatches)) {
                    val expected = if (option == JournalThemeColor.Orange) 0xFFFF851B.toInt() else option.scheme(dark).primary.toArgb()
                    assertEquals(expected, image.getPixel(bounds.centerX(), bounds.centerY()))
                }
            } finally {
                image.recycle()
            }
        }
        fun choose(scenario: ActivityScenario<MainActivity>, color: JournalThemeColor, dark: Boolean) {
            val label = context.getString(color.label)
            click(label, scroll = true)
            awaitNode(label, scroll = true) { node ->
                generateSequence(node) { it.parent }.any { it.isSelected || it.isChecked }
            }
            scenario.onActivity { assertEquals(color, JournalThemeColor.read(it)) }
            assertPalette(color, dark)
        }
        try {
            JournalThemeColor.Coffee.save(context)
            JournalAppearance.Light.save(context)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                click(context.getString(R.string.nav_profile))
                assertFalse(nodes().any { matches(it, context.getString(R.string.appearance_theme)) })
                click(context.getString(R.string.nav_settings))
                for (color in colors) choose(scenario, color, dark = false)
                instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                awaitNode(context.getString(R.string.profile_rifles))
                assertFalse(nodes().any { matches(it, context.getString(R.string.add_training)) })
                click(context.getString(R.string.nav_records))
                awaitNode(context.getString(R.string.add_training))
            }
            JournalAppearance.Dark.save(context)
            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                scenario.onActivity { assertEquals(colors.last(), JournalThemeColor.read(it)) }
                click(context.getString(R.string.nav_settings))
                assertPalette(colors.last(), dark = true)
                for (color in colors.take(2)) choose(scenario, color, dark = true)
            }
        } finally {
            original.save(context)
            originalMode.save(context)
        }
    }

    @Test fun equipmentScrollsInsideEachSectionOnlyAfterTheThirdCard() {
        val file = "equipment-scroll-${UUID.randomUUID()}"
        val prefs = context.getSharedPreferences(file, android.content.Context.MODE_PRIVATE)
        fun seed(count: Int) {
            prefs.edit().putString("rifles", (1..count).joinToString("\n") { "W$it" })
                .putString("pellets", (1..count).joinToString("\n") { "P$it" }).commit()
        }
        fun bounds(label: String) = Rect().also(awaitNode(label)::getBoundsInScreen)
        fun controls() = EquipmentKind.entries.flatMap { kind ->
            listOf(bounds(context.getString(kind.title)), bounds(context.getString(kind.addLabel)))
        }
        fun scrollbarColors(list: Rect): Pair<Int, Int> {
            val x = list.right - (2 * context.resources.displayMetrics.density).roundToInt()
            val image = instrumentation.uiAutomation.takeScreenshot()
            return try {
                image.getPixel(x, list.top + list.height() / 8) to image.getPixel(x, list.bottom - list.height() / 8)
            } finally {
                image.recycle()
            }
        }
        try {
            seed(3)
            withScreen({
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                    EquipmentSection(prefs, EquipmentKind.Weapon)
                    EquipmentSection(prefs, EquipmentKind.Pellets)
                    Spacer(Modifier.height(600.dp))
                }
            }, fontScale = 1f) {
                val fixed = controls()
                val firstPellet = bounds("P1")
                val firstWeapon = bounds("W1")
                val thirdWeapon = bounds("W3")
                val thirdPellet = bounds("P3")
                seed(4)
                instrumentation.waitForIdleSync()
                assertEquals(fixed, controls())
                fun rowBounds(label: String): Rect {
                    val row = generateSequence(awaitNode(label)) { it.parent }.first { it.isClickable }
                    return Rect().also(row::getBoundsInScreen)
                }
                val listBounds = listOf("W", "P").associateWith { prefix ->
                    rowBounds("${prefix}1").apply { union(rowBounds("${prefix}3")) }
                }
                instrumentation.uiAutomation.waitForIdle(300, 5_000)
                val topColors = scrollbarColors(listBounds.getValue("W"))
                assertNotEquals("The thumb must be visible at rest", topColors.first, topColors.second)
                assertEquals(topColors, scrollbarColors(listBounds.getValue("P")))
                for ((prefix, last) in listOf("W" to thirdWeapon, "P" to thirdPellet)) {
                    val first = if (prefix == "W") firstWeapon else firstPellet
                    val from = Offset(last.exactCenterX(), last.exactCenterY())
                    val to = Offset(first.exactCenterX(), first.exactCenterY())
                    swipeScreen(from, to)
                    awaitNode("${prefix}4") { Rect().also(it::getBoundsInScreen) == last }
                    swipeScreen(from, to)
                    assertEquals(fixed, controls())
                    assertEquals(topColors.second to topColors.first, scrollbarColors(listBounds.getValue(prefix)))
                    if (prefix == "W") assertEquals(topColors, scrollbarColors(listBounds.getValue("P")))
                    if (prefix == "W") assertEquals(firstPellet, bounds("P1"))
                    else assertEquals(thirdWeapon, bounds("W4"))
                }
                click("P4")
                click(context.getString(EquipmentKind.Pellets.deleteLabel))
                assertEquals(firstPellet, bounds("P1"))
                assertEquals(thirdPellet, bounds("P3"))
                val hiddenColors = scrollbarColors(listBounds.getValue("P"))
                assertEquals(hiddenColors.first, hiddenColors.second)
                assertEquals(fixed, controls())
            }
        } finally {
            context.deleteSharedPreferences(file)
        }
    }

    @Test fun profileRetainsIdentityAndAddsToExistingEquipmentLists() {
        val prefs = context.getSharedPreferences("journal-profile", android.content.Context.MODE_PRIVATE)
        val original = listOf("name", "nickname", "rifles", "pellets", "rifles.cards", "pellets.cards").associateWith { prefs.getString(it, null) }
        fun tap(label: Int) = click(context.getString(label), scroll = true)
        try {
            prefs.edit().remove("rifles.cards").remove("pellets.cards").remove("name").putString("nickname", "old-handle").putString("rifles", "First\nSecond")
                .putString("pellets", "Original").commit()
            ActivityScenario.launch(MainActivity::class.java).use {
                tap(R.string.nav_profile)
                awaitNode("First")
                awaitNode("Second")
                assertFalse(nodes().any { matches(it, "@old-handle") })
                tap(R.string.profile_enter_name)
                enter("Alex")
                tap(R.string.series_save)
                awaitNode(context.getString(R.string.profile_photo))
                instrumentation.uiAutomation.waitForIdle(400, 5_000)
                val nameBounds = Rect().also(awaitNode("Alex")::getBoundsInScreen)
                val nameCenter = Offset(nameBounds.exactCenterX(), nameBounds.exactCenterY())
                swipeScreen(nameCenter, nameCenter)
                enter("Discard")
                tap(R.string.series_cancel)
                awaitNode("Alex")
                for ((button, value) in listOf(R.string.profile_add_weapon to "Third", R.string.profile_add_pellets to "New pellets")) {
                    tap(button)
                    enter(value, R.string.profile_item_name)
                    tap(R.string.profile_add)
                    awaitNode(value, scroll = true)
                }
            }
            ActivityScenario.launch(MainActivity::class.java).use {
                tap(R.string.nav_profile)
                for (value in listOf("Alex", "First", "Second", "Third", "Original", "New pellets")) {
                    awaitNode(value, scroll = true)
                }
            }
            for (kind in EquipmentKind.entries) {
                val name = if (kind == EquipmentKind.Weapon) "Third" else "New pellets"
                ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                    tap(R.string.nav_profile)
                    click(name, scroll = true)
                    enter("$name updated", R.string.profile_item_name)
                    enter("Journal test", R.string.equipment_maker)
                    scenario.recreate()
                    awaitNode("Journal test")
                    tap(R.string.series_save)
                    awaitNode(context.getString(kind.addLabel), scroll = true)
                    awaitNode("$name updated", scroll = true)
                    assertFalse(nodes().any { matches(it, "Journal test") })
                    click("$name updated", scroll = true)
                    awaitNode("Journal test")
                    tap(kind.deleteLabel)
                    awaitNode(context.getString(kind.addLabel), scroll = true)
                    assertFalse(EquipmentCards(prefs, kind).read().any { card -> card.name == "$name updated" })
                }
            }
        } finally {
            prefs.edit().apply { original.forEach { (key, value) -> putString(key, value) } }.commit()
        }
    }

    @Test fun profileAppearsTogetherAfterBothImagesFinish() {
        var photo by mutableStateOf<ProfileImage?>(null)
        var cover by mutableStateOf<ProfileImage?>(null)
        withScreen({
            JournalProfile { _, size -> if (size == profilePhotoMaxSide) photo else cover }
        }) {
            val header = context.getString(R.string.profile_photo)
            val equipment = context.getString(EquipmentKind.Weapon.addLabel)
            fun assertWaiting() {
                instrumentation.uiAutomation.waitForIdle(300, 5_000)
                assertFalse(nodes().any { matches(it, header) || matches(it, equipment) })
            }
            assertWaiting()
            instrumentation.runOnMainSync { cover = ProfileImage() }
            assertWaiting()
            instrumentation.runOnMainSync { photo = ProfileImage(failed = true) }
            awaitNode(header)
            awaitNode(equipment, scroll = true)
            instrumentation.runOnMainSync { cover = null }
            assertWaiting()
            instrumentation.runOnMainSync { cover = ProfileImage(failed = true) }
            awaitNode(header)
        }
    }

    @Test fun profileImageActionsPreviewAndSaveOnlyTheSelectedImage() {
        val file = java.io.File.createTempFile("profile-preview", ".png", context.cacheDir)
        try {
            val bitmap = android.graphics.Bitmap.createBitmap(12, 12, android.graphics.Bitmap.Config.ARGB_8888)
            file.outputStream().use { assertTrue(bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
            val uri = android.net.Uri.fromFile(file)
            val registryOwner = object : androidx.activity.result.ActivityResultRegistryOwner {
                override val activityResultRegistry = object : androidx.activity.result.ActivityResultRegistry() {
                    override fun <I, O> onLaunch(requestCode: Int, contract: androidx.activity.result.contract.ActivityResultContract<I, O>,
                        input: I, options: androidx.core.app.ActivityOptionsCompat?) {
                        dispatchResult(requestCode, android.app.Activity.RESULT_OK, android.content.Intent().setData(uri))
                    }
                }
            }
            val initial = ProfileIdentity("Alex", "old-photo", "old-cover")
            val saved = java.util.concurrent.atomic.AtomicReference(initial)
            withScreen({
                CompositionLocalProvider(androidx.activity.compose.LocalActivityResultRegistryOwner provides registryOwner) {
                    var profile by remember { mutableStateOf(initial) }
                    EditableProfileHeader(profile, null, null) { profile = it; saved.set(it) }
                }
            }, fontScale = 1f) {
                fun change(label: Int, confirm: Boolean) {
                    val bounds = Rect().also(awaitNode(context.getString(label))::getBoundsInScreen)
                    val x = if (label == R.string.profile_choose_cover) bounds.right - bounds.width() * 0.1f
                        else bounds.exactCenterX()
                    val point = Offset(x, bounds.exactCenterY())
                    swipeScreen(point, point)
                    click(context.getString(if (confirm) R.string.series_save else R.string.series_cancel))
                    awaitNode("Alex")
                }
                change(R.string.profile_photo, false)
                assertEquals(initial, saved.get())
                change(R.string.profile_choose_cover, true)
                assertEquals(initial.copy(cover = uri.toString()), saved.get())
                change(R.string.profile_photo, true)
                assertEquals(initial.copy(photo = uri.toString(), cover = uri.toString()), saved.get())
            }
        } finally {
            file.delete()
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
                val ru = Rect().also(awaitNode("RU")::getBoundsInScreen)
                val en = Rect().also(awaitNode("EN")::getBoundsInScreen)
                assertTrue(ru.right <= en.left && ru.centerY() == en.centerY())
                assertFalse(nodes().any { matches(it, "Язык устройства") })
                click("EN")
                awaitNode("Language")
                scenario.onActivity { assertEquals("en", it.resources.configuration.locales[0].language) }
                instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                awaitNode("History")
            }
            ActivityScenario.launch(MainActivity::class.java).use {
                click("Settings")
                awaitNode("Language")
                click("RU")
                awaitNode("Язык")
                click("Записи")
                awaitNode("История")
            }
        } finally {
            prefs.edit().putString("language", original).commit()
        }
    }

    @Test fun voiceEntryKeepsListeningAcrossPausesAndSavesTheFinalPhrase() {
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        val seed = TrainingRow("voice-ui", "2026-12-12", "Тренировка")
        val phrases = kotlinx.coroutines.channels.Channel<String?>(capacity = 8)
        val attempts = AtomicInteger()
        val finalUtterance = kotlinx.coroutines.CompletableDeferred<Unit>()
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.RECORD_AUDIO)
        try {
            withScreen({
                var open by remember { mutableStateOf(true) }
                if (open) VoiceTrainingBar(db.journalDao(), seed, listenForPhrase = { _, _, _, _ ->
                    if (attempts.incrementAndGet() == 6) finalUtterance.complete(Unit)
                    phrases.receive()
                }) {
                    open = false
                } else androidx.compose.material3.Text("closed")
            }, fontScale = 1f) { activity ->
                awaitNode(activity.getString(R.string.voice_listening))
                phrases.trySend("Тренировка 10 серий")
                phrases.trySend("по два выстрела")
                awaitNode(activity.getString(R.string.history_series_count, 10))
                phrases.trySend(null)
                phrases.trySend("10, 8 на 12 часов")
                awaitNode(activity.getString(R.string.voice_series_scores, 1, "10 · 8"))
                // Recognition of the last utterance may finish after the button press.
                phrases.trySend("5 на 6 часов")
                awaitNode(activity.getString(R.string.voice_series_scores, 2, "5"))
                runBlocking { withTimeout(5000) { finalUtterance.await() } }
                click(activity.getString(R.string.voice_done))
                phrases.trySend("2 на 3 часа")
                awaitNode("closed")
                runBlocking {
                    val dao = db.journalDao()
                    val second = dao.observeSeries(seed.id).first()[1]
                    assertEquals(listOf("5", "2"), dao.results(second.id).map { it.value })
                }
            }
        } finally { db.close() }
    }

    @Test fun quickDictationKeepsShotsFromPartialOnlySpeechAndShowsThemInSeries() {
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        val dao = db.journalDao()
        val seed = TrainingRow("quick-voice", "2026-12-12", context.getString(R.string.voice_default_title))
        val turns = AtomicInteger()
        val lastPreview = kotlinx.coroutines.CompletableDeferred<Unit>()
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.RECORD_AUDIO)
        try {
            withScreen({
                var open by remember { mutableStateOf(true) }
                if (open) VoiceTrainingBar(dao, seed, listenForPhrase = { _, _, preview, _ ->
                    when (turns.incrementAndGet()) {
                        1 -> {
                            preview("десятка")
                            preview("десятка, восемь на двенадцать часов")
                            throw SpeechFailure(android.speech.SpeechRecognizer.ERROR_NO_MATCH)
                        }
                        2 -> { preview("пять"); "семь" }
                        else -> {
                            preview("двойка на три часа")
                            lastPreview.complete(Unit)
                            kotlinx.coroutines.awaitCancellation()
                        }
                    }
                }) { open = false } else TrainingSeriesScreen(dao, seed, Modifier.fillMaxSize(), {}, {})
            }, fontScale = 1f) { activity ->
                runBlocking { withTimeout(5000) { lastPreview.await() } }
                click(activity.getString(R.string.voice_done))
                awaitNode(activity.getString(R.string.target_board))
                awaitNode(activity.getString(R.string.target_sum, "27"))
                awaitNode(activity.getString(R.string.voice_unplaced_scores))
                runBlocking {
                    assertEquals(seed, dao.observeHistory().first().single().training)
                    val id = dao.observeSeries(seed.id).first().single().id
                    val results = dao.results(id)
                    assertEquals(listOf("10", "8", "7", "2"), results.map { it.value })
                    assertEquals(listOf(results[0].id, results[1].id, results[3].id), dao.marks(id).map { it.resultId })
                }
            }
        } finally { db.close() }
    }

    @Test fun voiceEntryReconnectsAndFinishesDuringRateLimit() {
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        val dao = db.journalDao()
        val seed = TrainingRow("voice-retry", "2026-12-12", "Voice")
        val attempts = AtomicInteger()
        val services = mutableListOf<android.speech.SpeechRecognizer>()
        val languageTags = mutableListOf<String?>()
        val saved = kotlinx.coroutines.CompletableDeferred<Unit>()
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.RECORD_AUDIO)
        try {
            withScreen({
                var open by remember { mutableStateOf(true) }
                if (open) VoiceTrainingBar(dao, seed, listenForPhrase = { service, intent, _, _ ->
                    services.add(service)
                    languageTags.add(intent.getStringExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE))
                    when (attempts.incrementAndGet()) {
                        1 -> throw SpeechFailure(android.speech.SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)
                        2 -> "две серии по два выстрела"
                        3 -> "десять"
                        4 -> throw SpeechFailure(android.speech.SpeechRecognizer.ERROR_SERVER_DISCONNECTED)
                        5 -> throw SpeechFailure(android.speech.SpeechRecognizer.ERROR_RECOGNIZER_BUSY)
                        6 -> throw SpeechFailure(android.speech.SpeechRecognizer.ERROR_NETWORK_TIMEOUT)
                        7 -> "восемь"
                        else -> {
                            saved.complete(Unit)
                            throw SpeechFailure(android.speech.SpeechRecognizer.ERROR_TOO_MANY_REQUESTS)
                        }
                    }
                }) { open = false } else androidx.compose.material3.Text("closed")
            }, fontScale = 1f) { activity ->
                runBlocking { withTimeout(15000) { saved.await() } }
                val language = JournalLanguage.read(context).locale.language
                assertTrue(languageTags.first().orEmpty().startsWith("$language-"))
                assertTrue(languageTags.drop(1).all { it == language })
                assertNotSame(services[0], services[1])
                assertNotSame(services[3], services[4])
                awaitNode(activity.getString(R.string.voice_reconnecting))
                click(activity.getString(R.string.voice_done))
                awaitNode("closed")
                assertEquals(8, attempts.get())
                runBlocking {
                    val series = dao.observeSeries(seed.id).first()
                    assertEquals(listOf("10", "8"), dao.results(series.first().id).map { it.value })
                }
            }
        } finally { db.close() }
    }

    @Test fun inlineRecorderPausesResumesAndDiscardsOnlyItsTraining() {
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        val dao = db.journalDao()
        val seed = TrainingRow("voice-session", "2026-12-12", "Voice")
        val original = seed.copy(id = "existing", title = "Existing training")
        val phrases = kotlinx.coroutines.channels.Channel<String?>(capacity = 8)
        val readyToPause = kotlinx.coroutines.CompletableDeferred<Unit>()
        val attempts = AtomicInteger()
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.RECORD_AUDIO)
        try {
            runBlocking { dao.insertTraining(original) }
            withScreen({
                var open by remember { mutableStateOf(false) }
                JournalHome(dao, listOf(HistoryEntry(original, 0)), Modifier.size(320.dp, 600.dp),
                    HistoryFilter(query = "Existing"), {}, {}, {}, {}, {}, onVoice = { open = true },
                    voiceBar = if (!open) null else { ->
                        VoiceTrainingBar(dao, seed, listenForPhrase = { _, _, _, _ ->
                            if (attempts.incrementAndGet() == 2) readyToPause.complete(Unit)
                            phrases.receive()
                        }) { open = false }
                    })
            }, fontScale = 1f) { activity ->
                click(activity.getString(R.string.voice_training))
                awaitNode(original.title)
                awaitNode(activity.getString(R.string.voice_listening))
                assertFalse(nodes().any { matches(it, activity.getString(R.string.add_training)) })
                phrases.trySend("две серии по два выстрела")
                awaitNode(activity.getString(R.string.history_series_count, 2))
                runBlocking { withTimeout(5000) { readyToPause.await() } }
                click(activity.getString(R.string.voice_pause))
                phrases.trySend("десять")
                awaitNode(activity.getString(R.string.voice_paused))
                click(activity.getString(R.string.voice_resume))
                phrases.trySend("восемь")
                awaitNode(activity.getString(R.string.voice_series_scores, 1, "10 · 8"))
                click(activity.getString(R.string.voice_discard))
                awaitNode(activity.getString(R.string.add_training))
                assertEquals(listOf(original), runBlocking { dao.observeTrainings().first() })
            }
        } finally { db.close() }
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
            val card = TrainingRow(training, "2025-03-16", "Баланс", shotsPerSeries = 4)
            val series = runBlocking {
                dao.insertTraining(card)
                dao.addSeries(training, null).also { id ->
                    dao.appendResults(id, listOf("7.5"))
                    dao.addMark(id, MarkPage.Sheet, .1, .9)
                    drafts.putSeriesValue(training, "$id/method", "Cells")
                    drafts.beginScores(training, id, listOf("3"), null)
                }
            }
            val screen = @Composable { TrainingSeriesScreen(dao, card, Modifier.fillMaxSize(), onEditDetails = {}, onJournal = {}) }
            fun targetPoints(count: Int) = runBlocking {
                withTimeout(5_000) { dao.observeMarks(series, MarkPage.Target).first { it.size == count } }
            }
            val board = context.getString(R.string.target_board)
            withScreen(screen, fontScale = 1f) {
                val bounds = Rect().also(awaitNode(board)::getBoundsInScreen)
                val total = awaitNode(context.getString(R.string.target_sum, expectedDecimal("10.5")))
                assertTrue(Rect().also(total::getBoundsInScreen).top >= bounds.bottom)
                awaitNode(context.getString(R.string.target_average, expectedDecimal("5.25")))
                awaitNode(context.getString(R.string.pad_cell_value, 2, "3"))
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
                point(x)
                val marks = targetPoints(2)
                awaitNode(context.getString(R.string.target_sum, expectedDecimal("25.5")))
                assertEquals(.5, marks[0].x, .003)
                assertEquals(.75, marks[1].x, .003)
                assertEquals(listOf("7.5", "3", "10", "5"), runBlocking { dao.results(series) }.map { it.value })
                assertEquals(marks.map { it.resultId }, runBlocking { dao.results(series) }.takeLast(2).map { it.id })
                val undo = context.getString(R.string.target_undo)
                val redo = context.getString(R.string.target_redo)
                awaitNode(context.getString(R.string.target_average, expectedDecimal("6.38")))
                click(undo)
                awaitNode(context.getString(R.string.target_average, expectedDecimal("6.83")))
                click(undo)
                awaitNode(context.getString(R.string.target_sum, expectedDecimal("10.5")))
                click(redo)
                awaitNode(context.getString(R.string.target_sum, expectedDecimal("20.5")))
                click(redo)
                assertEquals(marks, targetPoints(2))
                awaitNode(context.getString(R.string.target_running_total, expectedDecimal("25.5")))
                click(undo)
                awaitNode(context.getString(R.string.target_running_total, expectedDecimal("20.5")))
                point(x + bounds.width() * .25f)
                awaitNode(context.getString(R.string.target_sum, expectedDecimal("25.5")))
                awaitNode(redo) { !it.isEnabled || it.parent?.isEnabled == false }

            }
            withScreen(screen, fontScale = 1f) {
                awaitNode(context.getString(R.string.pad_cell_value, 4, "5"))
                click(context.getString(R.string.target_undo))
                awaitNode(context.getString(R.string.target_sum, expectedDecimal("20.5")))
                fun labelBounds(resource: Int, value: String): Rect {
                    val node = awaitNode(context.getString(resource, expectedDecimal(value)))
                    return Rect().also(node::getBoundsInScreen)
                }
                val sumBounds = labelBounds(R.string.target_sum, "20.5")
                val averageBounds = labelBounds(R.string.target_average, "6.83")
                assertEquals(sumBounds.left, averageBounds.left)
                assertTrue(sumBounds.bottom <= averageBounds.top)
                val runningBounds = labelBounds(R.string.target_running_total, "20.5")
                assertEquals(averageBounds.left, runningBounds.left)
                assertTrue(averageBounds.bottom <= runningBounds.top)
                for (arrow in listOf(R.string.target_undo, R.string.target_redo)) {
                    val bounds = Rect().also(awaitNode(context.getString(arrow))::getBoundsInScreen)
                    assertTrue(bounds.bottom <= minOf(sumBounds.top, averageBounds.top))
                }
                click(context.getString(R.string.add_series))
                awaitNode(context.getString(R.string.series_number, 2)) { it.isSelected || it.parent?.isSelected == true }
                awaitNode(context.getString(R.string.target_sum, "0"))
                assertFalse(nodes().any { matches(it, context.getString(R.string.pad_cell_value, 4, "5")) })
                assertEquals(sumBounds, labelBounds(R.string.target_sum, "0"))
                assertEquals(averageBounds, labelBounds(R.string.target_average, "—"))
                assertEquals(runningBounds, labelBounds(R.string.target_running_total, "20.5"))
                runBlocking {
                    val second = dao.observeSeries(training).first()[1]
                    dao.appendResults(second.id, listOf("6.25"))
                }
                awaitNode(context.getString(R.string.target_running_total, expectedDecimal("26.75")))
                click(context.getString(R.string.previous_series))
                awaitNode(context.getString(R.string.target_sum, expectedDecimal("20.5")))
                awaitNode(context.getString(R.string.target_running_total, expectedDecimal("20.5")))
                click(context.getString(R.string.target_redo))
                awaitNode(context.getString(R.string.target_sum, expectedDecimal("25.5")))
                awaitNode(context.getString(R.string.target_running_total, expectedDecimal("25.5")))
                awaitNode(context.getString(R.string.pad_cell_value, 4, "5"))
                assertEquals(2, runBlocking { dao.observeSeries(training).first() }.size)
                assertEquals(1, runBlocking { dao.observeMarks(series, MarkPage.Sheet).first() }.size)

                val add = context.getString(R.string.add_series)
                val prevBounds = Rect().also(awaitNode(context.getString(R.string.previous_series))::getBoundsInScreen)
                val nextBounds = Rect().also(awaitNode(context.getString(R.string.next_series))::getBoundsInScreen)
                val boardBounds = Rect().also(awaitNode(board)::getBoundsInScreen)
                val density = context.resources.displayMetrics.density
                assertEquals(24 * density, boardBounds.left - prevBounds.exactCenterX(), density)
                assertEquals(24 * density, nextBounds.exactCenterX() - boardBounds.right, density)
                for (number in 3..9) {
                    click(add)
                    awaitNode(context.getString(R.string.target_running_total, expectedDecimal("31.75")))
                    val seriesLabel = context.getString(R.string.series_number, number)
                    awaitNode(add) { plus ->
                        val circle = nodes().firstOrNull {
                            it.isVisibleToUser && matches(it, seriesLabel) && (it.isSelected || it.parent?.isSelected == true)
                        } ?: return@awaitNode false
                        val circleBounds = Rect().also(circle::getBoundsInScreen)
                        val plusBounds = Rect().also(plus::getBoundsInScreen)
                        circleBounds.right <= plusBounds.left
                    }
                }
                val nine = Rect().also(awaitNode(context.getString(R.string.series_number, 9))::getBoundsInScreen)
                val rowLeft = prevBounds.centerX().toFloat()
                swipeScreen(Offset(rowLeft, nine.exactCenterY()), Offset(nine.exactCenterX(), nine.exactCenterY()))
                awaitNode(context.getString(R.string.series_number, 2))
                assertFalse(nodes().any { it.isVisibleToUser && matches(it, add) })
                click(add, scroll = true)
                awaitNode(context.getString(R.string.series_number, 10)) { it.isSelected || it.parent?.isSelected == true }
                awaitNode(add)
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
                click(context.getString(R.string.go_to_series), scroll = true)
                awaitNode(context.getString(R.string.target_board))
                val row = runBlocking { dao.observeTrainings().first() }.single()
                assertEquals(title, row.title)
                assertTrue(row.completed)
                assertEquals(1, runBlocking { dao.observeSeries(row.id).first() }.size)
            }
        } finally {
            val drafts = TrainingDraftStore(context)
            drafts.cards().filter { it.title == title }.forEach { drafts.finishDeletion(it.id) }
            db.close()
        }
    }

    @Test fun savedTrainingsOpenSeriesDirectlyAndReturnToJournal() {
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
                    awaitNode(context.getString(R.string.target_board))
                    click(context.getString(R.string.edit_training_details), scroll = true)
                    awaitNode(context.getString(R.string.edit_training))
                    val field = nodes().first { it.isEditable && it.text?.contains(row.title) == true }
                    val renamed = "${row.title} (2)"
                    val args = Bundle().apply {
                        putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, renamed)
                    }
                    check(field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args))
                    click(context.getString(R.string.go_to_series), scroll = true)
                    awaitNode(context.getString(R.string.target_board))
                    click(context.getString(R.string.return_to_journal), scroll = true)
                    click(renamed, scroll = true)
                    awaitNode(context.getString(R.string.target_board))
                    instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                    awaitNode(context.getString(R.string.history_section))
                    runBlocking {
                        assertEquals(row.copy(title = renamed), dao.observeTrainings().first().single { it.id == row.id })
                        assertEquals(1, dao.observeSeries(row.id).first().size)
                    }
                }
            }
        } finally {
            rows.forEach { store.finishDeletion(it.id) }
            db.close()
        }
    }

    @Test fun seriesScreenSavesSetupAndRollsBackOnFailure() {
        val db = Room.inMemoryDatabaseBuilder(context, JournalDatabase::class.java).build()
        val drafts = TrainingDraftStore(context)
        val id = UUID.randomUUID().toString()
        val row = TrainingRow(id, java.time.LocalDate.now().toString(), "Баланс ${id.take(8)}",
            weaponName = "Test A", pelletName = "Test B", targetType = "air_pistol_10m", plannedSeries = 10, shotsPerSeries = 2)
        val profile = context.getSharedPreferences("test-profile-$id", 0)
        profile.edit().putString("rifles", "Existing\nSecond").putString("pellets", "First pellets\nSecond pellets").commit()
        try {
            check(drafts.putCard(row.copy(weaponName = null, pelletName = null, targetType = "Paper")))
            val dao = db.journalDao()
            val sql = db.openHelper.writableDatabase
            sql.execSQL("CREATE TRIGGER reject_series BEFORE INSERT ON series WHEN NEW.position = 2 BEGIN SELECT RAISE(ABORT, 'test'); END")
            withScreen({
                val base = LocalContext.current
                val isolated = remember(base) { object : ContextWrapper(base) {
                    override fun getSharedPreferences(name: String?, mode: Int) =
                        if (name == "journal-profile") profile else super.getSharedPreferences(name, mode)
                } }
                CompositionLocalProvider(LocalContext provides isolated) { TrainingJournal(dao) }
            }, fontScale = 1f) {
                click(row.title, scroll = true)
                awaitNode("Paper", scroll = true)
                val target = context.getString(R.string.training_target_type)
                click(target)
                awaitNode(context.getString(R.string.target_air_pistol_10m))
                click(context.getString(R.string.target_air_rifle_10m))
                assertEquals("air_rifle_10m", drafts.card(id)?.targetType)
                click(target)
                click(context.getString(R.string.target_air_pistol_10m))
                for ((kind, label, name) in listOf(
                    Triple(EquipmentKind.Weapon, R.string.training_weapon, "Test A"),
                    Triple(EquipmentKind.Pellets, R.string.training_pellets, "Test B"),
                )) {
                    val choose = context.getString(R.string.training_choose_equipment, context.getString(label))
                    click(choose, scroll = true)
                    if (kind == EquipmentKind.Weapon) {
                        click("Existing")
                        assertEquals("Existing", drafts.card(id)?.weaponName)
                        click(choose)
                    }
                    click(context.getString(kind.addLabel))
                    enter(name, R.string.profile_item_name)
                    enter("Maker", R.string.equipment_maker)
                    click(context.getString(R.string.profile_add))
                    awaitNode(name, scroll = true)
                    val added = EquipmentCards(profile, kind).read().single { it.name == name }
                    assertEquals("Maker", added.values[EquipmentField.Manufacturer])
                    click(choose)
                    val firstName = if (kind == EquipmentKind.Weapon) "Existing" else "First pellets"
                    val firstBounds = Rect().also(awaitNode(firstName)::getBoundsInScreen)
                    val thirdBounds = Rect().also(awaitNode(name)::getBoundsInScreen)
                    val addLabel = context.getString(kind.addLabel)
                    assertFalse(nodes().any { it.isVisibleToUser && matches(it, addLabel) })
                    swipeScreen(Offset(thirdBounds.exactCenterX(), thirdBounds.exactCenterY()),
                        Offset(firstBounds.exactCenterX(), firstBounds.exactCenterY()))
                    awaitNode(addLabel)
                    assertFalse(nodes().any { it.isVisibleToUser && matches(it, firstName) })
                    click(addLabel)
                    click(context.getString(R.string.series_cancel))
                    click(choose)
                    awaitNode(firstName)
                    click(name)
                    awaitNode(choose)
                }
                val start = context.getString(R.string.go_to_series)
                click(start, scroll = true)
                awaitNode(context.getString(R.string.save_failed))
                assertTrue(runBlocking { dao.observeTrainings().first() }.isEmpty())
                assertTrue(drafts.firstSeriesRequested(id))
                sql.execSQL("DROP TRIGGER reject_series")
                click(start, scroll = true)
                awaitNode(context.getString(R.string.target_board))
                assertFalse(nodes().any { matches(it, context.getString(R.string.training_title)) })
                val created = runBlocking { dao.observeSeries(id).first() }
                assertEquals((0 until 10).toList(), created.map { it.position })
                click(context.getString(R.string.series_number, 10), scroll = true)
                assertFalse(nodes().any { matches(it, context.getString(R.string.add_series)) })
                click(context.getString(R.string.previous_series))
                click(context.getString(R.string.next_series))
                val lastId = created.last().id
                runBlocking {
                    repeat(3) { dao.recordTargetPoint(lastId, .5, .5) }
                    assertEquals(2, dao.results(lastId).size)
                    assertEquals(2, dao.observeMarks(lastId, MarkPage.Target).first().size)
                }
                awaitNode(context.getString(R.string.pad_cell_value, 2, "10"))
                instrumentation.uiAutomation.waitForIdle(400, 5_000)
                val recorded = runBlocking { dao.observeSeries(id).first() }
                runBlocking {
                    assertEquals(row, dao.observeTrainings().first().single())
                    dao.prepareTrainingSeries(row)
                    assertEquals(recorded, dao.observeSeries(id).first())
                }
                assertEquals(lastId, drafts.seriesValue(id, "active"))
                instrumentation.sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK)
                awaitNode(row.title, scroll = true)
                click(row.title, scroll = true)
                awaitNode(context.getString(R.string.pad_cell_value, 2, "10"))
                assertEquals(recorded, runBlocking { dao.observeSeries(id).first() })
                assertNull(drafts.card(id))
            }
        } finally {
            context.deleteSharedPreferences("test-profile-$id")
            drafts.finishDeletion(id)
            db.close()
        }
    }

    private fun enter(value: String, label: Int? = null) {
        val cancel = context.getString(R.string.series_cancel)
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, value) }
        fun input(): AccessibilityNodeInfo? {
            if (label == null) return nodes().singleOrNull { it.isEditable }
            return nodes().filter { matches(it, context.getString(label)) }.firstNotNullOfOrNull { node ->
                generateSequence(node) { it.parent }.firstOrNull { it.isEditable }
            }
        }
        if (label != null) awaitNode(context.getString(label), scroll = true)
        awaitNode(cancel) {
            val field = input()
            field != null && (field.isFocused || field.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        }
        awaitNode(cancel) {
            input()?.takeIf { it.isFocused }
                ?.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args) == true
        }
        awaitNode(value)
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
