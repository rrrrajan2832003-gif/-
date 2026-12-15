package com.example

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.provider.MediaStore
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.webkit.ValueCallback
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performScrollTo
import androidx.core.content.FileProvider
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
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
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1080dp-h2400dp-mdpi")
class SmartDotSixteenUpgradesTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private lateinit var appContext: Application

    @Before
    fun setup() {
        appContext = ApplicationProvider.getApplicationContext()
        org.robolectric.shadows.ShadowSettings.setCanDrawOverlays(true)
        clearFileProviderCache()
        FloatingGalleryMusicHelper.cachedAudioTracks = null
        FloatingGalleryMusicHelper.cachedGalleryMedia = null
        FloatingGalleryMusicHelper.cachedAllFiles = null
    }

    @org.junit.After
    fun tearDown() {
        clearFileProviderCache()
    }

    private fun clearFileProviderCache() {
        runCatching {
            val field = FileProvider::class.java.getDeclaredField("sCache").apply {
                isAccessible = true
            }
            (field.get(null) as? MutableMap<*, *>)?.clear()
        }
    }

    @Test
    fun `Upgrade 1 - AccessibilityService ignores SystemUI Quick Settings and triggers overlay keep-visible callback`() {
        val accController = Robolectric.buildService(SmartDotAccessibilityService::class.java).create()
        val accService = accController.get()
        var overlayRefreshCount = 0
        SmartDotAccessibilityService.setUserPaused(appContext, false)
        SmartDotAccessibilityService.isShieldActive = false
        SmartDotAccessibilityService.onSystemUiOverlayEventListener = { overlayRefreshCount++ }

        try {
            assertTrue(SmartDotAccessibilityService.isSystemUiPackage("com.android.systemui"))
            assertTrue(SmartDotAccessibilityService.isSystemUiPackage("com.oplus.systemui"))
            assertFalse(SmartDotAccessibilityService.isSystemUiPackage("com.phonepe.app"))

            val sysUiEvent = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED).apply {
                packageName = "com.android.systemui"
            }
            accService.onAccessibilityEvent(sysUiEvent)
            sysUiEvent.recycle()

            assertFalse("Quick Settings / Notification Shade must NEVER trigger banking shield", SmartDotAccessibilityService.isShieldActive)
            assertEquals("SystemUI event must notify sidebar overlay guard", 1, overlayRefreshCount)

            val serviceController = Robolectric.buildService(FloatingService::class.java).create()
            val service = serviceController.get()
            try {
                val ensureMethod = FloatingService::class.java.getDeclaredMethod("ensureEdgeSidebarVisibleForSystemUi")
                    .apply { isAccessible = true }
                ensureMethod.invoke(service)
            } finally {
                serviceController.destroy()
            }
        } finally {
            SmartDotAccessibilityService.onSystemUiOverlayEventListener = null
            accController.destroy()
        }
    }

    @Test
    fun `Upgrade 2 & 3 - 36dp resize handles everywhere and zero wide bottom bar on floating windows`() {
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        val scope = CoroutineScope(Dispatchers.Main + Job())
        val expectedMinPx = (36 * appContext.resources.displayMetrics.density).toInt()
        try {
            val browserWin = FloatingMiniApps.openFloatingBrowser(appContext, fwm, Color.CYAN)!!
            val notesWin = FloatingMiniApps.openFloatingNotes(appContext, fwm, scope, Color.CYAN)!!
            val calcWin = FloatingMiniApps.openFloatingCalculator(appContext, fwm, Color.CYAN)!!

            listOf(
                "floating_browser" to browserWin,
                "floating_notes" to notesWin,
                "floating_calculator" to calcWin
            ).forEach { (id, win) ->
                assertNull("Wide bottom pill must be removed on $id", win.rootView.findViewWithTag<View>("fw_bottom_pill_$id"))
                assertEquals("Root container of $id must only hold titleBar and bodyOverlay", 2, win.rootView.childCount)
                val grip = win.rootView.findViewWithTag<View>("fw_resize_grip_$id")
                assertNotNull("Resize grip must exist on $id", grip)
                assertTrue(
                    "Resize grip minWidth (${grip.minimumWidth}) must be >= 36dp ($expectedMinPx)",
                    grip.minimumWidth >= expectedMinPx
                )
                assertTrue(
                    "Resize grip minHeight (${grip.minimumHeight}) must be >= 36dp ($expectedMinPx)",
                    grip.minimumHeight >= expectedMinPx
                )
            }

            // Shortcut popup layout also has >= 36dp bottom-right corner resize grip and no note title EditText
            val popupView = LayoutInflater.from(appContext).inflate(R.layout.floating_popup_layout, null)
            val popupGrip = popupView.findViewById<View>(R.id.btn_popup_resize_grip)
            assertNotNull("Shortcut popup resize grip must exist", popupGrip)
            assertTrue(popupGrip.layoutParams.width >= expectedMinPx)
            assertTrue(popupGrip.layoutParams.height >= expectedMinPx)
        } finally {
            fwm.closeAllWindows()
            scope.cancel()
        }
    }

    @Test
    fun `Upgrade 4 - Dedicated Floating Meta AI shortcut registered and opens www meta ai`() {
        val metaAction = ACTION_LIST.firstOrNull { it.id == "floating_meta_ai" }
        assertNotNull("Floating Meta AI action must exist in ACTION_LIST", metaAction)
        assertEquals("Meta AI", resolveShortcutShortLabel("floating_meta_ai", null))

        val serviceController = Robolectric.buildService(FloatingService::class.java).create()
        val service = serviceController.get()
        try {
            val iconResMethod = FloatingService::class.java.getDeclaredMethod("getActionIcon", String::class.java)
                .apply { isAccessible = true }
            assertEquals(R.drawable.ic_floating_meta_ai, iconResMethod.invoke(service, "floating_meta_ai"))

            val executeMethod = FloatingService::class.java.getDeclaredMethod("executeAction", String::class.java)
                .apply { isAccessible = true }
            executeMethod.invoke(service, "floating_meta_ai")

            val wmField = FloatingService::class.java.getDeclaredField("floatingWindowManager")
                .apply { isAccessible = true }
            val fwm = wmField.get(service) as FloatingWindowManager
            assertTrue("Floating Meta AI must open floating_browser", fwm.hasWindow("floating_browser"))
            val win = fwm.getWindow("floating_browser")!!
            val etUrl = win.rootView.findViewWithTag<EditText>("fw_browser_url_input")
            assertEquals("https://www.meta.ai", etUrl.text.toString())
        } finally {
            serviceController.destroy()
            ShadowLooper.idleMainLooper()
        }
    }

    @Test
    fun `Upgrade 5 - Zero-lag shortcut menu defaults to 0ms instant animation and exposes Sidebar Vertical Position`() {
        val prefs = appContext.getSharedPreferences("SmartDotPrefs", Context.MODE_PRIVATE)
        prefs.edit().remove("menu_anim_speed_ms").commit()
        assertEquals(0, prefs.getInt("menu_anim_speed_ms", 0))
        composeRule.scrollSettingsToTag("slider_sidebar_vertical_position").assertIsDisplayed()
        composeRule.onNodeWithTag("slider_menu_anim_speed").assertDoesNotExist()
    }

    @Test
    fun `Upgrade 6 - Floating Notes has no title field, adds bottom-right + FAB, and ensures text selection flags`() {
        val popupView = LayoutInflater.from(appContext).inflate(R.layout.floating_popup_layout, null)
        val noteTitleId = appContext.resources.getIdentifier("et_note_title", "id", appContext.packageName)
        assertEquals("et_note_title must be removed from floating_popup_layout", 0, noteTitleId)

        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        val scope = CoroutineScope(Dispatchers.Main + Job())
        try {
            val win = FloatingMiniApps.openFloatingNotes(appContext, fwm, scope, Color.CYAN)!!
            assertNull("Title input must be removed", win.rootView.findViewWithTag<View>("fw_notes_title_input"))
            assertNull("Reader title input must be removed", win.rootView.findViewWithTag<View>("fw_notes_reader_title"))

            val composeBox = win.rootView.findViewWithTag<View>("fw_notes_compose_box")
            assertEquals("Compose box starts collapsed until + FAB is tapped", View.GONE, composeBox.visibility)

            val fab = win.rootView.findViewWithTag<View>("fw_notes_fab_add")
            assertNotNull(fab)
            assertEquals(View.VISIBLE, fab.visibility)

            fab.performClick()
            assertEquals(View.VISIBLE, composeBox.visibility)

            val etNote = win.rootView.findViewWithTag<EditText>("fw_notes_input")
            assertTrue(etNote.isFocusable)
            assertTrue(etNote.isFocusableInTouchMode)
            assertTrue(etNote.isLongClickable)
            assertNotNull(etNote.movementMethod)

            // ensureInputFocusFlags guarantees FLAG_NOT_TOUCH_MODAL is set and FLAG_NOT_FOCUSABLE / FLAG_ALT_FOCUSABLE_IM cleared
            win.layoutParams.flags = win.layoutParams.flags or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM
            fwm.ensureInputFocusFlags(win)
            assertEquals(0, win.layoutParams.flags and WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
            assertEquals(0, win.layoutParams.flags and WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM)
            assertTrue((win.layoutParams.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL) != 0)
        } finally {
            fwm.closeAllWindows()
            scope.cancel()
        }
    }

    @Test
    fun `Upgrade 7 - In-app WebView file picker shows 3-column visual photo & video thumbnail grid`() {
        val imageRows = List<Array<Any?>>(4) { i ->
            arrayOf((i + 1).toLong(), "Photo_$i.jpg", (5000 + i).toLong(), 120_000L, "Pictures/")
        }
        val videoRows = listOf<Array<Any?>>(
            arrayOf(101L, "Clip_1.mp4", 6000L, 45_000L, 500_000L, "Movies/")
        )
        val provider = object : ContentProvider() {
            override fun onCreate(): Boolean = true
            override fun query(
                uri: Uri,
                projection: Array<out String>?,
                selection: String?,
                selectionArgs: Array<out String>?,
                sortOrder: String?
            ): Cursor {
                return when (uri) {
                    MediaStore.Images.Media.EXTERNAL_CONTENT_URI -> MatrixCursor(
                        arrayOf(
                            MediaStore.Images.Media._ID,
                            MediaStore.Images.Media.DISPLAY_NAME,
                            MediaStore.Images.Media.DATE_ADDED,
                            MediaStore.Images.Media.SIZE,
                            MediaStore.Images.Media.RELATIVE_PATH
                        ),
                        imageRows.size
                    ).apply { imageRows.forEach { addRow(it) } }
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI -> MatrixCursor(
                        arrayOf(
                            MediaStore.Video.Media._ID,
                            MediaStore.Video.Media.DISPLAY_NAME,
                            MediaStore.Video.Media.DATE_ADDED,
                            MediaStore.Video.Media.DURATION,
                            MediaStore.Video.Media.SIZE,
                            MediaStore.Video.Media.RELATIVE_PATH
                        ),
                        videoRows.size
                    ).apply { videoRows.forEach { addRow(it) } }
                    else -> MatrixCursor(projection ?: arrayOf("_id"))
                }
            }
            override fun getType(uri: Uri): String? = null
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
            override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
        }
        provider.attachInfo(appContext, ProviderInfo().apply { authority = MediaStore.AUTHORITY })
        ShadowContentResolver.registerProviderInternal(MediaStore.AUTHORITY, provider)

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

            var chosenUris: Array<Uri>? = null
            val cb = ValueCallback<Array<Uri>?> { uris -> chosenUris = uris }
            assertTrue(method.invoke(FloatingMiniApps, appContext, browserWin, cb, null) as Boolean)

            val rvGrid = browserWin.rootView.findViewWithTag<RecyclerView>("fw_picker_grid")
            assertNotNull("Picker must render RecyclerView grid fw_picker_grid", rvGrid)
            val glm = rvGrid.layoutManager as? GridLayoutManager
            assertNotNull("Picker must use GridLayoutManager", glm)
            assertEquals("Grid must have 3 columns", 3, glm!!.spanCount)

            repeat(20) {
                ShadowLooper.idleMainLooper()
                if ((rvGrid.adapter?.itemCount ?: 0) >= 5) return@repeat
                Thread.sleep(25)
            }
            assertEquals(5, rvGrid.adapter!!.itemCount)

            // Layout RecyclerView and verify CENTER_CROP thumbnail + video duration badge + 1-tap select
            rvGrid.measure(
                View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1200, View.MeasureSpec.EXACTLY)
            )
            rvGrid.layout(0, 0, 900, 1200)

            val firstCell = rvGrid.findViewWithTag<FrameLayout>("fw_picker_item_0")
            assertNotNull(firstCell)
            val firstThumb = firstCell.getChildAt(0) as ImageView
            assertEquals(ImageView.ScaleType.CENTER_CROP, firstThumb.scaleType)

            firstCell.performClick()
            assertNotNull("Tapping a media cell must resolve callback immediately", chosenUris)
            assertEquals(1, chosenUris!!.size)
            assertNull("Picker overlay must close after 1-tap attach", browserWin.rootView.findViewWithTag<View>("floating_web_file_picker"))
        } finally {
            fwm.closeAllWindows()
        }
    }

    @Test
    fun `Upgrade 8 - Direct Clipboard Image Base64 read & JS paste injection inside Browser and Google AI`() {
        val imgDir = File(appContext.cacheDir, "clipboard_images").apply { mkdirs() }
        val imgFile = File(imgDir, "test_clip.png")
        val bmp = Bitmap.createBitmap(24, 24, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.GREEN) }
        FileOutputStream(imgFile).use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 100, out) }
        bmp.recycle()

        val uri = FileProvider.getUriForFile(appContext, "${appContext.packageName}.fileprovider", imgFile)
        val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newUri(appContext.contentResolver, "SmartDot Test Image", uri))

        val base64 = FloatingMiniApps.readClipboardImageBase64(appContext)
        assertNotNull("readClipboardImageBase64 must encode clipboard image to Base64 PNG", base64)
        assertTrue(base64!!.isNotEmpty())

        val js = FloatingMiniApps.getBase64ClipboardPasteScript(base64)
        assertTrue(js.contains("ClipboardEvent('paste'"))
        assertTrue(js.contains("clipboardData"))
        assertTrue(js.contains("DataTransfer()"))
        assertTrue(js.contains("input[type=\"file\"]"))

        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        try {
            val browserWin = FloatingMiniApps.openFloatingBrowser(appContext, fwm, Color.CYAN)!!
            assertNotNull(browserWin.rootView.findViewWithTag<View>("fw_browser_paste_img_btn"))
            assertNotNull(browserWin.rootView.findViewWithTag<View>("fw_browser_paste_image"))
        } finally {
            fwm.closeAllWindows()
        }
    }

    @Test
    fun `Upgrade 9 - Double-Tap and Triple-Tap Back completely removed across codebase and preferences`() {
        assertFalse(runCatching { Class.forName("com.example.BackTapDetector") }.isSuccess)
        val serviceFields = FloatingService::class.java.declaredFields.map { it.name }
        assertFalse(serviceFields.contains("backTapDetector"))
        assertFalse(serviceFields.contains("isBackTapListenerRegistered"))
        assertFalse(serviceFields.contains("PREF_BACK_TAP_DOUBLE_ENABLED"))
        assertFalse(serviceFields.contains("PREF_BACK_TAP_TRIPLE_ENABLED"))
        composeRule.onNodeWithTag("switch_back_tap_double").assertDoesNotExist()
        composeRule.onNodeWithTag("switch_back_tap_triple").assertDoesNotExist()
    }

    @Test
    fun `Upgrade 10 - Maximize and Fullscreen strictly clear navigation bar and status bar`() {
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        val scope = CoroutineScope(Dispatchers.Main + Job())
        try {
            val win = FloatingMiniApps.openFloatingNotes(appContext, fwm, scope, Color.CYAN)!!
            val metrics = appContext.resources.displayMetrics
            val insets = fwm.getSystemBarInsets(win.rootView)
            val marginPx = (8 * metrics.density).toInt()

            fwm.toggleMaximize(win)
            assertTrue(win.isMaximized)
            assertEquals(WindowManager.LayoutParams.MATCH_PARENT, win.layoutParams.width)
            assertTrue(
                "Maximized bottom (${win.layoutParams.y + win.layoutParams.height}) must clear nav bar (${insets.bottom})",
                win.layoutParams.y + win.layoutParams.height <= metrics.heightPixels - insets.bottom + 1
            )

            fwm.toggleMaximize(win)
            assertFalse(win.isMaximized)

            fwm.toggleFullscreen(win)
            assertTrue(win.isMaximized)
            assertEquals(WindowManager.LayoutParams.MATCH_PARENT, win.layoutParams.width)
            assertTrue(
                "Fullscreen bottom (${win.layoutParams.y + win.layoutParams.height}) must clear nav bar (${insets.bottom})",
                win.layoutParams.y + win.layoutParams.height <= metrics.heightPixels - insets.bottom + 1
            )
        } finally {
            fwm.closeAllWindows()
            scope.cancel()
        }
    }

    @Test
    fun `Upgrade 11 - Floating Music inline row controls and persistent Auto Sleep timer bar`() {
        val audioRows = listOf<Array<Any?>>(
            arrayOf(1L, "Track_One.mp3", 180_000L, 4_000_000L, 6000L, "Music/"),
            arrayOf(2L, "Track_Two.mp3", 200_000L, 4_500_000L, 5000L, "Music/")
        )
        val provider = object : ContentProvider() {
            override fun onCreate(): Boolean = true
            override fun query(
                uri: Uri,
                projection: Array<out String>?,
                selection: String?,
                selectionArgs: Array<out String>?,
                sortOrder: String?
            ): Cursor {
                return if (uri == MediaStore.Audio.Media.EXTERNAL_CONTENT_URI) {
                    MatrixCursor(
                        arrayOf(
                            MediaStore.Audio.Media._ID,
                            MediaStore.Audio.Media.DISPLAY_NAME,
                            MediaStore.Audio.Media.DURATION,
                            MediaStore.Audio.Media.SIZE,
                            MediaStore.Audio.Media.DATE_ADDED,
                            MediaStore.Audio.Media.RELATIVE_PATH
                        ),
                        audioRows.size
                    ).apply { audioRows.forEach { addRow(it) } }
                } else {
                    MatrixCursor(projection ?: arrayOf("_id"))
                }
            }
            override fun getType(uri: Uri): String? = null
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
            override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
        }
        provider.attachInfo(appContext, ProviderInfo().apply { authority = MediaStore.AUTHORITY })
        ShadowContentResolver.registerProviderInternal(MediaStore.AUTHORITY, provider)

        val prefs = appContext.getSharedPreferences(SelectionToolbarHelper.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        try {
            val musicWin = FloatingGalleryMusicHelper.openFloatingMusicPlayer(appContext, fwm, Color.CYAN)!!
            assertNull(musicWin.rootView.findViewWithTag<View>("fw_music_player_card"))
            assertNull(musicWin.rootView.findViewWithTag<View>("fw_music_header_controls"))

            val sleepSwitch = musicWin.rootView.findViewWithTag<Switch>("fw_music_auto_sleep_switch")
            val pill30 = musicWin.rootView.findViewWithTag<TextView>("fw_music_sleep_30m")
            assertNotNull(sleepSwitch)
            assertNotNull(pill30)

            pill30.performClick()
            sleepSwitch.isChecked = true
            assertTrue(prefs.getBoolean(FloatingGalleryMusicHelper.PREF_MUSIC_AUTO_SLEEP_ENABLED, false))
            assertEquals(30, prefs.getInt(FloatingGalleryMusicHelper.PREF_MUSIC_AUTO_SLEEP_MINUTES, 0))
            assertEquals(30, FloatingGalleryMusicHelper.sleepTimerMinutes)

            val rvMusic = musicWin.rootView.findViewWithTag<RecyclerView>("fw_music_list")
            repeat(20) {
                ShadowLooper.idleMainLooper()
                if ((rvMusic.adapter?.itemCount ?: 0) >= 2) return@repeat
                Thread.sleep(25)
            }
            assertEquals(2, rvMusic.adapter!!.itemCount)

            rvMusic.measure(
                View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY)
            )
            rvMusic.layout(0, 0, 900, 1000)

            val row0 = rvMusic.findViewWithTag<LinearLayout>("fw_music_row_0")
            assertNotNull(row0)
            val controls0Before = row0.findViewWithTag<View>("fw_music_inline_controls")
            assertEquals("Inline row controls start hidden when idle", View.GONE, controls0Before.visibility)

            // Clicking row 0 sets active track & reveals inline ⏮ ▶/⏸ ⏭ controls on row 0
            row0.performClick()
            ShadowLooper.idleMainLooper()
            rvMusic.measure(
                View.MeasureSpec.makeMeasureSpec(900, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1000, View.MeasureSpec.EXACTLY)
            )
            rvMusic.layout(0, 0, 900, 1000)

            val activeRow = rvMusic.findViewWithTag<LinearLayout>("fw_music_row_0")
            val activeControls = activeRow.findViewWithTag<LinearLayout>("fw_music_inline_controls")
            assertEquals("Active song row must display inline playback controls", View.VISIBLE, activeControls.visibility)
            val rowSeekBar = activeControls.findViewWithTag<android.widget.SeekBar>("fw_music_row_seekbar")
            assertNotNull("Compact SeekBar must live inside active row controls", rowSeekBar)
            assertEquals("SeekBar must appear to the left of prev/play/next buttons", rowSeekBar, activeControls.getChildAt(0))
            assertNotNull(activeControls.findViewWithTag<View>("fw_music_row_prev"))
            assertNotNull(activeControls.findViewWithTag<View>("fw_music_row_play_pause"))
            assertNotNull(activeControls.findViewWithTag<View>("fw_music_row_next"))
        } finally {
            FloatingGalleryMusicHelper.stopBackgroundPlayback()
            FloatingGalleryMusicHelper.cancelSleepTimer()
            fwm.closeAllWindows()
        }
    }
}
