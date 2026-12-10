package com.example

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ResolveInfo
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.view.ActionMode
import android.view.Menu
import android.view.MenuItem
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Switch
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.io.File
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SmartDotTwentyThreeUpgradesTest {

    private lateinit var appContext: Context

    @Before
    fun setUp() {
        appContext = RuntimeEnvironment.getApplication()
        appContext.getSharedPreferences(SelectionToolbarHelper.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit()
        FloatingAudioRecorder.release(appContext)
        FloatingAudioRecorder.testModeNoHardwareCapture = false
    }

    @After
    fun tearDown() {
        FloatingAudioRecorder.release(appContext)
        FloatingAudioRecorder.testModeNoHardwareCapture = false
    }

    // ---------------------------------------------------------
    // Update 1: Disable Left-to-Right Swipe Restore on Maximized Windows
    // ---------------------------------------------------------
    @Test
    fun `Update 1 - Maximized window ignores left-to-right horizontal swipe while double-tap still restores`() {
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        val dm = appContext.resources.displayMetrics
        try {
            val win = FloatingMiniApps.openFloatingNotes(
                appContext,
                fwm,
                CoroutineScope(Dispatchers.Main + Job()),
                Color.CYAN
            )!!
            fwm.toggleFullscreen(win)
            assertTrue(win.isMaximized)

            val root = win.rootView as BottomEdgeSwipeLinearLayout
            val maxW = dm.widthPixels
            val maxH = win.layoutParams.height
            root.measure(
                View.MeasureSpec.makeMeasureSpec(maxW, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(maxH, View.MeasureSpec.EXACTLY)
            )
            root.layout(0, 0, maxW, maxH)

            // Sweep left-to-right across the window: must remain maximized
            root.dispatchTouchEvent(MotionEvent.obtain(10L, 10L, MotionEvent.ACTION_DOWN, 100f, 300f, 0))
            root.dispatchTouchEvent(MotionEvent.obtain(10L, 35L, MotionEvent.ACTION_MOVE, 280f, 305f, 0))
            root.dispatchTouchEvent(MotionEvent.obtain(10L, 60L, MotionEvent.ACTION_UP, 340f, 305f, 0))
            assertTrue("Left-to-right swipe must NOT restore maximized window", win.isMaximized)

            // Double-tap on non-input header must still restore cleanly
            root.dispatchTouchEvent(MotionEvent.obtain(100L, 100L, MotionEvent.ACTION_DOWN, 180f, 15f, 0))
            root.dispatchTouchEvent(MotionEvent.obtain(100L, 120L, MotionEvent.ACTION_UP, 180f, 15f, 0))
            root.dispatchTouchEvent(MotionEvent.obtain(100L, 160L, MotionEvent.ACTION_DOWN, 180f, 15f, 0))
            root.dispatchTouchEvent(MotionEvent.obtain(100L, 180L, MotionEvent.ACTION_UP, 180f, 15f, 0))
            ShadowLooper.idleMainLooper()
            assertFalse("Double-tap must still restore from maximized", win.isMaximized)
        } finally {
            fwm.closeAllWindows()
        }
    }

    // ---------------------------------------------------------
    // Update 2: Auto-Send Immediately After Image Upload
    // ---------------------------------------------------------
    @Test
    fun `Update 2 - Base64 upload script enables auto-send both with and without prompt text`() {
        val sampleB64 = FloatingMiniApps.encodeBitmapToPngBase64(
            Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        )

        val scriptNoPrompt = FloatingMiniApps.getBase64UploadAndPromptScript(sampleB64, "")
        assertTrue(scriptNoPrompt.contains("tryAutoSend"))
        assertTrue(scriptNoPrompt.contains("__smartDotAutoSendScheduled"))
        assertTrue(scriptNoPrompt.contains("__smartDotAutoSent"))
        assertTrue(scriptNoPrompt.contains("Search by image"))
        assertTrue(scriptNoPrompt.contains("Google Lens"))
        assertTrue(scriptNoPrompt.contains("MutationObserver"))

        val scriptWithPrompt = FloatingMiniApps.getBase64UploadAndPromptScript(sampleB64, "Solve this problem")
        assertTrue(scriptWithPrompt.contains("Solve this problem"))
        assertTrue(scriptWithPrompt.contains("tryAutoSend"))
    }

    // ---------------------------------------------------------
    // Update 3: Google Search-by-Image from Screen Text Copy Browser Icon
    // ---------------------------------------------------------
    @Test
    fun `Update 3 - Browser icon in Screen Text Copy with image cutout opens Google Lens v3 upload`() {
        assertEquals("https://lens.google.com/v3/upload", SelectionToolbarHelper.buildBrowserImageSearchUrl())

        val cutout = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.RED)
        }
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        try {
            val win = FloatingMiniApps.openGoogleImageSearchInBrowser(
                context = appContext,
                manager = fwm,
                accentColor = Color.CYAN,
                fallbackQuery = "random ocr text",
                question = "Explain",
                cutoutBitmap = cutout,
                stackNewInstance = true
            )
            assertNotNull(win)
            val wv = win!!.contentHost.let { host ->
                var found: android.webkit.WebView? = null
                val stack = ArrayDeque<View>()
                stack.add(host)
                while (stack.isNotEmpty()) {
                    val v = stack.removeFirst()
                    if (v is android.webkit.WebView) {
                        found = v
                        break
                    }
                    if (v is android.view.ViewGroup) {
                        for (i in 0 until v.childCount) stack.add(v.getChildAt(i))
                    }
                }
                found
            }
            assertNotNull(wv)
            val shadowWv = Shadows.shadowOf(wv!!)
            val html = shadowWv.lastLoadDataWithBaseURL?.data.orEmpty()
            assertTrue(html.contains("https://lens.google.com/v3/upload"))
            assertTrue(html.contains("name=\"encoded_image\""))
            assertTrue(html.contains("DataTransfer"))
        } finally {
            fwm.closeAllWindows()
        }
    }

    // ---------------------------------------------------------
    // Update 4: Find Song via Google Song Recognition + Target Preference
    // ---------------------------------------------------------
    @Test
    fun `Update 4 - Find Song creates Google MUSIC_SEARCH intent and falls back to listener when unavailable`() {
        // Without Google Search activity resolved, createGoogleSongSearchIntent returns null and falls back to listener
        assertEquals(null, FloatingMiniApps.createGoogleSongSearchIntent(appContext))

        // Register Google Search MUSIC_SEARCH ResolveInfo and verify intent builds cleanly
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
        val intent = FloatingMiniApps.createGoogleSongSearchIntent(appContext)
        assertEquals("com.google.android.googlequicksearchbox.MUSIC_SEARCH", intent?.action)
        assertEquals(SelectionToolbarHelper.GOOGLE_APP_PACKAGE, intent?.`package`)

        // Default target is youtube, switchable to google
        assertEquals("youtube", FloatingMiniApps.getFindSongTarget(appContext))
        FloatingMiniApps.setFindSongTarget(appContext, "google")
        assertEquals("google", FloatingMiniApps.getFindSongTarget(appContext))

        // When calling openFloatingSongListener directly (or when MUSIC_SEARCH isn't present), listener opens cleanly
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        try {
            FloatingMiniApps.openFloatingSongListener(appContext, fwm, Color.CYAN)
            assertNotNull(fwm.getWindow("floating_song_listener"))
        } finally {
            fwm.closeAllWindows()
        }

        // Verify recognized song routes cleanly into Floating Google or Floating YouTube
        val wm2 = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm2 = FloatingWindowManager(appContext, wm2)
        try {
            FloatingMiniApps.setFindSongTarget(appContext, "youtube")
            FloatingMiniApps.openRecognizedSongInFloatingTarget(appContext, fwm2, Color.CYAN, "Interstellar Main Theme")
            assertNotNull(fwm2.getWindow("floating_youtube"))

            FloatingMiniApps.setFindSongTarget(appContext, "google")
            FloatingMiniApps.openRecognizedSongInFloatingTarget(appContext, fwm2, Color.CYAN, "Interstellar Main Theme")
            val browserWinId = fwm2.getOpenWindowIds().firstOrNull { it.startsWith("floating_browser") }
            assertNotNull(browserWinId)
        } finally {
            fwm2.closeAllWindows()
        }
    }

    // ---------------------------------------------------------
    // Update 5: Image Paste Deduplication + Native ActionMode Paste
    // ---------------------------------------------------------
    @Test
    fun `Update 5 - Clipboard paste JS deduplicates within 600ms and injects Paste into native ActionMode`() {
        val b64 = FloatingMiniApps.encodeBitmapToPngBase64(
            Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
        )
        val pasteJs = FloatingMiniApps.getBase64ClipboardPasteScript(b64)
        assertTrue("Must guard against rapid duplicate pastes", pasteJs.contains("__smartDotLastPasteTs"))
        assertTrue("Must return immediately after single file input upload without also firing ClipboardEvent", pasteJs.contains("return 'uploaded_via_input'"))
        assertTrue("Must read both items and files in paste listener", FloatingMiniApps.CLIPBOARD_PASTE_LISTENER_JS.contains("cd.items"))
        assertTrue("Paste listener must ignore internal synthetic paste dispatch", FloatingMiniApps.CLIPBOARD_PASTE_LISTENER_JS.contains("__smartDotInternalPasteDispatch"))

        // Put an image URI onto system clipboard
        val cm = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val fakeUri = Uri.parse("content://com.example.fileprovider/shared/test.png")
        cm.setPrimaryClip(ClipData.newUri(appContext.contentResolver, "Image", fakeUri))

        val wv = FloatingMiniApps.KeepAliveWebView(
            context = appContext,
            enableClipboardImageActionMode = true
        )

        val addedItems = ArrayList<String>()
        val fakeMenu = object : Menu {
            private val items = ArrayList<MenuItem>()
            override fun add(title: CharSequence?): MenuItem = add(0, 0, 0, title)
            override fun add(titleRes: Int): MenuItem = add(0, 0, 0, "")
            override fun add(groupId: Int, itemId: Int, order: Int, title: CharSequence?): MenuItem {
                val label = title?.toString().orEmpty()
                addedItems.add(label)
                val mi = object : MenuItem {
                    override fun getItemId(): Int = itemId
                    override fun getGroupId(): Int = groupId
                    override fun getOrder(): Int = order
                    override fun setTitle(title: CharSequence?) = this
                    override fun setTitle(title: Int) = this
                    override fun getTitle(): CharSequence? = title
                    override fun setTitleCondensed(title: CharSequence?) = this
                    override fun getTitleCondensed(): CharSequence? = title
                    override fun setIcon(icon: android.graphics.drawable.Drawable?) = this
                    override fun setIcon(iconRes: Int) = this
                    override fun getIcon() = null
                    override fun setIntent(intent: Intent?) = this
                    override fun getIntent() = null
                    override fun setShortcut(numericChar: Char, alphaChar: Char) = this
                    override fun setNumericShortcut(numericChar: Char) = this
                    override fun getNumericShortcut() = '0'
                    override fun setAlphabeticShortcut(alphaChar: Char) = this
                    override fun getAlphabeticShortcut() = 'a'
                    override fun setCheckable(checkable: Boolean) = this
                    override fun isCheckable() = false
                    override fun setChecked(checked: Boolean) = this
                    override fun isChecked() = false
                    override fun setVisible(visible: Boolean) = this
                    override fun isVisible() = true
                    override fun setEnabled(enabled: Boolean) = this
                    override fun isEnabled() = true
                    override fun hasSubMenu() = false
                    override fun getSubMenu() = null
                    override fun setOnMenuItemClickListener(menuItemClickListener: MenuItem.OnMenuItemClickListener?) = this
                    override fun getMenuInfo() = null
                    override fun setShowAsAction(actionEnum: Int) {}
                    override fun setShowAsActionFlags(actionEnum: Int) = this
                    override fun setActionView(view: View?) = this
                    override fun setActionView(resId: Int) = this
                    override fun getActionView() = null
                    override fun setActionProvider(actionProvider: android.view.ActionProvider?) = this
                    override fun getActionProvider() = null
                    override fun expandActionView() = false
                    override fun collapseActionView() = false
                    override fun isActionViewExpanded() = false
                    override fun setOnActionExpandListener(listener: MenuItem.OnActionExpandListener?) = this
                }
                items.add(mi)
                return mi
            }
            override fun add(groupId: Int, itemId: Int, order: Int, titleRes: Int) = add(groupId, itemId, order, "")
            override fun addSubMenu(title: CharSequence?) = null
            override fun addSubMenu(titleRes: Int) = null
            override fun addSubMenu(groupId: Int, itemId: Int, order: Int, title: CharSequence?) = null
            override fun addSubMenu(groupId: Int, itemId: Int, order: Int, titleRes: Int) = null
            override fun addIntentOptions(groupId: Int, itemId: Int, order: Int, caller: android.content.ComponentName?, specifics: Array<out Intent>?, intent: Intent?, flags: Int, outSpecificItems: Array<out MenuItem>?) = 0
            override fun removeItem(id: Int) {}
            override fun removeGroup(groupId: Int) {}
            override fun clear() { items.clear() }
            override fun setGroupCheckable(group: Int, checkable: Boolean, exclusive: Boolean) {}
            override fun setGroupVisible(group: Int, visible: Boolean) {}
            override fun setGroupEnabled(group: Int, enabled: Boolean) {}
            override fun hasVisibleItems() = items.isNotEmpty()
            override fun findItem(id: Int) = items.firstOrNull { it.itemId == id }
            override fun size() = items.size
            override fun getItem(index: Int) = items[index]
            override fun close() {}
            override fun performShortcut(keyCode: Int, event: android.view.KeyEvent?, flags: Int) = false
            override fun isShortcutKey(keyCode: Int, event: android.view.KeyEvent?) = false
            override fun performIdentifierAction(id: Int, flags: Int) = false
            override fun setQwertyMode(isQwerty: Boolean) {}
        }

        val wrappedCb = wv.wrapActionModeCallback(object : ActionMode.Callback2() {
            override fun onCreateActionMode(mode: ActionMode?, menu: Menu?) = true
            override fun onPrepareActionMode(mode: ActionMode?, menu: Menu?) = false
            override fun onActionItemClicked(mode: ActionMode?, item: MenuItem?) = false
            override fun onDestroyActionMode(mode: ActionMode?) {}
        })!!
        val fakeMode = object : ActionMode() {
            override fun setTitle(title: CharSequence?) {}
            override fun setTitle(resId: Int) {}
            override fun setSubtitle(subtitle: CharSequence?) {}
            override fun setSubtitle(resId: Int) {}
            override fun setCustomView(view: View?) {}
            override fun invalidate() {}
            override fun finish() {}
            override fun getMenu(): Menu = fakeMenu
            override fun getTitle(): CharSequence = ""
            override fun getSubtitle(): CharSequence = ""
            override fun getCustomView(): View? = null
            override fun getMenuInflater() = android.view.MenuInflater(appContext)
        }

        wrappedCb.onPrepareActionMode(fakeMode, fakeMenu)
        assertTrue("Long-press ActionMode must include Paste when image URI is in clipboard", addedItems.contains("Paste"))

        val pasteMenuItem = fakeMenu.findItem(FloatingMiniApps.SMART_DOT_PASTE_IMAGE_MENU_ID)
        assertNotNull("Injected Paste menu item must be present", pasteMenuItem)
    }

    // ---------------------------------------------------------
    // Update 6: Floating MP3 Audio Recorder, 200% Boost & MP3 Encoder
    // ---------------------------------------------------------
    @Test
    fun `Update 6 - AudioGainMixer boosts system audio 200 percent with soft clipping and Mp3AudioEncoder produces valid MP3 frames`() {
        // Verify 200% boost (x2.0) in linear region
        val sysLow = shortArrayOf(4000, -4000)
        val boostedLow = AudioGainMixer.mixPcm(
            systemPcm = sysLow,
            systemCount = sysLow.size,
            micPcm = null,
            micCount = 0
        )
        assertEquals(8000, boostedLow[0].toInt())
        assertEquals(-8000, boostedLow[1].toInt())

        // Verify soft clipping prevents overflow on loud 200% boosted signal + mic
        val sysLoud = shortArrayOf(30000, -30000)
        val micLoud = shortArrayOf(15000, -15000)
        val mixedLoud = AudioGainMixer.mixPcm(sysLoud, 2, micLoud, 2)
        assertTrue("Soft clipper must stay below +32767", mixedLoud[0].toInt() in 28000..32767)
        assertTrue("Soft clipper must stay above -32768", mixedLoud[1].toInt() in -32768..-28000)

        // Generate 440Hz sine wave (3 frames = 3456 samples) and encode to MP3
        val pcm = ShortArray(Mp3AudioEncoder.SAMPLES_PER_FRAME * 3) { i ->
            (14000.0 * sin(2.0 * PI * 440.0 * i / 44100.0)).roundToInt().toShort()
        }
        val mp3Bytes = Mp3AudioEncoder.encodeSamplesToByteArray(pcm, sampleRate = 44100, bitrateKbps = 128)
        assertTrue("MP3 output must contain encoded bytes", mp3Bytes.size >= 1200)

        // Parse every frame header to verify genuine MPEG-1 Layer III 44.1kHz 128kbps Mono framing
        var offset = 0
        var frameCount = 0
        while (offset < mp3Bytes.size) {
            val info = Mp3AudioEncoder.parseFrameHeader(mp3Bytes, offset)
            assertNotNull("Invalid MP3 sync/header at offset $offset", info)
            assertEquals(44100, info!!.sampleRate)
            assertEquals(128, info.bitrateKbps)
            assertTrue(info.isMono)
            assertTrue(info.frameSizeBytes == 417 || info.frameSizeBytes == 418)
            offset += info.frameSizeBytes
            frameCount++
        }
        assertEquals(3, frameCount)
        assertEquals(mp3Bytes.size, offset)
    }

    @Test
    fun `Update 6 - FloatingAudioRecorder UI toggles, Start-Pause-Resume-Save flow and ShortcutCatalog migration work`() {
        // ShortcutCatalog replaced screen_record and upgraded audio_record to MP3 Audio Recorder
        assertFalse(ACTION_LIST.any { it.id == "screen_record" })
        val audioRecAction = ACTION_LIST.firstOrNull { it.id == "audio_record" }
        assertNotNull(audioRecAction)
        assertEquals("MP3 Audio Recorder", audioRecAction!!.name)
        assertEquals("MP3 Recorder", resolveShortcutShortLabel("audio_record"))

        Shadows.shadowOf(RuntimeEnvironment.getApplication()).grantPermissions(android.Manifest.permission.RECORD_AUDIO)
        FloatingAudioRecorder.testModeNoHardwareCapture = true
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        try {
            val win = FloatingAudioRecorder.openWindow(appContext, fwm, Color.CYAN)!!
            val root = win.contentHost
            val btnStart = root.findViewWithTag<TextView>("fw_rec_btn_start")
            val btnPause = root.findViewWithTag<TextView>("fw_rec_btn_pause")
            val btnSave = root.findViewWithTag<TextView>("fw_rec_btn_save")
            val toggleSys = root.findViewWithTag<Switch>("fw_rec_toggle_system")
            val toggleMic = root.findViewWithTag<Switch>("fw_rec_toggle_mic")
            val tvStatus = root.findViewWithTag<TextView>("fw_audio_recorder_status")

            assertNotNull(btnStart)
            assertNotNull(btnPause)
            assertNotNull(btnSave)
            assertNotNull(toggleSys)
            assertNotNull(toggleMic)

            // Toggle System Sound & Mic independently
            toggleSys.isChecked = false
            assertFalse(FloatingAudioRecorder.isSystemSoundEnabled)
            toggleSys.isChecked = true
            assertTrue(FloatingAudioRecorder.isSystemSoundEnabled)
            toggleMic.isChecked = false
            assertFalse(FloatingAudioRecorder.isMicEnabled)
            toggleMic.isChecked = true
            assertTrue(FloatingAudioRecorder.isMicEnabled)

            // Start -> Pause -> Resume -> Save
            btnStart.performClick()
            ShadowLooper.idleMainLooper()
            assertEquals(FloatingAudioRecorder.RecorderState.RECORDING, FloatingAudioRecorder.state)
            assertTrue(tvStatus.text.toString().contains("Recording"))

            btnPause.performClick()
            ShadowLooper.idleMainLooper()
            assertEquals(FloatingAudioRecorder.RecorderState.PAUSED, FloatingAudioRecorder.state)
            assertEquals("Resume", btnPause.text.toString())

            btnPause.performClick()
            ShadowLooper.idleMainLooper()
            assertEquals(FloatingAudioRecorder.RecorderState.RECORDING, FloatingAudioRecorder.state)
            assertEquals("Pause", btnPause.text.toString())

            btnSave.performClick()
            ShadowLooper.idleMainLooper()
            assertEquals(FloatingAudioRecorder.RecorderState.IDLE, FloatingAudioRecorder.state)
        } finally {
            FloatingAudioRecorder.release(appContext)
            fwm.closeAllWindows()
        }
    }

    // ---------------------------------------------------------
    // Update 7: Default Box 2 Preset Texts & Icons
    // ---------------------------------------------------------
    @Test
    fun `Update 7 - Box 2 preset buttons initialize with exact default Hindi-English texts and icons`() {
        val prefs = appContext.getSharedPreferences(SelectionToolbarHelper.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        assertEquals("Translate to हिंदी ----", SelectionToolbarHelper.getBox2Preset1Text(prefs))
        assertEquals("इसका मतलब ? ----", SelectionToolbarHelper.getBox2Preset2Text(prefs))
        assertEquals("शॉर्ट में बताओ ----", SelectionToolbarHelper.getBox2Preset3Text(prefs))

        assertEquals(SelectionToolbarHelper.PresetIconOption.TRANSLATE, SelectionToolbarHelper.getBox2Preset1Icon(prefs))
        assertEquals(SelectionToolbarHelper.PresetIconOption.MEANING, SelectionToolbarHelper.getBox2Preset2Icon(prefs))
        assertEquals(SelectionToolbarHelper.PresetIconOption.SUMMARY, SelectionToolbarHelper.getBox2Preset3Icon(prefs))

        // Verify user edits still persist and override defaults
        SelectionToolbarHelper.saveBox2Preset1Text(prefs, "Custom 1")
        SelectionToolbarHelper.saveBox2Preset2Icon(prefs, SelectionToolbarHelper.PresetIconOption.SPARKLE)
        assertEquals("Custom 1", SelectionToolbarHelper.getBox2Preset1Text(prefs))
        assertEquals(SelectionToolbarHelper.PresetIconOption.SPARKLE, SelectionToolbarHelper.getBox2Preset2Icon(prefs))
    }
}
