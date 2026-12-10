package com.example

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.hardware.Sensor
import android.net.Uri
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.SelectionToolbarHelper.ToolbarAction
import com.example.database.NoteEntry
import com.example.database.SmartDotDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1080dp-h2400dp-mdpi")
class SmartDotFifteenUpgradesTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private lateinit var appContext: Application

    @Before
    fun setUp() {
        appContext = ApplicationProvider.getApplicationContext()
        org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(true)
        clearFileProviderCache()
        appContext.getSharedPreferences("smart_dot_prefs", Context.MODE_PRIVATE).edit().clear().commit()
        appContext.getSharedPreferences(SelectionToolbarHelper.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        SmartDotAccessibilityService.isShieldActive = false
    }

    @org.junit.After
    fun tearDown() {
        clearFileProviderCache()
    }

    private fun clearFileProviderCache() {
        runCatching {
            val field = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache").apply {
                isAccessible = true
            }
            (field.get(null) as? MutableMap<*, *>)?.clear()
        }
    }

    @Test
    fun `Upgrade 1 - 0 percent Edge Sidebar stays completely invisible while touch target stays active`() {
        val prefs = appContext.getSharedPreferences("smart_dot_prefs", Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean("sidebar_enabled", true)
            .putInt("sidebar_opacity", 0)
            .putBoolean("sidebar_autohide", true)
            .commit()

        val controller = Robolectric.buildService(FloatingService::class.java).create().startCommand(0, 1)
        val service = controller.get()
        try {
            val sbField = FloatingService::class.java.getDeclaredField("sidebarView").apply { isAccessible = true }
            val sbParamsField = FloatingService::class.java.getDeclaredField("sidebarParams").apply { isAccessible = true }
            val handle = sbField.get(service) as View
            val sparams = sbParamsField.get(service) as WindowManager.LayoutParams

            assertEquals("0% sidebar opacity must have alpha == 0f", 0f, handle.alpha, 0.001f)
            assertTrue("Invisible sidebar must keep ergonomic touch trigger width >= 25px", sparams.width >= 25)

            // Simulate ACTION_DOWN and ACTION_UP -> must stay invisible at 0f
            val down = MotionEvent.obtain(100L, 100L, MotionEvent.ACTION_DOWN, 5f, 50f, 0)
            handle.dispatchTouchEvent(down)
            down.recycle()
            assertEquals("0% sidebar must stay alpha 0f on touch down", 0f, handle.alpha, 0.001f)

            val up = MotionEvent.obtain(100L, 150L, MotionEvent.ACTION_UP, 5f, 50f, 0)
            handle.dispatchTouchEvent(up)
            up.recycle()
            assertEquals("0% sidebar must stay alpha 0f on touch release", 0f, handle.alpha, 0.001f)
        } finally {
            controller.destroy()
        }

        // MainActivity renders 0% opacity slider
        composeRule.scrollSettingsToTag("slider_sidebar_opacity").assertIsDisplayed()
    }

    @Test
    fun `Upgrade 3 - Floating Notes has Pin sorting, Room v2 to v3 migration, Google Drive Sync card, and Floating Notes menu`() {
        composeRule.scrollSettingsToTag("notes_backup_card").assertIsDisplayed()
        composeRule.scrollSettingsToTag("btn_drive_select_file").assertIsDisplayed()
        composeRule.scrollSettingsToTag("btn_drive_restore_file").assertIsDisplayed()

        // Test JSON serialization/parsing round-trip
        val sample = listOf(
            NoteEntry(title = "Pinned Idea", content = "Important body", timestamp = 11111L, pinned = true),
            NoteEntry(title = "", content = "Body only", timestamp = 22222L, pinned = false)
        )
        val rawJson = NotesBackupManager.serializeNotesToJson(sample)
        val parsed = NotesBackupManager.parseNotesFromJson(rawJson)
        assertEquals(2, parsed.size)
        assertEquals("Pinned Idea", parsed[0].title)
        assertTrue(parsed[0].pinned)
        assertEquals("Body only", parsed[1].content)

        val dbName = "migration_test_${System.currentTimeMillis()}.db"
        val callback = object : SupportSQLiteOpenHelper.Callback(2) {
            override fun onCreate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS clipboard_entries (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, text TEXT NOT NULL, timestamp INTEGER NOT NULL)")
                db.execSQL("CREATE TABLE IF NOT EXISTS notes (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, title TEXT NOT NULL DEFAULT '', content TEXT NOT NULL, timestamp INTEGER NOT NULL)")
                db.execSQL("INSERT INTO notes (title, content, timestamp) VALUES ('Migrated', 'Preserved Body', 12345)")
            }
            override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
        }
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(appContext)
                .name(dbName)
                .callback(callback)
                .build()
        )
        helper.writableDatabase.close()
        helper.close()

        val migratedDb = Room.databaseBuilder(appContext, SmartDotDatabase::class.java, dbName)
            .addMigrations(SmartDotDatabase.MIGRATION_1_2, SmartDotDatabase.MIGRATION_2_3)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = migratedDb.smartDotDao()
            val notesAfterMigration = runBlocking { dao.getAllNotesSnapshot() }
            assertEquals(1, notesAfterMigration.size)
            assertEquals("Migrated", notesAfterMigration[0].title)
            assertFalse(notesAfterMigration[0].pinned)

            // Verify pinned notes sort first
            val secondId = runBlocking {
                dao.insertNoteReturningId(NoteEntry(title = "Second", content = "Later note", timestamp = 99999L, pinned = false))
            }
            runBlocking { dao.setNotePinned(notesAfterMigration[0].id, true, 50000L) }
            val sorted = runBlocking { dao.getAllNotesSnapshot() }
            assertEquals("Pinned note must sort above unpinned newer note", notesAfterMigration[0].id, sorted[0].id)
            assertEquals(secondId, sorted[1].id)
        } finally {
            migratedDb.close()
            appContext.deleteDatabase(dbName)
        }

        // Verify Floating Notes window has compact Save button and Google Drive Auto-Sync menu item
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        val scope = CoroutineScope(Dispatchers.Main + Job())
        try {
            val win = FloatingMiniApps.openFloatingNotes(appContext, fwm, scope, Color.CYAN)!!
            val fabAdd = win.rootView.findViewWithTag<View>("fw_notes_fab_add")
            assertNotNull("Floating + FAB must exist", fabAdd)
            fabAdd.performClick()
            val saveBtn = win.rootView.findViewWithTag<TextView>("fw_notes_save")
            assertNotNull("Compact bottom-right Save button must exist", saveBtn)
            assertNotNull("Google Drive Sync menu item must exist", win.rootView.findViewWithTag<View>("fw_notes_menu_drive_sync"))

            // Verify FloatingService Notes tab uses Button for btn_save_note
            val popupView = LayoutInflater.from(appContext).inflate(R.layout.floating_popup_layout, null)
            val tabSaveBtn = popupView.findViewById<View>(R.id.btn_save_note)
            assertTrue("Tab Notes btn_save_note must be a compact Button", tabSaveBtn is Button)
            assertEquals("Save", (tabSaveBtn as Button).text.toString())
        } finally {
            fwm.closeAllWindows()
            scope.cancel()
        }
    }

    @Test
    fun `Upgrade 4 - 12th Toolbar Icon Copy Image to Clipboard and Silent In-App Web File Picker`() {
        assertEquals(12, SelectionToolbarHelper.DEFAULT_ORDER.size)
        assertTrue(SelectionToolbarHelper.DEFAULT_ORDER.contains(ToolbarAction.COPY_IMAGE))
        assertNotNull(ToolbarAction.fromId("copy_image"))

        // Copy cutout bitmap onto clipboard
        val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val bmp = Bitmap.createBitmap(80, 80, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.MAGENTA) }
        val copiedUri = SelectionToolbarHelper.copyBitmapToClipboard(appContext, bmp, clipboard)
        assertNotNull("Copying cutout bitmap to clipboard must return cached Uri", copiedUri)
        val clip = clipboard.primaryClip
        assertNotNull(clip)
        assertNotNull(clip!!.getItemAt(0).uri)

        // Verify Web file chooser opens silent in-app floating_web_file_picker without opening external Picker Activity
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        try {
            val browserWin = FloatingMiniApps.openFloatingBrowser(appContext, fwm, Color.CYAN)!!
            val method = FloatingMiniApps::class.java.getDeclaredMethod(
                "handleWebFileChooser",
                Context::class.java,
                FloatingWindowManager.ManagedWindow::class.java,
                ValueCallback::class.java,
                WebChromeClient.FileChooserParams::class.java
            ).apply { isAccessible = true }

            var callbackInvoked = false
            val cb = ValueCallback<Array<Uri>?> { callbackInvoked = true }
            val result = method.invoke(FloatingMiniApps, appContext, browserWin, cb, null) as Boolean
            assertTrue(result)
            val pickerOverlay = browserWin.rootView.findViewWithTag<View>("floating_web_file_picker")
            assertNotNull("Silent in-app file picker overlay must appear inside floating window", pickerOverlay)
            assertNotNull(browserWin.rootView.findViewWithTag<View>("fw_picker_browse_system"))
            assertNotNull(browserWin.rootView.findViewWithTag<View>("fw_picker_close"))

            // Closing picker cancels callback cleanly
            browserWin.rootView.findViewWithTag<View>("fw_picker_close").performClick()
            assertTrue(callbackInvoked)
            assertNull(browserWin.rootView.findViewWithTag<View>("floating_web_file_picker"))
        } finally {
            fwm.closeAllWindows()
        }
    }

    @Test
    fun `Upgrade 6 - WhatsApp Meta AI shortcut and Meta AI quick-open helper exist`() {
        assertTrue(ACTION_LIST.any { it.id == "whatsapp_meta_ai" })
        assertEquals("Meta AI", resolveShortcutShortLabel("whatsapp_meta_ai", null))

        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        try {
            val win = FloatingMiniApps.openWhatsAppMetaAi(appContext, fwm, Color.GREEN)
            assertNotNull(win)
            assertTrue(fwm.hasWindow("floating_whatsapp"))
            assertNotNull(win!!.rootView.findViewWithTag<View>("fw_whatsapp_meta_ai"))
            val js = FloatingMiniApps.getWhatsAppMetaAiOpenScript()
            assertTrue(js.contains("Meta AI"))
        } finally {
            fwm.closeAllWindows()
        }
    }

    @Test
    fun `Upgrade 8 - Floating Music Header Controls, Play Modes, and Sleep Timer`() {
        assertEquals(
            1,
            FloatingGalleryMusicHelper.resolveNextTrackIndex(
                queueSize = 3,
                currentIndex = 1,
                mode = FloatingGalleryMusicHelper.MusicPlayMode.REPEAT_ONE,
                fromCompletion = true
            )
        )
        assertEquals(
            2,
            FloatingGalleryMusicHelper.resolveNextTrackIndex(
                queueSize = 3,
                currentIndex = 1,
                mode = FloatingGalleryMusicHelper.MusicPlayMode.REPEAT_ONE,
                fromCompletion = false
            )
        )
        assertEquals(FloatingGalleryMusicHelper.MusicPlayMode.REPEAT_ONE, FloatingGalleryMusicHelper.MusicPlayMode.ORDER.next())
        assertEquals(FloatingGalleryMusicHelper.MusicPlayMode.SHUFFLE, FloatingGalleryMusicHelper.MusicPlayMode.REPEAT_ONE.next())
        assertEquals(FloatingGalleryMusicHelper.MusicPlayMode.ORDER, FloatingGalleryMusicHelper.MusicPlayMode.SHUFFLE.next())

        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        try {
            val musicWin = FloatingGalleryMusicHelper.openFloatingMusicPlayer(appContext, fwm, Color.CYAN)!!
            assertNull("Title header playback controls must be removed", musicWin.rootView.findViewWithTag<View>("fw_music_header_controls"))
            assertNull("Big player card must be removed", musicWin.rootView.findViewWithTag<View>("fw_music_player_card"))
            assertNotNull(musicWin.rootView.findViewWithTag<View>("fw_music_sleep_bar"))
            assertNotNull(musicWin.rootView.findViewWithTag<View>("fw_music_auto_sleep_switch"))
            assertNotNull(musicWin.rootView.findViewWithTag<View>("fw_music_sleep_15m"))
            assertNotNull(musicWin.rootView.findViewWithTag<View>("fw_music_sleep_30m"))
            assertNotNull(musicWin.rootView.findViewWithTag<View>("fw_music_sleep_60m"))
            assertNotNull(musicWin.rootView.findViewWithTag<View>("fw_music_menu_play_mode"))
            assertNotNull(musicWin.rootView.findViewWithTag<View>("fw_music_menu_sleep_timer"))

            val playModeMenu = musicWin.rootView.findViewWithTag<TextView>("fw_music_menu_play_mode")
            assertEquals("🔁 Mode: Order", playModeMenu.text.toString())
            playModeMenu.performClick()
            assertEquals("🔂 Mode: Repeat One", playModeMenu.text.toString())

            val sleepMenu = musicWin.rootView.findViewWithTag<TextView>("fw_music_menu_sleep_timer")
            assertEquals("⏰ Sleep Timer: Off", sleepMenu.text.toString())
            sleepMenu.performClick()
            assertEquals("⏰ Sleep Timer: 15m", sleepMenu.text.toString())
            FloatingGalleryMusicHelper.cancelSleepTimer()
        } finally {
            fwm.closeAllWindows()
        }
    }

    @Test
    fun `Upgrade 9 - Calc History Panel, Shake 12 to 36 Lock-Screen Guard, and Back-Tap Completely Removed`() {
        // MainActivity UI has shake slider and NO 2x/3x back tap toggles
        composeRule.scrollSettingsToTag("slider_shake_sensitivity").assertIsDisplayed()
        composeRule.onNodeWithTag("switch_back_tap_double").assertDoesNotExist()
        composeRule.onNodeWithTag("btn_back_tap_double_action").assertDoesNotExist()
        composeRule.onNodeWithTag("switch_back_tap_triple").assertDoesNotExist()
        composeRule.onNodeWithTag("btn_back_tap_triple_action").assertDoesNotExist()

        // ShakeDetector supports up to 36f and blocks when locked
        var locked = true
        var shakeCount = 0
        val shakeDetector = ShakeDetector(
            thresholdAccel = 34f,
            requiredShakes = 3,
            isScreenLocked = { locked }
        ) { shakeCount++ }
        shakeDetector.setThreshold(34f)
        assertEquals(34f, shakeDetector.getThreshold(), 0.01f)
        assertFalse(shakeDetector.onAccelerationSample(36f, 0f, 0f, 1000L))
        assertFalse(shakeDetector.onAccelerationSample(-36f, 0f, 0f, 1180L))
        assertFalse(shakeDetector.onAccelerationSample(36f, 0f, 0f, 1340L))
        assertEquals("Shake must never fire while screen is locked", 0, shakeCount)

        locked = false
        assertFalse(shakeDetector.onAccelerationSample(35f, 0f, 0f, 2000L))
        assertFalse(shakeDetector.onAccelerationSample(-35f, 0f, 0f, 2180L))
        assertTrue(shakeDetector.onAccelerationSample(35f, 0f, 0f, 2340L))
        assertEquals(1, shakeCount)

        assertFalse(runCatching { Class.forName("com.example.BackTapDetector") }.isSuccess)

        // Floating Mini Calculator history panel & clear button
        FloatingMiniApps.clearCalcHistory(appContext)
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        try {
            val calcWin = FloatingMiniApps.openFloatingCalculator(appContext, fwm, Color.CYAN)!!
            calcWin.rootView.findViewWithTag<View>("fw_calc_btn_2").performClick()
            calcWin.rootView.findViewWithTag<View>("fw_calc_btn_+").performClick()
            calcWin.rootView.findViewWithTag<View>("fw_calc_btn_3").performClick()
            calcWin.rootView.findViewWithTag<View>("fw_calc_btn_=").performClick()

            val historyToggle = calcWin.rootView.findViewWithTag<View>("fw_calc_history_btn")
            val historyPanel = calcWin.rootView.findViewWithTag<View>("fw_calc_history_panel")
            assertEquals(View.GONE, historyPanel.visibility)
            historyToggle.performClick()
            assertEquals(View.VISIBLE, historyPanel.visibility)
            val row0 = calcWin.rootView.findViewWithTag<TextView>("fw_calc_history_row_0")
            assertNotNull(row0)
            assertTrue(row0.text.toString().contains("2+3 = 5"))

            calcWin.rootView.findViewWithTag<View>("fw_calc_history_clear").performClick()
            assertNotNull(calcWin.rootView.findViewWithTag<View>("fw_calc_history_empty"))
        } finally {
            fwm.closeAllWindows()
        }
    }
}
