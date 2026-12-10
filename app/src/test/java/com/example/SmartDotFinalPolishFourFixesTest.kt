package com.example

import android.app.Application
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.os.PersistableBundle
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.webkit.WebView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.database.ClipEntry
import com.example.database.SmartDotDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSettings
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w1080dp-h2400dp-mdpi")
class SmartDotFinalPolishFourFixesTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private lateinit var appContext: Application

    @Before
    fun setUp() {
        appContext = ApplicationProvider.getApplicationContext()
        ShadowSettings.setCanDrawOverlays(true)
        ClipboardSyncHelper.resetForTest()
        SmartDotAccessibilityService.setInstanceForTest(null)
        SmartDotAccessibilityService.setUserPaused(appContext, false)
    }

    @After
    fun tearDown() {
        ClipboardSyncHelper.resetForTest()
        SmartDotAccessibilityService.setInstanceForTest(null)
    }

    @Test
    fun `Fix 1 - Floating windows pre-set #161822, WHITE WebView background, hardware layer, and zero FLAG_DIM_BEHIND`() {
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        val expectedDark = Color.parseColor("#161822")
        val scope = CoroutineScope(Dispatchers.Main + Job())

        try {
            val browserWin = FloatingMiniApps.openFloatingBrowser(
                context = appContext,
                manager = fwm,
                accentColor = Color.CYAN,
                initialUrl = "https://www.google.com/search?udm=50"
            )!!
            assertEquals(View.LAYER_TYPE_HARDWARE, browserWin.rootView.layerType)
            assertEquals(View.LAYER_TYPE_HARDWARE, browserWin.contentHost.layerType)
            assertEquals(expectedDark, (browserWin.rootView.background as GradientDrawable).color!!.defaultColor)
            assertEquals(expectedDark, (browserWin.contentHost.background as ColorDrawable).color)
            assertEquals(0, browserWin.layoutParams.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND)

            val browserWv = findFirstWebView(browserWin.contentHost)!!
            assertEquals(Color.WHITE, ((browserWv.parent as View).background as ColorDrawable).color)
            assertEquals(View.LAYER_TYPE_HARDWARE, (browserWv.parent as View).layerType)
            assertEquals(View.LAYER_TYPE_HARDWARE, browserWv.layerType)

            val aiWin = FloatingMiniApps.openFloatingAiWebWindow(
                context = appContext,
                manager = fwm,
                accentColor = Color.CYAN,
                aiModeId = "google_ai_mode"
            )!!
            val aiWv = findFirstWebView(aiWin.contentHost)!!
            assertEquals(expectedDark, (aiWin.contentHost.background as ColorDrawable).color)
            assertEquals(View.LAYER_TYPE_HARDWARE, aiWv.layerType)
            assertEquals(0, aiWin.layoutParams.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND)

            val notesWin = FloatingMiniApps.openFloatingNotes(appContext, fwm, scope, Color.CYAN)!!
            assertEquals(View.LAYER_TYPE_HARDWARE, notesWin.rootView.layerType)
            assertEquals(expectedDark, (notesWin.contentHost.background as ColorDrawable).color)
            assertEquals(0, notesWin.layoutParams.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND)

            val galleryWin = FloatingGalleryMusicHelper.openFloatingPhotosVideosGallery(
                context = appContext,
                manager = fwm,
                accentColor = Color.CYAN
            )!!
            assertEquals(View.LAYER_TYPE_HARDWARE, galleryWin.rootView.layerType)
            assertEquals(expectedDark, (galleryWin.rootView.background as GradientDrawable).color!!.defaultColor)
            assertEquals(0, galleryWin.layoutParams.flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        } finally {
            fwm.closeAllWindows()
            scope.cancel()
        }
    }

    @Test
    fun `Fix 2 - Strict underscore word split, 0dp tap tolerance, 3dp stroke, and straight crisp rectangular highlights`() {
        // 1) Underscore splitting in both OCR and Accessibility while preserving currency, Devanagari, and percentages
        val ocrTokens = ScreenOcrHelper.coalesceLineElementsToTokens(
            lineText = "pk_mohit ₹850 नमस्ते 50%",
            lineBox = Rect(20, 40, 620, 90),
            elementPairs = listOf(
                "pk" to Rect(20, 40, 70, 90),
                "_" to Rect(70, 75, 85, 90),
                "mohit" to Rect(85, 40, 190, 90),
                "₹850" to Rect(220, 40, 320, 90),
                "नमस्ते" to Rect(350, 40, 490, 90),
                "50%" to Rect(520, 40, 600, 90)
            )
        )
        assertEquals(listOf("pk", "mohit", "₹850", "नमस्ते", "50%"), ocrTokens.map { it.text })
        assertTrue(ocrTokens[0].rect.right <= ocrTokens[1].rect.left)

        val a11yWords = SmartDotAccessibilityService.splitNodesIntoWordNodes(
            listOf(SmartDotAccessibilityService.ScreenTextNode(0, "pk_mohit ₹850", Rect(20, 100, 380, 150))),
            density = 1f
        )
        assertEquals(listOf("pk", "mohit", "₹850"), a11yWords.map { it.text })
        assertTrue(a11yWords[0].boundsInScreen.right <= a11yWords[1].boundsInScreen.left)

        // 2) Strict tap & drag hit-testing with zero edge tolerance + 3dp stroke + straight tight highlight rect
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val controller = InlineTextOverlayController(appContext, wm)
        val density = appContext.resources.displayMetrics.density

        val nodes = listOf(
            SmartDotAccessibilityService.ScreenTextNode(0, "pk", Rect(100, 200, 160, 250)),
            SmartDotAccessibilityService.ScreenTextNode(1, "mohit", Rect(170, 200, 300, 250))
        )
        controller.showCopyOverlay(
            nodes = nodes,
            accentColor = Color.parseColor("#00E5FF"),
            onCopyClicked = {},
            onRescanRequested = {},
            onDismiss = {}
        )

        val root = InlineTextOverlayController::class.java
            .getDeclaredField("overlayView")
            .apply { isAccessible = true }
            .get(controller) as View
        root.measure(
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY)
        )
        root.layout(0, 0, 1080, 2400)

        val selView = root.findViewById<InlineTextSelectionView>(R.id.inline_ocr_selection_view)
        assertEquals(3f * density, selView.getHighlighterStrokeWidthPx(), 0.01f)

        // Tapping empty space 4px left of "pk" (zero tolerance) must select NOTHING
        val pkRect = selView.getMappedRectForCopyNode(0)!!
        tapView(selView, pkRect.left - 4f, pkRect.centerY())
        assertTrue("Tap outside word bounds must NOT snap to nearby word", selView.getSelectedCopyNodes().isEmpty())

        // Tapping inside "pk" selects ONLY "pk" with 0dp X spillover and 1dp Y clearance
        tapView(selView, pkRect.centerX(), pkRect.centerY())
        assertEquals(listOf("pk"), selView.getSelectedCopyNodes().map { it.text })
        val hl = selView.getHighlightDrawRect(0)!!
        assertEquals(pkRect.left, hl.left, 0.01f)
        assertEquals(pkRect.right, hl.right, 0.01f)
        assertEquals(pkRect.top - 1f * density, hl.top, 0.01f)
        assertEquals(pkRect.bottom + 1f * density, hl.bottom, 0.01f)

        controller.dismiss()
    }

    @Test
    fun `Fix 3 - Minimalist SmartDotScreen renders key cards, test tags, and question box toggles cleanly`() {
        composeRule.onNodeWithTag("settings_lazy_column").assertIsDisplayed()
        composeRule.onNodeWithText("System Requirements").assertIsDisplayed()
        composeRule.scrollSettingsToTag("switch_floating_dot").assertIsDisplayed()
        composeRule.scrollSettingsToTag("switch_edge_sidebar").assertIsDisplayed()
        composeRule.scrollSettingsToTag("selection_toolbar_order_card").assertIsDisplayed()

        val prefs = composeRule.activity.getSharedPreferences(SelectionToolbarHelper.PREFS_NAME, Context.MODE_PRIVATE)
        composeRule.onNodeWithTag("btn_toggle_question_box_1").assertDoesNotExist()
        assertTrue(SelectionToolbarHelper.isShowQuestionBox2Enabled(prefs))
        composeRule.scrollSettingsToTag("btn_toggle_question_box_2").performClick()
        composeRule.waitForIdle()
        assertFalse(SelectionToolbarHelper.isShowQuestionBox2Enabled(prefs))
    }

    @Test
    fun `Fix 4 - Global auto-save clipboard sync, deduplication, and 1-tap Paste shortcut work end-to-end`() {
        // 1) Catalog check: Paste exists cleanly without displacing screen_translate below screen_copy
        val pasteAction = ACTION_LIST.firstOrNull { it.id == "paste" }
        assertNotNull("paste action must exist in ACTION_LIST", pasteAction)
        assertEquals("Paste", pasteAction!!.name)
        assertEquals("Paste", resolveShortcutShortLabel("paste"))
        val copyIdx = ACTION_LIST.indexOfFirst { it.id == "screen_copy" }
        val translateIdx = ACTION_LIST.indexOfFirst { it.id == "screen_translate" }
        assertEquals(copyIdx + 1, translateIdx)

        // 2) Global clipboard capture & deduplication into Room
        val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val db = SmartDotDatabase.getDatabase(appContext)
        val dao = db.smartDotDao()
        runBlocking {
            dao.clearAllClips()
        }

        val scope = CoroutineScope(Dispatchers.Main + Job())
        try {
            val clip1 = ClipData(
                ClipDescription("text", arrayOf(ClipDescription.MIMETYPE_TEXT_PLAIN)).apply {
                    setTimestampCompatible(this, 10001L)
                },
                ClipData.Item("Copied From WhatsApp")
            )
            clipboard.setPrimaryClip(clip1)

            assertTrue(ClipboardSyncHelper.captureIfNew(appContext, clipboard, scope, requireTimestampChange = false))
            waitForLatestClip(dao, "Copied From WhatsApp")

            // Calling again with same timestamp or text deduplicates cleanly
            assertFalse(ClipboardSyncHelper.captureIfNew(appContext, clipboard, scope, requireTimestampChange = true))
            assertEquals(1, runBlocking { dao.getAllClipsFlow().first() }.size)

            // Echo suppression skips copy owned by ScreenTextCopyController
            ShadowLooper.idleMainLooper(50L, TimeUnit.MILLISECONDS)
            val clipEcho = ClipData(
                ClipDescription("text", arrayOf(ClipDescription.MIMETYPE_TEXT_PLAIN)).apply {
                    setTimestampCompatible(this, 10002L)
                },
                ClipData.Item("Internal Echo")
            )
            clipboard.setPrimaryClip(clipEcho)
            assertFalse(
                ClipboardSyncHelper.captureIfNew(
                    context = appContext,
                    clipboardManager = clipboard,
                    scope = scope,
                    requireTimestampChange = false,
                    shouldSkipEcho = { it == "Internal Echo" }
                )
            )
            assertEquals(1, runBlocking { dao.getAllClipsFlow().first() }.size)

            // 3) AccessibilityService avoids background clipboard reads on AccessibilityEvents (no Android 12+ toast),
            //    while performPasteAction dispatches ACTION_PASTE cleanly
            val a11yCtrl = Robolectric.buildService(SmartDotAccessibilityService::class.java).create()
            val a11ySvc = a11yCtrl.get()
            try {
                SmartDotAccessibilityService.setInstanceForTest(a11ySvc)

                ShadowLooper.idleMainLooper(50L, TimeUnit.MILLISECONDS)
                val clip3 = ClipData(
                    ClipDescription("text", arrayOf(ClipDescription.MIMETYPE_TEXT_PLAIN)).apply {
                        setTimestampCompatible(this, 10003L)
                    },
                    ClipData.Item("OTP 948201")
                )
                clipboard.setPrimaryClip(clip3)
                val ev = AccessibilityEvent.obtain(AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED)
                a11ySvc.onAccessibilityEvent(ev)
                @Suppress("DEPRECATION")
                ev.recycle()
                ShadowLooper.idleMainLooper(50L, TimeUnit.MILLISECONDS)
                assertFalse(
                    "AccessibilityEvent must NOT auto-read clipboard on Android 12+",
                    runBlocking { dao.getAllClipsFlow().first() }.any { it.text == "OTP 948201" }
                )

                val editableNode = AccessibilityNodeInfo.obtain().apply {
                    isEditable = true
                    isFocused = true
                    isEnabled = true
                }
                val rootNode = AccessibilityNodeInfo.obtain().apply {
                    isVisibleToUser = true
                }
                var pasteActionCount = 0
                Shadows.shadowOf(editableNode).setOnPerformActionListener { action, _ ->
                    if (action == AccessibilityNodeInfo.ACTION_PASTE) {
                        pasteActionCount++
                        true
                    } else {
                        action == AccessibilityNodeInfo.ACTION_FOCUS
                    }
                }
                Shadows.shadowOf(rootNode).addChild(editableNode)
                a11ySvc.activeRootTestHook = rootNode

                // Direct AccessibilityService paste returns true and dispatches ACTION_PASTE
                assertTrue("performPasteAction() must return true", a11ySvc.performPasteAction())
                assertEquals(1, pasteActionCount)

                // FloatingService resolves ic_shortcut_paste & executes "paste" -> ACTION_PASTE on focused node
                val fsCtrl = Robolectric.buildService(FloatingService::class.java).create()
                val fs = fsCtrl.get()
                try {
                    val getActionIcon = FloatingService::class.java
                        .getDeclaredMethod("getActionIcon", String::class.java)
                        .apply { isAccessible = true }
                    assertEquals(R.drawable.ic_shortcut_paste, getActionIcon.invoke(fs, "paste"))

                    val executeAction = FloatingService::class.java
                        .getDeclaredMethod("executeAction", String::class.java)
                        .apply { isAccessible = true }
                    executeAction.invoke(fs, "paste")
                    ShadowLooper.idleMainLooper(120L, TimeUnit.MILLISECONDS)

                    assertEquals(
                        "FloatingService 'paste' action must dispatch AccessibilityNodeInfo.ACTION_PASTE",
                        2,
                        pasteActionCount
                    )
                } finally {
                    fsCtrl.destroy()
                }
            } finally {
                a11yCtrl.destroy()
            }
        } finally {
            scope.cancel()
        }
    }

    private fun tapView(view: View, x: Float, y: Float) {
        val down = MotionEvent.obtain(10L, 10L, MotionEvent.ACTION_DOWN, x, y, 0)
        val up = MotionEvent.obtain(10L, 25L, MotionEvent.ACTION_UP, x, y, 0)
        view.dispatchTouchEvent(down)
        view.dispatchTouchEvent(up)
        down.recycle()
        up.recycle()
    }

    private fun findFirstWebView(root: View): WebView? {
        if (root is WebView) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                findFirstWebView(root.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    private fun setTimestampCompatible(desc: ClipDescription, ts: Long) {
        runCatching {
            val extras = desc.extras ?: PersistableBundle()
            // Robolectric reads timestamp via setTimestamp / reflection or hidden field if present; try reflection cleanly
            val setter = ClipDescription::class.java.methods.firstOrNull {
                it.name == "setTimestamp" && it.parameterTypes.size == 1
            }
            if (setter != null) {
                setter.invoke(desc, ts)
            } else {
                val f = ClipDescription::class.java.getDeclaredField("mTimeStamp").apply { isAccessible = true }
                f.setLong(desc, ts)
            }
            desc.extras = extras
        }
    }

    private fun waitForLatestClip(dao: com.example.database.SmartDotDao, expectedText: String) {
        val deadline = System.currentTimeMillis() + 3000L
        var latest: ClipEntry? = null
        while (System.currentTimeMillis() < deadline) {
            ShadowLooper.idleMainLooper(20L, TimeUnit.MILLISECONDS)
            latest = runBlocking { dao.getLatestClip() }
            if (latest?.text == expectedText) return
            Thread.sleep(15L)
        }
        assertEquals(expectedText, latest?.text)
    }
}
