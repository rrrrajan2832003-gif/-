package com.example

import android.app.Application
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.test.core.app.ApplicationProvider
import com.example.SelectionToolbarHelper.ToolbarAction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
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
import org.robolectric.shadows.ShadowSettings
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1080dp-h2400dp-mdpi")
class SmartDotNineteenUpgradesTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<MainActivity>()

    private lateinit var appContext: Application

    @Before
    fun setUp() {
        appContext = ApplicationProvider.getApplicationContext()
        ShadowSettings.setCanDrawOverlays(true)
        appContext.getSharedPreferences(SelectionToolbarHelper.PREFS_NAME, Context.MODE_PRIVATE)
            .edit().clear().commit()
    }

    @After
    fun tearDown() {
        ShadowSettings.setCanDrawOverlays(false)
    }

    @Test
    fun `Upgrade 0 - Top-left Mini-Calculator History button toggles cleanly between History list and Keypad`() {
        val controller = Robolectric.buildService(FloatingService::class.java).create()
        val service = controller.get()
        try {
            val popupView = LayoutInflater.from(service).inflate(R.layout.floating_popup_layout, null)
            val bindCalc = FloatingService::class.java.getDeclaredMethod(
                "bindCalculatorTab",
                View::class.java,
                Int::class.javaPrimitiveType
            ).apply { isAccessible = true }
            bindCalc.invoke(service, popupView, Color.CYAN)

            val historyToggle = popupView.findViewById<TextView>(R.id.btn_calc_history_toggle)
            val historyPanel = popupView.findViewById<View>(R.id.calc_history_panel)
            val keypadGrid = popupView.findViewById<View>(R.id.calc_keypad_grid)

            // Initial state: keypad visible, history hidden
            assertEquals(View.VISIBLE, keypadGrid.visibility)
            assertEquals(View.GONE, historyPanel.visibility)

            // 1st tap: History list opens, keypad hides
            historyToggle.performClick()
            assertEquals(View.VISIBLE, historyPanel.visibility)
            assertEquals(View.GONE, keypadGrid.visibility)

            // 2nd tap: History closes and keypad & display return immediately
            historyToggle.performClick()
            assertEquals(View.GONE, historyPanel.visibility)
            assertEquals(View.VISIBLE, keypadGrid.visibility)

            // Calculate 4 + 5 = 9 after returning from history
            popupView.findViewById<Button>(R.id.btn_calc_4).performClick()
            popupView.findViewById<Button>(R.id.btn_calc_add).performClick()
            popupView.findViewById<Button>(R.id.btn_calc_5).performClick()
            popupView.findViewById<Button>(R.id.btn_calc_eq).performClick()
            assertEquals("9", popupView.findViewById<TextView>(R.id.tv_calc_screen).text.toString())
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun `Upgrade 1 - Default preset texts match exact requested Hindi and English strings in Helper and MainActivity`() {
        val prefs = appContext.getSharedPreferences(SelectionToolbarHelper.PREFS_NAME, Context.MODE_PRIVATE)
        assertEquals("Translate टू हिंदी ----> ", SelectionToolbarHelper.getBox2Preset1Text(prefs))
        assertEquals("मतलब ----> ", SelectionToolbarHelper.getBox2Preset2Text(prefs))

        composeRule.onNodeWithTag("input_quick_prompt_1").assertDoesNotExist()
        composeRule.onNodeWithTag("input_quick_prompt_2").assertDoesNotExist()
        composeRule.scrollSettingsToTag("input_box2_preset_1")
            .assertTextContains("Translate टू हिंदी ----> ")
        composeRule.scrollSettingsToTag("input_box2_preset_2")
            .assertTextContains("मतलब ----> ")
    }

    @Test
    fun `Upgrade 2 - Selection Toolbar Order replaces Up Down arrows with Drag Handles and saves dragged order immediately`() {
        composeRule.scrollSettingsToTag("selection_toolbar_order_card")
            .assertIsDisplayed()

        ToolbarAction.entries.forEach { action ->
            assertTrue(composeRule.onAllNodesWithTag("btn_toolbar_up_${action.id}").fetchSemanticsNodes().isEmpty())
            assertTrue(composeRule.onAllNodesWithTag("btn_toolbar_down_${action.id}").fetchSemanticsNodes().isEmpty())
            composeRule.onNodeWithTag("drag_handle_toolbar_${action.id}").assertExists()
        }

        // Drag first item ("share") downward past multiple items
        composeRule.scrollSettingsToTag("drag_handle_toolbar_share")
            .performTouchInput {
                down(center)
                moveBy(Offset(0f, 180f))
                up()
            }
        composeRule.waitForIdle()

        val prefs = composeRule.activity.getSharedPreferences(SelectionToolbarHelper.PREFS_NAME, Context.MODE_PRIVATE)
        val reordered = SelectionToolbarHelper.getToolbarOrder(prefs)
        assertTrue(
            "Dragging share handle down must move SHARE below FLOATING_GOOGLE_TRANSLATE (order=$reordered)",
            reordered.indexOf(ToolbarAction.SHARE) > reordered.indexOf(ToolbarAction.FLOATING_GOOGLE_TRANSLATE)
        )

        // Reset button restores default order
        composeRule.scrollSettingsToTag("btn_reset_toolbar_order")
            .performClick()
        assertEquals(SelectionToolbarHelper.DEFAULT_ORDER, SelectionToolbarHelper.getToolbarOrder(prefs))
    }

    @Test
    fun `Upgrade 3 - Default Popup HUD Dimensions are Small (250dp), 3 Columns, and Extra Large icons`() {
        val controller = Robolectric.buildService(FloatingService::class.java).create()
        val service = controller.get()
        try {
            val widthField = FloatingService::class.java.getDeclaredField("cachedPopupWidthDp").apply { isAccessible = true }
            val heightField = FloatingService::class.java.getDeclaredField("cachedPopupHeightDp").apply { isAccessible = true }
            val colsField = FloatingService::class.java.getDeclaredField("cachedGridCols").apply { isAccessible = true }
            val iconPresetField = FloatingService::class.java.getDeclaredField("cachedShortcutIconSizePreset").apply { isAccessible = true }

            assertEquals(250, widthField.getInt(service))
            assertEquals(250, heightField.getInt(service))
            assertEquals(3, colsField.getInt(service))
            assertEquals("Extra Large", iconPresetField.get(service))
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun `Upgrade 4 - Selection Toolbar balances visible icons evenly across 2 centered rows regardless of hidden count`() {
        val prefs = appContext.getSharedPreferences(SelectionToolbarHelper.PREFS_NAME, Context.MODE_PRIVATE)
        val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager

        fun verifySplit(hiddenActions: Set<ToolbarAction>, expectedTop: Int, expectedBottom: Int) {
            SelectionToolbarHelper.saveHiddenToolbarActions(prefs, hiddenActions)
            val scope = CoroutineScope(Dispatchers.Main + Job())
            val bitmap = Bitmap.createBitmap(1080, 2400, Bitmap.Config.ARGB_8888)
            val ocrHelper = ScreenOcrHelper(
                customOcrRunner = {
                    listOf(ScreenOcrHelper.OcrRawItem("Alpha", Rect(100, 300, 250, 360), isLine = false)) to emptyList()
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
                ShadowLooper.idleMainLooper(ScreenTextCopyController.CAPTURE_HIDE_DELAY_MS + 10L, TimeUnit.MILLISECONDS)
                val deadline = System.currentTimeMillis() + 3000L
                while (!(controller.isOverlayShowing() && controller.isScanComplete()) && System.currentTimeMillis() < deadline) {
                    ShadowLooper.idleMainLooper(20, TimeUnit.MILLISECONDS)
                    Thread.sleep(10)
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

                val wordRow1 = root.findViewById<LinearLayout>(R.id.inline_word_row1)
                val wordRow2 = root.findViewById<LinearLayout>(R.id.inline_word_row2)
                val cutoutRow1 = root.findViewById<LinearLayout>(R.id.inline_cutout_row1)
                val cutoutRow2 = root.findViewById<LinearLayout>(R.id.inline_cutout_row2)

                assertEquals(expectedTop, wordRow1.childCount)
                assertEquals(expectedBottom, wordRow2.childCount)
                assertEquals(expectedTop, cutoutRow1.childCount)
                assertEquals(expectedBottom, cutoutRow2.childCount)
                assertEquals(Gravity.CENTER, wordRow1.gravity)
                assertEquals(Gravity.CENTER, wordRow2.gravity)
                assertEquals(Gravity.CENTER, cutoutRow1.gravity)
                assertEquals(Gravity.CENTER, cutoutRow2.gravity)
            } finally {
                controller.release()
                scope.cancel()
            }
        }

        // 10 visible -> 5 + 5
        verifySplit(setOf(ToolbarAction.FLOATING_GOOGLE_TRANSLATE, ToolbarAction.COPY_IMAGE), 5, 5)
        // 9 visible -> 5 + 4
        verifySplit(setOf(ToolbarAction.FLOATING_GOOGLE_TRANSLATE, ToolbarAction.COPY_IMAGE, ToolbarAction.SAVE_IMAGE), 5, 4)
        // 8 visible -> 4 + 4
        verifySplit(setOf(ToolbarAction.FLOATING_GOOGLE_TRANSLATE, ToolbarAction.COPY_IMAGE, ToolbarAction.SAVE_IMAGE, ToolbarAction.SHARE), 4, 4)
        // 6 visible -> 3 + 3
        verifySplit(
            setOf(
                ToolbarAction.FLOATING_GOOGLE_TRANSLATE,
                ToolbarAction.COPY_IMAGE,
                ToolbarAction.SAVE_IMAGE,
                ToolbarAction.SHARE,
                ToolbarAction.FLOATING_BROWSER,
                ToolbarAction.CHATGPT
            ),
            3,
            3
        )
    }
}
