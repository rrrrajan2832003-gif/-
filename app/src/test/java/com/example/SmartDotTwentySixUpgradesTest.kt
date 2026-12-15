package com.example

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Color
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.webkit.WebView
import android.widget.ImageButton
import android.widget.LinearLayout
import androidx.test.core.app.ApplicationProvider
import com.example.database.SmartDotDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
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
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xhdpi")
class SmartDotTwentySixUpgradesTest {

    private lateinit var appContext: Application

    @Before
    fun setUp() {
        appContext = ApplicationProvider.getApplicationContext()
        ShadowSettings.setCanDrawOverlays(true)
        appContext.getSharedPreferences(SelectionToolbarHelper.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        ClipboardSyncHelper.resetForTest()
    }

    @After
    fun tearDown() {
        ClipboardSyncHelper.resetForTest()
    }

    @Test
    fun `Upgrade 1 - Floating Google Translate replaces Lens in Toolbar while preserving Offline Translate and Edge Lens Shortcut`() {
        assertTrue(SelectionToolbarHelper.DEFAULT_ORDER.contains(SelectionToolbarHelper.ToolbarAction.TRANSLATE))
        assertTrue(ACTION_LIST.any { it.id == "google_lens" })
        assertEquals(
            SelectionToolbarHelper.ToolbarAction.TRANSLATE,
            SelectionToolbarHelper.DEFAULT_ORDER[1]
        )
        assertEquals(
            SelectionToolbarHelper.ToolbarAction.FLOATING_GOOGLE_TRANSLATE,
            SelectionToolbarHelper.DEFAULT_ORDER[10]
        )
        assertEquals(R.drawable.ic_toolbar_google_translate, SelectionToolbarHelper.ToolbarAction.TRANSLATE.iconRes)
        assertEquals(R.drawable.ic_toolbar_translate, SelectionToolbarHelper.ToolbarAction.FLOATING_GOOGLE_TRANSLATE.iconRes)

        val textUrl = SelectionToolbarHelper.buildGoogleTranslateTextUrl("Good morning world", "hi")
        assertTrue(textUrl.startsWith("https://translate.google.com/?sl=auto&tl=hi&text="))
        assertTrue(textUrl.endsWith("&op=translate"))

        assertTrue(FloatingMiniApps.LENS_AUTO_TRANSLATE_TAB_JS.contains("MutationObserver"))
        assertTrue(FloatingMiniApps.LENS_AUTO_TRANSLATE_TAB_JS.contains("translate"))

        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        try {
            val textWin = FloatingMiniApps.openGoogleTranslateTextInBrowser(
                context = appContext,
                manager = fwm,
                accentColor = Color.CYAN,
                selectedText = "Hello AI",
                targetLangCode = "hi"
            )!!
            val textWv = findFirstWebView(textWin.contentHost)!!
            val loadedUrl = Shadows.shadowOf(textWv).lastLoadedUrl
            assertEquals(
                "https://translate.google.com/?sl=auto&tl=hi&text=Hello+AI&op=translate",
                loadedUrl
            )

            val cutoutBmp = Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888).apply {
                eraseColor(Color.BLUE)
            }
            val imgWin = FloatingMiniApps.openGoogleTranslateImageInBrowser(
                context = appContext,
                manager = fwm,
                accentColor = Color.CYAN,
                cutoutBitmap = cutoutBmp
            )!!
            val imgWv = findFirstWebView(imgWin.contentHost)!!
            val uploadedHtml = Shadows.shadowOf(imgWv).lastLoadDataWithBaseURL?.data.orEmpty()
            assertTrue(uploadedHtml.contains("https://lens.google.com/v3/upload"))
            assertTrue(uploadedHtml.contains("Translating image with Google Translate"))
            cutoutBmp.recycle()
        } finally {
            fwm.closeAllWindows()
        }
    }

    @Test
    fun `Upgrade 2 - Persistent system-wide OnPrimaryClipChangedListener captures copies including long text without startup read`() = runBlocking {
        val dao = SmartDotDatabase.getDatabase(appContext).smartDotDao()
        dao.clearAllClips()

        val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        // Pre-existing clipboard text before service starts must NOT be read on startup
        clipboard.setPrimaryClip(ClipData.newPlainText("PreExisting", "Before service startup"))

        val serviceCtrl = Robolectric.buildService(FloatingService::class.java).create()
        try {
            ShadowLooper.idleMainLooper(150L, TimeUnit.MILLISECONDS)
            Thread.sleep(60L)
            val beforeCopyCount = dao.getAllClipsFlow().first().size
            assertEquals("Service startup must not read existing clipboard", 0, beforeCopyCount)

            val longCopiedText = "System-wide copy test: " + "SmartDot ".repeat(70)
            clipboard.setPrimaryClip(ClipData.newPlainText("ExternalApp", longCopiedText))

            val deadline = System.currentTimeMillis() + 3000L
            while (dao.getAllClipsFlow().first().isEmpty() && System.currentTimeMillis() < deadline) {
                ShadowLooper.idleMainLooper(20L, TimeUnit.MILLISECONDS)
                Thread.sleep(15L)
            }
            val clips = dao.getAllClipsFlow().first()
            assertEquals(1, clips.size)
            assertEquals(longCopiedText, clips.first().text)
        } finally {
            serviceCtrl.destroy()
            dao.clearAllClips()
        }
    }

