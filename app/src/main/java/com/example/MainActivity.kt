package com.example

// Clean refresh trigger comment to unlock preview emulator screen

import android.app.Activity
import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.content.ComponentName
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.TextUtils
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.database.SmartDotDatabase
import com.example.ui.theme.MyApplicationTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {

    private var hasOverlayPermissionState = mutableStateOf(false)
    private var hasNotificationPermissionState = mutableStateOf(false)
    private var hasAccessibilityPermissionState = mutableStateOf(false)
    private var isServiceRunningState = mutableStateOf(false)
    private var activeTabState = mutableStateOf("settings")

    private fun isAccessibilityServiceEnabled(): Boolean {
        val expectedComponentName = ComponentName(this, SmartDotAccessibilityService::class.java)
        val enabledServicesSetting = Settings.Secure.getString(
            contentResolver,
            Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
        ) ?: return false
        val colonSplitter = TextUtils.SimpleStringSplitter(':')
        colonSplitter.setString(enabledServicesSetting)
        while (colonSplitter.hasNext()) {
            val componentNameString = colonSplitter.next()
            val enabledService = ComponentName.unflattenFromString(componentNameString)
            if (enabledService != null && enabledService == expectedComponentName) {
                return true
            }
        }
        return false
    }

    // Launcher for notification permission (Required for Android 13+)
    private val requestNotificationLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { isGranted ->
        hasNotificationPermissionState.value = isGranted
        if (isGranted) {
            Toast.makeText(this, "Notification permission granted", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "Notifications are recommended for the floating widget", Toast.LENGTH_LONG).show()
        }
    }

    private val requestMediaPermissionsLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ ->
        FloatingGalleryMusicHelper.preloadAllMediaAsync(this)
    }

    private fun requestMissingMediaPermissionsOnLaunch() {
        val missing = MediaPermissionActivity.requiredPermissionsForAllMedia().filter { perm ->
            ContextCompat.checkSelfPermission(this, perm) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            runCatching {
                requestMediaPermissionsLauncher.launch(missing.toTypedArray())
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        requestMissingMediaPermissionsOnLaunch()
        FloatingGalleryMusicHelper.preloadAllMediaAsync(this)

        // Handle incoming tab selection (e.g. settings vs about_app shortcut)
        activeTabState.value = intent?.getStringExtra("open_tab") ?: "settings"

        setContent {
            MyApplicationTheme {
                val hasOverlay by hasOverlayPermissionState
                val hasNotification by hasNotificationPermissionState
                val hasAccessibility by hasAccessibilityPermissionState
                val isRunning by isServiceRunningState

                val context = LocalContext.current
                val prefs = remember { context.getSharedPreferences("smart_dot_prefs", Context.MODE_PRIVATE) }
                var currentTab by activeTabState
                
                var dotColor by remember { mutableStateOf(prefs.getString("dot_color", "#00E5FF") ?: "#00E5FF") }
                
                LaunchedEffect(currentTab) {
                    dotColor = prefs.getString("dot_color", "#00E5FF") ?: "#00E5FF"
                }

                Scaffold(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color(0xFF0F172A)),
                    contentWindowInsets = WindowInsets.navigationBars,
                    bottomBar = {
                        val activeColor = remember(dotColor) { Color(android.graphics.Color.parseColor(dotColor)) }
                        NavigationBar(
                            containerColor = Color(0xFF1E293B),
                            tonalElevation = 8.dp,
                            modifier = Modifier.testTag("main_navigation_bar")
                        ) {
                            NavigationBarItem(
                                selected = currentTab == "settings",
                                onClick = { currentTab = "settings" },
                                icon = {
                                    Icon(
                                        imageVector = Icons.Default.Settings,
                                        contentDescription = "Settings"
                                    )
                                },
                                label = { Text("Settings") },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = Color.Black,
                                    selectedTextColor = activeColor,
                                    unselectedIconColor = Color(0xFF94A3B8),
                                    unselectedTextColor = Color(0xFF94A3B8),
                                    indicatorColor = activeColor
                                )
                            )
                            NavigationBarItem(
                                selected = currentTab == "gestures",
                                onClick = { currentTab = "gestures" },
                                icon = {
                                    Icon(
                                        imageVector = Icons.Default.Build,
                                        contentDescription = "Gestures"
                                    )
                                },
                                label = { Text("Gestures") },
                                modifier = Modifier.testTag("nav_tab_gestures"),
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = Color.Black,
                                    selectedTextColor = activeColor,
                                    unselectedIconColor = Color(0xFF94A3B8),
                                    unselectedTextColor = Color(0xFF94A3B8),
                                    indicatorColor = activeColor
                                )
                            )
                            NavigationBarItem(
                                selected = currentTab == "about",
                                onClick = { currentTab = "about" },
                                icon = {
                                    Icon(
                                        imageVector = Icons.Default.Info,
                                        contentDescription = "About App"
                                    )
                                },
                                label = { Text("About App") },
                                colors = NavigationBarItemDefaults.colors(
                                    selectedIconColor = Color.Black,
                                    selectedTextColor = activeColor,
                                    unselectedIconColor = Color(0xFF94A3B8),
                                    unselectedTextColor = Color(0xFF94A3B8),
                                    indicatorColor = activeColor
                                )
                            )
                        }
                    }
                ) { innerPadding ->
                    when (currentTab) {
                        "settings" -> SmartDotScreen(
                            modifier = Modifier
                                .padding(innerPadding)
                                .statusBarsPadding(),
                            hasOverlayPermission = hasOverlay,
                            hasNotificationPermission = hasNotification,
                            hasAccessibilityPermission = hasAccessibility,
                            isServiceRunning = isRunning,
                            onRequestOverlay = { requestOverlayPermission() },
                            onRequestNotification = { requestNotificationPermission() },
                            onRequestAccessibility = { triggerAccessibilityPermission() },
                            onToggleService = { toggleFloatingService() },
                            onSyncOverlayToggles = { dotOn, sidebarOn ->
                                syncOverlayToggles(dotOn, sidebarOn)
                            }
                        )
                        "gestures" -> GesturesScreen(
                            modifier = Modifier
                                .padding(innerPadding)
                                .statusBarsPadding(),
                            dotColor = dotColor
                        )
                        else -> AboutAppScreen(
                            modifier = Modifier
                                .padding(innerPadding)
                                .statusBarsPadding(),
                            dotColor = dotColor
                        )
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // Update states dynamically when user returns to the application
        hasOverlayPermissionState.value = Settings.canDrawOverlays(this)
        hasNotificationPermissionState.value = checkNotificationPermission()
        hasAccessibilityPermissionState.value = isAccessibilityServiceEnabled()
        isServiceRunningState.value = FloatingService.isRunning
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        activeTabState.value = intent.getStringExtra("open_tab") ?: "settings"
    }

    private fun triggerAccessibilityPermission() {
        try {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            startActivity(intent)
            Toast.makeText(this, "Find 'Floating Shortcuts' inside the Accessibility services and toggle on.", Toast.LENGTH_LONG).show()
        } catch (e: Exception) {
            Toast.makeText(this, "Could not launch settings context", Toast.LENGTH_SHORT).show()
        }
    }

    private fun checkNotificationPermission(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            requestNotificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun requestOverlayPermission() {
        if (!Settings.canDrawOverlays(this)) {
            val intent = Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
            Toast.makeText(this, "Please enable display over other apps for Floating Shortcuts", Toast.LENGTH_LONG).show()
        }
    }

    private fun syncOverlayToggles(dotEnabled: Boolean, sidebarEnabled: Boolean) {
        val prefs = getSharedPreferences("smart_dot_prefs", Context.MODE_PRIVATE)
        prefs.edit()
            .putBoolean("floating_dot_enabled", dotEnabled)
            .putBoolean("sidebar_enabled", sidebarEnabled)
            .apply()

        val serviceIntent = Intent(this, FloatingService::class.java)
        if (!dotEnabled && !sidebarEnabled) {
            if (FloatingService.isRunning) {
                stopService(serviceIntent)
                Toast.makeText(this, "Floating Shortcuts service stopped.", Toast.LENGTH_SHORT).show()
            }
            isServiceRunningState.value = false
            return
        }

        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Overlay permission is required first!", Toast.LENGTH_LONG).show()
            requestOverlayPermission()
            return
        }

        if (FloatingService.isRunning) {
            val updateIntent = Intent(FloatingService.ACTION_UPDATE_SETTINGS).apply {
                setPackage(packageName)
            }
            sendBroadcast(updateIntent)
            isServiceRunningState.value = true
        } else {
            if (SmartDotAccessibilityService.isAccessibilityServiceEnabled(this)) {
                startService(serviceIntent)
            } else {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !checkNotificationPermission()) {
                    requestNotificationPermission()
                }
                ContextCompat.startForegroundService(this, serviceIntent)
            }
            isServiceRunningState.value = true
            Toast.makeText(this, "Floating Shortcuts service active.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun toggleFloatingService() {
        if (!Settings.canDrawOverlays(this)) {
            Toast.makeText(this, "Overlay permission is required first!", Toast.LENGTH_LONG).show()
            requestOverlayPermission()
            return
        }

        val serviceIntent = Intent(this, FloatingService::class.java)
        if (FloatingService.isRunning) {
            stopService(serviceIntent)
            isServiceRunningState.value = false
            Toast.makeText(this, "Floating Shortcuts service stopped.", Toast.LENGTH_SHORT).show()
        } else {
            val prefs = getSharedPreferences("smart_dot_prefs", Context.MODE_PRIVATE)
            val dotEnabled = prefs.getBoolean("floating_dot_enabled", true)
            val sidebarEnabled = prefs.getBoolean("sidebar_enabled", true)
            if (!dotEnabled && !sidebarEnabled) {
                prefs.edit().putBoolean("floating_dot_enabled", true).apply()
            }
            if (SmartDotAccessibilityService.isAccessibilityServiceEnabled(this)) {
                startService(serviceIntent)
            } else {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !checkNotificationPermission()) {
                    requestNotificationPermission()
                }
                ContextCompat.startForegroundService(this, serviceIntent)
            }
            isServiceRunningState.value = true
            Toast.makeText(this, "Floating Shortcuts service active.", Toast.LENGTH_SHORT).show()
        }
    }
}

@Composable
fun SmartDotScreen(
    modifier: Modifier = Modifier,
    hasOverlayPermission: Boolean,
    hasNotificationPermission: Boolean,
    hasAccessibilityPermission: Boolean,
    isServiceRunning: Boolean,
    onRequestOverlay: () -> Unit,
    onRequestNotification: () -> Unit,
    onRequestAccessibility: () -> Unit,
    onToggleService: () -> Unit,
    onSyncOverlayToggles: (Boolean, Boolean) -> Unit = { _, _ -> }
) {
    val context = LocalContext.current
    val listState = rememberLazyListState()

    // Retrieve customizable preferences cleanly once and keep in remember state
    val prefs = remember { context.getSharedPreferences("smart_dot_prefs", Context.MODE_PRIVATE) }
    var dotEnabled by remember { mutableStateOf(prefs.getBoolean("floating_dot_enabled", true)) }
    var sidebarEnabled by remember { mutableStateOf(prefs.getBoolean("sidebar_enabled", true)) }
    var dotColor by remember { mutableStateOf(prefs.getString("dot_color", "#00E5FF") ?: "#00E5FF") }
    val activeAccent = remember(dotColor) {
        runCatching { Color(android.graphics.Color.parseColor(dotColor)) }
            .getOrDefault(Color(0xFF00E5FF))
    }
    var dotSize by remember { mutableStateOf(prefs.getInt("dot_size", 56)) }
    var dotOpacity by remember { mutableStateOf(prefs.getFloat("dot_transparency", 0.9f)) }

    var dotStyle by remember { mutableStateOf(prefs.getString("dot_style", "Normal Circle") ?: "Normal Circle") }
    var dotPositionLocked by remember { mutableStateOf(prefs.getBoolean("dot_position_locked", false)) }
    var a11yPaused by remember { mutableStateOf(prefs.getBoolean(SmartDotAccessibilityService.PREF_USER_PAUSED, false)) }

    var menuSizePreset by remember { mutableStateOf(prefs.getString("menu_size_preset", "Small") ?: "Small") }
    var menuWidth by remember { mutableStateOf(prefs.getInt("menu_width_dp", 250)) }
    var menuHeight by remember { mutableStateOf(prefs.getInt("menu_height_dp", 250)) }
    var menuGridRows by remember { mutableStateOf(prefs.getInt("menu_grid_rows", 3)) }
    var menuGridCols by remember { mutableStateOf(prefs.getInt("menu_grid_cols", 3)) }

    // Sidebar state hoisted so scrolling off-screen never resets controls
    var sidebarEdge by remember { mutableStateOf(prefs.getString("sidebar_edge", "Right") ?: "Right") }
    var sidebarHeight by remember { mutableStateOf(prefs.getInt("sidebar_height", 130)) }
    var sidebarWidth by remember { mutableStateOf(prefs.getInt("sidebar_width", 14).coerceIn(3, 16)) }
    var sidebarOpacity by remember { mutableStateOf(prefs.getInt("sidebar_opacity", 70)) }
    var sidebarVerticalPos by remember { mutableStateOf(prefs.getInt("sidebar_y_position", 50).coerceIn(0, 100)) }
    var sidebarStyle by remember { mutableStateOf(prefs.getString("sidebar_style", "Capsule") ?: "Capsule") }
    var sidebarAutoHide by remember { mutableStateOf(prefs.getBoolean("sidebar_autohide", false)) }

    // Popup sizing & labels state
    val sizePresets = remember { listOf("Small", "Medium", "Large", "Extra Large") }
    var shortcutIconPreset by remember { mutableStateOf(prefs.getString("shortcut_icon_size_preset", "Extra Large") ?: "Extra Large") }
    var iconCircleSizeDp by remember {
        mutableStateOf(
            prefs.getInt(
                PanelIconStyleHelper.PREF_ICON_CIRCLE_SIZE,
                PanelIconStyleHelper.DEFAULT_ICON_CIRCLE_SIZE_DP
            ).coerceIn(PanelIconStyleHelper.MIN_ICON_CIRCLE_SIZE_DP, PanelIconStyleHelper.MAX_ICON_CIRCLE_SIZE_DP).toFloat()
        )
    }
    var hideShortcutLabels by remember { mutableStateOf(prefs.getBoolean(FloatingService.PREF_HIDE_SHORTCUT_LABELS, false)) }
    val panelStyleOptions = remember { PanelIconStyleHelper.ALL_STYLES }
    var iconPackStyle by remember {
        mutableStateOf(
            prefs.getString("icon_pack", PanelIconStyleHelper.DEFAULT_STYLE)
                ?: PanelIconStyleHelper.DEFAULT_STYLE
        )
    }
    var applyCustomAccentColor by remember {
        mutableStateOf(PanelIconStyleHelper.isApplyCustomAccentColorEnabled(prefs))
    }

    // Smart Hardware, Shake-to-Torch & Persistence state
    var shakeTorchEnabled by remember { mutableStateOf(prefs.getBoolean(FloatingService.PREF_SHAKE_TORCH_ENABLED, false)) }
    var shakeSensitivity by remember { mutableStateOf(prefs.getFloat(FloatingService.PREF_SHAKE_SENSITIVITY, 28f).coerceIn(12f, 45f)) }
    var shakeActionId by remember { mutableStateOf(ScreenOffGestureHelper.getShakeAction(prefs)) }
    var shakeActionExpanded by remember { mutableStateOf(false) }
    var shakeScreenOffEnabled by remember { mutableStateOf(ScreenOffGestureHelper.isShakeScreenOffEnabled(prefs)) }

    // Google Drive SAF Backup state
    val backupScope = rememberCoroutineScope()
    var isDriveBusy by remember { mutableStateOf(false) }
    var driveStatus by remember { mutableStateOf(NotesBackupManager.getStatus(context)) }
    var driveStatusMessage by remember { mutableStateOf<String?>(null) }

    var shortcutIds by remember { mutableStateOf(getShortcutsList(prefs)) }

    // Text Copy Toolbar & Presets state
    val toolbarOrderList = remember {
        mutableStateListOf<SelectionToolbarHelper.ToolbarAction>().apply {
            addAll(SelectionToolbarHelper.getToolbarOrder(prefs))
        }
    }
    val hiddenToolbarActions = remember {
        mutableStateListOf<SelectionToolbarHelper.ToolbarAction>().apply {
            addAll(SelectionToolbarHelper.getHiddenToolbarActions(prefs))
        }
    }
    var draggedAction by remember { mutableStateOf<SelectionToolbarHelper.ToolbarAction?>(null) }
    var dragOffsetY by remember { mutableStateOf(0f) }
    val rowHeightsPx = remember { mutableStateMapOf<SelectionToolbarHelper.ToolbarAction, Int>() }
    val itemSpacingPx = with(LocalDensity.current) { 8.dp.toPx() }
    val fallbackRowHeightPx = with(LocalDensity.current) { 56.dp.toPx() }
    var showQuestionBox2 by remember {
        mutableStateOf(SelectionToolbarHelper.isShowQuestionBox2Enabled(prefs))
    }
    var showToolbarIconCircles by remember {
        mutableStateOf(SelectionToolbarHelper.isShowToolbarIconCirclesEnabled(prefs))
    }
    var toolbarIconSizeDp by remember {
        mutableStateOf(SelectionToolbarHelper.getToolbarIconSizeDp(prefs).toFloat())
    }
    var box2Preset1 by remember { mutableStateOf(SelectionToolbarHelper.getBox2Preset1Text(prefs)) }
    var box2Preset2 by remember { mutableStateOf(SelectionToolbarHelper.getBox2Preset2Text(prefs)) }
    var box2Preset3 by remember { mutableStateOf(SelectionToolbarHelper.getBox2Preset3Text(prefs)) }
    var box2Preset1Icon by remember { mutableStateOf(SelectionToolbarHelper.getBox2Preset1Icon(prefs)) }
    var box2Preset2Icon by remember { mutableStateOf(SelectionToolbarHelper.getBox2Preset2Icon(prefs)) }
    var box2Preset3Icon by remember { mutableStateOf(SelectionToolbarHelper.getBox2Preset3Icon(prefs)) }

    val colorsPalette = remember {
        listOf(
            "#00E5FF" to "Cyan",
            "#A855F7" to "Purple",
            "#10B981" to "Emerald",
            "#F59E0B" to "Amber",
            "#EF4444" to "Crimson",
            "#EC4899" to "Pink",
            "#84CC16" to "Lime",
            "#F97316" to "Orange",
            "#FFFFFF" to "White",
            "#3B82F6" to "Blue"
        ).map { (hex, label) ->
            Triple(hex, label, Color(android.graphics.Color.parseColor(hex)))
        }
    }

    LaunchedEffect(isServiceRunning) {
        dotEnabled = prefs.getBoolean("floating_dot_enabled", true)
        sidebarEnabled = prefs.getBoolean("sidebar_enabled", true)
        dotPositionLocked = prefs.getBoolean("dot_position_locked", false)
        a11yPaused = prefs.getBoolean(SmartDotAccessibilityService.PREF_USER_PAUSED, false)
    }

    LaunchedEffect(Unit) {
        val loadedShortcuts = withContext(Dispatchers.IO) { getShortcutsList(prefs) }
        shortcutIds = loadedShortcuts
    }

    val createDriveDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val pickedUri = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && pickedUri != null) {
            isDriveBusy = true
            backupScope.launch {
                val outcome = withContext(Dispatchers.IO) {
                    val dao = SmartDotDatabase.getDatabase(context).smartDotDao()
                    NotesBackupManager.handleCreateDocumentResult(context, pickedUri, dao)
                }
                isDriveBusy = false
                driveStatus = NotesBackupManager.getStatus(context)
                outcome.onSuccess { (fileName, count) ->
                    val msg = "Linked & Synced: $fileName ($count notes)"
                    driveStatusMessage = msg
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                }.onFailure { err ->
                    val msg = "Could not save to Google Drive file: ${err.localizedMessage}"
                    driveStatusMessage = msg
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val restoreDriveDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val pickedUri = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && pickedUri != null) {
            isDriveBusy = true
            backupScope.launch {
                val outcome = withContext(Dispatchers.IO) {
                    val dao = SmartDotDatabase.getDatabase(context).smartDotDao()
                    NotesBackupManager.restoreFromDocumentUri(context, pickedUri, dao)
                }
                isDriveBusy = false
                driveStatus = NotesBackupManager.getStatus(context)
                outcome.onSuccess { (importRes, fileName) ->
                    val msg = "Restored ${importRes.importedCount} of ${importRes.totalInFile} note(s) from $fileName"
                    driveStatusMessage = msg
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                }.onFailure { err ->
                    val msg = "Restore failed: ${err.localizedMessage}"
                    driveStatusMessage = msg
                    Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val linkGmailAccountLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            NotesBackupManager.handleSignInResult(context, result.data)
                .onSuccess { email ->
                    driveStatus = NotesBackupManager.getStatus(context)
                    val msg = "Linked Gmail: $email — syncing notes..."
                    driveStatusMessage = msg
                    isDriveBusy = true
                    backupScope.launch {
                        val syncRes = withContext(Dispatchers.IO) {
                            val dao = SmartDotDatabase.getDatabase(context).smartDotDao()
                            NotesBackupManager.syncToDrive(context, dao)
                        }
                        isDriveBusy = false
                        driveStatus = NotesBackupManager.getStatus(context)
                        syncRes.onSuccess { count ->
                            val syncedMsg = "Synced $count notes to Drive ($email)"
                            driveStatusMessage = syncedMsg
                            Toast.makeText(context, syncedMsg, Toast.LENGTH_SHORT).show()
                        }.onFailure { err ->
                            val fallbackMsg = "Gmail linked ($email). Select a Drive file for instant auto-save."
                            driveStatusMessage = fallbackMsg
                            Toast.makeText(context, err.localizedMessage ?: fallbackMsg, Toast.LENGTH_SHORT).show()
                        }
                    }
                }.onFailure { err ->
                    Toast.makeText(context, "Account selection cancelled: ${err.localizedMessage}", Toast.LENGTH_SHORT).show()
                }
        }
    }

    fun updateServiceStyle() {
        // Broadcaster action update
        if (FloatingService.isRunning) {
            val intent = Intent(FloatingService.ACTION_UPDATE_SETTINGS).apply {
                setPackage(context.packageName)
            }
            context.sendBroadcast(intent)
        }
    }

    LazyColumn(
        state = listState,
        modifier = modifier
            .fillMaxSize()
            .testTag("settings_lazy_column"),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // System Permissions Requirements Card
        item(key = "card_permissions") {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Color(0xFF334155), RoundedCornerShape(16.dp)),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "System Requirements",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFF8FAFC),
                    modifier = Modifier.padding(bottom = 10.dp)
                )

                // 1. Overlay Permission Status
                PermissionStatusRow(
                    title = "Display Over Apps",
                    description = "",
                    isGranted = hasOverlayPermission,
                    onGrantClick = onRequestOverlay
                )

                HorizontalDivider(color = Color(0xFF334155), thickness = 1.dp, modifier = Modifier.padding(vertical = 8.dp))

                // 2. Notification Permission Status (Android 13+)
                PermissionStatusRow(
                    title = "Notifications",
                    description = "",
                    isGranted = hasNotificationPermission,
                    onGrantClick = onRequestNotification
                )

                HorizontalDivider(color = Color(0xFF334155), thickness = 1.dp, modifier = Modifier.padding(vertical = 8.dp))

                // 3. Accessibility Service Status (Required)
                PermissionStatusRow(
                    title = "Accessibility Service",
                    description = "",
                    isGranted = hasAccessibilityPermission,
                    onGrantClick = onRequestAccessibility
                )
            }
        }
        }

        // Service Controller Interaction Card
        item(key = "card_service_status") {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .border(
                    1.dp,
                    if (isServiceRunning) Color(0xFF059669) else Color(0xFF334155),
                    RoundedCornerShape(16.dp)
                )
                .testTag("service_status_card"),
            colors = CardDefaults.cardColors(
                containerColor = if (isServiceRunning) Color(0xFF064E3B) else Color(0xFF1E293B)
            ),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = if (isServiceRunning) "Assistant Active" else "Smart Shortcuts: All Features",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFE2E8F0),
                    modifier = Modifier.padding(bottom = 12.dp)
                )

                Surface(
                    color = Color(0xFF0F172A).copy(alpha = 0.55f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, Color(0xFF334155).copy(alpha = 0.8f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 14.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Floating Dot",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFFF8FAFC),
                                modifier = Modifier.weight(1f).padding(end = 12.dp)
                            )
                            Switch(
                                checked = dotEnabled,
                                onCheckedChange = { isChecked ->
                                    dotEnabled = isChecked
                                    prefs.edit().putBoolean("floating_dot_enabled", isChecked).apply()
                                    onSyncOverlayToggles(isChecked, sidebarEnabled)
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.Black,
                                    checkedTrackColor = activeAccent
                                ),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("switch_floating_dot")
                            )
                        }

                        HorizontalDivider(
                            color = Color(0xFF334155).copy(alpha = 0.6f),
                            thickness = 1.dp,
                            modifier = Modifier.padding(vertical = 4.dp)
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Edge Sidebar",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFFF8FAFC),
                                modifier = Modifier.weight(1f).padding(end = 12.dp)
                            )
                            Switch(
                                checked = sidebarEnabled,
                                onCheckedChange = { isChecked ->
                                    sidebarEnabled = isChecked
                                    prefs.edit().putBoolean("sidebar_enabled", isChecked).apply()
                                    onSyncOverlayToggles(dotEnabled, isChecked)
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.Black,
                                    checkedTrackColor = activeAccent
                                ),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("switch_edge_sidebar")
                            )
                        }

                        HorizontalDivider(
                            color = Color(0xFF334155).copy(alpha = 0.6f),
                            thickness = 1.dp,
                            modifier = Modifier.padding(vertical = 4.dp)
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Lock Position",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFFF8FAFC),
                                modifier = Modifier.weight(1f).padding(end = 12.dp)
                            )
                            Switch(
                                checked = dotPositionLocked,
                                onCheckedChange = { isChecked ->
                                    dotPositionLocked = isChecked
                                    prefs.edit().putBoolean("dot_position_locked", isChecked).apply()
                                    updateServiceStyle()
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.Black,
                                    checkedTrackColor = activeAccent
                                ),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("switch_lock_position")
                            )
                        }

                        HorizontalDivider(
                            color = Color(0xFF334155).copy(alpha = 0.6f),
                            thickness = 1.dp,
                            modifier = Modifier.padding(vertical = 4.dp)
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Pause Accessibility",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = Color(0xFFF8FAFC),
                                modifier = Modifier.weight(1f).padding(end = 12.dp)
                            )
                            Switch(
                                checked = a11yPaused,
                                onCheckedChange = { isChecked ->
                                    a11yPaused = isChecked
                                    SmartDotAccessibilityService.setUserPaused(context, isChecked)
                                    updateServiceStyle()
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.Black,
                                    checkedTrackColor = activeAccent
                                ),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("switch_pause_accessibility")
                            )
                        }
                    }
                }

                Button(
                    onClick = onToggleService,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isServiceRunning) Color(0xFFE11D48) else Color(0xFF06B6D4),
                        contentColor = Color.White
                    ),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(50.dp)
                        .testTag("toggle_service_button")
                ) {
                    Icon(
                        imageVector = if (isServiceRunning) Icons.Default.Warning else Icons.Default.PlayArrow,
                        contentDescription = null
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (isServiceRunning) "STOP FLOATING SERVICE" else "ACTIVATE FLOATING SERVICE",
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 1.sp
                    )
                }
            }
        }
        }

        // 1. Simplified Dot Settings Card
        item(key = "card_dot_settings") {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Color(0xFF334155), RoundedCornerShape(16.dp)),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "Dot Settings",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFF8FAFC),
                    modifier = Modifier.padding(bottom = 10.dp)
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 12.dp)
                    ) {
                        Text(
                            text = "Apply Custom Accent Color",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFF8FAFC)
                        )
                        Text(
                            text = "Off keeps each icon style's original colors; On tints icons and glow with your chosen color.",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color(0xFF94A3B8)
                        )
                    }
                    Switch(
                        checked = applyCustomAccentColor,
                        onCheckedChange = { isChecked ->
                            applyCustomAccentColor = isChecked
                            PanelIconStyleHelper.setApplyCustomAccentColorEnabled(prefs, isChecked)
                            updateServiceStyle()
                        },
                        modifier = Modifier.testTag("switch_apply_custom_accent_color")
                    )
                }

                Text(
                    text = "Accent Color",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFF94A3B8),
                    modifier = Modifier.padding(bottom = 8.dp)
                )

                Column(
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    colorsPalette.chunked(5).forEach { rowColors ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            rowColors.forEach { (hex, shortName, parsedColor) ->
                                val isSelected = dotColor.equals(hex, ignoreCase = true)
                                val borderColor = if (isSelected) Color.White else Color.Transparent
                                Column(
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    modifier = Modifier.clickable {
                                        dotColor = hex
                                        prefs.edit().putString("dot_color", hex).apply()
                                        updateServiceStyle()
                                    }
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(36.dp)
                                            .clip(CircleShape)
                                            .background(parsedColor)
                                            .border(2.dp, borderColor, CircleShape)
                                    )
                                    Spacer(modifier = Modifier.height(3.dp))
                                    Text(
                                        text = shortName,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isSelected) parsedColor else Color(0xFF64748B),
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                    )
                                }
                            }
                        }
                    }
                }

                Divider(color = Color(0xFF334155), modifier = Modifier.padding(vertical = 12.dp))

                // Compact Dot Style Selector
                var styleMenuExpanded by remember { mutableStateOf(false) }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Dot Shape Style",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFF8FAFC),
                        modifier = Modifier.weight(1f)
                    )
                    Box {
                        Text(
                            text = dotStyle,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(Color(0xFF334155))
                                .clickable { styleMenuExpanded = true }
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            color = Color.White,
                            fontWeight = FontWeight.Bold,
                            style = MaterialTheme.typography.labelMedium
                        )
                        DropdownMenu(
                            expanded = styleMenuExpanded,
                            onDismissRequest = { styleMenuExpanded = false },
                            modifier = Modifier.background(Color(0xFF1E293B)).border(1.dp, Color(0xFF334155))
                        ) {
                            listOf("Normal Circle", "Vertical Line", "Three Dots", "Small Pill", "Rounded Bar").forEach { styleOption ->
                                DropdownMenuItem(
                                    text = { Text(styleOption, color = Color.White) },
                                    onClick = {
                                        dotStyle = styleOption
                                        prefs.edit().putString("dot_style", styleOption).apply()
                                        updateServiceStyle()
                                        styleMenuExpanded = false
                                    }
                                )
                            }
                        }
                    }
                }

                HorizontalDivider(color = Color(0xFF334155), thickness = 1.dp, modifier = Modifier.padding(vertical = 12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(text = "Dot Size", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF94A3B8))
                    Text(text = "${dotSize} dp", style = MaterialTheme.typography.bodyMedium, color = activeAccent, fontWeight = FontWeight.Bold)
                }
                Slider(
                    value = dotSize.toFloat(),
                    onValueChange = { newValue ->
                        dotSize = newValue.roundToInt()
                    },
                    onValueChangeFinished = {
                        prefs.edit().putInt("dot_size", dotSize).apply()
                        updateServiceStyle()
                    },
                    valueRange = 32f..96f,
                    colors = SliderDefaults.colors(
                        thumbColor = activeAccent,
                        activeTrackColor = activeAccent,
                        inactiveTrackColor = Color(0xFF475569)
                    )
                )

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(text = "Dot Idle Transparency", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF94A3B8))
                    Text(text = "${(dotOpacity * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium, color = activeAccent, fontWeight = FontWeight.Bold)
                }
                Slider(
                    value = dotOpacity,
                    onValueChange = { newValue ->
                        dotOpacity = newValue
                    },
                    onValueChangeFinished = {
                        prefs.edit().putFloat("dot_transparency", dotOpacity).apply()
                        updateServiceStyle()
                    },
                    valueRange = 0.25f..1.0f,
                    colors = SliderDefaults.colors(
                        thumbColor = activeAccent,
                        activeTrackColor = activeAccent,
                        inactiveTrackColor = Color(0xFF475569)
                    )
                )
            }
        }
        }

        // 2. Sidebar Appearance, Color & Panel Icon Style Card
        item(key = "card_sidebar_settings") {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Color(0xFF334155), RoundedCornerShape(16.dp))
                .testTag("card_sidebar_settings"),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "Sidebar Appearance & Style",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFF8FAFC),
                    modifier = Modifier.padding(bottom = 10.dp)
                )

                Text(
                    text = "Floating Panel & Icon Style",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFF8FAFC),
                    modifier = Modifier.padding(bottom = 4.dp)
                )
                Text(
                    text = "Applies simultaneously to Floating Shortcuts Panel and Screen Text Copy Toolbar icons.",
                    style = MaterialTheme.typography.labelSmall,
                    color = Color(0xFF94A3B8),
                    modifier = Modifier.padding(bottom = 8.dp)
                )

                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("panel_style_selector")
                ) {
                    panelStyleOptions.chunked(2).forEach { rowStyles ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            rowStyles.forEach { styleOpt ->
                                val isSelected = iconPackStyle == styleOpt
                                val previewTint = Color(
                                    PanelIconStyleHelper.getPreviewSwatchColor(
                                        style = styleOpt,
                                        accentColor = android.graphics.Color.parseColor(dotColor),
                                        useCustomAccent = applyCustomAccentColor
                                    )
                                )
                                val cardCorner = when (styleOpt) {
                                    "Soft Pastel Pill", "Chrome Gloss Circle", "Quick Settings" -> 24.dp
                                    "Bold Sharp Outline", "Cyber Outline" -> 8.dp
                                    "Pure Liquid", "Liquid Glass", "Aurora Crystal", "Sapphire Gloss", "Chrome Metallic", "Vibrant Duo-Tone" -> 16.dp
                                    else -> 12.dp
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Start,
                                    modifier = Modifier
                                        .weight(1f)
                                        .defaultMinSize(minHeight = 48.dp)
                                        .clip(RoundedCornerShape(cardCorner))
                                        .background(
                                            if (isSelected) activeAccent.copy(alpha = 0.22f)
                                            else Color(0xFF0F172A)
                                        )
                                        .border(
                                            width = if (isSelected) 1.5.dp else 1.dp,
                                            color = if (isSelected) activeAccent else Color(0xFF334155),
                                            shape = RoundedCornerShape(cardCorner)
                                        )
                                        .clickable {
                                            iconPackStyle = styleOpt
                                            prefs.edit().putString("icon_pack", styleOpt).apply()
                                            updateServiceStyle()
                                        }
                                        .padding(horizontal = 10.dp, vertical = 8.dp)
                                        .testTag("panel_style_$styleOpt")
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(12.dp)
                                            .clip(CircleShape)
                                            .background(previewTint)
                                            .border(
                                                width = if (styleOpt == "Chrome Metallic" || styleOpt == "Pure Liquid" || styleOpt == "Aurora Crystal" || styleOpt == "Quick Settings") 1.dp else 0.dp,
                                                color = if (styleOpt == "Quick Settings" && !applyCustomAccentColor) Color(0xFF5B4B54) else Color(0xFF64748B),
                                                shape = CircleShape
                                            )
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = styleOpt,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                        color = if (isSelected) activeAccent else Color(0xFFE2E8F0),
                                        maxLines = 2
                                    )
                                }
                            }
                            if (rowStyles.size == 1) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }

                HorizontalDivider(color = Color(0xFF334155), thickness = 1.dp, modifier = Modifier.padding(vertical = 12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Enable Sidebar Handle",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFF8FAFC),
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = sidebarEnabled,
                        onCheckedChange = { isChecked ->
                            sidebarEnabled = isChecked
                            prefs.edit().putBoolean("sidebar_enabled", isChecked).apply()
                            onSyncOverlayToggles(dotEnabled, isChecked)
                        }
                    )
                }

                if (sidebarEnabled) {
                    Divider(color = Color(0xFF334155), modifier = Modifier.padding(vertical = 12.dp))

                    Text(
                        text = "Edge Placement Position",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFF8FAFC),
                        modifier = Modifier.padding(bottom = 8.dp)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf("Left", "Right").forEach { edge ->
                            val isSelected = sidebarEdge == edge
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(38.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (isSelected) activeAccent else Color(0xFF334155))
                                    .clickable {
                                        sidebarEdge = edge
                                        prefs.edit().putString("sidebar_edge", edge).apply()
                                        updateServiceStyle()
                                    }
                            ) {
                                Text(
                                    text = "$edge Edge",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isSelected) Color.Black else Color.White
                                )
                            }
                        }
                    }

                    Divider(color = Color(0xFF334155), modifier = Modifier.padding(vertical = 12.dp))

                    Text(
                        text = "Sidebar Style",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFF8FAFC),
                        modifier = Modifier.padding(bottom = 8.dp)
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf("Capsule", "Block", "Notch").forEach { styleOpt ->
                            val isSelected = sidebarStyle == styleOpt
                            Box(
                                contentAlignment = Alignment.Center,
                                modifier = Modifier
                                    .weight(1f)
                                    .height(38.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (isSelected) activeAccent else Color(0xFF334155))
                                    .clickable {
                                        sidebarStyle = styleOpt
                                        prefs.edit().putString("sidebar_style", styleOpt).apply()
                                        updateServiceStyle()
                                    }
                            ) {
                                Text(
                                    text = styleOpt,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = if (isSelected) Color.Black else Color.White
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(16.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(text = "Sidebar Height", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF94A3B8))
                        Text(text = "${sidebarHeight} dp", style = MaterialTheme.typography.bodyMedium, color = activeAccent, fontWeight = FontWeight.Bold)
                    }
                    Slider(
                        value = sidebarHeight.toFloat(),
                        onValueChange = { sidebarHeight = it.roundToInt() },
                        onValueChangeFinished = {
                            prefs.edit().putInt("sidebar_height", sidebarHeight).apply()
                            updateServiceStyle()
                        },
                        valueRange = 50f..300f,
                        colors = SliderDefaults.colors(
                            thumbColor = activeAccent,
                            activeTrackColor = activeAccent,
                            inactiveTrackColor = Color(0xFF475569)
                        )
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(text = "Sidebar Width", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF94A3B8))
                        Text(text = "${sidebarWidth} dp", style = MaterialTheme.typography.bodyMedium, color = activeAccent, fontWeight = FontWeight.Bold)
                    }
                    Slider(
                        value = sidebarWidth.toFloat(),
                        onValueChange = { newVal ->
                            val newWidth = newVal.roundToInt().coerceIn(3, 16)
                            if (newWidth != sidebarWidth) {
                                sidebarWidth = newWidth
                                prefs.edit().putInt("sidebar_width", newWidth).apply()
                                updateServiceStyle()
                            }
                        },
                        onValueChangeFinished = {
                            prefs.edit().putInt("sidebar_width", sidebarWidth.coerceIn(3, 16)).apply()
                            updateServiceStyle()
                        },
                        valueRange = 3f..16f,
                        modifier = Modifier.testTag("slider_sidebar_width"),
                        colors = SliderDefaults.colors(
                            thumbColor = activeAccent,
                            activeTrackColor = activeAccent,
                            inactiveTrackColor = Color(0xFF475569)
                        )
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(text = "Sidebar Transparency", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF94A3B8))
                        Text(
                            text = if (sidebarOpacity == 0) "0% (Invisible)" else "${sidebarOpacity}%",
                            style = MaterialTheme.typography.bodyMedium,
                            color = activeAccent,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Slider(
                        value = sidebarOpacity.toFloat(),
                        onValueChange = { sidebarOpacity = it.roundToInt() },
                        onValueChangeFinished = {
                            prefs.edit().putInt("sidebar_opacity", sidebarOpacity).apply()
                            updateServiceStyle()
                        },
                        valueRange = 0f..100f,
                        modifier = Modifier.testTag("slider_sidebar_opacity"),
                        colors = SliderDefaults.colors(
                            thumbColor = activeAccent,
                            activeTrackColor = activeAccent,
                            inactiveTrackColor = Color(0xFF475569)
                        )
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    val verticalPosLabel = when {
                        sidebarVerticalPos <= 20 -> "Top"
                        sidebarVerticalPos <= 40 -> "Upper"
                        sidebarVerticalPos <= 60 -> "Center"
                        sidebarVerticalPos <= 80 -> "Lower"
                        else -> "Bottom"
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(text = "Sidebar Vertical Position", style = MaterialTheme.typography.bodyMedium, color = Color(0xFF94A3B8))
                        Text(text = "$verticalPosLabel ($sidebarVerticalPos%)", style = MaterialTheme.typography.bodyMedium, color = activeAccent, fontWeight = FontWeight.Bold)
                    }
                    Slider(
                        value = sidebarVerticalPos.toFloat(),
                        onValueChange = { newVal ->
                            val clamped = newVal.roundToInt().coerceIn(0, 100)
                            if (clamped != sidebarVerticalPos) {
                                sidebarVerticalPos = clamped
                                prefs.edit().putInt("sidebar_y_position", clamped).apply()
                                updateServiceStyle()
                            }
                        },
                        onValueChangeFinished = {
                            prefs.edit().putInt("sidebar_y_position", sidebarVerticalPos.coerceIn(0, 100)).apply()
                            updateServiceStyle()
                        },
                        valueRange = 0f..100f,
                        modifier = Modifier.testTag("slider_sidebar_vertical_position"),
                        colors = SliderDefaults.colors(
                            thumbColor = activeAccent,
                            activeTrackColor = activeAccent,
                            inactiveTrackColor = Color(0xFF475569)
                        )
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(text = "Top", style = MaterialTheme.typography.labelSmall, color = Color(0xFF64748B))
                        Text(text = "Bottom", style = MaterialTheme.typography.labelSmall, color = Color(0xFF64748B))
                    }

                    Divider(color = Color(0xFF334155), modifier = Modifier.padding(vertical = 12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Auto Hide Handle",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Bold,
                            color = Color(0xFFF8FAFC),
                            modifier = Modifier.weight(1f)
                        )
                        Switch(
                            checked = sidebarAutoHide,
                            onCheckedChange = { isChecked ->
                                sidebarAutoHide = isChecked
                                prefs.edit().putBoolean("sidebar_autohide", isChecked).apply()
                                updateServiceStyle()
                            }
                        )
                    }
                }
            }
        }
        }

        // 3. Simplified Popup Sizing Card
        item(key = "card_size_controls") {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Color(0xFF334155), RoundedCornerShape(16.dp))
                .testTag("size_controls_card"),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "Popup HUD Dimensions",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFF8FAFC),
                    modifier = Modifier.padding(bottom = 10.dp)
                )

                Text(
                    text = "Popup Size",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFF94A3B8),
                    modifier = Modifier.padding(bottom = 6.dp)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    sizePresets.forEach { preset ->
                        val isSelected = menuSizePreset == preset
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .weight(1f)
                                .height(38.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isSelected) activeAccent else Color(0xFF334155))
                                .clickable {
                                    menuSizePreset = preset
                                    val sizeDp = when (preset) {
                                        "Small" -> 250
                                        "Medium" -> 300
                                        "Large" -> 340
                                        "Extra Large" -> 380
                                        else -> 300
                                    }
                                    menuWidth = sizeDp
                                    menuHeight = sizeDp
                                    menuGridRows = 3
                                    prefs.edit().apply {
                                        putString("menu_size_preset", preset)
                                        putInt("menu_width_dp", sizeDp)
                                        putInt("menu_height_dp", sizeDp)
                                        putInt("menu_grid_rows", 3)
                                        putInt("menu_grid_cols", menuGridCols)
                                        apply()
                                    }
                                    val currentList = getShortcutsList(prefs)
                                    saveShortcutsList(prefs, currentList)
                                    updateServiceStyle()
                                }
                        ) {
                            Text(
                                text = preset,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (isSelected) Color.Black else Color.White
                            )
                        }
                    }
                }

                Divider(color = Color(0xFF334155), modifier = Modifier.padding(vertical = 12.dp))

                Text(
                    text = "Menu Grid Columns (3, 4, or 5):",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFF94A3B8),
                    modifier = Modifier.padding(bottom = 6.dp)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf(3, 4, 5).forEach { colsCount ->
                        val isSelected = menuGridCols == colsCount
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .weight(1f)
                                .height(38.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isSelected) activeAccent else Color(0xFF334155))
                                .clickable {
                                    menuGridCols = colsCount
                                    prefs.edit().putInt("menu_grid_cols", colsCount).apply()
                                    val currentList = getShortcutsList(prefs)
                                    saveShortcutsList(prefs, currentList)
                                    shortcutIds = currentList
                                    updateServiceStyle()
                                }
                                .testTag("grid_cols_$colsCount")
                        ) {
                            Text(
                                text = "$colsCount Columns",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (isSelected) Color.Black else Color.White
                            )
                        }
                    }
                }

                Divider(color = Color(0xFF334155), modifier = Modifier.padding(vertical = 12.dp))

                Text(
                    text = "Shortcut Icon Size Option:",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFF94A3B8),
                    modifier = Modifier.padding(bottom = 6.dp)
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("Small", "Medium", "Large", "Extra Large").forEach { preset ->
                        val isSelected = shortcutIconPreset == preset
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .weight(1f)
                                .height(38.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isSelected) activeAccent else Color(0xFF334155))
                                .clickable {
                                    shortcutIconPreset = preset
                                    prefs.edit().putString("shortcut_icon_size_preset", preset).apply()
                                    updateServiceStyle()
                                }
                        ) {
                            Text(
                                text = preset,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (isSelected) Color.Black else Color.White
                            )
                        }
                    }
                }

                HorizontalDivider(color = Color(0xFF334155), thickness = 1.dp, modifier = Modifier.padding(vertical = 12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Icon Circle Size",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFF94A3B8)
                    )
                    Text(
                        text = "${iconCircleSizeDp.roundToInt()}dp",
                        style = MaterialTheme.typography.bodyMedium,
                        color = activeAccent,
                        fontWeight = FontWeight.Bold
                    )
                }
                Slider(
                    value = iconCircleSizeDp,
                    onValueChange = {
                        val snapped = it.roundToInt().coerceIn(
                            PanelIconStyleHelper.MIN_ICON_CIRCLE_SIZE_DP,
                            PanelIconStyleHelper.MAX_ICON_CIRCLE_SIZE_DP
                        )
                        iconCircleSizeDp = snapped.toFloat()
                        prefs.edit().putInt(PanelIconStyleHelper.PREF_ICON_CIRCLE_SIZE, snapped).apply()
                        updateServiceStyle()
                    },
                    valueRange = PanelIconStyleHelper.MIN_ICON_CIRCLE_SIZE_DP.toFloat()..PanelIconStyleHelper.MAX_ICON_CIRCLE_SIZE_DP.toFloat(),
                    colors = SliderDefaults.colors(
                        thumbColor = activeAccent,
                        activeTrackColor = activeAccent
                    ),
                    modifier = Modifier.testTag("slider_icon_circle_size")
                )

                HorizontalDivider(color = Color(0xFF334155), thickness = 1.dp, modifier = Modifier.padding(vertical = 12.dp))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Hide Shortcut Labels",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFF8FAFC),
                        modifier = Modifier.weight(1f).padding(end = 12.dp)
                    )
                    Switch(
                        checked = hideShortcutLabels,
                        onCheckedChange = { checked ->
                            hideShortcutLabels = checked
                            prefs.edit().putBoolean(FloatingService.PREF_HIDE_SHORTCUT_LABELS, checked).apply()
                            updateServiceStyle()
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.Black,
                            checkedTrackColor = activeAccent
                        ),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("switch_hide_shortcut_labels")
                    )
                }
            }
        }
        }

        // 4. Smart Hardware, AI Assistant Key & Persistence Card
        item(key = "card_smart_features") {
        val accentParseColor = activeAccent

        Card(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Color(0xFF334155), RoundedCornerShape(16.dp))
                .testTag("smart_features_card"),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "Smart Features & Persistence",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFF8FAFC),
                    modifier = Modifier.padding(bottom = 10.dp)
                )

                // Shake-to-Torch Toggle
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Shake to Toggle Flashlight",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFF8FAFC),
                        modifier = Modifier.weight(1f).padding(end = 12.dp)
                    )
                    Switch(
                        checked = shakeTorchEnabled,
                        onCheckedChange = { checked ->
                            shakeTorchEnabled = checked
                            prefs.edit().putBoolean(FloatingService.PREF_SHAKE_TORCH_ENABLED, checked).apply()
                            updateServiceStyle()
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.Black,
                            checkedTrackColor = accentParseColor
                        ),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("switch_shake_torch")
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                val shakeSensitivityLabel = when {
                    shakeSensitivity <= 20f -> "Gentle (${shakeSensitivity.roundToInt()})"
                    shakeSensitivity >= 35f -> "Hard (${shakeSensitivity.roundToInt()})"
                    else -> "Balanced (${shakeSensitivity.roundToInt()})"
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Shake Sensitivity",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFF94A3B8)
                    )
                    Text(
                        text = shakeSensitivityLabel,
                        style = MaterialTheme.typography.bodyMedium,
                        color = accentParseColor,
                        fontWeight = FontWeight.Bold
                    )
                }
                Slider(
                    value = shakeSensitivity,
                    onValueChange = { shakeSensitivity = it.coerceIn(12f, 45f) },
                    onValueChangeFinished = {
                        prefs.edit().putFloat(FloatingService.PREF_SHAKE_SENSITIVITY, shakeSensitivity).apply()
                        updateServiceStyle()
                    },
                    valueRange = 12f..45f,
                    modifier = Modifier.testTag("slider_shake_sensitivity"),
                    colors = SliderDefaults.colors(
                        thumbColor = accentParseColor,
                        activeTrackColor = accentParseColor,
                        inactiveTrackColor = Color(0xFF475569)
                    )
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(text = "Gentle (12)", style = MaterialTheme.typography.labelSmall, color = Color(0xFF64748B))
                    Text(text = "Hard (45)", style = MaterialTheme.typography.labelSmall, color = Color(0xFF64748B))
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Shake Action Picker
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Shake Action",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = Color(0xFFE2E8F0)
                    )
                    Box {
                        OutlinedButton(
                            onClick = { shakeActionExpanded = true },
                            border = BorderStroke(1.dp, accentParseColor),
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("btn_shake_action_dropdown")
                        ) {
                            Text(
                                text = ScreenOffGestureHelper.resolveLabel(shakeActionId),
                                color = accentParseColor,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        DropdownMenu(
                            expanded = shakeActionExpanded,
                            onDismissRequest = { shakeActionExpanded = false }
                        ) {
                            ScreenOffGestureHelper.SHAKE_ACTION_OPTIONS.forEach { option ->
                                DropdownMenuItem(
                                    text = { Text(option.label) },
                                    modifier = Modifier.testTag("shake_action_option_${option.id}"),
                                    onClick = {
                                        shakeActionId = option.id
                                        shakeActionExpanded = false
                                        ScreenOffGestureHelper.setShakeAction(prefs, option.id)
                                        updateServiceStyle()
                                    }
                                )
                            }
                        }
                    }
                }

                // Works While Screen Off (Partial Wake Lock)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Detect Shake When Screen Is Off",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color(0xFFE2E8F0),
                        modifier = Modifier.weight(1f).padding(end = 12.dp)
                    )
                    Switch(
                        checked = shakeScreenOffEnabled,
                        onCheckedChange = { checked ->
                            shakeScreenOffEnabled = checked
                            ScreenOffGestureHelper.setShakeScreenOffEnabled(prefs, checked)
                            updateServiceStyle()
                        },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.Black,
                            checkedTrackColor = accentParseColor
                        ),
                        modifier = Modifier
                            .minimumInteractiveComponentSize()
                            .testTag("switch_shake_screen_off")
                    )
                }

                HorizontalDivider(color = Color(0xFF334155), thickness = 1.dp, modifier = Modifier.padding(vertical = 12.dp))

                // Battery Optimization & Realme Auto-Launch Persistence
                Text(
                    text = "Background Persistence",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFF8FAFC),
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Button(
                        onClick = {
                            val batteryIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                                data = Uri.parse("package:${context.packageName}")
                            }
                            val launched = runCatching {
                                context.startActivity(batteryIntent)
                                true
                            }.getOrDefault(false)
                            if (!launched) {
                                runCatching {
                                    context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                                }.onFailure {
                                    Toast.makeText(context, "Open Battery settings to disable optimization.", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0284C7), contentColor = Color.White),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("btn_ignore_battery_opt")
                    ) {
                        Text("Keep Alive / Battery", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    }

                    OutlinedButton(
                        onClick = {
                            val oemCandidates = listOf(
                                Intent().apply {
                                    setClassName("com.coloros.safecenter", "com.coloros.safecenter.permission.startup.StartupAppListActivity")
                                },
                                Intent().apply {
                                    setClassName("com.coloros.safecenter", "com.coloros.safecenter.startupapp.StartupAppListActivity")
                                },
                                Intent().apply {
                                    setClassName("com.oplus.battery", "com.oplus.powermanager.fuelgaue.PowerControlActivity")
                                },
                                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}"))
                            )
                            var opened = false
                            for (candidate in oemCandidates) {
                                val ok = runCatching {
                                    context.startActivity(candidate)
                                    true
                                }.getOrDefault(false)
                                if (ok) {
                                    opened = true
                                    break
                                }
                            }
                            if (!opened) {
                                Toast.makeText(context, "Auto-Launch settings not found.", Toast.LENGTH_SHORT).show()
                            }
                        },
                        border = BorderStroke(1.dp, accentParseColor),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = accentParseColor),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("btn_realme_autolaunch")
                    ) {
                        Text("Realme Auto-Launch", fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    }
                }
            }
        }
        }

        // 4b. Persistent Google Drive SAF Backup & Sync (Floating Notes)
        item(key = "card_notes_backup") {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Color(0xFF334155), RoundedCornerShape(16.dp))
                .testTag("notes_backup_card"),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "Google Drive Backup & Sync (Floating Notes)",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFFF8FAFC)
                )
                val infoText = driveStatusMessage ?: when {
                    driveStatus.isFileLinked ->
                        "Linked & Synced: ${driveStatus.linkedFileName ?: NotesBackupManager.BACKUP_FILE_NAME} (${driveStatus.lastSyncedCount} notes)"
                    driveStatus.signedIn ->
                        "Linked Gmail: ${driveStatus.accountEmail} (${driveStatus.lastSyncedCount} notes synced)"
                    else ->
                        "Select ${NotesBackupManager.BACKUP_FILE_NAME} in Google Drive or link Gmail for automatic plain-text sync."
                }
                Text(
                    text = infoText,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (driveStatus.isFileLinked || driveStatus.signedIn || driveStatusMessage != null) Color(0xFF34D399) else Color(0xFF94A3B8),
                    modifier = Modifier
                        .padding(top = 4.dp, bottom = 12.dp)
                        .testTag("tv_drive_sync_status")
                )

                Button(
                    onClick = {
                        runCatching {
                            createDriveDocumentLauncher.launch(NotesBackupManager.createDriveCreateDocumentIntent())
                        }.onFailure { err ->
                            Toast.makeText(context, "Unable to open Google Drive picker: ${err.localizedMessage}", Toast.LENGTH_SHORT).show()
                        }
                    },
                    enabled = !isDriveBusy,
                    colors = ButtonDefaults.buttonColors(containerColor = activeAccent, contentColor = Color.Black),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("btn_drive_select_file")
                ) {
                    Text("Select / Save File in Google Drive", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }

                Spacer(modifier = Modifier.height(8.dp))

                OutlinedButton(
                    onClick = {
                        runCatching {
                            linkGmailAccountLauncher.launch(NotesBackupManager.createSignInIntent(context))
                        }.onFailure { err ->
                            Toast.makeText(context, "Unable to open Gmail account picker: ${err.localizedMessage}", Toast.LENGTH_SHORT).show()
                        }
                    },
                    enabled = !isDriveBusy,
                    border = BorderStroke(1.dp, activeAccent),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = activeAccent),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("btn_drive_link_gmail")
                ) {
                    Text(
                        text = if (driveStatus.signedIn) "Gmail Linked: ${driveStatus.accountEmail}" else "Link Gmail Account (Auto-Sync)",
                        fontWeight = FontWeight.Bold,
                        fontSize = 12.sp
                    )
                }

                if (driveStatus.isFileLinked || driveStatus.signedIn) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = {
                                isDriveBusy = true
                                backupScope.launch {
                                    val syncOutcome = withContext(Dispatchers.IO) {
                                        val dao = SmartDotDatabase.getDatabase(context).smartDotDao()
                                        NotesBackupManager.syncToDrive(context, dao)
                                    }
                                    isDriveBusy = false
                                    driveStatus = NotesBackupManager.getStatus(context)
                                    syncOutcome.onSuccess { count ->
                                        val fileName = driveStatus.linkedFileName ?: NotesBackupManager.BACKUP_FILE_NAME
                                        val msg = "Linked & Synced: $fileName ($count notes)"
                                        driveStatusMessage = msg
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    }.onFailure { err ->
                                        val msg = "Drive sync failed: ${err.localizedMessage}"
                                        driveStatusMessage = msg
                                        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                                    }
                                }
                            },
                            enabled = !isDriveBusy,
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF10B981), contentColor = Color.Black),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("btn_drive_sync_now")
                        ) {
                            Text("Sync Now", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }

                        OutlinedButton(
                            onClick = {
                                NotesBackupManager.signOut(context) {
                                    driveStatus = NotesBackupManager.getStatus(context)
                                    driveStatusMessage = "Unlinked Google Drive file."
                                }
                            },
                            enabled = !isDriveBusy,
                            border = BorderStroke(1.dp, Color(0xFFEF4444)),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFEF4444)),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .weight(1f)
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("btn_drive_sign_out")
                        ) {
                            Text("Unlink", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                OutlinedButton(
                    onClick = {
                        runCatching {
                            restoreDriveDocumentLauncher.launch(NotesBackupManager.createDriveOpenDocumentIntent())
                        }.onFailure { err ->
                            Toast.makeText(context, "Could not open Google Drive picker: ${err.localizedMessage}", Toast.LENGTH_SHORT).show()
                        }
                    },
                    enabled = !isDriveBusy,
                    border = BorderStroke(1.dp, activeAccent),
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = activeAccent),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("btn_drive_restore_file")
                ) {
                    Text("Restore from Google Drive", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            }
        }
        }

        // TEXT COPY TOOLBAR ORDER & VISIBILITY CUSTOMIZER
        item(key = "card_selection_toolbar") {
        val toggleToolbarVisibility: (SelectionToolbarHelper.ToolbarAction) -> Unit = { action ->
            if (action in hiddenToolbarActions) {
                hiddenToolbarActions.remove(action)
            } else {
                hiddenToolbarActions.add(action)
            }
            SelectionToolbarHelper.saveHiddenToolbarActions(prefs, hiddenToolbarActions.toSet())
        }
        val parsedAccentColor = activeAccent

        Card(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Color(0xFF334155), RoundedCornerShape(16.dp))
                .testTag("selection_toolbar_order_card"),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Text Copy Toolbar",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFF8FAFC),
                        modifier = Modifier.weight(1f)
                    )

                    IconButton(
                        onClick = {
                            draggedAction = null
                            dragOffsetY = 0f
                            toolbarOrderList.clear()
                            toolbarOrderList.addAll(SelectionToolbarHelper.DEFAULT_ORDER)
                            hiddenToolbarActions.clear()
                            SelectionToolbarHelper.saveToolbarOrder(prefs, toolbarOrderList)
                            SelectionToolbarHelper.saveHiddenToolbarActions(prefs, emptySet())
                            Toast.makeText(context, "Text Copy toolbar order reset", Toast.LENGTH_SHORT).show()
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("btn_reset_toolbar_order")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Reset Text Copy Toolbar",
                            tint = parsedAccentColor
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    toolbarOrderList.forEachIndexed { idx, action ->
                        key(action.id) {
                            val isHidden = action in hiddenToolbarActions
                            val isDragging = draggedAction == action
                            Surface(
                                color = if (isDragging) Color(0xFF1E293B) else Color(0xFF0F172A),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(
                                    width = if (isDragging) 1.5.dp else 1.dp,
                                    color = if (isDragging) parsedAccentColor else Color(0xFF334155)
                                ),
                                shadowElevation = if (isDragging) 8.dp else 0.dp,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .zIndex(if (isDragging) 1f else 0f)
                                    .graphicsLayer {
                                        translationY = if (isDragging) dragOffsetY else 0f
                                        scaleX = if (isDragging) 1.02f else 1f
                                        scaleY = if (isDragging) 1.02f else 1f
                                    }
                                    .onSizeChanged { size ->
                                        rowHeightsPx[action] = size.height
                                    }
                                    .testTag("toolbar_order_row_${action.id}")
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier
                                            .weight(1f)
                                            .alpha(if (isHidden) 0.48f else 1f)
                                    ) {
                                        Text(
                                            text = "${idx + 1}.",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = parsedAccentColor,
                                            modifier = Modifier.width(26.dp)
                                        )
                                        Icon(
                                            painter = painterResource(id = action.iconRes),
                                            contentDescription = null,
                                            tint = Color(0xFFF8FAFC),
                                            modifier = Modifier.size(20.dp)
                                        )
                                        Spacer(modifier = Modifier.width(10.dp))
                                        Text(
                                            text = action.label,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = Color(0xFFF8FAFC),
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                    IconButton(
                                        onClick = { toggleToolbarVisibility(action) },
                                        modifier = Modifier
                                            .size(48.dp)
                                            .testTag("btn_toolbar_visibility_${action.id}")
                                    ) {
                                        Icon(
                                            imageVector = if (isHidden) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                            contentDescription = if (isHidden) "Show ${action.label}" else "Hide ${action.label}",
                                            tint = if (isHidden) Color(0xFF64748B) else parsedAccentColor
                                        )
                                    }
                                    Box(
                                        contentAlignment = Alignment.Center,
                                        modifier = Modifier
                                            .size(48.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .pointerInput(action.id) {
                                                detectDragGestures(
                                                    onDragStart = {
                                                        draggedAction = action
                                                        dragOffsetY = 0f
                                                    },
                                                    onDragEnd = {
                                                        draggedAction = null
                                                        dragOffsetY = 0f
                                                        SelectionToolbarHelper.saveToolbarOrder(prefs, toolbarOrderList)
                                                    },
                                                    onDragCancel = {
                                                        draggedAction = null
                                                        dragOffsetY = 0f
                                                        SelectionToolbarHelper.saveToolbarOrder(prefs, toolbarOrderList)
                                                    },
                                                    onDrag = { change, dragAmount ->
                                                        change.consume()
                                                        if (draggedAction != action) {
                                                            draggedAction = action
                                                        }
                                                        dragOffsetY += dragAmount.y
                                                        var currentIndex = toolbarOrderList.indexOf(action)
                                                        if (currentIndex == -1) return@detectDragGestures

                                                        while (currentIndex < toolbarOrderList.lastIndex) {
                                                            val nextAction = toolbarOrderList[currentIndex + 1]
                                                            val stepPx = (rowHeightsPx[nextAction]?.toFloat() ?: fallbackRowHeightPx) + itemSpacingPx
                                                            if (dragOffsetY > stepPx * 0.5f) {
                                                                toolbarOrderList[currentIndex] = nextAction
                                                                toolbarOrderList[currentIndex + 1] = action
                                                                currentIndex += 1
                                                                dragOffsetY -= stepPx
                                                                SelectionToolbarHelper.saveToolbarOrder(prefs, toolbarOrderList)
                                                            } else {
                                                                break
                                                            }
                                                        }

                                                        while (currentIndex > 0) {
                                                            val prevAction = toolbarOrderList[currentIndex - 1]
                                                            val stepPx = (rowHeightsPx[prevAction]?.toFloat() ?: fallbackRowHeightPx) + itemSpacingPx
                                                            if (dragOffsetY < -stepPx * 0.5f) {
                                                                toolbarOrderList[currentIndex] = prevAction
                                                                toolbarOrderList[currentIndex - 1] = action
                                                                currentIndex -= 1
                                                                dragOffsetY += stepPx
                                                                SelectionToolbarHelper.saveToolbarOrder(prefs, toolbarOrderList)
                                                            } else {
                                                                break
                                                            }
                                                        }
                                                    }
                                                )
                                            }
                                            .testTag("drag_handle_toolbar_${action.id}")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Menu,
                                            contentDescription = "Drag to reorder ${action.label}",
                                            tint = if (isDragging) parsedAccentColor else Color(0xFFCBD5E1),
                                            modifier = Modifier.size(22.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Text(
                    text = "Question Box Visibility",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFFF8FAFC)
                )
                Spacer(modifier = Modifier.height(6.dp))

                Surface(
                    color = Color(0xFF0F172A),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Question Box (Floating Google AI)",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color(0xFFF8FAFC),
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp)
                                    .alpha(if (showQuestionBox2) 1f else 0.5f)
                            )
                            IconButton(
                                onClick = {
                                    val updated = !showQuestionBox2
                                    showQuestionBox2 = updated
                                    SelectionToolbarHelper.setShowQuestionBox2Enabled(prefs, updated)
                                },
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("btn_toggle_question_box_2")
                            ) {
                                Icon(
                                    imageVector = if (showQuestionBox2) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                                    contentDescription = if (showQuestionBox2) "Hide Question Box" else "Show Question Box",
                                    tint = if (showQuestionBox2) parsedAccentColor else Color(0xFF64748B)
                                )
                            }
                        }

                        HorizontalDivider(color = Color(0xFF1E293B), thickness = 1.dp)

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .padding(vertical = 4.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 12.dp)
                            ) {
                                Text(
                                    text = "Show Circle Around Toolbar Icons",
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = Color(0xFFF8FAFC)
                                )
                                Text(
                                    text = "Hide circular rings to show only bare icons in Screen Text Copy Toolbar",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFF94A3B8)
                                )
                            }
                            Switch(
                                checked = showToolbarIconCircles,
                                onCheckedChange = { checked ->
                                    showToolbarIconCircles = checked
                                    SelectionToolbarHelper.setShowToolbarIconCirclesEnabled(prefs, checked)
                                    updateServiceStyle()
                                },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = Color.Black,
                                    checkedTrackColor = parsedAccentColor
                                ),
                                modifier = Modifier
                                    .minimumInteractiveComponentSize()
                                    .testTag("switch_toolbar_icon_circles")
                            )
                        }

                        HorizontalDivider(color = Color(0xFF1E293B), thickness = 1.dp)

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 10.dp, bottom = 4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 12.dp)
                                ) {
                                    Text(
                                        text = "Copy Toolbar Icon Size",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = Color(0xFFF8FAFC)
                                    )
                                    Text(
                                        text = "Resize action icons inside Screen Text Copy Toolbar (16dp – 32dp)",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = Color(0xFF94A3B8)
                                    )
                                }
                                Text(
                                    text = "${toolbarIconSizeDp.roundToInt()}dp",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = parsedAccentColor,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Slider(
                                value = toolbarIconSizeDp,
                                onValueChange = { raw ->
                                    val snapped = raw.roundToInt().coerceIn(
                                        SelectionToolbarHelper.MIN_TOOLBAR_ICON_SIZE_DP,
                                        SelectionToolbarHelper.MAX_TOOLBAR_ICON_SIZE_DP
                                    )
                                    toolbarIconSizeDp = snapped.toFloat()
                                    SelectionToolbarHelper.setToolbarIconSizeDp(prefs, snapped)
                                    updateServiceStyle()
                                },
                                valueRange = SelectionToolbarHelper.MIN_TOOLBAR_ICON_SIZE_DP.toFloat()..SelectionToolbarHelper.MAX_TOOLBAR_ICON_SIZE_DP.toFloat(),
                                colors = SliderDefaults.colors(
                                    thumbColor = parsedAccentColor,
                                    activeTrackColor = parsedAccentColor
                                ),
                                modifier = Modifier.testTag("slider_toolbar_icon_size")
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                Text(
                    text = "Quick Preset Question Buttons",
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = Color(0xFFF8FAFC)
                )
                Spacer(modifier = Modifier.height(8.dp))

                @Composable
                fun PresetButtonEditorCard(
                    title: String,
                    promptValue: String,
                    onPromptChange: (String) -> Unit,
                    inputTag: String,
                    selectedIcon: SelectionToolbarHelper.PresetIconOption,
                    onIconSelected: (SelectionToolbarHelper.PresetIconOption) -> Unit,
                    iconTagPrefix: String
                ) {
                    Surface(
                        color = Color(0xFF0F172A),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp)) {
                            OutlinedTextField(
                                value = promptValue,
                                onValueChange = onPromptChange,
                                label = { Text(title) },
                                singleLine = true,
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = parsedAccentColor,
                                    unfocusedBorderColor = Color(0xFF475569),
                                    focusedTextColor = Color(0xFFF8FAFC),
                                    unfocusedTextColor = Color(0xFFF8FAFC),
                                    focusedLabelColor = parsedAccentColor,
                                    unfocusedLabelColor = Color(0xFF94A3B8)
                                ),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag(inputTag)
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                SelectionToolbarHelper.PresetIconOption.entries.forEach { option ->
                                    val isSelected = selectedIcon == option
                                    Surface(
                                        color = if (isSelected) parsedAccentColor.copy(alpha = 0.22f) else Color(0xFF1E293B),
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(
                                            width = if (isSelected) 1.5.dp else 1.dp,
                                            color = if (isSelected) parsedAccentColor else Color(0xFF334155)
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 48.dp)
                                            .clip(RoundedCornerShape(10.dp))
                                            .clickable { onIconSelected(option) }
                                            .testTag("${iconTagPrefix}_${option.id}")
                                    ) {
                                        Column(
                                            modifier = Modifier.padding(vertical = 6.dp, horizontal = 2.dp),
                                            horizontalAlignment = Alignment.CenterHorizontally,
                                            verticalArrangement = Arrangement.Center
                                        ) {
                                            Icon(
                                                painter = painterResource(id = option.iconRes),
                                                contentDescription = "$title icon ${option.label}",
                                                tint = if (isSelected) parsedAccentColor else Color(0xFFCBD5E1),
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.height(2.dp))
                                            Text(
                                                text = option.label,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontSize = 9.sp,
                                                maxLines = 1,
                                                color = if (isSelected) parsedAccentColor else Color(0xFF94A3B8)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                PresetButtonEditorCard(
                    title = "Question Box - Button 1",
                    promptValue = box2Preset1,
                    onPromptChange = { updated ->
                        box2Preset1 = updated
                        SelectionToolbarHelper.saveBox2Preset1Text(prefs, updated)
                    },
                    inputTag = "input_box2_preset_1",
                    selectedIcon = box2Preset1Icon,
                    onIconSelected = { option ->
                        box2Preset1Icon = option
                        SelectionToolbarHelper.saveBox2Preset1Icon(prefs, option)
                    },
                    iconTagPrefix = "btn_preset_icon_box2_1"
                )
                Spacer(modifier = Modifier.height(8.dp))

                PresetButtonEditorCard(
                    title = "Question Box - Button 2",
                    promptValue = box2Preset2,
                    onPromptChange = { updated ->
                        box2Preset2 = updated
                        SelectionToolbarHelper.saveBox2Preset2Text(prefs, updated)
                    },
                    inputTag = "input_box2_preset_2",
                    selectedIcon = box2Preset2Icon,
                    onIconSelected = { option ->
                        box2Preset2Icon = option
                        SelectionToolbarHelper.saveBox2Preset2Icon(prefs, option)
                    },
                    iconTagPrefix = "btn_preset_icon_box2_2"
                )
                Spacer(modifier = Modifier.height(8.dp))

                PresetButtonEditorCard(
                    title = "Question Box - Button 3",
                    promptValue = box2Preset3,
                    onPromptChange = { updated ->
                        box2Preset3 = updated
                        SelectionToolbarHelper.saveBox2Preset3Text(prefs, updated)
                    },
                    inputTag = "input_box2_preset_3",
                    selectedIcon = box2Preset3Icon,
                    onIconSelected = { option ->
                        box2Preset3Icon = option
                        SelectionToolbarHelper.saveBox2Preset3Icon(prefs, option)
                    },
                    iconTagPrefix = "btn_preset_icon_box2_3"
                )

                Spacer(modifier = Modifier.height(10.dp))

                Button(
                    onClick = {
                        SelectionToolbarHelper.saveBox2Preset1Text(prefs, box2Preset1)
                        SelectionToolbarHelper.saveBox2Preset2Text(prefs, box2Preset2)
                        SelectionToolbarHelper.saveBox2Preset3Text(prefs, box2Preset3)
                        SelectionToolbarHelper.saveBox2Preset1Icon(prefs, box2Preset1Icon)
                        SelectionToolbarHelper.saveBox2Preset2Icon(prefs, box2Preset2Icon)
                        SelectionToolbarHelper.saveBox2Preset3Icon(prefs, box2Preset3Icon)
                        Toast.makeText(
                            context,
                            context.getString(R.string.quick_prompts_saved),
                            Toast.LENGTH_SHORT
                        ).show()
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = parsedAccentColor,
                        contentColor = Color.Black
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("btn_save_quick_prompts")
                ) {
                    Text(
                        text = "Save All Preset Buttons",
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
        }
    }
}

// -------------------------------------------------------------
// Package level model for mesh sizes mapping
// -------------------------------------------------------------
private data class MeshSize(val w: Int, val h: Int, val r: Int, val c: Int)

// -------------------------------------------------------------
// Package Level Utilities for Customizable Floating Assistant
// -------------------------------------------------------------
private fun getShortcutsList(prefs: android.content.SharedPreferences): List<String> {
    val defaultString = "home,back,recent_apps,floating_viewer,flashlight,screen_copy,accessibility_settings,google_ai_mode,floating_browser,floating_music,chrome,floating_youtube,floating_meta_ai,floating_facebook,chatgpt,floating_notes,find_song,floating_whatsapp"
    val saved = prefs.getString("shortcuts_list", defaultString) ?: defaultString
    if (saved.isEmpty()) return emptyList()
    return saved.split(",")
}

private fun saveShortcutsList(prefs: android.content.SharedPreferences, list: List<String>) {
    val editor = prefs.edit()
    val listStr = list.joinToString(",")
    editor.putString("shortcuts_list", listStr)
    // Backward compatibility for legacy indexes
    for (i in list.indices) {
        editor.putString("shortcut_$i", list[i])
    }
    editor.putInt("shortcuts_count", list.size)

    // Auto-partition into pages based on current rows and columns
    val cols = prefs.getInt("menu_grid_cols", 3)
    val rows = prefs.getInt("menu_grid_rows", 3)
    val pageSize = (cols * rows).coerceAtLeast(1)

    if (list.isEmpty()) {
        editor.putString("shortcuts_list_pages", "")
    } else {
        val chunked = list.chunked(pageSize)
        val pagesStr = chunked.map { it.joinToString(",") }.joinToString("|")
        editor.putString("shortcuts_list_pages", pagesStr)
    }
    editor.apply()
}

private fun getShortcutAction(index: Int, prefs: android.content.SharedPreferences): String {
    val defaults = listOf(
        "home", "back", "recent_apps",
        "floating_viewer", "flashlight", "screen_copy",
        "accessibility_settings", "google_ai_mode", "floating_browser",
        "floating_music", "chrome", "floating_youtube",
        "floating_meta_ai", "floating_facebook", "chatgpt",
        "floating_notes", "find_song", "floating_whatsapp"
    )
    return prefs.getString("shortcut_$index", defaults.getOrElse(index) { "settings" }) ?: "settings"
}

private fun getActionName(actionId: String, prefs: android.content.SharedPreferences? = null): String =
    resolveShortcutShortLabel(actionId, prefs)

@Composable
fun PermissionStatusRow(
    title: String,
    description: String,
    isGranted: Boolean,
    onGrantClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            imageVector = if (isGranted) Icons.Default.CheckCircle else Icons.Default.Info,
            contentDescription = null,
            tint = if (isGranted) Color(0xFF10B981) else Color(0xFFF59E0B),
            modifier = Modifier.size(24.dp)
        )

        Spacer(modifier = Modifier.width(12.dp))

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                color = Color(0xFFF8FAFC)
            )
            if (description.isNotBlank()) {
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFF94A3B8),
                    modifier = Modifier.padding(bottom = 6.dp)
                )
            } else {
                Spacer(modifier = Modifier.height(4.dp))
            }

            if (!isGranted) {
                Button(
                    onClick = onGrantClick,
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF2563EB)),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier.height(32.dp)
                ) {
                    Text(
                        text = "Grant Permission",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = Color.White
                    )
                }
            } else {
                Text(
                    text = "Configured",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF10B981)
                )
            }
        }
    }
}

