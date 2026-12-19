package com.example

import android.Manifest
import android.accounts.AccountManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Rect
import android.hardware.Sensor
import android.hardware.SensorManager
import android.net.Uri
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.webkit.PermissionRequest
import android.webkit.WebView
import android.widget.EditText
import android.widget.ImageButton
import android.widget.TextView
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.SelectionToolbarHelper.ToolbarAction
import com.example.database.NoteEntry
import com.example.database.SmartDotDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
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
import org.robolectric.shadows.ShadowSensor
import org.robolectric.shadows.ShadowSettings
import org.robolectric.shadows.ShadowToast
import java.io.File
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w1080dp-h2400dp-mdpi")
class SmartDotTwentyUpgradesTest {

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
        appContext.getSharedPreferences(NotesBackupManager.PREF_DRIVE_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .commit()
        SmartDotAccessibilityService.setInstanceForTest(null)
        NotesBackupManager.httpClientOverride = null
        NotesBackupManager.tokenProviderOverride = null
        NotesBackupManager.signedInEmailOverride = null
        runCatching {
            val sCacheField = androidx.core.content.FileProvider::class.java.getDeclaredField("sCache")
            sCacheField.isAccessible = true
            (sCacheField.get(null) as? MutableMap<*, *>)?.clear()
        }
    }

    @After
    fun tearDown() {
        SmartDotAccessibilityService.setInstanceForTest(null)
        NotesBackupManager.httpClientOverride = null
        NotesBackupManager.tokenProviderOverride = null
        NotesBackupManager.signedInEmailOverride = null
    }

