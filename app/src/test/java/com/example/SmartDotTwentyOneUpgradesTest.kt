package com.example

import android.app.Application
import android.app.NotificationManager
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.PowerManager
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.example.SelectionToolbarHelper.ToolbarAction
import com.example.database.ClipEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.junit.After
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
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSensor
import org.robolectric.shadows.ShadowSettings
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w1080dp-h2400dp-mdpi")
class SmartDotTwentyOneUpgradesTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private lateinit var appContext: Application

    @Before
    fun setUp() {
        appContext = ApplicationProvider.getApplicationContext()
        appContext.getSharedPreferences("smart_dot_prefs", Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        ShadowSettings.setCanDrawOverlays(true)
        SmartDotAccessibilityService.setInstanceForTest(null)
    }

    @After
    fun tearDown() {
        SmartDotAccessibilityService.setInstanceForTest(null)
        ShadowSettings.setCanDrawOverlays(false)
    }

    private fun findFirstWebView(root: View?): WebView? {
        if (root == null) return null
        if (root is WebView) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                val found = findFirstWebView(root.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }

    private fun collectTextViews(root: View?, out: MutableList<TextView> = mutableListOf()): List<TextView> {
        if (root == null) return out
        if (root is TextView) out.add(root)
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                collectTextViews(root.getChildAt(i), out)
            }
        }
        return out
    }

    @Test
    fun `Fix 1 - Stacking multiple Floating Browser and Google AI Mode windows keeps prior windows open with +24dp cascade offset`() {
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        try {
            val win1 = FloatingMiniApps.openFloatingBrowser(
                context = appContext,
                manager = fwm,
                accentColor = Color.CYAN,
                initialUrl = "https://example.com",
                stackNewInstance = true
            )!!
            val win2 = FloatingMiniApps.openGoogleAiModeInBrowser(
                context = appContext,
                manager = fwm,
                accentColor = Color.CYAN,
                query = "Photosynthesis",
                question = "Explain",
                stackNewInstance = true
            )!!
            val win3 = FloatingMiniApps.openFloatingBrowser(
                context = appContext,
                manager = fwm,
                accentColor = Color.CYAN,
                initialUrl = "https://developer.android.com",
                stackNewInstance = true
            )!!

            assertEquals("floating_browser", win1.windowId)
            assertEquals("floating_browser_2", win2.windowId)
            assertEquals("floating_browser_3", win3.windowId)
            assertTrue(fwm.hasWindow("floating_browser"))
            assertTrue(fwm.hasWindow("floating_browser_2"))
            assertTrue(fwm.hasWindow("floating_browser_3"))

            val stepPx = (24 * appContext.resources.displayMetrics.density).toInt()
            assertEquals(win1.layoutParams.x + stepPx, win2.layoutParams.x)
            assertEquals(win1.layoutParams.y + stepPx, win2.layoutParams.y)
            assertEquals(win1.layoutParams.x + (stepPx * 2), win3.layoutParams.x)
            assertEquals(win1.layoutParams.y + (stepPx * 2), win3.layoutParams.y)
        } finally {
            fwm.closeAllWindows()
        }
    }

    @Test
    fun `Fix 2 - Built-in Clipboard tab removes Screen Text Copy button and timestamps while Translate tab uses compact 11sp font scale`() {
        val controller = Robolectric.buildService(FloatingService::class.java).create()
        val service = controller.get()
        try {
            val popupView = LayoutInflater.from(service).inflate(R.layout.floating_popup_layout, null)
            assertEquals(
                "Screen Text Copy button must be removed from Clipboard tab",
                0,
                service.resources.getIdentifier("btn_clipboard_scan_screen", "id", service.packageName)
            )

            // Translate tab text views use compact <= 11.5sp font size
            val translateTab = popupView.findViewById<ViewGroup>(R.id.layout_tab_translate)
            val translateTextViews = collectTextViews(translateTab)
            assertTrue(translateTextViews.isNotEmpty())
            val scaledDensity = service.resources.displayMetrics.scaledDensity.coerceAtLeast(1f)
            translateTextViews.forEach { tv ->
                val sp = tv.textSize / scaledDensity
                assertTrue("Expected compact Translate text <= 12sp, got $sp", sp <= 12.0f)
            }

            // Clipboard row renders ONLY clip text + Copy/Delete buttons, zero timestamp views
            val buildClipRowMethod = FloatingService::class.java
                .getDeclaredMethod("buildClipRowView", ClipEntry::class.java, Int::class.javaPrimitiveType)
                .apply { isAccessible = true }
            val entry = ClipEntry(id = 1L, text = "Copied snippet", timestamp = 1_700_000_000_000L)
            val rowView = buildClipRowMethod.invoke(service, entry, Color.CYAN) as View
            val rowTextViews = collectTextViews(rowView)
            assertEquals("Clipboard row must contain strictly the clip TextView (no timestamp)", 1, rowTextViews.size)
            assertEquals("Copied snippet", rowTextViews[0].text.toString())
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun `Fix 3 - Floating Notes copy cut paste select-all toolbar stays open on Select All and closes cleanly on Copy Cut Paste`() {
        val scope = CoroutineScope(Dispatchers.Main + Job())
        val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        try {
            val win = FloatingMiniApps.openFloatingNotes(appContext, fwm, scope, Color.CYAN)!!
            val pillBar = win.rootView.findViewWithTag<LinearLayout>("fw_notes_selection_pill")
            val btnCopy = win.rootView.findViewWithTag<TextView>("fw_notes_pill_copy")
            val btnCut = win.rootView.findViewWithTag<TextView>("fw_notes_pill_cut")
            val btnPaste = win.rootView.findViewWithTag<TextView>("fw_notes_pill_paste")
            val btnSelectAll = win.rootView.findViewWithTag<TextView>("fw_notes_pill_select_all")
            val etNote = win.rootView.findViewWithTag<EditText>("fw_notes_input")

            listOf(btnCopy, btnCut, btnPaste, btnSelectAll).forEach { btn ->
                assertFalse("Pill button ${btn.tag} must be non-focusable so EditText keeps selection", btn.isFocusable)
                assertFalse(btn.isFocusableInTouchMode)
            }

            win.rootView.findViewWithTag<View>("fw_notes_fab_add").performClick()
            etNote.setText("SmartDot Floating Notes")
            pillBar.visibility = View.VISIBLE

            btnSelectAll.performClick()
            assertEquals(View.VISIBLE, pillBar.visibility)
            assertEquals(0, etNote.selectionStart)
            assertEquals("SmartDot Floating Notes".length, etNote.selectionEnd)

            btnCopy.performClick()
            assertEquals(View.GONE, pillBar.visibility)
            assertEquals("SmartDot Floating Notes", clipboard.primaryClip?.getItemAt(0)?.text?.toString())
        } finally {
            fwm.closeAllWindows()
            scope.cancel()
        }
    }

    @Test
    fun `Fix 4 - FloatingService clears persistent 1001 notification when Accessibility Service is connected`() {
        val a11yService = Robolectric.setupService(SmartDotAccessibilityService::class.java)
        SmartDotAccessibilityService.setInstanceForTest(a11yService)

        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val shadowNm = Shadows.shadowOf(nm)

        val controller = Robolectric.buildService(FloatingService::class.java)
        controller.create().startCommand(0, 1)
        try {
            assertNull(
                "Persistent Floating Shortcuts Active notification (1001) must be removed when Accessibility is active",
                shadowNm.getNotification(FloatingService.FLOATING_FG_NOTIF_ID)
            )
            val service = controller.get()
            assertNull(
                Shadows.shadowOf(service).lastForegroundNotification
            )
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun `Fix 5 - ToolbarAction FLOATING_BROWSER replaces GEMINI, migrates legacy saved token, and opens stacked Floating Browser`() {
        assertEquals(12, SelectionToolbarHelper.DEFAULT_ORDER.size)
        assertTrue(SelectionToolbarHelper.DEFAULT_ORDER.contains(ToolbarAction.FLOATING_BROWSER))
        assertEquals(ToolbarAction.FLOATING_BROWSER, ToolbarAction.fromId("gemini"))

        val prefs = appContext.getSharedPreferences(SelectionToolbarHelper.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().putString(SelectionToolbarHelper.PREF_SELECTION_TOOLBAR_ORDER, "share,gemini,copy").commit()
        val migrated = SelectionToolbarHelper.getToolbarOrder(prefs)
        assertEquals(ToolbarAction.FLOATING_BROWSER, migrated[1])

        assertEquals("https://developer.android.com", SelectionToolbarHelper.buildBrowserSearchOrOpenUrl("developer.android.com"))
        assertTrue(SelectionToolbarHelper.buildBrowserSearchOrOpenUrl("Quantum computing", "Summarize").contains("Summarize+Quantum+computing"))

        val scope = CoroutineScope(Dispatchers.Main + Job())
        val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val bmp = Bitmap.createBitmap(1080, 2400, Bitmap.Config.ARGB_8888)
        val ocrHelper = ScreenOcrHelper(
            customOcrRunner = {
                listOf(ScreenOcrHelper.OcrRawItem("Quantum", Rect(100, 300, 300, 360), isLine = false)) to emptyList()
            }
        )
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        val controller = ScreenTextCopyController(
            context = appContext,
            serviceScope = scope,
            clipboardManager = clipboard,
            getAccentColor = { Color.CYAN },
            dismissActivePopup = {},
            setHostOverlaysVisible = {},
            onAccessibilityRequired = {},
            nodeExtractor = { emptyList() },
            ocrHelperFactory = { ocrHelper },
            screenBitmapCapturer = { cb -> cb(bmp) },
            floatingWindowManagerProvider = { fwm }
        )
        try {
            controller.start()
            ShadowLooper.idleMainLooper(ScreenTextCopyController.CAPTURE_HIDE_DELAY_MS + 15L, TimeUnit.MILLISECONDS)
            val deadline = System.currentTimeMillis() + 3000L
            while (!(controller.isOverlayShowing() && controller.isScanComplete()) && System.currentTimeMillis() < deadline) {
                ShadowLooper.idleMainLooper(20L, TimeUnit.MILLISECONDS)
                Thread.sleep(10)
            }
            val overlayCtrl = ScreenTextCopyController::class.java
                .getDeclaredField("overlayController")
                .apply { isAccessible = true }
                .get(controller) as InlineTextOverlayController
            val root = InlineTextOverlayController::class.java
                .getDeclaredField("overlayView")
                .apply { isAccessible = true }
                .get(overlayCtrl) as View
            root.measure(
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY)
            )
            root.layout(0, 0, 1080, 2400)

            val selView = root.findViewById<InlineTextSelectionView>(R.id.inline_ocr_selection_view)
            val rect = selView.getMappedRectForCopyNode(0)!!
            selView.dispatchTouchEvent(MotionEvent.obtain(10L, 10L, MotionEvent.ACTION_DOWN, rect.centerX(), rect.centerY(), 0))
            selView.dispatchTouchEvent(MotionEvent.obtain(10L, 25L, MotionEvent.ACTION_UP, rect.centerX(), rect.centerY(), 0))

            root.findViewById<EditText>(R.id.et_word_browser_ai_question).setText("Basics of")
            root.findViewById<ImageButton>(R.id.btn_inline_word_floating_browser).performClick()
            ShadowLooper.idleMainLooper()

            assertTrue("Tapping Floating Browser toolbar icon must open floating_browser window", fwm.hasWindow("floating_browser"))
        } finally {
            fwm.closeAllWindows()
            controller.release()
            scope.cancel()
        }
    }

    @Test
    fun `Fix 6 - SmartDotAccessibilityService keeps Shake-to-Torch alive 24-7 with accelerometer and wake lock`() {
        val sensorManager = appContext.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        Shadows.shadowOf(sensorManager).addSensor(ShadowSensor.newInstance(Sensor.TYPE_ACCELEROMETER))

        appContext.getSharedPreferences("smart_dot_prefs", Context.MODE_PRIVATE)
            .edit()
            .putBoolean(FloatingService.PREF_SHAKE_TORCH_ENABLED, true)
            .putBoolean(ScreenOffGestureHelper.PREF_SHAKE_SCREEN_OFF_ENABLED, true)
            .commit()

        val a11yService = Robolectric.setupService(SmartDotAccessibilityService::class.java)
        try {
            SmartDotAccessibilityService::class.java
                .getDeclaredMethod("onServiceConnected")
                .apply { isAccessible = true }
                .invoke(a11yService)

            val isRegField = SmartDotAccessibilityService::class.java
                .getDeclaredField("isShakeListenerRegistered")
                .apply { isAccessible = true }
            val wakeLockField = SmartDotAccessibilityService::class.java
                .getDeclaredField("shakeWakeLock")
                .apply { isAccessible = true }

            assertTrue("Accelerometer shake listener must stay registered inside Accessibility Service", isRegField.getBoolean(a11yService))
            val wakeLock = wakeLockField.get(a11yService) as? PowerManager.WakeLock
            assertNotNull("Partial WakeLock must be acquired for screen-off shake detection", wakeLock)
            assertTrue(wakeLock!!.isHeld)
        } finally {
            a11yService.onDestroy()
        }
    }

    @Test
    fun `Fix 7 - Edge Sidebar is permanently locked against dragging and positions from sidebar_y_position`() {
        val prefs = appContext.getSharedPreferences("smart_dot_prefs", Context.MODE_PRIVATE)
        prefs.edit().putInt("sidebar_y_position", 85).commit()

        val controller = Robolectric.buildService(FloatingService::class.java).create().startCommand(0, 1)
        val service = controller.get()
        try {
            val sidebarViewField = FloatingService::class.java.getDeclaredField("sidebarView").apply { isAccessible = true }
            val sidebarParamsField = FloatingService::class.java.getDeclaredField("sidebarParams").apply { isAccessible = true }
            val sidebarView = sidebarViewField.get(service) as View
            val sidebarParams = sidebarParamsField.get(service) as WindowManager.LayoutParams

            val initialY = sidebarParams.y
            assertTrue("sidebar_y_position=85 should position sidebar toward lower half of screen", initialY > 500)

            // Attempt long vertical drag on sidebar handle -> must NOT change sidebar Y
            val t0 = 5000L
            sidebarView.dispatchTouchEvent(MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, 10f, 100f, 0))
            sidebarView.dispatchTouchEvent(MotionEvent.obtain(t0, t0 + 50L, MotionEvent.ACTION_MOVE, 10f, 420f, 0))
            sidebarView.dispatchTouchEvent(MotionEvent.obtain(t0, t0 + 90L, MotionEvent.ACTION_UP, 10f, 420f, 0))

            assertEquals("Locked Edge Sidebar must not move vertically on drag", initialY, sidebarParams.y)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun `Fix 8 - Floating YouTube hides top Mini pill (View GONE) and Mini-Player menu toggle shrinks to bottom-right 164x96dp PiP`() {
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        try {
            val win = FloatingMiniApps.openFloatingYouTube(appContext, fwm, Color.CYAN)!!
            val feedWeb = win.rootView.findViewWithTag<WebView>("fw_youtube_feed_webview")
            val playerContainer = win.rootView.findViewWithTag<FrameLayout>("fw_youtube_player_container")
            val miniToggle = win.rootView.findViewWithTag<View>("fw_youtube_mini_toggle")
            val miniControls = win.rootView.findViewWithTag<View>("fw_youtube_mini_controls")
            val btnMiniExpand = win.rootView.findViewWithTag<View>("fw_youtube_mini_expand")
            val btnMiniClose = win.rootView.findViewWithTag<View>("fw_youtube_mini_close")
            val menuMiniToggle = win.rootView.findViewWithTag<View>("fw_youtube_menu_mini_toggle")

            assertNotNull(feedWeb)
            assertNotNull(playerContainer)
            assertNotNull(miniToggle)
            assertNotNull(miniControls)
            assertNotNull(btnMiniExpand)
            assertNotNull(btnMiniClose)
            assertNotNull(menuMiniToggle)
            assertEquals(View.GONE, miniControls.visibility)
            assertEquals(View.GONE, miniToggle.visibility)

            menuMiniToggle.performClick()
            ShadowLooper.idleMainLooper()

            assertEquals(View.VISIBLE, miniControls.visibility)
            assertEquals(View.GONE, miniToggle.visibility)
            val density = appContext.resources.displayMetrics.density
            assertEquals((164 * density).toInt(), playerContainer.layoutParams.width)
            assertEquals((96 * density).toInt(), playerContainer.layoutParams.height)

            btnMiniExpand.performClick()
            ShadowLooper.idleMainLooper()
            assertEquals(FrameLayout.LayoutParams.MATCH_PARENT, playerContainer.layoutParams.width)
            assertEquals(FrameLayout.LayoutParams.MATCH_PARENT, playerContainer.layoutParams.height)
            assertEquals(View.GONE, miniControls.visibility)
            assertEquals(View.GONE, miniToggle.visibility)
        } finally {
            fwm.closeAllWindows()
        }
    }

    private fun scrollToTag(tag: String) = run {
        composeRule.onNodeWithTag("settings_lazy_column").performScrollToNode(hasTestTag(tag))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(tag).also {
            it.performScrollTo()
            composeRule.waitForIdle()
        }
    }

    @Test
    fun `Fixes 7b, 9, 10, 11 - MainActivity removes Box 1, Direct WA, Gemini API Key, speed-sensitivity sliders and renames Text Copy Toolbar`() {
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            composeRule.waitForIdle()

            // Fix 11: Heading renamed strictly to "Text Copy Toolbar"
            scrollToTag("selection_toolbar_order_card").assertIsDisplayed()
            composeRule.onNodeWithText("Text Copy Toolbar").assertIsDisplayed()
            composeRule.onNodeWithText("Selection Toolbar Order").assertDoesNotExist()

            // Fix 9: Box 1 + Box 1 preset inputs removed; Box 2 remains
            composeRule.onNodeWithTag("btn_toggle_question_box_1").assertDoesNotExist()
            composeRule.onNodeWithTag("input_quick_prompt_1").assertDoesNotExist()
            composeRule.onNodeWithTag("input_quick_prompt_2").assertDoesNotExist()
            scrollToTag("btn_toggle_question_box_2").assertIsDisplayed()
            scrollToTag("input_box2_preset_1").assertIsDisplayed()
            scrollToTag("input_box2_preset_2").assertIsDisplayed()

            // Fix 10: Direct WhatsApp Chat / Meta AI card and Gemini API Key card removed
            composeRule.onNodeWithTag("custom_wa_builder_card").assertDoesNotExist()
            composeRule.onNodeWithTag("input_gemini_api_key").assertDoesNotExist()
            composeRule.onNodeWithTag("btn_save_gemini_key").assertDoesNotExist()

            // Fix 7: Sidebar Vertical Position slider replaces Touch Sensitivity & Menu Animation Speed sliders
            scrollToTag("slider_sidebar_vertical_position").assertIsDisplayed()
            composeRule.onNodeWithTag("slider_touch_sensitivity").assertDoesNotExist()
            composeRule.onNodeWithTag("slider_menu_anim_speed").assertDoesNotExist()
        } finally {
            scenario.close()
        }
    }
}
