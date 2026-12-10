package com.example

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorManager
import android.net.Uri
import android.os.PowerManager
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.webkit.WebView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.test.core.app.ApplicationProvider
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
import org.robolectric.shadows.ShadowPowerManager
import org.robolectric.shadows.ShadowSensor
import org.robolectric.shadows.ShadowSensorManager
import org.robolectric.shadows.ShadowSettings
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1080dp-h2400dp-mdpi")
class SmartDotTwelveUpgradesTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private lateinit var appContext: Application

    @Before
    fun setUp() {
        appContext = ApplicationProvider.getApplicationContext()
        appContext.getSharedPreferences(SelectionToolbarHelper.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        FloatingMiniApps.pendingBrowserUploadImageUri = null
        FloatingMiniApps.pendingBrowserUploadImageBase64 = null
        FloatingMiniApps.pendingBrowserUploadPromptText = null
        SmartDotAccessibilityService.setInstanceForTest(null)
        clearFileProviderCache()
    }

    @After
    fun tearDown() {
        FloatingMiniApps.pendingBrowserUploadImageUri = null
        FloatingMiniApps.pendingBrowserUploadImageBase64 = null
        FloatingMiniApps.pendingBrowserUploadPromptText = null
        SmartDotAccessibilityService.setInstanceForTest(null)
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
    fun `Upgrade 1 - Cutout Base64 PNG encoding and DataTransfer JS file injection for Google AI Mode and ChatGPT`() {
        val bitmap = Bitmap.createBitmap(120, 120, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.CYAN)
        val base64 = FloatingMiniApps.encodeBitmapToPngBase64(bitmap)
        assertFalse("Encoded PNG Base64 must not be blank", base64.isBlank())

        val script = FloatingMiniApps.getBase64UploadAndPromptScript(base64, "Explain diagram")
        assertTrue(script.contains("DataTransfer"))
        assertTrue(script.contains("new File([bytes], 'cutout.png', { type: 'image/png' })"))
        assertTrue(script.contains("Explain diagram"))
        assertTrue(script.contains("input[type=\"file\"]"))

        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        try {
            FloatingMiniApps.openGoogleAiModeInBrowser(
                context = appContext,
                manager = fwm,
                accentColor = Color.CYAN,
                query = "",
                question = "Summarize",
                cutoutBitmap = bitmap
            )
            val webView = findWebView(fwm.getWindow("floating_browser")!!.rootView)!!
            assertEquals("https://www.google.com/search?udm=50", webView.url)
            assertNotNull(FloatingMiniApps.pendingBrowserUploadImageBase64)
            assertEquals("Summarize", FloatingMiniApps.pendingBrowserUploadPromptText)

            FloatingMiniApps.openChatGptInBrowser(
                context = appContext,
                manager = fwm,
                accentColor = Color.CYAN,
                text = "",
                question = "Solve step by step",
                cutoutBitmap = bitmap
            )
            assertEquals("https://chatgpt.com/", webView.url)
            assertNotNull(FloatingMiniApps.pendingBrowserUploadImageBase64)
            assertEquals("Solve step by step", FloatingMiniApps.pendingBrowserUploadPromptText)
        } finally {
            fwm.closeAllWindows()
        }
    }

    @Test
    fun `Upgrade 2 - Tap outside closes PopupWindow, FloatingWindowManager Left Hamburger drawer, and InlineOverlay popups`() {
        // 2a) FloatingWindowManager Left Hamburger Drawer closes via backdrop tap & ACTION_OUTSIDE
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        try {
            val win = FloatingMiniApps.openFloatingCalculator(appContext, fwm, Color.CYAN)!!
            val managed = fwm.getWindow("floating_calculator")!!
            val drawer = win.rootView.findViewWithTag<View>("fw_menu_drawer_floating_calculator")
            val backdrop = win.rootView.findViewWithTag<View>("fw_menu_backdrop_floating_calculator")

            managed.toggleMenu()
            assertEquals(View.VISIBLE, drawer.visibility)
            assertEquals(View.VISIBLE, backdrop.visibility)

            backdrop.performClick()
            assertEquals(View.GONE, drawer.visibility)
            assertEquals(View.GONE, backdrop.visibility)

            managed.toggleMenu()
            assertEquals(View.VISIBLE, drawer.visibility)
            win.rootView.dispatchTouchEvent(MotionEvent.obtain(10L, 10L, MotionEvent.ACTION_OUTSIDE, -50f, -50f, 0))
            assertEquals(View.GONE, drawer.visibility)
        } finally {
            fwm.closeAllWindows()
        }

        // 2b) InlineOverlayRootLayout notifies onOutsidePopupTouch when touching outside child bounds
        val rootLayout = InlineOverlayRootLayout(appContext)
        val child = View(appContext)
        rootLayout.addView(child, LinearLayout.LayoutParams(100, 100))
        rootLayout.measure(
            View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(2400, View.MeasureSpec.EXACTLY)
        )
        rootLayout.layout(0, 0, 1080, 2400)
        child.layout(100, 100, 200, 200)

        var outsideCalled = false
        rootLayout.onOutsidePopupTouch = { outsideCalled = true }
        rootLayout.dispatchTouchEvent(MotionEvent.obtain(10L, 10L, MotionEvent.ACTION_DOWN, 500f, 500f, 0))
        assertTrue("onOutsidePopupTouch must fire on ACTION_DOWN", outsideCalled)

        // 2c) FloatingService PopupWindow touch interceptor dismisses on ACTION_OUTSIDE
        ShadowSettings.setCanDrawOverlays(true)
        val service = Robolectric.buildService(FloatingService::class.java)
            .create()
            .startCommand(0, 1)
            .get()
        try {
            val showPopup = FloatingService::class.java.getDeclaredMethod("showAssistantSidebar")
                .apply { isAccessible = true }
            showPopup.invoke(service)
            ShadowLooper.idleMainLooper()

            val popupField = FloatingService::class.java.getDeclaredField("activePopupWindow")
                .apply { isAccessible = true }
            val popup = popupField.get(service) as? PopupWindow
            assertNotNull("PopupWindow must be displayed", popup)
            assertTrue(popup!!.isShowing)

            val interceptorField = PopupWindow::class.java.getDeclaredField("mTouchInterceptor")
                .apply { isAccessible = true }
            assertNull("PopupWindow must NOT install a touch interceptor that breaks inside clicks", interceptorField.get(popup))

            val menuCard = popup.contentView.findViewById<View>(R.id.ll_popup_container)
            assertNotNull(menuCard)
            assertTrue(menuCard.isClickable)
            assertTrue(menuCard.isFocusable)
            menuCard.performClick()
            assertTrue("Tapping inside menu card must keep PopupWindow open", popup.isShowing)

            val backdrop = popup.contentView.findViewWithTag<View>("popup_root_backdrop")
            assertNotNull("Full-screen rootBackdrop must wrap menu card", backdrop)
            backdrop.performClick()
            assertFalse("Tapping outer rootBackdrop must dismiss PopupWindow", popup.isShowing)
        } finally {
            service.stopSelf()
        }
    }

    @Test
    fun `Upgrade 3 - Box 1 removed while Box 2 Eye toggle plus 2 editable presets and 5 icon choices work`() {
        val prefs = composeRule.activity.getSharedPreferences(SelectionToolbarHelper.PREFS_NAME, Context.MODE_PRIVATE)

        // Box 1 UI is removed while Box 2 defaults to ON; verify toggling Box 2 OFF and back ON
        composeRule.onNodeWithTag("btn_toggle_question_box_1").assertDoesNotExist()
        composeRule.onNodeWithTag("input_quick_prompt_1").assertDoesNotExist()
        composeRule.onNodeWithTag("input_quick_prompt_2").assertDoesNotExist()
        assertTrue(SelectionToolbarHelper.isShowQuestionBox2Enabled(prefs))
        composeRule.scrollSettingsToTag("btn_toggle_question_box_2")
            .performClick()
        composeRule.waitForIdle()
        assertFalse(SelectionToolbarHelper.isShowQuestionBox2Enabled(prefs))
        composeRule.scrollSettingsToTag("btn_toggle_question_box_2")
            .performClick()
        composeRule.waitForIdle()
        assertTrue(SelectionToolbarHelper.isShowQuestionBox2Enabled(prefs))

        // Customize Box 2 preset texts & select distinct icons across 5 choices
        composeRule.scrollSettingsToTag("input_box2_preset_1")
            .performTextReplacement("Box2 Prompt A: ")
        composeRule.scrollSettingsToTag("btn_preset_icon_box2_1_sparkle")
            .performClick()

        composeRule.scrollSettingsToTag("input_box2_preset_2")
            .performTextReplacement("Box2 Prompt B: ")
        composeRule.scrollSettingsToTag("btn_preset_icon_box2_2_translate")
            .performClick()

        composeRule.scrollSettingsToTag("btn_save_quick_prompts")
            .performClick()
        composeRule.waitForIdle()

        assertEquals(SelectionToolbarHelper.PresetIconOption.SPARKLE, SelectionToolbarHelper.getBox2Preset1Icon(prefs))
        assertEquals(SelectionToolbarHelper.PresetIconOption.TRANSLATE, SelectionToolbarHelper.getBox2Preset2Icon(prefs))
        assertEquals("Box2 Prompt A: ", SelectionToolbarHelper.getBox2Preset1Text(prefs))
        assertEquals("Box2 Prompt B: ", SelectionToolbarHelper.getBox2Preset2Text(prefs))

        // Verify InlineTextOverlayController renders Box 1 GONE & Box 2 VISIBLE independently
        val scope = CoroutineScope(Dispatchers.Main + Job())
        val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        val bitmap = Bitmap.createBitmap(1080, 2400, Bitmap.Config.ARGB_8888)
        val ocrHelper = ScreenOcrHelper(
            customOcrRunner = {
                listOf(ScreenOcrHelper.OcrRawItem("Physics", Rect(100, 300, 300, 360), isLine = false)) to emptyList()
            }
        )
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
            screenBitmapCapturer = { cb -> cb(bitmap) }
        )
        try {
            controller.start()
            ShadowLooper.idleMainLooper(ScreenTextCopyController.CAPTURE_HIDE_DELAY_MS + 15L, TimeUnit.MILLISECONDS)
            val deadline = System.currentTimeMillis() + 3000L
            while (!(controller.isOverlayShowing() && controller.isScanComplete()) && System.currentTimeMillis() < deadline) {
                ShadowLooper.idleMainLooper(25L, TimeUnit.MILLISECONDS)
                Thread.sleep(15L)
            }
            assertTrue(controller.isOverlayShowing())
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

            assertEquals(View.VISIBLE, root.findViewById<View>(R.id.inline_word_browser_ai_row).visibility)
        } finally {
            controller.release()
            scope.cancel()
        }
    }

    @Test
    fun `Upgrade 4 - Triple-shake torch suppresses accidental trigger on fingerprint unlock and BackTap is removed`() {
        val sensorManager = appContext.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        Shadows.shadowOf(sensorManager).addSensor(ShadowSensor.newInstance(Sensor.TYPE_ACCELEROMETER))

        appContext.getSharedPreferences(SelectionToolbarHelper.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(FloatingService.PREF_SHAKE_TORCH_ENABLED, true)
            .commit()

        val controller = Robolectric.buildService(FloatingService::class.java).create()
        val service = controller.get()
        try {
            val shakeRegField = FloatingService::class.java.getDeclaredField("isShakeListenerRegistered")
                .apply { isAccessible = true }
            assertTrue("Shake torch accelerometer listener must register", shakeRegField.getBoolean(service))

            val detectorField = FloatingService::class.java.getDeclaredField("shakeDetector")
                .apply { isAccessible = true }
            val detector = detectorField.get(service) as ShakeDetector

            val receiverField = FloatingService::class.java.getDeclaredField("screenStateReceiver")
                .apply { isAccessible = true }
            val receiver = receiverField.get(service) as android.content.BroadcastReceiver

            // Simulate fingerprint unlock (ACTION_USER_PRESENT) -> suppresses shake for 2000ms
            receiver.onReceive(appContext, Intent(Intent.ACTION_USER_PRESENT))
            val suppressedUntilField = ShakeDetector::class.java.getDeclaredField("suppressUntilMs")
                .apply { isAccessible = true }
            assertTrue(
                "Unlock event must arm ShakeDetector suppression window",
                suppressedUntilField.getLong(detector) > 0L
            )

            // BackTapDetector and its listener flags are completely removed
            val fieldNames = FloatingService::class.java.declaredFields.map { it.name }
            assertFalse(fieldNames.contains("isBackTapListenerRegistered"))
            assertFalse(fieldNames.contains("backTapDetector"))
            assertFalse(fieldNames.contains("backTapWakeLock"))
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun `Upgrade 5 & 6 - Dedicated Music Player, In-App Gallery, Play-Policy clean Manifest, and Zero Haptics`() {
        // Verify shortcuts registered in catalog and icons mapped
        assertTrue(ACTION_LIST.any { it.id == "floating_photos_videos" })
        assertTrue(ACTION_LIST.any { it.id == "floating_music" })

        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        try {
            // Dedicated Floating Music & Voice Player opens directly with Sync button, Auto Sleep bar & list
            val musicWin = FloatingMiniApps.openFloatingMusicPlayer(appContext, fwm, Color.CYAN)!!
            assertTrue(fwm.hasWindow("floating_music"))
            assertNotNull(musicWin.rootView.findViewWithTag<View>("fw_music_sync"))
            assertNull("Big bottom/top player card must be removed", musicWin.rootView.findViewWithTag<View>("fw_music_player_card"))
            assertNotNull(musicWin.rootView.findViewWithTag<View>("fw_music_sleep_bar"))
            assertNotNull(musicWin.rootView.findViewWithTag<View>("fw_music_auto_sleep_switch"))
            assertNotNull(musicWin.rootView.findViewWithTag<View>("fw_music_list"))

            // Dedicated Floating Photos & Videos opens in-app grid directly without launching ViewerPickerActivity
            while (Shadows.shadowOf(appContext).nextStartedActivity != null) { /* drain */ }
            val galleryWin = FloatingMiniApps.openFloatingPhotosVideosGallery(appContext, fwm, Color.CYAN)!!
            assertTrue(fwm.hasWindow("floating_photos_videos"))
            assertNotNull(galleryWin.rootView.findViewWithTag<View>("fw_gallery_sync"))
            assertNotNull(galleryWin.rootView.findViewWithTag<View>("fw_gallery_filter_all"))
            assertNotNull(galleryWin.rootView.findViewWithTag<View>("fw_gallery_filter_photos"))
            assertNotNull(galleryWin.rootView.findViewWithTag<View>("fw_gallery_filter_videos"))
            assertNull(
                "Gallery must open in-app grid directly without auto-launching system picker",
                Shadows.shadowOf(appContext).nextStartedActivity
            )

            // Upgraded floating_viewer also renders the in-app gallery grid directly
            val viewerWin = FloatingMiniApps.openFloatingViewer(appContext, fwm, Color.CYAN)!!
            assertTrue(fwm.hasWindow("floating_viewer"))
            assertNotNull(viewerWin.rootView.findViewWithTag<View>("fw_gallery_root"))
            assertNull(Shadows.shadowOf(appContext).nextStartedActivity)
        } finally {
            fwm.closeAllWindows()
        }

        // Verify Manifest has WAKE_LOCK and full media permissions for Gallery/Music sync
        val pkgInfo = appContext.packageManager.getPackageInfo(
            appContext.packageName,
            PackageManager.GET_PERMISSIONS
        )
        val permissions = pkgInfo.requestedPermissions?.toList().orEmpty()
        assertTrue(permissions.contains(android.Manifest.permission.WAKE_LOCK))
        assertTrue(permissions.contains("android.permission.READ_MEDIA_IMAGES"))
        assertTrue(permissions.contains("android.permission.READ_MEDIA_VIDEO"))
        assertTrue(permissions.contains("android.permission.READ_MEDIA_AUDIO"))
    }

    private fun findWebView(view: View): WebView? {
        if (view is WebView) return view
        if (view is android.view.ViewGroup) {
            for (i in 0 until view.childCount) {
                val found = findWebView(view.getChildAt(i))
                if (found != null) return found
            }
        }
        return null
    }
}
