package com.example

import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.webkit.WebSettings
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.example.SelectionToolbarHelper.PresetIconOption
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
class SmartDotTwentyTwoUpgradesTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    private lateinit var appContext: Context

    @Before
    fun setUp() {
        appContext = ApplicationProvider.getApplicationContext()
        appContext.getSharedPreferences(SelectionToolbarHelper.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
    }

    @After
    fun tearDown() {
        appContext.getSharedPreferences(SelectionToolbarHelper.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
    }

    private fun scrollToTag(tag: String) = run {
        composeRule.onNodeWithTag("settings_lazy_column").performScrollToNode(hasTestTag(tag))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag(tag).also {
            it.performScrollTo()
            composeRule.waitForIdle()
        }
    }

    private fun getOverlayRoot(overlayCtrl: InlineTextOverlayController): View {
        return InlineTextOverlayController::class.java
            .getDeclaredField("overlayView")
            .apply { isAccessible = true }
            .get(overlayCtrl) as View
    }

    @Test
    fun `Update 1 - App name is Smart Shortcuts All Features and custom launcher icon resolves`() {
        assertEquals("Smart Shortcuts: All Features", appContext.getString(R.string.app_name))
        assertTrue(appContext.resources.getIdentifier("ic_launcher_core", "drawable", appContext.packageName) != 0)
        assertNotNull(androidx.core.content.ContextCompat.getDrawable(appContext, R.mipmap.ic_launcher))
        assertNotNull(androidx.core.content.ContextCompat.getDrawable(appContext, R.mipmap.ic_launcher_round))
    }

    @Test
    fun `Update 2 - Multi-word tap selection toggles distant words ON and OFF cleanly`() {
        val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val scope = CoroutineScope(Dispatchers.Main + Job())
        val nodes = listOf(
            SmartDotAccessibilityService.ScreenTextNode(1, "Alpha", Rect(40, 120, 180, 170)),
            SmartDotAccessibilityService.ScreenTextNode(2, "Bravo", Rect(220, 120, 360, 170)),
            SmartDotAccessibilityService.ScreenTextNode(3, "Gamma", Rect(400, 480, 560, 530))
        )
        val controller = ScreenTextCopyController(
            context = appContext,
            serviceScope = scope,
            clipboardManager = cm,
            getAccentColor = { Color.CYAN },
            dismissActivePopup = {},
            setHostOverlaysVisible = {},
            onAccessibilityRequired = {},
            nodeExtractor = { nodes }
        )
        try {
            controller.start()
            ShadowLooper.idleMainLooper(200, TimeUnit.MILLISECONDS)

            val overlayCtrl = ScreenTextCopyController::class.java
                .getDeclaredField("overlayController")
                .apply { isAccessible = true }
                .get(controller) as InlineTextOverlayController
            val root = getOverlayRoot(overlayCtrl)
            root.measure(
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY)
            )
            root.layout(0, 0, 1080, 2400)

            val selView = root.findViewById<InlineTextSelectionView>(R.id.inline_ocr_selection_view)

            fun tapAt(x: Float, y: Float) {
                val now = android.os.SystemClock.uptimeMillis()
                selView.onTouchEvent(MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, x, y, 0))
                selView.onTouchEvent(MotionEvent.obtain(now, now + 35L, MotionEvent.ACTION_UP, x, y, 0))
                ShadowLooper.idleMainLooper()
            }

            // Tap "Alpha" -> selected
            tapAt(110f, 145f)
            assertEquals("Alpha", selView.getCombinedSelectedText())

            // Tap distant word "Gamma" -> keeps Alpha AND adds Gamma
            tapAt(480f, 505f)
            assertEquals("Alpha Gamma", selView.getCombinedSelectedText())
            assertEquals(2, selView.getSelectedWordNodes().size)

            // Tap "Bravo" -> inserts in reading order
            tapAt(290f, 145f)
            assertEquals("Alpha Bravo Gamma", selView.getCombinedSelectedText())

            // Tap "Alpha" again -> toggles Alpha OFF while keeping Bravo & Gamma selected
            tapAt(110f, 145f)
            assertEquals("Bravo Gamma", selView.getCombinedSelectedText())
            assertEquals(2, selView.getSelectedWordNodes().size)
        } finally {
            controller.release()
            scope.cancel()
        }
    }

    @Test
    fun `Update 3 - Screen Text Copy Floating Browser button opens original Floating Browser instead of Google AI Mode`() {
        val serviceController = Robolectric.buildService(FloatingService::class.java).create()
        val service = serviceController.get()
        try {
            val fwmMethod = FloatingService::class.java.getDeclaredMethod("getOrCreateFloatingWindowManager").apply {
                isAccessible = true
            }
            val fwm = fwmMethod.invoke(service) as FloatingWindowManager
            val stcMethod = FloatingService::class.java.getDeclaredMethod("getOrCreateScreenTextCopyController").apply {
                isAccessible = true
            }
            val stc = stcMethod.invoke(service) as ScreenTextCopyController

            val openAiMethod = ScreenTextCopyController::class.java.getDeclaredMethod(
                "openAiInFloatingBrowser",
                String::class.java,
                String::class.java,
                String::class.java,
                android.graphics.Bitmap::class.java
            ).apply { isAccessible = true }

            openAiMethod.invoke(stc, "floating_browser", "android compose", "", null)
            ShadowLooper.idleMainLooper()

            val win = fwm.getWindow("floating_browser")
            assertNotNull(win)
            val etUrl = win!!.rootView.findViewWithTag<TextView>("fw_browser_url_input")
            assertNotNull(etUrl)
            val loadedUrl = etUrl.text.toString()
            assertTrue("Expected regular Google search URL, got $loadedUrl", loadedUrl.contains("google.com/search?q="))
            assertFalse("Floating Browser must NOT route to Google AI Mode (udm=50)", loadedUrl.contains("udm=50"))
            fwm.closeAllWindows()
        } finally {
            serviceController.destroy()
        }
    }

    @Test
    fun `Update 4 - Floating YouTube hides Mini button and swiping down to mini-player keeps WebView active without pause`() {
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        try {
            val win = FloatingMiniApps.openFloatingYouTube(appContext, fwm, Color.CYAN)!!
            val miniToggle = win.rootView.findViewWithTag<View>("fw_youtube_mini_toggle")
            val playerContainer = win.rootView.findViewWithTag<FrameLayout>("fw_youtube_player_container")
            val miniControls = win.rootView.findViewWithTag<View>("fw_youtube_mini_controls")
            val webView = win.rootView.findViewWithTag<WebView>("fw_youtube_webview")
            val feedWeb = win.rootView.findViewWithTag<WebView>("fw_youtube_feed_webview")

            assertEquals(View.GONE, miniToggle.visibility)
            playerContainer.layout(0, 0, 800, 1200)

            // Swipe downward on playerContainer to enter mini-player
            val t0 = android.os.SystemClock.uptimeMillis()
            val down = MotionEvent.obtain(t0, t0, MotionEvent.ACTION_DOWN, 400f, 200f, 0)
            val move = MotionEvent.obtain(t0, t0 + 40L, MotionEvent.ACTION_MOVE, 400f, 450f, 0)
            playerContainer.onInterceptTouchEvent(down)
            assertTrue(playerContainer.onInterceptTouchEvent(move))
            ShadowLooper.idleMainLooper()

            assertEquals(View.VISIBLE, miniControls.visibility)
            assertEquals(View.GONE, miniToggle.visibility)
            assertEquals(View.VISIBLE, webView.visibility)
            assertEquals(View.VISIBLE, feedWeb.visibility)
            assertTrue(FloatingMiniApps.YOUTUBE_PLAYBACK_KEEPALIVE_JS.contains("__smartDotYtShouldKeepPlaying"))
            assertTrue(FloatingMiniApps.YOUTUBE_PRESERVE_MINI_PLAYBACK_JS.contains("v.play()"))
        } finally {
            fwm.closeAllWindows()
        }
    }

    @Test
    fun `Update 5 - Question Box 3rd preset sits left of button 1, is customizable in MainActivity, and fires custom prompt`() {
        // 1. Verify layout placement immediately left of btn_word_browser_preset_1 & btn_cutout_browser_preset_1
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        var capturedQuestion: String? = null
        val nodes = listOf(
            SmartDotAccessibilityService.ScreenTextNode(1, "Quantum", Rect(100, 300, 260, 360))
        )
        val controller = InlineTextOverlayController(appContext, wm)
        try {
            // Custom preset 3 via SharedPreferences
            val prefs = appContext.getSharedPreferences(SelectionToolbarHelper.PREFS_NAME, Context.MODE_PRIVATE)
            SelectionToolbarHelper.saveBox2Preset3Text(prefs, "Summarize bullet points:")
            SelectionToolbarHelper.saveBox2Preset3Icon(prefs, PresetIconOption.SUMMARY)

            controller.showCopyOverlay(
                nodes = nodes,
                accentColor = Color.CYAN,
                onCopyClicked = {},
                onRescanRequested = {},
                onDismiss = {},
                toolbarOrder = SelectionToolbarHelper.DEFAULT_ORDER,
                onWordBrowserAiClicked = { _, q -> capturedQuestion = q }
            )
            val root = getOverlayRoot(controller)
            val wordRow = root.findViewById<LinearLayout>(R.id.inline_word_browser_ai_row)
            val cutoutRow = root.findViewById<LinearLayout>(R.id.inline_cutout_browser_ai_row)

            val wordIdx3 = wordRow.indexOfChild(root.findViewById<ImageButton>(R.id.btn_word_browser_preset_3))
            val wordIdx1 = wordRow.indexOfChild(root.findViewById<ImageButton>(R.id.btn_word_browser_preset_1))
            val cutoutIdx3 = cutoutRow.indexOfChild(root.findViewById<ImageButton>(R.id.btn_cutout_browser_preset_3))
            val cutoutIdx1 = cutoutRow.indexOfChild(root.findViewById<ImageButton>(R.id.btn_cutout_browser_preset_1))

            assertTrue(wordIdx3 >= 0 && wordIdx1 == wordIdx3 + 1)
            assertTrue(cutoutIdx3 >= 0 && cutoutIdx1 == cutoutIdx3 + 1)

            root.measure(
                View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY)
            )
            root.layout(0, 0, 1080, 2400)

            val selView = root.findViewById<InlineTextSelectionView>(R.id.inline_ocr_selection_view)
            val now = android.os.SystemClock.uptimeMillis()
            selView.onTouchEvent(MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, 180f, 330f, 0))
            selView.onTouchEvent(MotionEvent.obtain(now, now + 30L, MotionEvent.ACTION_UP, 180f, 330f, 0))
            ShadowLooper.idleMainLooper()

            root.findViewById<ImageButton>(R.id.btn_word_browser_preset_3).performClick()
            assertEquals("Summarize bullet points:", capturedQuestion)
        } finally {
            controller.dismiss()
        }

        // 2. Verify MainActivity Settings UI exposes Box 2 Button 3 editor and persists icon + text
        val scenario = ActivityScenario.launch(MainActivity::class.java)
        try {
            composeRule.waitForIdle()
            scrollToTag("input_box2_preset_3").assertIsDisplayed()
            scrollToTag("input_box2_preset_3").performTextReplacement("Give examples:")
            scrollToTag("btn_preset_icon_box2_3_sparkle").performClick()
            scrollToTag("btn_save_quick_prompts").performClick()
            composeRule.waitForIdle()

            assertEquals("Give examples:", SelectionToolbarHelper.getBox2Preset3Text(appContext))
            assertEquals(PresetIconOption.SPARKLE, SelectionToolbarHelper.getBox2Preset3Icon(appContext))
        } finally {
            scenario.close()
        }
    }

    @Test
    fun `Update 6 - Incognito Mode persists across Floating Browser and Google AI Mode closes and blocks history saving`() {
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        try {
            assertFalse(FloatingMiniApps.isBrowserIncognitoEnabled(appContext))

            val browserWin1 = FloatingMiniApps.openFloatingBrowser(
                context = appContext,
                manager = fwm,
                accentColor = Color.CYAN,
                initialUrl = "https://example.org",
                stackNewInstance = true
            )!!
            val incToggle = browserWin1.rootView.findViewWithTag<TextView>("fw_browser_incognito_toggle")
            assertNotNull(incToggle)
            assertTrue(incToggle.text.toString().contains("OFF"))

            // Turn Incognito ON
            incToggle.performClick()
            ShadowLooper.idleMainLooper()
            assertTrue(FloatingMiniApps.isBrowserIncognitoEnabled(appContext))
            assertTrue(incToggle.text.toString().contains("ON"))

            val wv1 = findFirstWebView(browserWin1.rootView)!!
            assertEquals(WebSettings.LOAD_NO_CACHE, wv1.settings.cacheMode)
            @Suppress("DEPRECATION")
            assertFalse(wv1.settings.saveFormData)

            // Close window and open Floating Google AI Mode (also stacks in FloatingBrowser)
            FloatingMiniApps.clearBrowserHistory(appContext)
            fwm.closeAllWindows()

            val aiWin = FloatingMiniApps.openGoogleAiModeInBrowser(
                context = appContext,
                manager = fwm,
                accentColor = Color.CYAN,
                query = "secret query",
                stackNewInstance = true
            )!!
            val aiIncToggle = aiWin.rootView.findViewWithTag<TextView>("fw_browser_incognito_toggle")
            assertTrue("Persisted Incognito must stay ON after reopen", aiIncToggle.text.toString().contains("ON"))
            val aiWv = findFirstWebView(aiWin.rootView)!!
            assertEquals(WebSettings.LOAD_NO_CACHE, aiWv.settings.cacheMode)
            @Suppress("DEPRECATION")
            assertFalse(aiWv.settings.saveFormData)

            // No history entries recorded while Incognito is ON
            FloatingMiniApps.addBrowserHistory(appContext, "Secret AI", "https://www.google.com/search?udm=50&q=secret")
            assertTrue(FloatingMiniApps.getBrowserHistory(appContext).isEmpty())

            // Also verify openFloatingAiWebWindow("google_ai_mode") syncs persistent Incognito state
            val aiDirectWin = FloatingMiniApps.openFloatingAiWebWindow(
                context = appContext,
                manager = fwm,
                accentColor = Color.CYAN,
                aiModeId = "google_ai_mode",
                stackNewInstance = true
            )!!
            val directToggle = aiDirectWin.rootView.findViewWithTag<TextView>("fw_ai_incognito_toggle_google_ai_mode")
            assertTrue(directToggle.text.toString().contains("ON"))
        } finally {
            fwm.closeAllWindows()
        }
    }

    private fun findFirstWebView(view: View): WebView? {
        if (view is WebView) return view
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) {
                findFirstWebView(view.getChildAt(i))?.let { return it }
            }
        }
        return null
    }
}
