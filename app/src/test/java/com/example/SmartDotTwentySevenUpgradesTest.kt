package com.example

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import android.view.WindowManager
import android.widget.ImageButton
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import org.robolectric.shadows.ShadowSettings
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xhdpi")
class SmartDotTwentySevenUpgradesTest {

    private lateinit var appContext: Application

    @Before
    fun setUp() {
        appContext = ApplicationProvider.getApplicationContext()
        ShadowSettings.setCanDrawOverlays(true)
        appContext.getSharedPreferences(SelectionToolbarHelper.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
    }

    @Test
    fun `Upgrade 1 - resolveTargetLanguage detects Devanagari vs English and Other languages accurately`() {
        assertEquals("en", ScreenTranslateHelper.resolveTargetLanguage("नमस्ते दुनिया"))
        assertEquals("en", ScreenTranslateHelper.resolveTargetLanguage("यह SmartDot ऐप है"))
        assertEquals("hi", ScreenTranslateHelper.resolveTargetLanguage("Hello World"))
        assertEquals("hi", ScreenTranslateHelper.resolveTargetLanguage("Bonjour le monde"))
        assertEquals("hi", ScreenTranslateHelper.resolveTargetLanguage("こんにちは"))
        assertEquals("hi", ScreenTranslateHelper.resolveTargetLanguage("12345"))

        val hindiUrl = SelectionToolbarHelper.buildGoogleTranslateTextUrl("नमस्ते भारत")
        assertTrue(hindiUrl.contains("tl=en"))

        val englishUrl = SelectionToolbarHelper.buildGoogleTranslateTextUrl("Good morning")
        assertTrue(englishUrl.contains("tl=hi"))
    }

    @Test
    fun `Upgrade 1 - Online-only text and batch line translation use Devanagari vs other rule in single call`() {
        val seenCalls = mutableListOf<Pair<String, String>>()
        val helper = ScreenTranslateHelper(
            translatorFactory = { _, _ ->
                throw AssertionError("ML Kit offline Translation.getClient must never be invoked")
            },
            onlineTranslateFn = { targetCode, text ->
                seenCalls.add(targetCode to text)
                when {
                    text.contains("\n") && targetCode == "hi" ->
                        "पहली पंक्ति\nदूसरी पंक्ति" to "en"
                    targetCode == "en" -> "Hello India" to "hi"
                    else -> "सुप्रभात" to "en"
                }
            }
        )
        runBlocking {
            val hiRes = helper.translateOnlineOnly("नमस्ते भारत")!!
            assertEquals("en", hiRes.targetLanguageTag)
            assertEquals("Hello India", hiRes.translatedText)

            val enRes = helper.translateOnlineOnly("Good morning")!!
            assertEquals("hi", enRes.targetLanguageTag)
            assertEquals("सुप्रभात", enRes.translatedText)

            val batchNodes = listOf(
                SmartDotAccessibilityService.ScreenTextNode(0, "First line", Rect(10, 10, 180, 40)),
                SmartDotAccessibilityService.ScreenTextNode(1, "Second line", Rect(10, 50, 190, 80))
            )
            val batchOut = helper.translateLinesBatchOnlineOnly(batchNodes)
            assertEquals(2, batchOut.size)
            assertEquals("पहली पंक्ति", batchOut[0].result.translatedText)
            assertEquals("दूसरी पंक्ति", batchOut[1].result.translatedText)
            assertEquals(Rect(10, 10, 180, 40), batchOut[0].node.boundsInScreen)
            assertEquals(Rect(10, 50, 190, 80), batchOut[1].node.boundsInScreen)
        }
        assertEquals(3, seenCalls.size)
        assertEquals("hi" to "First line\nSecond line", seenCalls[2])
        helper.close()
    }

    @Test
    fun `Upgrade 1 - Selected text Google Translate opens pure MiniTextTranslatePopupOverlay without Listen and with Copy outside box`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        val screenBmp = Bitmap.createBitmap(400, 800, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
        }

        val controller = ScreenTextCopyController(
            context = appContext,
            serviceScope = scope,
            clipboardManager = clipboard,
            getAccentColor = { Color.CYAN },
            dismissActivePopup = {},
            setHostOverlaysVisible = {},
            onAccessibilityRequired = {},
            translateHelperFactory = {
                ScreenTranslateHelper(
                    translatorFactory = { _, _ ->
                        throw AssertionError("ML Kit offline Translation.getClient must never be invoked")
                    },
                    onlineTranslateFn = { targetCode, _ ->
                        if (targetCode == "en") ("Hello India" to "hi") else ("सुप्रभात" to "en")
                    }
                )
            },
            screenBitmapCapturer = { cb -> cb(screenBmp) },
            floatingWindowManagerProvider = { fwm }
        )

        try {
            val launchTextMethod = ScreenTextCopyController::class.java.getDeclaredMethod(
                "launchFloatingGoogleTranslateText",
                String::class.java
            ).apply { isAccessible = true }

            launchTextMethod.invoke(controller, "Good morning")

            assertEquals(0, fwm.getOpenWindowIds().size)
            assertTrue(controller.isMiniTextTranslateShowing())
            val popup = controller.getMiniTextTranslateOverlay()!!
            val deadline = System.currentTimeMillis() + 3000L
            while (popup.getTranslatedText().isBlank() && System.currentTimeMillis() < deadline) {
                ShadowLooper.idleMainLooper(20L, TimeUnit.MILLISECONDS)
                Thread.sleep(10)
            }

            assertEquals("hi", popup.getTargetLanguageCode())
            assertEquals("सुप्रभात", popup.getTranslatedText())

            val root = popup.getOverlayRootView()!!
            val card = popup.getCardContainerView()!!
            val tvResult = root.findViewById<TextView>(R.id.tv_mini_translate_result)
            assertEquals("सुप्रभात", tvResult.text.toString())
            assertTrue("Translated text must be inside card", tvResult.parent === card)

            // Listen button is completely removed
            assertEquals(0, appContext.resources.getIdentifier("btn_mini_translate_listen", "id", appContext.packageName))
            assertNull(root.findViewWithTag<View>("mini_translate_listen"))

            // Copy button is cleanly inline inside the compact popup card alongside Close X
            val copyBtn = root.findViewById<ImageButton>(R.id.btn_mini_translate_copy)
            assertNotNull(copyBtn)
            assertNotNull("Copy button must live inside card", card.findViewById<View>(R.id.btn_mini_translate_copy))
            assertEquals(android.view.ViewGroup.LayoutParams.WRAP_CONTENT, card.layoutParams.width)
            copyBtn.performClick()
            assertEquals("सुप्रभात", clipboard.primaryClip?.getItemAt(0)?.text?.toString())

            val closeBtn = root.findViewById<ImageButton>(R.id.btn_mini_translate_close)
            assertTrue("Close X button stays inside card", closeBtn.parent === card)
            closeBtn.performClick()
            assertFalse(controller.isMiniTextTranslateShowing())

            // Also verify Hindi -> English auto-detection in popup
            launchTextMethod.invoke(controller, "नमस्ते भारत")
            assertTrue(controller.isMiniTextTranslateShowing())
            val hiDeadline = System.currentTimeMillis() + 3000L
            while (popup.getTranslatedText().isBlank() && System.currentTimeMillis() < hiDeadline) {
                ShadowLooper.idleMainLooper(20L, TimeUnit.MILLISECONDS)
                Thread.sleep(10)
            }
            assertEquals("en", popup.getTargetLanguageCode())
            assertEquals("Hello India", popup.getTranslatedText())
            popup.getOverlayRootView()!!.findViewById<ImageButton>(R.id.btn_mini_translate_close).performClick()
            assertFalse(controller.isMiniTextTranslateShowing())
        } finally {
            fwm.closeAllWindows()
            controller.release()
            scope.cancel()
        }
    }