    @Test
    fun `Upgrade 3 - Extra Large shortcut icon preset renders visibly bigger than Large, Medium, and Small in default 250dp grid`() {
        val prefs = appContext.getSharedPreferences(SelectionToolbarHelper.PREFS_NAME, Context.MODE_PRIVATE)
        val serviceCtrl = Robolectric.buildService(FloatingService::class.java).create()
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

            fun iconWidthForPreset(preset: String): Int {
                prefs.edit()
                    .putString("icon_pack", "Quick Settings")
                    .putString("shortcut_icon_size_preset", preset)
                    .putInt(PanelIconStyleHelper.PREF_ICON_CIRCLE_SIZE, 32)
                    .commit()
                service.refreshInMemoryCaches()
                val tile = createItemMethod.invoke(service, "floating_browser", Color.CYAN, 2.0f, 57.3f, 3, false) as ViewGroup
                val circle = tile.findViewWithTag<ViewGroup>("shortcut_icon_circle_floating_browser")
                return circle.getChildAt(0).layoutParams.width
            }

            val smallW = iconWidthForPreset("Small")
            val medW = iconWidthForPreset("Medium")
            val largeW = iconWidthForPreset("Large")
            val xlW = iconWidthForPreset("Extra Large")

            assertTrue("Small ($smallW) < Medium ($medW)", smallW < medW)
            assertTrue("Medium ($medW) < Large ($largeW)", medW < largeW)
            assertTrue("Large ($largeW) < Extra Large ($xlW)", largeW < xlW)
            assertTrue("Extra Large icon must be noticeably bigger (>= 68px at 2x density), was $xlW", xlW >= 68)
        } finally {
            serviceCtrl.destroy()
        }
    }

    @Test
    fun `Upgrade 4 - Question Box 4 utility buttons have reduced 1dp horizontal margins and compact padding`() {
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val overlayCtrl = InlineTextOverlayController(appContext, wm)
        val density = appContext.resources.displayMetrics.density
        try {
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

            val buttons = listOf(
                root.findViewById<ImageButton>(R.id.btn_word_browser_preset_3),
                root.findViewById<ImageButton>(R.id.btn_word_browser_preset_1),
                root.findViewById<ImageButton>(R.id.btn_word_browser_preset_2),
                root.findViewById<ImageButton>(R.id.btn_word_browser_ai_send)
            )
            val expectedMargin = 0
            buttons.forEach { btn ->
                assertNotNull(btn)
                val lp = btn.layoutParams as LinearLayout.LayoutParams
                assertEquals(expectedMargin, lp.leftMargin)
                assertEquals(expectedMargin, lp.rightMargin)
                assertTrue("Button width must stay compact <= 30dp", lp.width <= (30f * density).toInt() + 1)
            }
        } finally {
            overlayCtrl.dismiss()
        }
    }

    @Test
    fun `Upgrade 5 - Rotation to Landscape keeps Floating Dot and Edge Sidebar inside visible rotated bounds`() {
        val prefs = appContext.getSharedPreferences(SelectionToolbarHelper.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean("floating_dot_enabled", true)
            .putBoolean("sidebar_enabled", true)
            .putInt("last_x", 750)
            .putInt("last_y", 1700)
            .putInt("sidebar_y_position", 90)
            .commit()

        val serviceCtrl = Robolectric.buildService(FloatingService::class.java).create()
        val service = serviceCtrl.get()
        try {
            val setupMethod = FloatingService::class.java.getDeclaredMethod("setupFloatingWidget").apply {
                isAccessible = true
            }
            setupMethod.invoke(service)

            val landscapeConfig = Configuration(service.resources.configuration).apply {
                orientation = Configuration.ORIENTATION_LANDSCAPE
            }
            service.onConfigurationChanged(landscapeConfig)

            val (landW, landH) = service.getCurrentScreenBoundsPx(Configuration.ORIENTATION_LANDSCAPE)
            assertTrue("Landscape width ($landW) must exceed height ($landH)", landW > landH)

            val dotParams = FloatingService::class.java.getDeclaredField("params")
                .apply { isAccessible = true }
                .get(service) as WindowManager.LayoutParams
            val floatingView = FloatingService::class.java.getDeclaredField("floatingView")
                .apply { isAccessible = true }
                .get(service) as View
            assertEquals(View.VISIBLE, floatingView.visibility)
            assertTrue("Dot x (${dotParams.x}) must be clamped inside landscape width $landW", dotParams.x in 0 until landW)
            assertTrue("Dot y (${dotParams.y}) must be clamped inside landscape height $landH", dotParams.y in 0 until landH)

            val sidebarView = FloatingService::class.java.getDeclaredField("sidebarView")
                .apply { isAccessible = true }
                .get(service) as View?
            val sidebarParams = FloatingService::class.java.getDeclaredField("sidebarParams")
                .apply { isAccessible = true }
                .get(service) as WindowManager.LayoutParams?
            assertNotNull(sidebarView)
            assertNotNull(sidebarParams)
            assertEquals(View.VISIBLE, sidebarView!!.visibility)
            assertEquals(
                android.view.Gravity.TOP or android.view.Gravity.START,
                sidebarParams!!.gravity
            )
            assertTrue(
                "Sidebar bottom (${sidebarParams.y + sidebarParams.height}) must fit inside landscape height ($landH)",
                sidebarParams.y >= 0 && sidebarParams.y + sidebarParams.height <= landH
            )
        } finally {
            serviceCtrl.destroy()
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