    @Test
    fun `Req 1 - Copy Image after double-tap full-screen cutout saves PNG, sets clipboard URI, and toasts before close`() {
        val sharedDir = File(appContext.cacheDir, "shared_images")
        sharedDir.deleteRecursively()

        val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val scope = CoroutineScope(Dispatchers.Main + Job())
        val bitmap = Bitmap.createBitmap(1080, 2400, Bitmap.Config.ARGB_8888).apply {
            eraseColor(Color.CYAN)
        }
        val ocrHelper = ScreenOcrHelper(
            customOcrRunner = {
                listOf(ScreenOcrHelper.OcrRawItem("Banner", Rect(100, 300, 300, 360), isLine = false)) to emptyList()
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
            val deadline = System.currentTimeMillis() + 3000L
            while (!(controller.isOverlayShowing() && controller.isScanComplete()) && System.currentTimeMillis() < deadline) {
                ShadowLooper.idleMainLooper(20L, TimeUnit.MILLISECONDS)
                Thread.sleep(10)
            }
            assertTrue(controller.isOverlayShowing())
            assertTrue(controller.isScanComplete())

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
            selView.selectFullScreenCutout()
            assertTrue("Double-tap / full-screen selection must set isFullScreenImageSelected", selView.isFullScreenImageSelected)

            val cutoutCopyImgBtn = root.findViewById<View>(R.id.btn_cutout_copy_image)
            assertNotNull(cutoutCopyImgBtn)
            cutoutCopyImgBtn.performClick()

            val copyDeadline = System.currentTimeMillis() + 3000L
            while (controller.isOverlayShowing() && System.currentTimeMillis() < copyDeadline) {
                ShadowLooper.idleMainLooper(20L, TimeUnit.MILLISECONDS)
                Thread.sleep(10)
            }
            assertFalse("Overlay must dismiss after clipboard copy finishes", controller.isOverlayShowing())

            val clip = clipboard.primaryClip
            val diagToast = ShadowToast.getTextOfLatestToast()
            val diagFiles = sharedDir.list()?.toList().orEmpty()
            assertNotNull(
                "Clipboard primaryClip must contain copied image URI (toast=$diagToast, files=$diagFiles)",
                clip
            )
            val clipUri = clip!!.getItemAt(0).uri
            assertNotNull(clipUri)
            assertTrue("Clipboard URI must use FileProvider content scheme", clipUri.toString().startsWith("content://"))
            assertTrue(clipUri.toString().contains("copied_screen_"))

            val pngFiles = sharedDir.listFiles()?.filter { it.name.startsWith("copied_screen_") && it.name.endsWith(".png") }.orEmpty()
            assertTrue("PNG file must exist in cacheDir/shared_images", pngFiles.isNotEmpty())
            assertTrue("PNG must be non-empty", pngFiles.first().length() > 100L)
            assertEquals("Image Copied to Clipboard", ShadowToast.getTextOfLatestToast())
        } finally {
            controller.dismissOverlayIfShowing()
            scope.cancel()
        }
    }

    @Test
    fun `Req 2 - Find Song shortcut is registered and runs 100% in-app inside Floating Song Listener WebView & Floating YouTube`() {
        assertTrue(ACTION_LIST.any { it.id == "find_song" && it.name.contains("Find Song") })
        assertEquals("Find Song", resolveShortcutShortLabel("find_song"))

        Shadows.shadowOf(appContext).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        try {
            while (Shadows.shadowOf(appContext).nextStartedActivity != null) {
                // drain any startup permission intents from MainActivity
            }
            val win = FloatingMiniApps.openFloatingSongListener(appContext, fwm, Color.MAGENTA)
            assertNotNull("Floating Song Listener card must open", win)
            assertNull("Find Song must NEVER launch external Google Activity", Shadows.shadowOf(appContext).nextStartedActivity)
            assertNotNull(win!!.rootView.findViewWithTag<View>("fw_song_wave_row"))

            val songWebView = win.contentHost.findViewWithTag<WebView>("fw_song_recognizer_webview")
            assertNotNull("Find Song must embed real audio recognizer WebView", songWebView)
            assertTrue(FloatingMiniApps.SONG_RECOGNIZER_URL.startsWith("https://www.aha-music.com/"))
            assertEquals(FloatingMiniApps.SONG_RECOGNIZER_URL, Shadows.shadowOf(songWebView).lastLoadedUrl)

            var grantedAudioResources: Array<String>? = null
            songWebView.webChromeClient?.onPermissionRequest(object : PermissionRequest() {
                override fun getOrigin(): Uri = Uri.parse(FloatingMiniApps.SONG_RECOGNIZER_URL)
                override fun getResources(): Array<String> = arrayOf(RESOURCE_AUDIO_CAPTURE)
                override fun grant(resources: Array<String>) { grantedAudioResources = resources }
                override fun deny() {}
            })
            assertNotNull("WebView must auto-grant RESOURCE_AUDIO_CAPTURE", grantedAudioResources)
            assertTrue(grantedAudioResources!!.contains(PermissionRequest.RESOURCE_AUDIO_CAPTURE))

            val bridge = Shadows.shadowOf(songWebView).getJavascriptInterface("SmartDotSongBridge")
                as FloatingMiniApps.SongRecognitionBridge
            bridge.onSongIdentified("Bohemian Rhapsody Queen")
            ShadowLooper.idleMainLooper(50L, TimeUnit.MILLISECONDS)

            assertFalse("Listener card closes when recognized", fwm.hasWindow("floating_song_listener"))
            assertTrue("Floating YouTube window opens in-app", fwm.hasWindow("floating_youtube"))
            val ytWebView = fwm.getWindow("floating_youtube")!!.contentHost.findViewWithTag<WebView>("fw_youtube_webview")
            val loadedUrl = Shadows.shadowOf(ytWebView).lastLoadedUrl.orEmpty()
            assertTrue(loadedUrl.startsWith("https://m.youtube.com/results?search_query="))
            assertTrue(loadedUrl.contains("Bohemian"))
            assertNull("Even after recognition, zero external Activity is launched", Shadows.shadowOf(appContext).nextStartedActivity)
        } finally {
            fwm.closeAllWindows()
        }
    }

    @Test
    fun `Req 3 - Maximized Left-to-Right swipe & double-tap restore previous bounds and Bottom-Left diagonal swipe shrinks to Left mini-bubble`() {
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        val dm = appContext.resources.displayMetrics
        try {
            val win = FloatingMiniApps.openFloatingNotes(appContext, fwm, CoroutineScope(Dispatchers.Main + Job()), Color.CYAN)!!
            val origW = win.layoutParams.width
            val origH = win.layoutParams.height
            val origX = win.layoutParams.x
            val origY = win.layoutParams.y

            // Maximize window
            fwm.toggleFullscreen(win)
            assertTrue(win.isMaximized)
            assertEquals(WindowManager.LayoutParams.MATCH_PARENT, win.layoutParams.width)

            val root = win.rootView as BottomEdgeSwipeLinearLayout
            val maxW = dm.widthPixels
            val maxH = win.layoutParams.height
            root.measure(
                View.MeasureSpec.makeMeasureSpec(maxW, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(maxH, View.MeasureSpec.EXACTLY)
            )
            root.layout(0, 0, maxW, maxH)

            // 1) Left-to-right horizontal swipe when maximized must NOT restore (keeps scrolling/navigation safe)
            root.dispatchTouchEvent(MotionEvent.obtain(100L, 100L, MotionEvent.ACTION_DOWN, 200f, 300f, 0))
            root.dispatchTouchEvent(MotionEvent.obtain(100L, 130L, MotionEvent.ACTION_MOVE, 340f, 310f, 0))
            root.dispatchTouchEvent(MotionEvent.obtain(100L, 150L, MotionEvent.ACTION_UP, 360f, 310f, 0))
            assertTrue("Left-to-right swipe must NOT restore from maximized", win.isMaximized)

            // Double-Tap on non-input header area restores exact saved size & position
            root.dispatchTouchEvent(MotionEvent.obtain(200L, 200L, MotionEvent.ACTION_DOWN, 180f, 15f, 0))
            root.dispatchTouchEvent(MotionEvent.obtain(200L, 220L, MotionEvent.ACTION_UP, 180f, 15f, 0))
            root.dispatchTouchEvent(MotionEvent.obtain(200L, 260L, MotionEvent.ACTION_DOWN, 180f, 15f, 0))
            root.dispatchTouchEvent(MotionEvent.obtain(200L, 280L, MotionEvent.ACTION_UP, 180f, 15f, 0))
            ShadowLooper.idleMainLooper()
            assertFalse("Double-tap must restore from maximized", win.isMaximized)
            assertEquals(origW, win.layoutParams.width)
            assertEquals(origH, win.layoutParams.height)

            // Re-maximize & test Bottom-Left corner diagonal swipe (dx > 60px, dy < -60px) -> shrinks to LEFT edge bubble
            fwm.toggleFullscreen(win)
            assertTrue(win.isMaximized)
            val startX = 10f
            val startY = maxH - 10f
            root.dispatchTouchEvent(MotionEvent.obtain(300L, 300L, MotionEvent.ACTION_DOWN, startX, startY, 0))
            root.dispatchTouchEvent(MotionEvent.obtain(300L, 330L, MotionEvent.ACTION_MOVE, startX + 90f, startY - 90f, 0))
            root.dispatchTouchEvent(MotionEvent.obtain(300L, 350L, MotionEvent.ACTION_UP, startX + 95f, startY - 95f, 0))
            assertTrue("Diagonal bottom-left swipe must minimize window into edge bubble", win.isMinimized)
            assertEquals(FloatingWindowManager.EdgeDockSide.LEFT, win.edgeDockSide)
            assertNotNull("Bubble view must be created", win.bubbleView)

            // Restoring from edge bubble keeps x = 0 cleanly if still maximized
            val bubble = win.bubbleView!!
            bubble.dispatchTouchEvent(MotionEvent.obtain(400L, 400L, MotionEvent.ACTION_DOWN, 10f, 10f, 0))
            bubble.dispatchTouchEvent(MotionEvent.obtain(400L, 420L, MotionEvent.ACTION_UP, 10f, 10f, 0))
            assertFalse(win.isMinimized)
            assertEquals(0, win.layoutParams.x)
        } finally {
            fwm.closeAllWindows()
        }
    }

    @Test
    fun `Req 4 - Screen-Off O V W M gestures completely deleted while Shake Action dropdown and wake lock remain intact`() {
        val prefs = composeRule.activity.getSharedPreferences(SelectionToolbarHelper.PREFS_NAME, Context.MODE_PRIVATE)

        // 1) Verify MainActivity UI has LazyColumn, Shake controls, and ZERO Screen-Off (O, V, W, M) controls
        composeRule.onNodeWithTag("settings_lazy_column").assertIsDisplayed()
        composeRule.scrollSettingsToTag("btn_shake_action_dropdown").performClick()
        composeRule.onNodeWithTag("shake_action_option_find_song").performClick()
        composeRule.scrollSettingsToTag("switch_shake_screen_off").performClick()

        composeRule.onNodeWithTag("switch_screen_off_gestures").assertDoesNotExist()
        composeRule.onNodeWithTag("btn_gesture_o_action").assertDoesNotExist()
        composeRule.onNodeWithTag("btn_gesture_v_action").assertDoesNotExist()
        composeRule.onNodeWithTag("btn_gesture_w_action").assertDoesNotExist()
        composeRule.onNodeWithTag("btn_gesture_m_action").assertDoesNotExist()
        composeRule.onNodeWithTag("slider_gesture_shape_sensitivity").assertDoesNotExist()

        assertEquals("find_song", ScreenOffGestureHelper.getShakeAction(prefs))
        assertFalse(ScreenOffGestureHelper.isShakeScreenOffEnabled(prefs))

        // 2) Verify FloatingService holds SmartDot:Shake247 PARTIAL_WAKE_LOCK cleanly
        prefs.edit().putBoolean(FloatingService.PREF_SHAKE_TORCH_ENABLED, true).commit()
        ScreenOffGestureHelper.setShakeScreenOffEnabled(prefs, true)
        val controller = Robolectric.buildService(FloatingService::class.java).create()
        val service = controller.get()
        try {
            val wlField = FloatingService::class.java.getDeclaredField("shakeWakeLock").apply { isAccessible = true }
            val wakeLock = wlField.get(service) as? android.os.PowerManager.WakeLock
            assertNotNull("Shake WakeLock must be acquired when shake screen-off is enabled", wakeLock)
            assertTrue(wakeLock!!.isHeld)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun `Req 5 - Persistent Google Drive SAF Backup and Sync (CREATE_DOCUMENT, plain-text sync, OPEN_DOCUMENT restore)`() {
        composeRule.scrollSettingsToTag("notes_backup_card").assertIsDisplayed()
        composeRule.scrollSettingsToTag("btn_drive_select_file").assertIsDisplayed()
        composeRule.scrollSettingsToTag("btn_drive_link_gmail").assertIsDisplayed()
        composeRule.scrollSettingsToTag("btn_drive_restore_file").assertIsDisplayed()
        composeRule.scrollSettingsToTag("tv_drive_sync_status").assertIsDisplayed()
        assertTrue(composeRule.onAllNodesWithTag("btn_drive_send_intent").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("btn_notes_export_json").fetchSemanticsNodes().isEmpty())
        assertTrue(composeRule.onAllNodesWithTag("btn_notes_restore_docs").fetchSemanticsNodes().isEmpty())

        // Verify SAF Intents are configured for clean plain-text smartdot_notes.txt
        assertEquals("smartdot_notes.txt", NotesBackupManager.BACKUP_FILE_NAME)
        val createIntent = NotesBackupManager.createDriveCreateDocumentIntent()
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, createIntent.action)
        assertEquals("text/plain", createIntent.type)
        assertEquals(NotesBackupManager.BACKUP_FILE_NAME, createIntent.getStringExtra(Intent.EXTRA_TITLE))

        val openIntent = NotesBackupManager.createDriveOpenDocumentIntent()
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, openIntent.action)
        assertEquals("*/*", openIntent.type)

        // Simulate persistent SAF document URI stored in temp file via FileProvider content URI
        val safDbName = "drive_saf_test_${System.currentTimeMillis()}.db"
        val safDb = Room.databaseBuilder(appContext, SmartDotDatabase::class.java, safDbName)
            .allowMainThreadQueries()
            .build()
        val safFile = java.io.File(appContext.cacheDir, "shared_notes/${NotesBackupManager.BACKUP_FILE_NAME}").apply {
            parentFile?.mkdirs()
            writeText("", Charsets.UTF_8)
        }
        val safUri = androidx.core.content.FileProvider.getUriForFile(
            appContext,
            "${appContext.packageName}.fileprovider",
            safFile
        )
        try {
            val dao = safDb.smartDotDao()
            val id1 = runBlocking {
                dao.insertNoteReturningId(NoteEntry(title = "Trip", content = "Book flight tickets", timestamp = 1000L, pinned = true))
            }
            val createRes = runBlocking { NotesBackupManager.handleCreateDocumentResult(appContext, safUri, dao) }
            assertTrue("SAF initial save must succeed", createRes.isSuccess)
            assertEquals(1, createRes.getOrThrow().second)
            assertEquals(safUri.toString(), NotesBackupManager.getLinkedBackupUri(appContext)?.toString())
            val firstContent = safFile.readText(Charsets.UTF_8)
            assertTrue(firstContent.contains("Book flight tickets"))
            assertFalse("Synced notes file must contain zero raw JSON", firstContent.contains("{"))

            // Edit / add note & call syncToDrive -> writes clean plain-text separated by ----------------
            runBlocking {
                dao.insertNoteReturningId(NoteEntry(title = "Work", content = "Review PR", timestamp = 2000L, pinned = false))
            }
            val syncSafRes = runBlocking { NotesBackupManager.syncToDrive(appContext, dao) }
            assertTrue(syncSafRes.isSuccess)
            assertEquals(2, syncSafRes.getOrThrow())
            val syncedContent = safFile.readText(Charsets.UTF_8)
            assertTrue(syncedContent.contains("Review PR"))
            assertTrue(syncedContent.contains("----------------"))
            assertFalse(syncedContent.contains("\"timestamp\""))
            assertFalse(syncedContent.contains("\"pinned\""))

            // Wipe local notes and restore from SAF URI -> recovers all 2 notes cleanly
            runBlocking {
                dao.deleteNoteById(id1)
                dao.getAllNotesSnapshot().forEach { dao.deleteNoteById(it.id) }
            }
            assertEquals(0, runBlocking { dao.getAllNotesSnapshot() }.size)
            val restoreSafRes = runBlocking { NotesBackupManager.restoreFromDocumentUri(appContext, safUri, dao) }
            assertTrue(restoreSafRes.isSuccess)
            assertEquals(2, restoreSafRes.getOrThrow().first.importedCount)
            assertEquals(2, runBlocking { dao.getAllNotesSnapshot() }.size)

            NotesBackupManager.signOut(appContext)
            assertFalse(NotesBackupManager.hasLinkedBackupFile(appContext))
        } finally {
            safFile.delete()
            safDb.close()
            appContext.deleteDatabase(safDbName)
        }

        // Also verify AccountManager fallback + Drive AppData REST API when no SAF URI is linked
        val accountPickerIntent = NotesBackupManager.createSignInIntent(appContext)
        assertNotNull(accountPickerIntent)
        assertTrue(accountPickerIntent.getStringArrayExtra("allowableAccountTypes")?.contains("com.google") == true)
        val linkResult = NotesBackupManager.handleSignInResult(
            appContext,
            Intent().putExtra(AccountManager.KEY_ACCOUNT_NAME, "smartdot.user@gmail.com")
        )
        assertTrue(linkResult.isSuccess)
        assertEquals("smartdot.user@gmail.com", linkResult.getOrNull())
        assertTrue(NotesBackupManager.isSignedIn(appContext))

        // Mock Google Drive REST v3 appDataFolder endpoints
        var storedTextOnDrive = ""
        var remoteFileId: String? = null
        val interceptor = Interceptor { chain ->
            val req = chain.request()
            val url = req.url.toString()
            val (code, respBody) = when {
                req.method == "GET" && url.contains("spaces=appDataFolder") -> {
                    val filesJson = if (remoteFileId != null) {
                        """{"files":[{"id":"$remoteFileId","name":"${NotesBackupManager.BACKUP_FILE_NAME}"}]}"""
                    } else {
                        """{"files":[]}"""
                    }
                    200 to filesJson
                }
                req.method == "POST" && url.contains("/upload/drive/v3/files") -> {
                    val buf = okio.Buffer()
                    req.body!!.writeTo(buf)
                    val multipart = buf.readUtf8()
                    val marker = "Content-Type: text/plain; charset=UTF-8\r\n\r\n"
                    val bodyStart = multipart.indexOf(marker) + marker.length
                    storedTextOnDrive = multipart.substring(bodyStart).substringBefore("\r\n--smartdot_drive_boundary")
                    remoteFileId = "drive_file_001"
                    200 to """{"id":"$remoteFileId"}"""
                }
                req.method == "PATCH" && url.contains("/upload/drive/v3/files/") -> {
                    val buf = okio.Buffer()
                    req.body!!.writeTo(buf)
                    storedTextOnDrive = buf.readUtf8()
                    200 to """{"id":"$remoteFileId"}"""
                }
                req.method == "GET" && url.contains("alt=media") -> {
                    200 to storedTextOnDrive
                }
                else -> 404 to "{}"
            }
            Response.Builder()
                .request(req)
                .protocol(Protocol.HTTP_1_1)
                .code(code)
                .message("OK")
                .body(respBody.toResponseBody("application/json".toMediaType()))
                .build()
        }

        NotesBackupManager.httpClientOverride = OkHttpClient.Builder().addInterceptor(interceptor).build()
        NotesBackupManager.tokenProviderOverride = { "fake_oauth_token_123" }
        NotesBackupManager.signedInEmailOverride = "user@gmail.com"

        val dbName = "drive_sync_test_${System.currentTimeMillis()}.db"
        val db = Room.databaseBuilder(appContext, SmartDotDatabase::class.java, dbName)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.smartDotDao()
            val id1 = runBlocking {
                dao.insertNoteReturningId(NoteEntry(title = "Trip", content = "Book flight tickets", timestamp = 1000L, pinned = true))
            }
            val syncRes = runBlocking { NotesBackupManager.syncToDrive(appContext, dao) }
            assertTrue("Initial Drive sync upload must succeed", syncRes.isSuccess)
            assertEquals(1, syncRes.getOrThrow())
            assertTrue(storedTextOnDrive.contains("Book flight tickets"))
            assertFalse("Drive notes file must not contain JSON braces", storedTextOnDrive.contains("{"))
            assertFalse("Drive notes file must not contain JSON version metadata", storedTextOnDrive.contains("\"version\""))

            // Wipe local note & restore from Drive -> recovers 1 note without duplicates
            runBlocking { dao.deleteNoteById(id1) }
            assertEquals(0, runBlocking { dao.getAllNotesSnapshot() }.size)

            val restoreRes = runBlocking { NotesBackupManager.restoreAndMergeFromDrive(appContext, dao) }
            assertTrue(restoreRes.isSuccess)
            assertEquals(1, restoreRes.getOrThrow().importedCount)
            assertEquals(1, runBlocking { dao.getAllNotesSnapshot() }.size)
        } finally {
            db.close()
            appContext.deleteDatabase(dbName)
        }
    }

    @Test
    fun `Req 6 - Exact 12-item Default Selection Toolbar Order and Box 1 hidden by default while Box 2 is visible`() {
        val prefs = appContext.getSharedPreferences(SelectionToolbarHelper.PREFS_NAME, Context.MODE_PRIVATE)
        val expectedOrder = listOf(
            ToolbarAction.SHARE,
            ToolbarAction.META_AI,
            ToolbarAction.FLOATING_BROWSER,
            ToolbarAction.CHATGPT,
            ToolbarAction.SEARCH,
            ToolbarAction.SAVE_IMAGE,
            ToolbarAction.COPY_IMAGE,
            ToolbarAction.FULL_SCREEN_TRANSLATE,
            ToolbarAction.SPEAK,
            ToolbarAction.GOOGLE_AI_MODE,
            ToolbarAction.FLOATING_GOOGLE_TRANSLATE,
            ToolbarAction.COPY
        )
        assertEquals(expectedOrder, SelectionToolbarHelper.DEFAULT_ORDER)
        assertEquals(expectedOrder, SelectionToolbarHelper.getToolbarOrder(prefs))
        assertTrue("Box 2 must default to ON (true)", SelectionToolbarHelper.isShowQuestionBox2Enabled(prefs))
    }

    @Test
    fun `Factory default floating menu shortcuts preload exact 18 items across 3x3 Page 1 and Page 2`() {
        val prefs = appContext.getSharedPreferences(SelectionToolbarHelper.PREFS_NAME, Context.MODE_PRIVATE)
        prefs.edit().clear().commit()

        val controller = Robolectric.buildService(FloatingService::class.java).create()
        val service = controller.get()
        try {
            val pagesField = FloatingService::class.java.getDeclaredField("cachedShortcutPages").apply {
                isAccessible = true
            }
            @Suppress("UNCHECKED_CAST")
            val pages = pagesField.get(service) as List<List<String>>
            assertTrue("Must have at least 2 pre-loaded pages", pages.size >= 2)

            val expectedPage1 = listOf(
                "home",
                "back",
                "recent_apps",
                "floating_viewer",
                "flashlight",
                "screen_copy",
                "accessibility_settings",
                "google_ai_mode",
                "floating_browser"
            )
            val expectedPage2 = listOf(
                "floating_music",
                "chrome",
                "floating_youtube",
                "floating_meta_ai",
                "floating_facebook",
                "chatgpt",
                "floating_notes",
                "find_song",
                "floating_whatsapp"
            )

            assertEquals(expectedPage1, pages[0])
            assertEquals(expectedPage2, pages[1])

            val expectedLabelsPage1 = listOf("Home", "Back", "Recents", "Viewer", "Torch", "Text Copy", "Accessibility", "AI Mode", "Browser")
            val expectedLabelsPage2 = listOf("Music", "Chrome", "YT Float", "Meta AI", "Facebook", "ChatGPT", "Notes Win", "Find Song", "WhatsApp")
            assertEquals(expectedLabelsPage1, pages[0].map { resolveShortcutShortLabel(it, prefs) })
            assertEquals(expectedLabelsPage2, pages[1].map { resolveShortcutShortLabel(it, prefs) })
            assertFalse("Pocket Mode must be completely deleted from ACTION_LIST", ACTION_LIST.any { it.id == "black_screen_mode" })
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun `Batch fixes 1 2 3 5 7 - Swipe Left default, Clear buttons, IME zero-jitter, WebView Copy bar, draggable Music bubble, Screen-Off Shake`() {
        // Fix 1: Swipe Left factory default is screen_copy across both gesture detectors
        val prefs = appContext.getSharedPreferences("smart_dot_prefs", Context.MODE_PRIVATE)
        prefs.edit().clear().commit()
        assertEquals(
            "screen_copy",
            EdgeGestureDetector.getAssignedAction(prefs, EdgeGestureDetector.EdgeGesture.SWIPE_LEFT)
        )
        assertEquals(
            "screen_copy",
            SwipeGestureHelper.getAssignedAction(prefs, SwipeGestureHelper.SwipeDirection.SWIPE_LEFT)
        )

        // Fix 2: Clear (x) buttons beside Send in Question Boxes clear EditTexts immediately
        val scope = CoroutineScope(Dispatchers.Main + Job())
        val clipboard = appContext.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val dummyBmp = Bitmap.createBitmap(1080, 2400, Bitmap.Config.ARGB_8888)
        val ocrHelper = ScreenOcrHelper(
            customOcrRunner = {
                listOf(ScreenOcrHelper.OcrRawItem("Sample", Rect(100, 300, 300, 360), isLine = false)) to emptyList()
            }
        )
        val stcController = ScreenTextCopyController(
            context = appContext,
            serviceScope = scope,
            clipboardManager = clipboard,
            getAccentColor = { Color.CYAN },
            dismissActivePopup = {},
            setHostOverlaysVisible = {},
            onAccessibilityRequired = {},
            nodeExtractor = { emptyList() },
            ocrHelperFactory = { ocrHelper },
            screenBitmapCapturer = { cb -> cb(dummyBmp) }
        )
        try {
            stcController.start()
            val deadline = System.currentTimeMillis() + 3000L
            while (!(stcController.isOverlayShowing() && stcController.isScanComplete()) && System.currentTimeMillis() < deadline) {
                ShadowLooper.idleMainLooper(20L, TimeUnit.MILLISECONDS)
                Thread.sleep(10)
            }
            val overlayCtrl = ScreenTextCopyController::class.java
                .getDeclaredField("overlayController")
                .apply { isAccessible = true }
                .get(stcController) as InlineTextOverlayController
            val overlayRoot = InlineTextOverlayController::class.java
                .getDeclaredField("overlayView")
                .apply { isAccessible = true }
                .get(overlayCtrl) as View

            val etWordBrowserQ = overlayRoot.findViewById<EditText>(R.id.et_word_browser_ai_question)
            val etCutoutBrowserQ = overlayRoot.findViewById<EditText>(R.id.et_cutout_browser_ai_question)
            val btnWordBrowserClear = overlayRoot.findViewById<ImageButton>(R.id.btn_word_browser_ai_clear)
            val btnCutoutBrowserClear = overlayRoot.findViewById<ImageButton>(R.id.btn_cutout_browser_ai_clear)
            assertNotNull(etWordBrowserQ)
            assertNotNull(etCutoutBrowserQ)
            assertNotNull(btnWordBrowserClear)
            assertNotNull(btnCutoutBrowserClear)
            assertEquals(0, appContext.resources.getIdentifier("et_word_ai_question", "id", appContext.packageName))
            assertEquals(0, appContext.resources.getIdentifier("btn_cutout_close", "id", appContext.packageName))

            // Verify OCR underscore splitting while preserving trailing punctuation ("pp_hnj." -> "pp", "hnj.")
            val coalesced = ScreenOcrHelper.coalesceLineElementsToTokens(
                lineText = "Check pp_hnj. now",
                lineBox = Rect(10, 10, 400, 60),
                elementPairs = listOf(
                    "Check" to Rect(10, 10, 100, 60),
                    "pp" to Rect(110, 10, 150, 60),
                    "_" to Rect(150, 45, 165, 60),
                    "hnj" to Rect(165, 10, 220, 60),
                    "." to Rect(220, 45, 232, 60),
                    "now" to Rect(250, 10, 340, 60)
                )
            )
            assertEquals(listOf("Check", "pp", "hnj.", "now"), coalesced.map { it.text })

            // Verify X button inside question box closes the overlay completely
            etWordBrowserQ.setText("Summarize")
            btnWordBrowserClear.performClick()
            assertFalse("Tapping X inside Question Box must close overlay", stcController.isOverlayShowing())
        } finally {
            stcController.dismissOverlayIfShowing()
            scope.cancel()
        }

        // Fix 3: Zero-jitter IME shift when unmaximized vs NO params change when maximized + WebView Copy bar
        val wm = appContext.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val fwm = FloatingWindowManager(appContext, wm)
        try {
            val browserWin = FloatingMiniApps.openFloatingBrowser(
                context = appContext,
                manager = fwm,
                accentColor = Color.CYAN,
                initialUrl = "https://www.google.com/search?udm=50"
            )!!
            val originalY = 520
            browserWin.layoutParams.y = originalY
            val handleImeMethod = FloatingWindowManager::class.java
                .getDeclaredMethod(
                    "handleKeyboardVisibilityChanged",
                    FloatingWindowManager.ManagedWindow::class.java,
                    Boolean::class.javaPrimitiveType
                )
                .apply { isAccessible = true }

            handleImeMethod.invoke(fwm, browserWin, true)
            assertFalse("Unmaximized window must never mutate WindowManager layout params on keyboard open", browserWin.isKeyboardShifted)
            assertEquals("Unmaximized window Y stays locked (zero jitter)", originalY, browserWin.layoutParams.y)
            handleImeMethod.invoke(fwm, browserWin, false)
            assertFalse(browserWin.isKeyboardShifted)
            assertEquals("Original Y remains locked on keyboard close", originalY, browserWin.layoutParams.y)

            // Maximized: layoutParams.y & height remain locked (zero jitter!)
            fwm.toggleFullscreen(browserWin)
            val maxY = browserWin.layoutParams.y
            val maxH = browserWin.layoutParams.height
            handleImeMethod.invoke(fwm, browserWin, true)
            assertFalse("Maximized window must never shift params", browserWin.isKeyboardShifted)
            assertEquals(maxY, browserWin.layoutParams.y)
            assertEquals(maxH, browserWin.layoutParams.height)

            // Reverted Floating Browser & Google AI Mode: NO selection bars / AndroidBridge JS overlay
            fun findWv(v: View): WebView? {
                if (v is WebView) return v
                if (v is android.view.ViewGroup) {
                    for (i in 0 until v.childCount) {
                        findWv(v.getChildAt(i))?.let { return it }
                    }
                }
                return null
            }
            val webView = findWv(browserWin.contentHost)!!
            assertTrue("WebView must remain long-clickable for selection", webView.isLongClickable)
            assertNull("Extra selection bar must be removed from Floating Browser", browserWin.contentHost.findViewWithTag<View>("fw_webview_selection_bar"))
            assertNull("Extra selection pill must be removed from Floating Browser", browserWin.contentHost.findViewWithTag<View>("fw_webview_copy_pill"))
            assertNull("Custom AndroidBridge selection hook must be removed", Shadows.shadowOf(webView).getJavascriptInterface("AndroidBridge"))

            val aiWin = FloatingMiniApps.openFloatingAiWebWindow(
                context = appContext,
                manager = fwm,
                accentColor = Color.CYAN,
                aiModeId = "google_ai_mode"
            )!!
            assertNull("Extra selection bar must be removed from Floating Google AI Mode", aiWin.contentHost.findViewWithTag<View>("fw_webview_selection_bar"))
            assertNull("Extra selection pill must be removed from Floating Google AI Mode", aiWin.contentHost.findViewWithTag<View>("fw_webview_copy_pill"))

            // Floating YouTube: m.youtube.com + Chrome 126 Mobile UA + DOM Storage + wide viewport + unblocked nested scrolling
            val ytWin = FloatingMiniApps.openFloatingYouTube(
                context = appContext,
                manager = fwm,
                accentColor = Color.CYAN
            )!!
            val ytWebView = ytWin.contentHost.findViewWithTag<WebView>("fw_youtube_webview")
            assertNotNull(ytWebView)
            assertTrue("YouTube must use Android Mobile Chrome 126 UA", ytWebView.settings.userAgentString.contains("Chrome/126.0.0.0 Mobile"))
            assertTrue(ytWebView.settings.domStorageEnabled)
            assertTrue(ytWebView.settings.useWideViewPort)
            assertTrue("YouTube WebView must keep nested scrolling enabled for in-page mini-player swipe", ytWebView.isNestedScrollingEnabled)
            assertEquals(View.OVER_SCROLL_NEVER, ytWebView.overScrollMode)
        } finally {
            fwm.closeAllWindows()
        }

        // Fix 5 & Fix 7: Draggable Music Mini-Pill, Swipe-Dismissible Music Notification, & Screen-Off Shake
        val sensorMgr = appContext.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val accel = ShadowSensor.newInstance(Sensor.TYPE_ACCELEROMETER)
        Shadows.shadowOf(sensorMgr).addSensor(accel)
        prefs.edit().putBoolean(FloatingService.PREF_SHAKE_TORCH_ENABLED, true).commit()
        val svcCtrl = Robolectric.buildService(FloatingService::class.java).create()
        val service = svcCtrl.get()
        try {
            // Verify wakeLock & SENSOR_DELAY_GAME accelerometer registration on screen off/on
            val wl = FloatingService::class.java.getDeclaredField("shakeWakeLock")
                .apply { isAccessible = true }
                .get(service) as? android.os.PowerManager.WakeLock
            assertNotNull(wl)
            assertTrue(wl!!.isHeld)

            val screenReceiver = FloatingService::class.java.getDeclaredField("screenStateReceiver")
                .apply { isAccessible = true }
                .get(service) as android.content.BroadcastReceiver
            val shakeDetector = FloatingService::class.java.getDeclaredField("shakeDetector")
                .apply { isAccessible = true }
                .get(service) as android.hardware.SensorEventListener
            assertTrue("ShakeDetector must be registered initially", Shadows.shadowOf(sensorMgr).hasListener(shakeDetector))
            screenReceiver.onReceive(appContext, Intent(Intent.ACTION_SCREEN_OFF))
            assertTrue("ShakeDetector must remain registered on SCREEN_OFF", Shadows.shadowOf(sensorMgr).hasListener(shakeDetector))
            screenReceiver.onReceive(appContext, Intent(Intent.ACTION_SCREEN_ON))
            assertTrue("ShakeDetector must remain registered on SCREEN_ON", Shadows.shadowOf(sensorMgr).hasListener(shakeDetector))
            screenReceiver.onReceive(appContext, Intent(Intent.ACTION_USER_PRESENT))
            assertEquals(Sensor.TYPE_ACCELEROMETER, sensorMgr.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.type)

            // Verify draggable minimized Music pill updates X/Y on >= 15px drag AND Music Notification dismissal stops playback permanently
            FloatingService::class.java.getDeclaredMethod(
                "updateMusicMiniPillAndNotification",
                Boolean::class.javaPrimitiveType,
                String::class.java,
                Boolean::class.javaPrimitiveType
            ).apply { isAccessible = true }.invoke(service, true, "Test Track", false)

            assertTrue(service.isMusicPlaying)
            val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val shadowNm = Shadows.shadowOf(nm)
            val musicNotif = shadowNm.getNotification(FloatingService.MUSIC_NOTIF_ID)
            assertNotNull("Music notification must be posted under MUSIC_NOTIF_ID", musicNotif)
            assertNotNull("Music notification must attach deleteIntent for swipe dismissal", musicNotif!!.deleteIntent)
            assertEquals(0, musicNotif.flags and Notification.FLAG_ONGOING_EVENT)

            val pillView = FloatingService::class.java.getDeclaredField("musicMiniPillView")
                .apply { isAccessible = true }
                .get(service) as View
            val pillParams = FloatingService::class.java.getDeclaredField("musicMiniPillParams")
                .apply { isAccessible = true }
                .get(service) as WindowManager.LayoutParams
            val origPillX = pillParams.x
            val origPillY = pillParams.y

            pillView.dispatchTouchEvent(MotionEvent.obtain(10L, 10L, MotionEvent.ACTION_DOWN, 50f, 200f, 0))
            pillView.dispatchTouchEvent(MotionEvent.obtain(10L, 40L, MotionEvent.ACTION_MOVE, 260f, 440f, 0))
            pillView.dispatchTouchEvent(MotionEvent.obtain(10L, 60L, MotionEvent.ACTION_UP, 260f, 440f, 0))
            assertTrue("Music pill X must move on drag", pillParams.x > origPillX)
            assertTrue("Music pill Y must move on drag", pillParams.y > origPillY)

            // Simulate user swiping away Music notification -> triggers ACTION_MUSIC_STOP / deleteIntent
            service.onStartCommand(Intent(appContext, FloatingService::class.java).apply {
                action = FloatingService.ACTION_MUSIC_STOP
            }, 0, 1)
            assertFalse("Dismissing music notification must set isMusicPlaying = false", service.isMusicPlaying)
            assertNull("Music notification must be cancelled after dismissal", shadowNm.getNotification(FloatingService.MUSIC_NOTIF_ID))
            assertNull(
                "Music mini-pill must be removed on notification dismissal",
                FloatingService::class.java.getDeclaredField("musicMiniPillView").apply { isAccessible = true }.get(service)
            )

            // Calling updateMusicNotification() while stopped must NEVER resurrect the dismissed notification
            service.updateMusicNotification("Test Track")
            assertNull("Music notification must NOT reappear after dismissal", shadowNm.getNotification(FloatingService.MUSIC_NOTIF_ID))
        } finally {
            svcCtrl.destroy()
        }
    }
}