    @Test
    fun `Upgrade 2 - Cropped region Translate opens instant in-place overlay without Listen and with Copy outside box`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        val screenBmp = Bitmap.createBitmap(400, 800, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
        }
        var onlineCallCount = 0

        val controller = ScreenTextCopyController(
            context = appContext,
            serviceScope = scope,
            clipboardManager = clipboard,
            getAccentColor = { Color.CYAN },
            dismissActivePopup = {},
            setHostOverlaysVisible = {},
            onAccessibilityRequired = {},
            ocrHelperFactory = {
                ScreenOcrHelper(
                    customOcrRunner = { bmp ->
                        Pair(
                            listOf(
                                ScreenOcrHelper.OcrRawItem(
                                    text = "Welcome Home",
                                    rect = Rect(12, 16, (bmp.width - 12).coerceAtLeast(40), 48),
                                    isLine = true
                                )
                            ),
                            emptyList()
                        )
                    }
                )
            },
            translateHelperFactory = {
                ScreenTranslateHelper(
                    translatorFactory = { _, _ ->
                        throw AssertionError("ML Kit offline Translation.getClient must never be invoked")
                    },
                    onlineTranslateFn = { targetCode, _ ->
                        onlineCallCount++
                        assertEquals("hi", targetCode)
                        "घर में स्वागत है" to "en"
                    }
                )
            },
            screenBitmapCapturer = { cb -> cb(screenBmp) },
            floatingWindowManagerProvider = { fwm }
        )

