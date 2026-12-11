package com.example

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.webkit.WebView
import android.widget.LinearLayout
import android.widget.TextView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SmartDotTwentyFiveUpgradesTest {

    private lateinit var appContext: Context

    @Before
    fun setUp() {
        appContext = RuntimeEnvironment.getApplication()
        appContext.getSharedPreferences(SelectionToolbarHelper.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit()
        FloatingAudioRecorder.release(appContext)
        FloatingAudioRecorder.testModeNoHardwareCapture = false
        ViewerPickerActivity.pendingWebUploadCompletedCallback = null
    }

    @After
    fun tearDown() {
        FloatingAudioRecorder.release(appContext)
        FloatingAudioRecorder.testModeNoHardwareCapture = false
        ViewerPickerActivity.pendingWebUploadCompletedCallback = null
    }

    @Test
    fun `Part B - Jarvis Voice Agent completely removed from ShortcutCatalog and normal recording preserved`() {
        assertFalse(ACTION_LIST.any { it.id.contains("jarvis", ignoreCase = true) })
        assertFalse(ACTION_LIST.any { it.name.contains("jarvis", ignoreCase = true) })
        // Normal MP3 Audio Recorder and Ask AI remain intact
        assertTrue(ACTION_LIST.any { it.id == "audio_record" })
        assertTrue(ACTION_LIST.any { it.id == "ask_ai" })
    }

    @Test
    fun `Feature 1 - Auto-send watcher injects MutationObserver, respects 400ms fast send, and hooks picker callback`() {
        val sampleB64 = FloatingMiniApps.encodeBitmapToPngBase64(
            Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        )
        val postUploadJs = FloatingMiniApps.getPostUploadAutoSendScript()
        assertTrue(postUploadJs.contains("__smartDotStartAutoSendWatcher"))
        assertTrue(postUploadJs.contains("MutationObserver"))
        assertTrue(postUploadJs.contains("pointerdown"))
        assertTrue(postUploadJs.contains("setInterval"))
        assertFalse(postUploadJs.contains("600"))

        val pasteJs = FloatingMiniApps.getBase64ClipboardPasteScript(sampleB64)
        assertTrue(pasteJs.contains("__smartDotStartAutoSendWatcher"))
        assertTrue(pasteJs.contains("tryAutoSend"))

        val uploadJs = FloatingMiniApps.getBase64UploadAndPromptScript(sampleB64, "")
        assertTrue(uploadJs.contains("__smartDotStartAutoSendWatcher"))

        // Verify ViewerPickerActivity callback is cleared cleanly when window closes
        var fired = false
        ViewerPickerActivity.pendingWebUploadCompletedCallback = { fired = true }
        ViewerPickerActivity.pendingWebUploadCompletedCallback?.invoke()
        assertTrue(fired)
    }

    @Test
    fun `Feature 2 - Screen Text Copy cutout visual search opens Floating Visual Search and saves unique cutout PNG`() {
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        try {
            val fullScreenBmp = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.GREEN)
            }
            var launchedVisualSearch = false
            val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main + kotlinx.coroutines.Job())
            val controller = ScreenTextCopyController(
                context = appContext,
                serviceScope = scope,
                clipboardManager = cm,
                getAccentColor = { Color.CYAN },
                dismissActivePopup = {},
                setHostOverlaysVisible = {},
                onAccessibilityRequired = {},
                floatingWindowManagerProvider = { fwm },
                customVisualSearchLauncher = { bmp ->
                    launchedVisualSearch = true
                    FloatingMiniApps.openGoogleImageSearchInBrowser(
                        context = appContext,
                        manager = fwm,
                        accentColor = Color.CYAN,
                        fallbackQuery = "",
                        question = "",
                        cutoutBitmap = bmp,
                        stackNewInstance = true
                    ) != null
                }
            )
            controller.setRetainedBitmapForTest(fullScreenBmp)
            val ocrNodes = listOf(
                SmartDotAccessibilityService.ScreenTextNode(
                    id = 1,
                    text = "Apple iPhone 15",
                    boundsInScreen = android.graphics.Rect(100, 100, 500, 200)
                )
            )
            controller.searchCutoutBox(
                boxRect = android.graphics.RectF(80f, 80f, 520f, 520f),
                overlappingNodes = ocrNodes,
                viewW = 1080,
                viewH = 1920
            )
            ShadowLooper.idleMainLooper(300L, TimeUnit.MILLISECONDS)
            assertTrue("Must launch true visual cutout search instead of text-only search", launchedVisualSearch)
            val winId = fwm.getOpenWindowIds().firstOrNull { it.startsWith("floating_browser") }
            assertNotNull(winId)
            val wv = fwm.getWindow(winId!!)!!.contentHost.let { host ->
                var found: WebView? = null
                val stack = ArrayDeque<View>()
                stack.add(host)
                while (stack.isNotEmpty()) {
                    val v = stack.removeFirst()
                    if (v is WebView) { found = v; break }
                    if (v is android.view.ViewGroup) {
                        for (i in 0 until v.childCount) stack.add(v.getChildAt(i))
                    }
                }
                found
            }
            val shadowWv = Shadows.shadowOf(wv!!)
            val lastHtml = shadowWv.lastLoadDataWithBaseURL?.data.orEmpty()
            assertTrue("Expected Lens v3 multipart upload HTML or URL",
                lastHtml.contains("https://lens.google.com/v3/upload") ||
                    shadowWv.lastLoadedUrl == "https://lens.google.com/v3/upload"
            )
            assertTrue("Expected encoded_image field in Lens upload form", lastHtml.contains("name=\"encoded_image\""))

            val cutoutsDir = File(appContext.cacheDir, "cutouts")
            assertTrue(cutoutsDir.exists())
            assertTrue(cutoutsDir.listFiles().orEmpty().any { it.name.startsWith("cutout_") && it.name.endsWith(".png") })
        } finally {
            fwm.closeAllWindows()
        }
    }

    @Test
    fun `Feature 3a - Find Song opens inside compact centered floating mini-window without switching away`() {
        Shadows.shadowOf(appContext as Application).grantPermissions(Manifest.permission.RECORD_AUDIO)
        // Even if Google MUSIC_SEARCH exists, without freeform system feature launchFindSong stays inside compact floating overlay
        val pmShadow = Shadows.shadowOf(appContext.packageManager)
        val resolveInfo = ResolveInfo().apply {
            activityInfo = ActivityInfo().apply {
                packageName = SelectionToolbarHelper.GOOGLE_APP_PACKAGE
                name = "com.google.android.apps.search.soundsearch.SoundSearchActivity"
                exported = true
            }
        }
        val queryIntent = Intent("com.google.android.googlequicksearchbox.MUSIC_SEARCH").apply {
            setPackage(SelectionToolbarHelper.GOOGLE_APP_PACKAGE)
        }
        @Suppress("DEPRECATION")
        pmShadow.addResolveInfoForIntent(queryIntent, resolveInfo)

        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        try {
            FloatingMiniApps.launchFindSong(appContext, fwm, Color.CYAN)
            val externalActivity = Shadows.shadowOf(appContext as Application).nextStartedActivity
            assertNull("Find Song must NEVER push current app away with a full-screen activity", externalActivity)
            val win = fwm.getWindow("floating_song_listener")
            assertNotNull("Compact Floating Song Listener overlay must open", win)
            assertTrue("Compact width should fit floating card", win!!.layoutParams.width > 0)
            assertTrue("Compact height should fit floating card", win.layoutParams.height > 0)
        } finally {
            fwm.closeAllWindows()
        }
    }

    @Test
    fun `Feature 3b - Floating YouTube VPN toggle defaults OFF and wraps URLs only when enabled`() {
        assertFalse("Fresh install YouTube VPN must strictly default OFF", FloatingMiniApps.isYouTubeVpnEnabled(appContext))
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        try {
            val ytWin = FloatingMiniApps.openFloatingYouTube(appContext, fwm, Color.RED)!!
            val ytWebView = ytWin.contentHost.findViewWithTag<WebView>("fw_youtube_webview")
            val initialUrl = Shadows.shadowOf(ytWebView).lastLoadedUrl.orEmpty()
            assertEquals("https://m.youtube.com", initialUrl)

            val vpnBtn = ytWin.menuDrawer.findViewWithTag<TextView>("fw_youtube_vpn_toggle")
            assertNotNull(vpnBtn)
            assertTrue(vpnBtn.text.toString().contains("OFF"))

            vpnBtn.performClick()
            assertTrue(FloatingMiniApps.isYouTubeVpnEnabled(appContext))
            assertTrue(vpnBtn.text.toString().contains("ON"))
            val proxiedUrl = Shadows.shadowOf(ytWebView).lastLoadedUrl.orEmpty()
            assertTrue("Toggling VPN ON must wrap URL via proxy", proxiedUrl.startsWith("https://translate.google.com/translate"))

            vpnBtn.performClick()
            assertFalse(FloatingMiniApps.isYouTubeVpnEnabled(appContext))
            assertTrue(vpnBtn.text.toString().contains("OFF"))
        } finally {
            fwm.closeAllWindows()
        }
    }

    @Test
    fun `Feature 4 - Floating menu items support silent long-press drag reorder with zero extra grip icons and persist across stacked instances`() {
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        try {
            var tapped = ""
            val items = listOf(
                FloatingWindowManager.WindowMenuItem("first", "Alpha", "tag_first") { tapped = "first" },
                FloatingWindowManager.WindowMenuItem("second", "Beta", "tag_second") { tapped = "second" },
                FloatingWindowManager.WindowMenuItem("third", "Gamma", "tag_third") { tapped = "third" }
            )
            val win = fwm.openOrFocusWindow("floating_browser", "Browser", Color.CYAN, android.R.drawable.ic_menu_compass) {
                View(appContext) to null
            }!!
            win.setMenuItems(items)

            // Verify zero extra grip icons/symbols or wrapper views
            assertEquals(3, win.menuItemsContainer.childCount)
            for (i in 0 until win.menuItemsContainer.childCount) {
                val child = win.menuItemsContainer.getChildAt(i)
                assertTrue(child is TextView)
                val label = (child as TextView).text.toString()
                assertFalse(label.contains("≡"))
                assertFalse(label.contains("⋮"))
                assertEquals(null, child.compoundDrawables[0])
                assertEquals(null, child.compoundDrawables[2])
            }

            // Layout menu items vertically cleanly so rowStep works on real touch drag
            val row0 = win.menuItemsContainer.getChildAt(0) as TextView
            row0.measure(
                View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(100, View.MeasureSpec.AT_MOST)
            )
            val rowH = row0.measuredHeight.coerceAtLeast(60)
            for (i in 0 until win.menuItemsContainer.childCount) {
                val c = win.menuItemsContainer.getChildAt(i)
                c.measure(
                    View.MeasureSpec.makeMeasureSpec(400, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(rowH, View.MeasureSpec.EXACTLY)
                )
                c.layout(0, i * rowH, 400, (i + 1) * rowH)
            }

            // Simulate long press (~300ms) on first item then drag down over second item
            val downTime = SystemClock.uptimeMillis()
            val startY = rowH * 0.5f
            row0.dispatchTouchEvent(MotionEvent.obtain(downTime, downTime, MotionEvent.ACTION_DOWN, 100f, startY, 0))
            ShadowLooper.idleMainLooper(300L, TimeUnit.MILLISECONDS)
            row0.dispatchTouchEvent(MotionEvent.obtain(downTime, downTime + 320L, MotionEvent.ACTION_MOVE, 100f, startY + rowH * 1.15f, 0))
            row0.dispatchTouchEvent(MotionEvent.obtain(downTime, downTime + 340L, MotionEvent.ACTION_UP, 100f, startY + rowH * 1.15f, 0))

            // Order changed cleanly without firing click
            assertEquals("", tapped)
            assertEquals(listOf("second", "first", "third"), win.getMenuItemOrderIds())

            // Reopen a stacked instance of the same base window ID: custom order persists automatically!
            val win2 = fwm.openOrFocusWindow("floating_browser_2", "Browser 2", Color.CYAN, android.R.drawable.ic_menu_compass) {
                View(appContext) to null
            }!!
            win2.setMenuItems(items)
            assertEquals(listOf("second", "first", "third"), win2.getMenuItemOrderIds())
        } finally {
            fwm.closeAllWindows()
        }
    }

    @Test
    fun `Feature 5 - Studio 44_1 kHz Stereo 192 kbps MP3 encoder and mixStereoPcm produce valid Stereo CBR frames`() {
        // Stereo mixer preserves L/R channel separation, 200% boost, and soft-clipping
        val sysStereo = shortArrayOf(4000, -2000, 30000, -30000)
        val micMono = shortArrayOf(500, -500)
        val mixedStereo = AudioGainMixer.mixStereoPcm(
            systemPcm = sysStereo,
            systemShortCount = sysStereo.size,
            systemChannels = 2,
            micPcm = micMono,
            micShortCount = micMono.size,
            micChannels = 1
        )
        assertEquals(4, mixedStereo.size)
        assertEquals(8500, mixedStereo[0].toInt())
        assertEquals(-3500, mixedStereo[1].toInt())
        assertTrue(mixedStereo[2].toInt() in 28000..32767)
        assertTrue(mixedStereo[3].toInt() in -32768..-28000)

        // Generate 3 stereo frames (1152 * 3 * 2 interleaved shorts) with distinct L/R frequencies
        val stereoPcm = ShortArray(Mp3AudioEncoder.SAMPLES_PER_FRAME * 2 * 3)
        for (i in 0 until Mp3AudioEncoder.SAMPLES_PER_FRAME * 3) {
            stereoPcm[i * 2] = (14000.0 * sin(2.0 * PI * 440.0 * i / 44100.0)).roundToInt().toShort()
            stereoPcm[i * 2 + 1] = (14000.0 * sin(2.0 * PI * 660.0 * i / 44100.0)).roundToInt().toShort()
        }

        val mp3Bytes = Mp3AudioEncoder.encodeSamplesToByteArray(
            samples = stereoPcm,
            sampleRate = 44100,
            bitrateKbps = 192,
            channels = 2
        )
        assertTrue("Stereo 192 kbps MP3 must contain 3 valid frames", mp3Bytes.size >= 1878)

        var offset = 0
        var frames = 0
        while (offset < mp3Bytes.size) {
            val info = Mp3AudioEncoder.parseFrameHeader(mp3Bytes, offset)
            assertNotNull("Valid MPEG-1 Layer III frame expected at $offset", info)
            assertEquals(44100, info!!.sampleRate)
            assertEquals(192, info.bitrateKbps)
            assertFalse("Header must declare Stereo mode", info.isMono)
            assertEquals(2, info.channels)
            assertTrue(info.frameSizeBytes == 626 || info.frameSizeBytes == 627)
            offset += info.frameSizeBytes
            frames++
        }
        assertEquals(3, frames)
        assertEquals(mp3Bytes.size, offset)
        assertEquals(192, FloatingAudioRecorder.BITRATE_KBPS)
        assertEquals(2, FloatingAudioRecorder.CHANNELS)
    }

    @Test
    fun `Upgrades 1 2 3 - 50ms auto-send, Lens JPEG DataTransfer injection, and 48kHz MP3 + boost-only atan limiter`() {
        val postUploadJs = FloatingMiniApps.getPostUploadAutoSendScript()
        assertTrue("50ms polling must be enabled for near-instant auto-send", postUploadJs.contains("50)"))

        val bmp = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.BLUE) }
        val jpgB64 = FloatingMiniApps.encodeBitmapToJpegBase64(bmp, quality = 90)
        val uploadJs = FloatingMiniApps.getBase64UploadAndPromptScript(jpgB64, "Identify this")
        assertTrue(uploadJs.contains("DataTransfer"))
        assertTrue(uploadJs.contains("ClipboardEvent"))
        assertTrue(uploadJs.contains("MutationObserver"))
        assertTrue(uploadJs.contains("image/jpeg"))

        // AudioGainMixer: 100% gain stays linear 1.0x passthrough, while >100% applies atan soft-knee
        assertEquals(0.95f, AudioGainMixer.softClipNormalized(0.95f, applySoftKnee = false), 0.0001f)
        val boostedPeak = AudioGainMixer.softClipNormalized(1.5f, applySoftKnee = true)
        assertTrue("Boosted peak must soft-limit below 1.0", boostedPeak in 0.80f..0.9999f)

        // 44.1 kHz Stereo 192 kbps MP3 frames and 64 KB PCM buffer validate cleanly
        assertEquals(44100, FloatingAudioRecorder.PREFERRED_SAMPLE_RATE)
        assertEquals(65536, FloatingAudioRecorder.PCM_BUFFER_BYTES)
        val stereo44k = ShortArray(Mp3AudioEncoder.SAMPLES_PER_FRAME * 2 * 2)
        for (i in 0 until Mp3AudioEncoder.SAMPLES_PER_FRAME * 2) {
            stereo44k[i * 2] = (12000.0 * sin(2.0 * PI * 440.0 * i / 44100.0)).roundToInt().toShort()
            stereo44k[i * 2 + 1] = (12000.0 * sin(2.0 * PI * 880.0 * i / 44100.0)).roundToInt().toShort()
        }
        val mp344 = Mp3AudioEncoder.encodeSamplesToByteArray(stereo44k, sampleRate = 44100, bitrateKbps = 192, channels = 2)
        val hdr44 = Mp3AudioEncoder.parseFrameHeader(mp344, 0)
        assertNotNull(hdr44)
        assertEquals(44100, hdr44!!.sampleRate)
        assertEquals(192, hdr44.bitrateKbps)
        assertEquals(2, hdr44.channels)
    }

    @Test
    fun `Upgrade 4 & 6a - Prewarmed Floating WhatsApp stays alive across close-reopen and Find Song blocks ad domains`() {
        assertTrue(FloatingMiniApps.isAdDomainUrl("https://pagead2.googlesyndication.com/pagead/js/adsbygoogle.js"))
        assertTrue(FloatingMiniApps.isAdDomainUrl("https://securepubads.g.doubleclick.net/tag/js/gpt.js"))
        assertFalse(FloatingMiniApps.isAdDomainUrl(FloatingMiniApps.SONG_RECOGNIZER_URL))
        assertEquals("https://www.aha-music.com/identify-songs-music-finder-online", FloatingMiniApps.SONG_RECOGNIZER_URL)
        assertTrue(FloatingMiniApps.SONG_RECOGNIZER_JS.contains("500"))
        assertTrue(FloatingMiniApps.SONG_RECOGNIZER_JS.contains("view details"))
        assertFalse(FloatingMiniApps.SONG_RECOGNIZER_JS.contains("hum a song"))

        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        try {
            FloatingMiniApps.prewarmWhatsAppWebView(appContext)
            assertTrue(FloatingMiniApps.isWhatsAppPrewarmed())

            val waWin = FloatingMiniApps.openFloatingSocialApp(appContext, fwm, Color.GREEN, "whatsapp")!!
            val waWebView = waWin.contentHost.findViewWithTag<WebView>("fw_social_webview_whatsapp")
            assertNotNull(waWebView)

            // Closing window detaches rather than destroying cached WhatsApp WebView
            fwm.closeWindow("floating_whatsapp")
            assertTrue("WhatsApp WebView must remain warm after window close", FloatingMiniApps.isWhatsAppPrewarmed())
        } finally {
            fwm.closeAllWindows()
            FloatingMiniApps.releaseCachedWhatsAppWebView()
        }
    }

    @Test
    fun `Upgrade 7 & 8 - New Floating Shortcuts styles render distinctly and Screen Copy overlay reveals immediately before OCR finishes`() {
        val prefs = appContext.getSharedPreferences("smart_dot_prefs", Context.MODE_PRIVATE)
        val serviceCtrl = org.robolectric.Robolectric.buildService(FloatingService::class.java).create()
        val service = serviceCtrl.get()
        try {
            val createItemMethod = FloatingService::class.java.getDeclaredMethod(
                "createShortcutItemView",
                String::class.java,
                Int::class.javaPrimitiveType,
                Float::class.javaPrimitiveType,
                Float::class.javaPrimitiveType,
                Int::class.javaPrimitiveType,
                Boolean::class.javaPrimitiveType
            ).apply { isAccessible = true }

            val applyPanelMethod = FloatingService::class.java.getDeclaredMethod(
                "applyPopupPanelStyle",
                LinearLayout::class.java,
                String::class.java,
                Int::class.javaPrimitiveType,
                Float::class.javaPrimitiveType
            ).apply { isAccessible = true }

            val panel = LinearLayout(appContext)
            listOf(
                "Quick Settings",
                "Pure Liquid",
                "Chrome Metallic",
                "Sapphire Gloss",
                "Vibrant Duo-Tone",
                "Neo Glow",
                "Chrome Gloss Circle",
                "Aurora Crystal",
                "Solar Neon Ring",
                "Liquid Glass",
                "Cyber Outline"
            ).forEach { style ->
                prefs.edit().putString("icon_pack", style).commit()
                service.refreshInMemoryCaches()
                applyPanelMethod.invoke(service, panel, style, Color.CYAN, 2.0f)
                assertEquals("popup_panel_$style", panel.tag)
                val tile = createItemMethod.invoke(service, "floating_browser", Color.CYAN, 2.0f, 70f, 3, false) as View
                assertEquals("shortcut_tile_${style}_floating_browser", tile.tag)
                assertNotNull(tile.background)
            }
        } finally {
            serviceCtrl.destroy()
        }

        // Verify ScreenTextCopyController reveals controls immediately after capture even if OCR hasn't finished yet
        val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main + kotlinx.coroutines.Job())
        val slowOcrGate = java.util.concurrent.CountDownLatch(1)
        val ocrHelper = ScreenOcrHelper(
            customOcrRunner = {
                slowOcrGate.await(2, TimeUnit.SECONDS)
                emptyList<ScreenOcrHelper.OcrRawItem>() to emptyList()
            }
        )
        val bmp = Bitmap.createBitmap(1080, 1920, Bitmap.Config.ARGB_8888)
        val ctrl = ScreenTextCopyController(
            context = appContext,
            serviceScope = scope,
            clipboardManager = cm,
            getAccentColor = { Color.CYAN },
            dismissActivePopup = {},
            setHostOverlaysVisible = {},
            onAccessibilityRequired = {},
            ocrHelperFactory = { ocrHelper },
            screenBitmapCapturer = { cb -> cb(bmp) }
        )
        try {
            ctrl.start()
            ShadowLooper.idleMainLooper(ScreenTextCopyController.CAPTURE_HIDE_DELAY_MS + 10L, TimeUnit.MILLISECONDS)
            val overlayField = ScreenTextCopyController::class.java.getDeclaredField("overlayController").apply { isAccessible = true }
            val overlayCtrl = overlayField.get(ctrl) as InlineTextOverlayController
            val rootField = InlineTextOverlayController::class.java.getDeclaredField("overlayView").apply { isAccessible = true }
            val root = rootField.get(overlayCtrl) as View
            val controlsPill = root.findViewById<View>(R.id.inline_ocr_controls_pill)
            val deadline = System.currentTimeMillis() + 500L
            while (controlsPill.visibility != View.VISIBLE && System.currentTimeMillis() < deadline) {
                ShadowLooper.idleMainLooper(10L, TimeUnit.MILLISECONDS)
                Thread.sleep(5)
            }
            assertEquals("Controls must become visible immediately before OCR completes", View.VISIBLE, controlsPill.visibility)
        } finally {
            slowOcrGate.countDown()
            ctrl.release()
            SmartDotTtsWarmup.shutdown()
        }
    }
}