@Composable
fun AboutAppScreen(
    modifier: Modifier = Modifier,
    dotColor: String
) {
    val context = LocalContext.current
    val scrollState = rememberScrollState()
    
    val activeColor = remember(dotColor) { Color(android.graphics.Color.parseColor(dotColor)) }
    
    val versionName = remember {
        try {
            val pInfo = context.packageManager.getPackageInfo(context.packageName, 0)
            pInfo.versionName ?: "1.0"
        } catch (e: Exception) {
            "1.0"
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(scrollState)
            .padding(16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        // App Identity Card with Gradient Overlay
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp)
                .background(
                    Brush.radialGradient(
                        colors = listOf(Color(0xFF1E293B), Color(0xFF0F172A)),
                        radius = 1200f
                    ),
                    shape = RoundedCornerShape(24.dp)
                )
                .border(2.dp, activeColor.copy(alpha = 0.5f), RoundedCornerShape(24.dp))
                .padding(24.dp)
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                // Interactive Canvas drawing for Logo
                Box(
                    modifier = Modifier
                        .size(80.dp)
                        .background(activeColor.copy(alpha = 0.15f), CircleShape)
                        .border(2.dp, activeColor, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    // Concentric floating assistance circles
                    Canvas(modifier = Modifier.size(48.dp)) {
                        drawCircle(
                            color = activeColor,
                            radius = 12.dp.toPx()
                        )
                        drawCircle(
                            color = activeColor.copy(alpha = 0.40f),
                            radius = 20.dp.toPx(),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx())
                        )
                    }
                }
                
                Spacer(modifier = Modifier.height(16.dp))
                
                Text(
                    text = "Smart Shortcuts: All Features",
                    style = MaterialTheme.typography.headlineLarge,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                
                Spacer(modifier = Modifier.height(4.dp))
                
                Surface(
                    color = Color(0xFF0F172A),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, Color(0xFF334155))
                ) {
                    Text(
                        text = "VERSION $versionName",
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = activeColor,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
                
                Spacer(modifier = Modifier.height(8.dp))
                
                Text(
                    text = "Developed by Suraj Kumar",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFF94A3B8)
                )
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Professional Description Card
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Color(0xFF334155), RoundedCornerShape(16.dp)),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    text = "About Floating Assistant",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    modifier = Modifier.padding(bottom = 8.dp)
                )
                Text(
                    text = "Smart Shortcuts: All Features is a customizable floating assistant that provides quick access to apps, shortcuts, accessibility actions, quick settings, screenshots, and productivity tools through a floating dot and sidebar.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color(0xFFCBD5E1),
                    lineHeight = 22.sp
                )
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Changelog Section Card
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Color(0xFF334155), RoundedCornerShape(16.dp)),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    text = "Changelog",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
                Text(
                    text = "Version 1.0 (Initial Release Support)",
                    style = MaterialTheme.typography.bodySmall,
                    fontWeight = FontWeight.SemiBold,
                    color = activeColor,
                    modifier = Modifier.padding(bottom = 12.dp)
                )

                val changelogItems = listOf(
                    "Floating Dot" to "Multi-touch, customizable transparency and custom gestures.",
                    "Sidebar" to "Swipe inward trigger widget that can rest on either edge.",
                    "Custom Shortcuts" to "Configure multi-action grid triggers tailored for you.",
                    "Multi Page Menu" to "Paginate actions comfortably into custom grid patterns.",
                    "Accessibility Actions" to "Back, Home, and Recents integration.",
                    "Popup Customization" to "Alter active grid colors and alignments dynamically.",
                    "Icon Size Controls" to "Modify tool button sizes inside floating sub-menus.",
                    "Menu Size Controls" to "Re-scale width, height, and coordinates parameters."
                )

                changelogItems.forEach { (title, subtitle) ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(top = 4.dp)
                                .size(6.dp)
                                .background(activeColor, CircleShape)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = title,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Bold,
                                color = Color.White
                            )
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color(0xFF94A3B8)
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(16.dp))

        // Developer Actions Card
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .border(1.dp, Color(0xFF334155), RoundedCornerShape(16.dp)),
            colors = CardDefaults.cardColors(containerColor = Color(0xFF1E293B)),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(
                modifier = Modifier.padding(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "Developer Connections",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = Color.White,
                    modifier = Modifier
                        .align(Alignment.Start)
                        .padding(bottom = 16.dp)
                )

                // 1. Send Feedback Button (Primary Accent Color)
                Button(
                    onClick = {
                        val feedbackEmail = "surajk59011@gmail.com"
                        val intent = Intent(Intent.ACTION_SENDTO).apply {
                            data = Uri.parse("mailto:")
                            putExtra(Intent.EXTRA_EMAIL, arrayOf(feedbackEmail))
                            putExtra(Intent.EXTRA_SUBJECT, "Floating Shortcuts Feedback")
                            putExtra(
                                Intent.EXTRA_TEXT,
                                "Device: ${Build.MANUFACTURER} ${Build.MODEL}\nAndroid Version: ${Build.VERSION.RELEASE}\nFeedback:\n"
                            )
                        }
                        try {
                            context.startActivity(intent)
                        } catch (e: Exception) {
                            try {
                                val chooserIntent = Intent(Intent.ACTION_SEND).apply {
                                    type = "message/rfc822"
                                    putExtra(Intent.EXTRA_EMAIL, arrayOf(feedbackEmail))
                                    putExtra(Intent.EXTRA_SUBJECT, "Floating Shortcuts Feedback")
                                    putExtra(
                                        Intent.EXTRA_TEXT,
                                        "Device: ${Build.MANUFACTURER} ${Build.MODEL}\nAndroid Version: ${Build.VERSION.RELEASE}\nFeedback:\n"
                                    )
                                }
                                context.startActivity(Intent.createChooser(chooserIntent, "Send Feedback via"))
                            } catch (ex: Exception) {
                                Toast.makeText(context, "No email client found", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = activeColor, contentColor = Color.Black),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("send_feedback_button")
                ) {
                    Text(text = "SEND FEEDBACK", fontWeight = FontWeight.Bold)
                }

                Spacer(modifier = Modifier.height(12.dp))

                // 2. Outlined Button Row (Privacy policy & Contact Developer)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com/privacy"))
                            try {
                                context.startActivity(intent)
                            } catch (e: Exception) {
                                Toast.makeText(context, "No web browser found", Toast.LENGTH_SHORT).show()
                            }
                        },
                        border = BorderStroke(1.dp, Color(0xFF475569)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("privacy_policy_button")
                    ) {
                        Text(text = "Privacy Policy", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }

                    OutlinedButton(
                        onClick = {
                            val devEmail = "surajk59011@gmail.com"
                            val intent = Intent(Intent.ACTION_SENDTO).apply {
                                data = Uri.parse("mailto:")
                                putExtra(Intent.EXTRA_EMAIL, arrayOf(devEmail))
                                putExtra(Intent.EXTRA_SUBJECT, "Contact - Floating Shortcuts Developer")
                            }
                            try {
                                context.startActivity(intent)
                            } catch (e: Exception) {
                                try {
                                    val chooserIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "message/rfc822"
                                        putExtra(Intent.EXTRA_EMAIL, arrayOf(devEmail))
                                        putExtra(Intent.EXTRA_SUBJECT, "Contact - Floating Shortcuts Developer")
                                    }
                                    context.startActivity(Intent.createChooser(chooserIntent, "Contact Developer"))
                                } catch (ex: Exception) {
                                    Toast.makeText(context, "No email client found", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        border = BorderStroke(1.dp, Color(0xFF475569)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("contact_developer_button")
                    ) {
                        Text(text = "Contact Dev", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // 3. Outlined Button Row (Share App & Rate App)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            val shareMessage = "Check out Floating Shortcuts - Floating Assistant"
                            val intent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, shareMessage)
                            }
                            try {
                                context.startActivity(Intent.createChooser(intent, "Share Floating Shortcuts"))
                            } catch (e: Exception) {
                                Toast.makeText(context, "No sharing app found", Toast.LENGTH_SHORT).show()
                            }
                        },
                        border = BorderStroke(1.dp, Color(0xFF475569)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("share_app_button")
                    ) {
                        Icon(imageVector = Icons.Default.Share, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(text = "Share App", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }

                    OutlinedButton(
                        onClick = {
                            val pName = context.packageName
                            val intent = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$pName"))
                            var success = false
                            try {
                                context.startActivity(intent)
                                success = true
                            } catch (e: Exception) {
                                try {
                                    val webIntent = Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$pName"))
                                    context.startActivity(webIntent)
                                    success = true
                                } catch (ex: Exception) {
                                    // Handle failure cleanly
                                }
                            }
                            if (!success) {
                                Toast.makeText(context, "Coming Soon! Under Review on the Google Play Store.", Toast.LENGTH_LONG).show()
                            }
                        },
                        border = BorderStroke(1.dp, Color(0xFF475569)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("rate_app_button")
                    ) {
                        Text(text = "Rate App", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(24.dp))
    }
}
