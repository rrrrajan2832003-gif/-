package com.example

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebView
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1080dp-h2400dp-mdpi")
class SmartDotFiveFixesUpgradeTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private lateinit var appContext: Application

    @Before
    fun setUp() {
        appContext = ApplicationProvider.getApplicationContext()
        ShadowSettings.setCanDrawOverlays(true)
        appContext.getSharedPreferences(SelectionToolbarHelper.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit()
        FloatingAudioRecorder.release(appContext)
        FloatingAudioRecorder.testModeNoHardwareCapture = false
    }

    @After
    fun tearDown() {
        FloatingAudioRecorder.release(appContext)
        FloatingAudioRecorder.testModeNoHardwareCapture = false
        FloatingMiniApps.releaseCachedWhatsAppWebView()
        ShadowSettings.setCanDrawOverlays(false)
    }

    @Test
    fun `Upgrade 1a - Quick Settings is strict default and all 14 icon styles style both Sidebar Panel and Text Copy Toolbar`() {
        val prefs = appContext.getSharedPreferences(SelectionToolbarHelper.PREFS_NAME, Context.MODE_PRIVATE)
        assertEquals("Quick Settings", PanelIconStyleHelper.DEFAULT_STYLE)
        assertEquals("Quick Settings", PanelIconStyleHelper.getSelectedStyle(appContext))
        assertFalse(
            "Apply Custom Accent Color must default to OFF",
            PanelIconStyleHelper.isApplyCustomAccentColorEnabled(appContext)
        )
        assertEquals(Color.parseColor("#352930"), PanelIconStyleHelper.getPreviewSwatchColor("Quick Settings", Color.MAGENTA))
        val qsPanelBg = PanelIconStyleHelper.buildPanelBackground("Quick Settings", Color.MAGENTA, 2.0f)
        assertEquals(Color.parseColor("#352930"), qsPanelBg.color?.defaultColor)
        assertEquals(Color.WHITE, PanelIconStyleHelper.resolveIconTint("Quick Settings", Color.MAGENTA))
        assertEquals(Color.parseColor("#F3EFF1"), PanelIconStyleHelper.resolveTileLabelColor("Quick Settings"))
        val qsTileBg = PanelIconStyleHelper.buildIconBadgeDrawable("Quick Settings", Color.MAGENTA, 2.0f) as android.graphics.drawable.RippleDrawable
        val qsCircle = qsTileBg.getDrawable(0) as android.graphics.drawable.GradientDrawable
        assertEquals(Color.parseColor("#221A1F"), qsCircle.color?.defaultColor)

        val pureLiquidBg = PanelIconStyleHelper.buildPanelBackground("Pure Liquid", Color.CYAN, 2.0f)
        assertTrue(
            "Pure Liquid panel background must use deep black #09090B at ~0.92f alpha",
            pureLiquidBg.colors?.all { it == Color.argb(235, 9, 9, 11) } == true
        )
        // With Apply Custom Accent Color OFF, Neo Glow keeps its original #00E5FF cyan even when dot_color is MAGENTA
        assertEquals(
            Color.parseColor("#00E5FF"),
            PanelIconStyleHelper.resolveIconTint("Neo Glow", Color.MAGENTA, useCustomAccent = false)
        )
        // With Apply Custom Accent Color ON, styles override tint with the selected custom color
        assertEquals(
            Color.MAGENTA,
            PanelIconStyleHelper.resolveIconTint("Neo Glow", Color.MAGENTA, useCustomAccent = true)
        )
        assertEquals(
            Color.MAGENTA,
            PanelIconStyleHelper.resolveIconTint("Quick Settings", Color.MAGENTA, useCustomAccent = true)
        )
        assertEquals(Color.WHITE, PanelIconStyleHelper.resolveTileLabelColor("Neo Glow"))
        assertTrue(PanelIconStyleHelper.isBareIconStyle("Sapphire Gloss"))
        assertTrue(PanelIconStyleHelper.isBareIconStyle("Neo Glow"))
        assertTrue(SelectionToolbarHelper.isShowToolbarIconCirclesEnabled(appContext))
        assertEquals(14, PanelIconStyleHelper.ICON_STYLES.size)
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
            "Neon Glow Icons",
            "Duo-Tone Vibrant",
            "Bold Sharp Outline",
            "Liquid Chrome / Metallic",
            "Soft Pastel Pill"
        ).forEach { expected ->
            assertTrue("Missing style $expected", PanelIconStyleHelper.ICON_STYLES.contains(expected))
            assertTrue("Missing style $expected in ALL_STYLES", PanelIconStyleHelper.ALL_STYLES.contains(expected))
        }
        listOf(
            "3D Ceramic Pop",
            "Minimal White",
            "Pure White",
            "Prism 3D Bevel",
            "Glossy Shine Icons",
            "3D Glass Icons",
            "Neon Cyber",
            "Minimal Floating Pill"
        ).forEach { removed ->
            assertFalse("Removed style '$removed' must not exist in ALL_STYLES", PanelIconStyleHelper.ALL_STYLES.contains(removed))
        }

        val serviceCtrl = Robolectric.buildService(FloatingService::class.java).create()
        val service = serviceCtrl.get()
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val overlayCtrl = InlineTextOverlayController(appContext, wm)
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
            PanelIconStyleHelper.ALL_STYLES.forEach { style ->
                prefs.edit().putString("icon_pack", style).commit()
                service.refreshInMemoryCaches()
                applyPanelMethod.invoke(service, panel, style, Color.CYAN, 2.0f)
                assertEquals("popup_panel_$style", panel.tag)

                val tile = createItemMethod.invoke(service, "floating_browser", Color.CYAN, 2.0f, 70f, 3, false) as View
                assertEquals("shortcut_tile_${style}_floating_browser", tile.tag)
                assertNotNull(tile.background)
                val circleContainer = tile.findViewWithTag<View>("shortcut_icon_circle_floating_browser")
                assertNotNull(circleContainer)
                if (PanelIconStyleHelper.isBareIconStyle(style) || PanelIconStyleHelper.isRoundedSquareOutlineStyle(style)) {
                    assertEquals(null, circleContainer.background)
                } else {
                    assertNotNull("Circular ring background expected for $style", circleContainer.background)
                }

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
                val wordBar = root.findViewById<LinearLayout>(R.id.inline_word_action_bar)
                val cutoutBar = root.findViewById<LinearLayout>(R.id.inline_cutout_action_bar)
                assertEquals("word_toolbar_panel_$style", wordBar.tag)
                assertEquals("cutout_toolbar_panel_$style", cutoutBar.tag)
                val copyBtn = wordBar.findViewWithTag<ImageButton>("toolbar_action_copy")
                val speakBtn = wordBar.findViewWithTag<ImageButton>("toolbar_action_speak")
                assertNotNull("Expected toolbar_action_copy for $style", copyBtn)
                assertNotNull("Expected toolbar_action_speak for $style", speakBtn)
                assertNotNull("Toolbar button background must be styled for $style", speakBtn.background)
                assertEquals("Copy button width must match Speak button for $style", speakBtn.layoutParams.width, copyBtn.layoutParams.width)
                assertEquals("Copy button height must match Speak button for $style", speakBtn.layoutParams.height, copyBtn.layoutParams.height)
                assertEquals("Copy button colorFilter must match Speak button for $style", speakBtn.colorFilter, copyBtn.colorFilter)

                val preset1Btn = wordBar.findViewById<ImageButton>(R.id.btn_word_browser_preset_1)
                val preset2Btn = wordBar.findViewById<ImageButton>(R.id.btn_word_browser_preset_2)
                val preset3Btn = wordBar.findViewById<ImageButton>(R.id.btn_word_browser_preset_3)
                assertEquals("Question Box preset 1 must match Speak tint for $style", speakBtn.colorFilter, preset1Btn.colorFilter)
                assertEquals("Question Box preset 2 must match Speak tint for $style", speakBtn.colorFilter, preset2Btn.colorFilter)
                assertEquals("Question Box preset 3 must match Speak tint for $style", speakBtn.colorFilter, preset3Btn.colorFilter)

                overlayCtrl.dismiss()
            }

            // Verify 'Show Circle Around Toolbar Icons' OFF hides circular rings while ON shows them
            prefs.edit().putString("icon_pack", "Quick Settings").commit()
            SelectionToolbarHelper.setShowToolbarIconCirclesEnabled(prefs, false)
            overlayCtrl.showCopyOverlay(
                nodes = emptyList(),
                accentColor = Color.parseColor("#00E5FF"),
                onCopyClicked = {},
                onRescanRequested = {},
                onDismiss = {}
            )
            val bareRoot = InlineTextOverlayController::class.java
                .getDeclaredField("overlayView")
                .apply { isAccessible = true }
                .get(overlayCtrl) as View
            val bareWordBar = bareRoot.findViewById<LinearLayout>(R.id.inline_word_action_bar)
            val bareSpeakBtn = bareWordBar.findViewWithTag<ImageButton>("toolbar_action_speak")
            val bareRipple = bareSpeakBtn.background as android.graphics.drawable.RippleDrawable
            assertEquals("Bare toolbar icon must have no circular background layer when toggle is OFF", 0, bareRipple.numberOfLayers)
            overlayCtrl.dismiss()
            SelectionToolbarHelper.setShowToolbarIconCirclesEnabled(prefs, true)

            // Verify Shortcut Icon Size preset and Icon Circle Size slider both scale icons cleanly and labels wrap
            prefs.edit()
                .putString("icon_pack", "Quick Settings")
                .putString("shortcut_icon_size_preset", "Small")
                .putInt(PanelIconStyleHelper.PREF_ICON_CIRCLE_SIZE, 24)
                .commit()
            service.refreshInMemoryCaches()
            val smallTile = createItemMethod.invoke(service, "floating_browser", Color.CYAN, 2.0f, 80f, 3, false) as ViewGroup
            val smallCircle = smallTile.findViewWithTag<ViewGroup>("shortcut_icon_circle_floating_browser")
            val smallIcon = smallCircle.getChildAt(0)
            val smallLabel = smallTile.getChildAt(1) as TextView
            assertEquals(2, smallLabel.maxLines)
            assertTrue(smallLabel.textSize <= 9.5f * 2.0f + 0.5f)

            prefs.edit()
                .putString("shortcut_icon_size_preset", "Extra Large")
                .putInt(PanelIconStyleHelper.PREF_ICON_CIRCLE_SIZE, 42)
                .commit()
            service.refreshInMemoryCaches()
            val xlTile = createItemMethod.invoke(service, "floating_browser", Color.CYAN, 2.0f, 90f, 3, false) as ViewGroup
            val xlCircle = xlTile.findViewWithTag<ViewGroup>("shortcut_icon_circle_floating_browser")
            val xlIcon = xlCircle.getChildAt(0)
            assertTrue(xlCircle.layoutParams.width > smallCircle.layoutParams.width)
            assertTrue(xlIcon.layoutParams.width > smallIcon.layoutParams.width)
        } finally {
            overlayCtrl.dismiss()
            serviceCtrl.destroy()
        }
    }

    @Test
    fun `Upgrade 1b - Floating Panel & Icon Style lives inside Sidebar Appearance card with updated styles and Apply Custom Accent Color switch`() {
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag("switch_apply_custom_accent_color"))
        composeRule.onNodeWithTag("switch_apply_custom_accent_color").assertIsDisplayed()

        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag("card_sidebar_settings"))
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag("panel_style_selector"))

        composeRule.onNodeWithTag("card_sidebar_settings").assertIsDisplayed()
        composeRule.onNodeWithTag("panel_style_selector").assertIsDisplayed()

        assertTrue(
            composeRule.onAllNodesWithText("Floating Panel & Icon Style").fetchSemanticsNodes().isNotEmpty()
        )
        composeRule.onNodeWithTag("panel_style_selector").performClick()
        composeRule.waitForIdle()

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
            "Neon Glow Icons",
            "Duo-Tone Vibrant",
            "Bold Sharp Outline",
            "Liquid Chrome / Metallic",
            "Soft Pastel Pill"
        ).forEach { styleName ->
            assertTrue(
                "Dropdown must show style '$styleName'",
                composeRule.onAllNodesWithText(styleName).fetchSemanticsNodes().isNotEmpty()
            )
        }

        // Dismiss dropdown before scrolling to Icon Circle Size slider
        composeRule.onNodeWithTag("panel_style_selector").performClick()
        composeRule.waitForIdle()
        composeRule.onNode(hasScrollAction())
            .performScrollToNode(hasTestTag("slider_icon_circle_size"))
        composeRule.onNodeWithTag("slider_icon_circle_size").assertIsDisplayed()
    }

    @Test
    fun `Upgrade 2 - Circle-to-Search image cutout builds Lens v3 multipart POST form while text search remains intact`() {
        assertEquals("https://lens.google.com/v3/upload", SelectionToolbarHelper.buildBrowserImageSearchUrl())
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        try {
            // 1) Image cutout -> compressed JPEG quality=85 base64 -> multipart DataTransfer POST form to lens.google.com/v3/upload
            val cutout = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.MAGENTA) }
            val imgWin = FloatingMiniApps.openGoogleImageSearchInBrowser(
                context = appContext,
                manager = fwm,
                accentColor = Color.CYAN,
                fallbackQuery = "ignored",
                cutoutBitmap = cutout,
                stackNewInstance = false
            )!!
            val wv = findFirstWebView(imgWin.contentHost)!!
            val loadedData = Shadows.shadowOf(wv).lastLoadDataWithBaseURL
            assertNotNull("Cutout search must load self-submitting multipart upload HTML", loadedData)
            assertEquals("https://lens.google.com/", loadedData!!.baseUrl)
            val html = loadedData.data
            assertTrue(html.contains("https://lens.google.com/v3/upload"))
            assertTrue(html.contains("enctype=\"multipart/form-data\""))
            assertTrue(html.contains("name=\"encoded_image\""))
            assertTrue(html.contains("DataTransfer"))
            assertTrue(html.contains("DOMContentLoaded"))
            assertTrue(html.contains("form.submit()"))

            // 2) Text-only search (cutoutBitmap == null) -> normal text search URL
            val textWin = FloatingMiniApps.openGoogleImageSearchInBrowser(
                context = appContext,
                manager = fwm,
                accentColor = Color.CYAN,
                fallbackQuery = "Kotlin coroutines",
                cutoutBitmap = null,
                stackNewInstance = true
            )!!
            val textWv = findFirstWebView(textWin.contentHost)!!
            val textUrl = Shadows.shadowOf(textWv).lastLoadedUrl.orEmpty()
            assertTrue("Expected text search URL, got: $textUrl", textUrl.contains("Kotlin"))
        } finally {
            fwm.closeAllWindows()
        }
    }

    @Test
    fun `Upgrade 3 - Ultra-fast 50ms auto-send watcher monitors thumbnails and clicks enabled Send up to 10s`() {
        val js = FloatingMiniApps.getPostUploadAutoSendScript()
        assertTrue(js.contains("50)"))
        assertTrue(js.contains("10000"))
        assertTrue(js.contains("MutationObserver"))
        assertTrue(js.contains("img[src^=\"blob:\"]"))
        assertTrue(js.contains("img[src^=\"data:\"]"))
        assertTrue(js.contains("[data-testid*=\"thumbnail\"]"))
        assertTrue(js.contains(".attachment-preview"))
        assertTrue(js.contains("button:has(svg)"))
        assertTrue(js.contains("aria-disabled"))
        assertFalse(js.contains("600"))
    }

    @Test
    fun `Upgrade 4 - Recorder two-stage 44_1kHz Stereo PCM to 192kbps MP3 pipeline and 4 equal-size buttons work`() {
        assertEquals(44100, FloatingAudioRecorder.PREFERRED_SAMPLE_RATE)
        assertEquals(2, FloatingAudioRecorder.CHANNELS)
        assertEquals(192, FloatingAudioRecorder.BITRATE_KBPS)
        assertEquals(65536, FloatingAudioRecorder.PCM_BUFFER_BYTES)

        // Generate real 44.1 kHz Stereo 16-bit LE PCM file and convert to 192 kbps MP3
        val tmpDir = File(appContext.cacheDir, "test_pcm_conv").apply { mkdirs() }
        val pcmFile = File(tmpDir, "source.pcm")
        val mp3File = File(tmpDir, "out.mp3")
        try {
            val totalFrames = Mp3AudioEncoder.SAMPLES_PER_FRAME * 3
            val byteBuffer = ByteBuffer.allocate(totalFrames * 2 * 2).order(ByteOrder.LITTLE_ENDIAN)
            for (i in 0 until totalFrames) {
                val left = (12000.0 * sin(2.0 * PI * 440.0 * i / 44100.0)).roundToInt().toShort()
                val right = (12000.0 * sin(2.0 * PI * 660.0 * i / 44100.0)).roundToInt().toShort()
                byteBuffer.putShort(left)
                byteBuffer.putShort(right)
            }
            FileOutputStream(pcmFile).use { it.write(byteBuffer.array()) }

            val ok = FloatingAudioRecorder.convertPcmFileToMp3(
                pcmFile = pcmFile,
                mp3File = mp3File,
                sampleRate = 44100,
                bitrateKbps = 192,
                channels = 2,
                gain = 1.25f
            )
            assertTrue("convertPcmFileToMp3 must succeed", ok)
            val mp3Bytes = mp3File.readBytes()
            val hdr = Mp3AudioEncoder.parseFrameHeader(mp3Bytes, 0)
            assertNotNull("Valid MPEG-1 Layer III header expected", hdr)
            assertEquals(44100, hdr!!.sampleRate)
            assertEquals(192, hdr.bitrateKbps)
            assertEquals(2, hdr.channels)
        } finally {
            tmpDir.deleteRecursively()
        }

        // Verify 4 equal-size buttons in Floating Audio Recorder UI: Start | Pause | Save | Delete
        Shadows.shadowOf(appContext).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        FloatingAudioRecorder.testModeNoHardwareCapture = true
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        try {
            val win = FloatingAudioRecorder.openWindow(appContext, fwm, Color.CYAN)!!
            val row = win.contentHost.findViewWithTag<LinearLayout>("fw_rec_controls_row")
            assertNotNull(row)
            assertEquals(4, row.childCount)
            assertEquals(4f, row.weightSum, 0.001f)

            val btnStart = row.findViewWithTag<TextView>("fw_rec_btn_start")
            val btnPause = row.findViewWithTag<TextView>("fw_rec_btn_pause")
            val btnSave = row.findViewWithTag<TextView>("fw_rec_btn_save")
            val btnDelete = row.findViewWithTag<TextView>("fw_rec_btn_delete")
            assertEquals("Start", btnStart.text.toString())
            assertEquals("Pause", btnPause.text.toString())
            assertEquals("Save", btnSave.text.toString())
            assertEquals("Delete", btnDelete.text.toString())

            val buttons = listOf(btnStart, btnPause, btnSave, btnDelete)
            val heights = buttons.map { (it.layoutParams as LinearLayout.LayoutParams).height }.distinct()
            assertEquals("All 4 buttons must have identical height", 1, heights.size)
            buttons.forEach { btn ->
                val lp = btn.layoutParams as LinearLayout.LayoutParams
                assertEquals(0, lp.width)
                assertEquals(1f, lp.weight, 0.001f)
            }

            // Start -> Delete discards and returns to IDLE cleanly
            btnStart.performClick()
            ShadowLooper.idleMainLooper()
            assertEquals(FloatingAudioRecorder.RecorderState.RECORDING, FloatingAudioRecorder.state)
            btnDelete.performClick()
            ShadowLooper.idleMainLooper()
            assertEquals(FloatingAudioRecorder.RecorderState.IDLE, FloatingAudioRecorder.state)
        } finally {
            FloatingAudioRecorder.release(appContext)
            fwm.closeAllWindows()
        }
    }

    @Test
    fun `Upgrade 5 - WhatsApp forces Chrome 131 Desktop UA without download redirect and YouTube Ad-Block defaults OFF`() {
        assertFalse(
            "YouTube Ad-Block must strictly default to OFF on fresh install",
            FloatingMiniApps.isYouTubeAdBlockEnabled(appContext)
        )

        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        try {
            val ytWin = FloatingMiniApps.openFloatingYouTube(appContext, fwm, Color.RED)!!
            val ytAdToggle = ytWin.menuDrawer.findViewWithTag<TextView>("fw_youtube_adblock_toggle")
            assertNotNull(ytAdToggle)
            assertTrue("YouTube Ad-Block menu item must start OFF", ytAdToggle.text.toString().contains("OFF"))

            val waWin = FloatingMiniApps.openFloatingSocialApp(appContext, fwm, Color.GREEN, "whatsapp")!!
            val waWeb = waWin.contentHost.findViewWithTag<WebView>("fw_social_webview_whatsapp")
            assertNotNull(waWeb)
            assertEquals(FloatingMiniApps.WHATSAPP_CHROME_DESKTOP_UA, waWeb.settings.userAgentString)
            assertTrue(waWeb.settings.javaScriptEnabled)
            assertTrue(waWeb.settings.domStorageEnabled)
            assertTrue(waWeb.settings.databaseEnabled)
            assertFalse(waWeb.settings.useWideViewPort)
            assertFalse(waWeb.settings.loadWithOverviewMode)
            assertEquals("https://web.whatsapp.com", Shadows.shadowOf(waWeb).lastLoadedUrl)
        } finally {
            fwm.closeAllWindows()
        }
    }

    private fun findFirstWebView(root: View): WebView? {
        val stack = ArrayDeque<View>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val v = stack.removeFirst()
            if (v is WebView) return v
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) stack.add(v.getChildAt(i))
            }
        }
        return null
    }
}
