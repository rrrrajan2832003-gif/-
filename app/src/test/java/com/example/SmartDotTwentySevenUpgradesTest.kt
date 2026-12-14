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
import org.junit.Assert.assertNotNull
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
    fun `Upgrade 1 - Selected text Google Translate opens pure MiniTextTranslatePopupOverlay with Listen Copy Close and zero browser`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        val screenBmp = Bitmap.createBitmap(400, 800, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
        }
        var spokenOut: String? = null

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
            customSpeakHandler = { text -> spokenOut = text },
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
            val tvResult = root.findViewById<TextView>(R.id.tv_mini_translate_result)
            assertEquals("सुप्रभात", tvResult.text.toString())

            root.findViewById<ImageButton>(R.id.btn_mini_translate_listen).performClick()
            assertEquals("सुप्रभात", spokenOut)

            root.findViewById<ImageButton>(R.id.btn_mini_translate_copy).performClick()
            assertEquals("सुप्रभात", clipboard.primaryClip?.getItemAt(0)?.text?.toString())

            root.findViewById<ImageButton>(R.id.btn_mini_translate_close).performClick()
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
    fun `Upgrade 2 - Cropped region Translate opens instant in-place overlay with Copy, Listen, and Close without WebView`() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        val screenBmp = Bitmap.createBitmap(400, 800, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.WHITE)
        }
        var spokenOut: String? = null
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
            customSpeakHandler = { text -> spokenOut = text },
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
            val badge = root.findViewWithTag<TextView>("region_translate_lang_badge")
            assertNotNull(badge)

            // Copy copies translated text to clipboard
            val copyAllBtn = root.findViewById<View>(R.id.btn_region_translate_copy)
            assertNotNull(copyAllBtn)
            copyAllBtn.performClick()
            assertEquals("घर में स्वागत है", clipboard.primaryClip?.getItemAt(0)?.text?.toString())

            // Listen (TTS) speaks translated text
            val speakBtn = root.findViewById<ImageButton>(R.id.btn_region_translate_speak)
            assertNotNull(speakBtn)
            speakBtn.performClick()
            assertEquals("घर में स्वागत है", spokenOut)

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
}