        try {
            controller.scanAndShowOverlay()
            val showDeadline = System.currentTimeMillis() + 3000L
            while (!controller.isOverlayShowing() && System.currentTimeMillis() < showDeadline) {
                ShadowLooper.idleMainLooper(20L, TimeUnit.MILLISECONDS)
                Thread.sleep(10)
            }
            assertTrue(controller.isOverlayShowing())

            // Simulate drawing/selecting a cutout region and tapping the Translate toolbar icon
            val cutoutAction = ScreenTextCopyController::class.java.getDeclaredMethod(
                "launchFloatingGoogleTranslateCutout",
                RectF::class.java,
                List::class.java,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType
            ).apply { isAccessible = true }

            cutoutAction.invoke(
                controller,
                RectF(20f, 40f, 340f, 240f),
                emptyList<SmartDotAccessibilityService.ScreenTextNode>(),
                400,
                800
            )

            // Must open zero WebView/FloatingBrowser windows (no lens.google.com redirect)
            assertEquals(0, fwm.getOpenWindowIds().size)
            assertTrue(controller.isImageRegionTranslateShowing())

            val regionOverlay = controller.getImageRegionTranslateOverlay()!!
            val trDeadline = System.currentTimeMillis() + 3000L
            while (regionOverlay.getCombinedTranslatedText().isBlank() && System.currentTimeMillis() < trDeadline) {
                ShadowLooper.idleMainLooper(20L, TimeUnit.MILLISECONDS)
                Thread.sleep(15)
            }

            assertEquals(1, onlineCallCount)
            assertEquals("घर में स्वागत है", regionOverlay.getCombinedTranslatedText())
            assertEquals("hi", regionOverlay.getDetectedTargetLanguageCode())
            assertTrue(regionOverlay.getRenderedTranslatedBoxesCount() >= 1)

            val root = regionOverlay.getOverlayRootView()!!
            val card = regionOverlay.getCardContainerView()!!
            val badge = root.findViewWithTag<TextView>("region_translate_lang_badge")
            assertNotNull(badge)
            assertEquals(View.GONE, badge.visibility)

            // Listen/Speak button is completely removed
            assertEquals(0, appContext.resources.getIdentifier("btn_region_translate_speak", "id", appContext.packageName))
            assertNull(root.findViewWithTag<View>("region_translate_listen"))

            // Copy button is inline inside the compact popup card alongside Close X
            val copyAllBtn = root.findViewById<View>(R.id.btn_region_translate_copy)
            assertNotNull(copyAllBtn)
            assertNotNull("Copy button must be inside card", card.findViewById<View>(R.id.btn_region_translate_copy))
            copyAllBtn.performClick()
            assertEquals("घर में स्वागत है", clipboard.primaryClip?.getItemAt(0)?.text?.toString())

            // Close (X) dismisses overlay cleanly
            val closeBtn = root.findViewById<ImageButton>(R.id.btn_region_translate_close)
            assertNotNull(closeBtn)
            closeBtn.performClick()
            assertFalse(controller.isImageRegionTranslateShowing())
        } finally {
            fwm.closeAllWindows()
            controller.release()
            scope.cancel()
        }
    }

    @Test
    fun `Upgrade 4 - Official clients5 dict-chrome-ex endpoint and full-context paragraph unification match text translate`() {
        val primaryUrl = ScreenTranslateHelper.buildOfficialWebTranslateUrl("hi", "How are you today?")
        assertTrue(primaryUrl.startsWith("https://clients5.google.com/translate_a/t?client=dict-chrome-ex&sl=auto&tl=hi&q="))

        val fallbackUrl = ScreenTranslateHelper.buildWebappFallbackTranslateUrl("hi", "How are you today?")
        assertTrue(fallbackUrl.startsWith("https://translate.googleapis.com/translate_a/single?client=webapp&sl=auto&tl=hi&dt=t&q="))

        // Verify all dict-chrome-ex JSON shapes parse cleanly
        assertEquals(
            "आज आप कैसे हैं?" to "en",
            ScreenTranslateHelper.parseClients5TranslateJson("""[["आज आप कैसे हैं?","en"]]""")
        )
        assertEquals(
            "नमस्ते। आप कैसे हैं?" to "en",
            ScreenTranslateHelper.parseClients5TranslateJson("""[["नमस्ते। ","en"],["आप कैसे हैं?","en"]]""")
        )
        assertEquals(
            "घर में स्वागत है" to "en",
            ScreenTranslateHelper.parseClients5TranslateJson("""["घर में स्वागत है","en"]""")
        )
        assertEquals(
            "शुभ संध्या" to "en",
            ScreenTranslateHelper.parseClients5TranslateJson("""{"sentences":[{"trans":"शुभ संध्या","orig":"Good evening"}],"src":"en"}""")
        )

        // Verify wrapped multi-line OCR items inside a cropped image region unify into ONE full context sentence
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        val screenBmp = Bitmap.createBitmap(400, 800, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
        }
        val sentStrings = mutableListOf<String>()

        val controller = ScreenTextCopyController(
            context = appContext,
            serviceScope = scope,
            clipboardManager = clipboard,
            getAccentColor = { Color.CYAN },
            dismissActivePopup = {},
            setHostOverlaysVisible = {},
            onAccessibilityRequired = {},
            ocrHelperFactory = {
                ScreenOcrHelper(
                    customOcrRunner = { _ ->
                        Pair(
                            listOf(
                                ScreenOcrHelper.OcrRawItem("How to build a", Rect(16, 20, 260, 44), isLine = true),
                                ScreenOcrHelper.OcrRawItem("modern Android app.", Rect(16, 48, 280, 72), isLine = true)
                            ),
                            emptyList()
                        )
                    }
                )
            },
            translateHelperFactory = {
                ScreenTranslateHelper(
                    translatorFactory = { _, _ ->
                        throw AssertionError("ML Kit offline Translation.getClient must never be invoked")
                    },
                    onlineTranslateFn = { _, text ->
                        sentStrings.add(text)
                        "एक आधुनिक एंड्रॉइड ऐप कैसे बनाएं।" to "en"
                    }
                )
            },
            screenBitmapCapturer = { cb -> cb(screenBmp) },
            floatingWindowManagerProvider = { fwm }
        )

        try {
            controller.scanAndShowOverlay()
            val showDeadline = System.currentTimeMillis() + 3000L
            while (!controller.isOverlayShowing() && System.currentTimeMillis() < showDeadline) {
                ShadowLooper.idleMainLooper(20L, TimeUnit.MILLISECONDS)
                Thread.sleep(10)
            }

            val cutoutAction = ScreenTextCopyController::class.java.getDeclaredMethod(
                "launchFloatingGoogleTranslateCutout",
                RectF::class.java,
                List::class.java,
                Int::class.javaPrimitiveType,
                Int::class.javaPrimitiveType
            ).apply { isAccessible = true }

            cutoutAction.invoke(
                controller,
                RectF(10f, 10f, 350f, 200f),
                emptyList<SmartDotAccessibilityService.ScreenTextNode>(),
                400,
                800
            )

            val regionOverlay = controller.getImageRegionTranslateOverlay()!!
            val trDeadline = System.currentTimeMillis() + 3000L
            while (regionOverlay.getCombinedTranslatedText().isBlank() && System.currentTimeMillis() < trDeadline) {
                ShadowLooper.idleMainLooper(20L, TimeUnit.MILLISECONDS)
                Thread.sleep(15)
            }

            // Must send ONE unified full sentence (space-joined, zero broken '\n' mid-sentence)
            assertEquals(listOf("How to build a modern Android app."), sentStrings)
            assertEquals("एक आधुनिक एंड्रॉइड ऐप कैसे बनाएं।", regionOverlay.getCombinedTranslatedText())
        } finally {
            fwm.closeAllWindows()
            controller.release()
            scope.cancel()
        }
    }

    @Test
    fun `Upgrade 5 - Copy Toolbar Icon Size preference scales all toolbar action icons 16dp to 32dp in real time`() {
        val prefs = appContext.getSharedPreferences(SelectionToolbarHelper.PREFS_NAME, Context.MODE_PRIVATE)
        assertEquals(SelectionToolbarHelper.DEFAULT_TOOLBAR_ICON_SIZE_DP, SelectionToolbarHelper.getToolbarIconSizeDp(prefs))

        SelectionToolbarHelper.setToolbarIconSizeDp(prefs, 10)
        assertEquals(16, SelectionToolbarHelper.getToolbarIconSizeDp(prefs))
        SelectionToolbarHelper.setToolbarIconSizeDp(prefs, 48)
        assertEquals(32, SelectionToolbarHelper.getToolbarIconSizeDp(prefs))

        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val overlayCtrl = InlineTextOverlayController(appContext, wm)
        try {
            SelectionToolbarHelper.setToolbarIconSizeDp(prefs, 16)
            overlayCtrl.showCopyOverlay(
                nodes = emptyList(),
                accentColor = Color.CYAN,
                onCopyClicked = {},
                onRescanRequested = {},
                onDismiss = {}
            )
            val root = InlineTextOverlayController::class.java
                .getDeclaredField("overlayView")
                .apply { isAccessible = true }
                .get(overlayCtrl) as View

            val speakSmall = root.findViewById<ImageButton>(R.id.btn_inline_word_speak)
            val copySmall = root.findViewById<ImageButton>(R.id.btn_inline_ocr_copy)
            val translateSmall = root.findViewById<ImageButton>(R.id.btn_inline_word_google_translate)
            val aiSmall = root.findViewById<ImageButton>(R.id.btn_inline_word_ai_mode)
            val browserSmall = root.findViewById<ImageButton>(R.id.btn_inline_word_floating_browser)

            val smallW = speakSmall.layoutParams.width
            assertEquals(smallW, copySmall.layoutParams.width)
            assertEquals(smallW, translateSmall.layoutParams.width)
            assertEquals(smallW, aiSmall.layoutParams.width)
            assertEquals(smallW, browserSmall.layoutParams.width)

            // Live slider drag to 32dp updates all toolbar buttons in place
            SelectionToolbarHelper.setToolbarIconSizeDp(prefs, 32)
            overlayCtrl.refreshToolbarIconSizes()

            val largeW = speakSmall.layoutParams.width
            assertTrue("Expected 32dp toolbar icon container ($largeW) > 16dp container ($smallW)", largeW > smallW)
            assertEquals(largeW, copySmall.layoutParams.width)
            assertEquals(largeW, translateSmall.layoutParams.width)
            assertEquals(largeW, aiSmall.layoutParams.width)
            assertEquals(largeW, browserSmall.layoutParams.width)
        } finally {
            overlayCtrl.dismiss()
        }
    }
}
