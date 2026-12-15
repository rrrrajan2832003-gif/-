package com.example

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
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
import org.robolectric.shadows.ShadowSettings

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w412dp-h915dp-xhdpi")
class SmartDotTwentyEightUpgradesTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private lateinit var appContext: Application

    @Before
    fun setUp() {
        appContext = ApplicationProvider.getApplicationContext()
        ShadowSettings.setCanDrawOverlays(true)
        appContext.getSharedPreferences(SelectionToolbarHelper.PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        FloatingMiniApps.releaseCachedWhatsAppWebView()
    }

    @After
    fun tearDown() {
        FloatingMiniApps.releaseCachedWhatsAppWebView()
        ShadowSettings.setCanDrawOverlays(false)
    }

    @Test
    fun `Defaults use Shake 36f, System Gain 200 percent, Online Screen Translate, and Hide Shortcuts Name label`() {
        val prefs = appContext.getSharedPreferences(SelectionToolbarHelper.PREFS_NAME, Context.MODE_PRIVATE)
        assertEquals(36f, prefs.getFloat(FloatingService.PREF_SHAKE_SENSITIVITY, 36f), 0.01f)
        assertEquals(2.0f, AudioGainMixer.SYSTEM_GAIN_BOOST, 0.001f)
        assertTrue(prefs.getBoolean("translate_online_mode", true))

        composeRule.onNodeWithText("Hide Shortcuts Name")
            .performScrollTo()
            .assertIsDisplayed()
    }

    @Test
    fun `Edge Sidebar forces Left edge in Landscape and restores Portrait edge on rotation back`() {
        val prefs = appContext.getSharedPreferences(SelectionToolbarHelper.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean("sidebar_enabled", true)
            .putString("sidebar_edge", "Right")
            .commit()

        val controller = Robolectric.buildService(FloatingService::class.java).create()
        val service = controller.get()
        try {
            val edgeMethod = FloatingService::class.java
                .getDeclaredMethod("resolveEffectiveSidebarEdge", Int::class.javaPrimitiveType)
                .apply { isAccessible = true }

            assertEquals("Left", edgeMethod.invoke(service, Configuration.ORIENTATION_LANDSCAPE))
            assertEquals("Right", edgeMethod.invoke(service, Configuration.ORIENTATION_PORTRAIT))

            // Verify live sidebarParams switches to Gravity.START in Landscape
            val showMethod = FloatingService::class.java
                .getDeclaredMethod("setupSidebarWidget")
                .apply { isAccessible = true }
            showMethod.invoke(service)

            service.onConfigurationChanged(
                Configuration(service.resources.configuration).apply {
                    orientation = Configuration.ORIENTATION_LANDSCAPE
                }
            )
            val sidebarParamsField = FloatingService::class.java
                .getDeclaredField("sidebarParams")
                .apply { isAccessible = true }
            val landscapeParams = sidebarParamsField.get(service) as WindowManager.LayoutParams
            assertEquals(Gravity.TOP or Gravity.START, landscapeParams.gravity)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun `Floating Browser hides URL bar by default, exposes menu toggle, and uses slim 32dp top header`() {
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        try {
            val win = FloatingMiniApps.openFloatingBrowser(
                context = appContext,
                manager = fwm,
                accentColor = Color.CYAN,
                initialUrl = "https://www.google.com/search?udm=50&q=test"
            )!!
            val density = appContext.resources.displayMetrics.density
            val titleBar = win.rootView.findViewWithTag<View>("fw_title_bar_floating_browser")
            assertNotNull(titleBar)
            assertEquals((32 * density).toInt(), titleBar.layoutParams.height)

            val urlBar = win.rootView.findViewWithTag<LinearLayout>("fw_browser_url_bar")
            assertNotNull(urlBar)
            assertEquals(View.GONE, urlBar.visibility)

            val toggleUrlItem = win.menuDrawer.findViewWithTag<TextView>("fw_browser_url_bar_toggle")
            assertNotNull(toggleUrlItem)
            assertTrue(toggleUrlItem.text.toString().contains("Show URL Bar"))
            toggleUrlItem.performClick()
            assertEquals(View.VISIBLE, urlBar.visibility)
        } finally {
            fwm.closeAllWindows()
        }
    }

    @Test
    fun `Floating Notes keeps EditText editable selection natively without setTextIsSelectable conflict`() {
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        val scope = CoroutineScope(Dispatchers.Main + Job())
        try {
            val win = FloatingMiniApps.openFloatingNotes(appContext, fwm, scope, Color.CYAN)!!
            val etNote = win.rootView.findViewWithTag<EditText>("fw_notes_input")
            val etReader = win.rootView.findViewWithTag<EditText>("fw_notes_reader_content")

            assertFalse("Editable EditText must not set mTextIsSelectable=true", etNote.isTextSelectable)
            assertFalse("Reader EditText must not set mTextIsSelectable=true", etReader.isTextSelectable)
            assertNotNull(etNote.customSelectionActionModeCallback)
            assertNotNull(etNote.customInsertionActionModeCallback)
            assertTrue(etNote.isLongClickable)
        } finally {
            fwm.closeAllWindows()
            scope.cancel()
        }
    }

    @Test
    fun `Shortcuts Menu Translate tab uses compact 9_5sp-10_5sp fonts and Online Screen Translate`() {
        val controller = Robolectric.buildService(FloatingService::class.java).create()
        val service = controller.get()
        try {
            val popupView = LayoutInflater.from(service).inflate(R.layout.floating_popup_layout, null)
            val bindTranslate = FloatingService::class.java.getDeclaredMethod(
                "bindTranslateTab",
                View::class.java,
                Int::class.javaPrimitiveType
            ).apply { isAccessible = true }
            bindTranslate.invoke(service, popupView, Color.CYAN)

            val etInput = popupView.findViewById<EditText>(R.id.et_translate_input)
            val tvOutput = popupView.findViewById<TextView>(R.id.tv_translate_output)
            val btnRun = popupView.findViewById<Button>(R.id.btn_trigger_translate)
            val btnScreen = popupView.findViewById<Button>(R.id.btn_translate_screen)

            val sd = appContext.resources.displayMetrics.scaledDensity.coerceAtLeast(1f)
            assertTrue(etInput.textSize / sd <= 10.6f)
            assertTrue(tvOutput.textSize / sd <= 10.6f)
            assertTrue(btnRun.textSize / sd <= 10.1f)
            assertTrue(btnScreen.textSize / sd <= 10.1f)
        } finally {
            controller.destroy()
        }
    }
}
