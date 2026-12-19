package com.example

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.method.ScrollingMovementMethod
import android.util.Log
import android.graphics.Typeface
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.TouchDelegate
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.VisibleForTesting
import androidx.appcompat.widget.TooltipCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.example.database.ClipEntry
import com.example.database.SmartDotDatabase
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlin.math.abs

/**
 * Pure compact floating WindowManager popup card for online-only Google Translate on selected text.
 * The card itself contains ONLY the translated text and a Close (X) button, while the standalone
 * circular Copy button floats cleanly just below the card edge.
 */
class MiniTextTranslatePopupOverlay(
    private val context: Context,
    private val windowManager: WindowManager,
    private val clipboardManager: ClipboardManager,
    private val translateHelperProvider: () -> ScreenTranslateHelper
) {

    private var rootScrim: FrameLayout? = null
    private var cardContainer: LinearLayout? = null
    private var resultTextView: TextView? = null
    private var activeOverlayWindowManager: WindowManager? = null
    private var activeLayoutParams: WindowManager.LayoutParams? = null
    private var activeSelectionBounds: Rect? = null
    private var activeJob: Job? = null
    private var requestToken: Long = 0L
    private var currentTranslatedText: String = ""
    private var currentTargetLanguageCode: String = "hi"
    private var lastUsedOnlineEngine: Boolean = true
    private var hasUserDragged: Boolean = false

    fun isShowing(): Boolean = rootScrim != null

    @VisibleForTesting
    internal fun getOverlayRootView(): View? = rootScrim

    @VisibleForTesting
    internal fun getCardContainerView(): View? = cardContainer

    @VisibleForTesting
    internal fun getTranslatedText(): String = currentTranslatedText

    @VisibleForTesting
    internal fun getTargetLanguageCode(): String = currentTargetLanguageCode

    @VisibleForTesting
    internal fun isUsingOnlineEngine(): Boolean = lastUsedOnlineEngine

    @JvmOverloads
    @SuppressLint("ClickableViewAccessibility")
    fun show(
        selectedText: String,
        accentColor: Int,
        serviceScope: CoroutineScope,
        onDismiss: (() -> Unit)? = null,
        selectionBounds: Rect? = null
    ) {
        dismiss()
        val cleanSource = selectedText.trim()
        if (cleanSource.isEmpty()) return

        val token = ++requestToken
        activeSelectionBounds = selectionBounds?.let { Rect(it) }
        hasUserDragged = false
        currentTargetLanguageCode = ScreenTranslateHelper.resolveTargetLanguage(cleanSource)
        val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
        val viewport = resolveSafeViewport(density)
        val maxAllowedW = (viewport.screenW - viewport.horizontalMargin * 2).coerceAtLeast((200 * density).toInt())
        val maxCardW = (viewport.screenW * 0.86f).toInt().coerceIn(
            (220 * density).toInt().coerceAtMost(maxAllowedW),
            maxAllowedW
        )

        val scrim = object : FrameLayout(context) {
            override fun dispatchKeyEvent(event: KeyEvent?): Boolean {
                if (event?.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    dismiss()
                    onDismiss?.invoke()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }

            override fun onTouchEvent(event: MotionEvent?): Boolean {
                if (event?.actionMasked == MotionEvent.ACTION_OUTSIDE) {
                    dismiss()
                    onDismiss?.invoke()
                    return true
                }
                return super.onTouchEvent(event)
            }
        }.apply {
            setBackgroundColor(Color.TRANSPARENT)
            isFocusableInTouchMode = true
        }

        val maxTextW = (maxCardW - (96 * density).toInt()).coerceAtLeast((150 * density).toInt())

        lateinit var params: WindowManager.LayoutParams
        val dragSlopPx = (6f * density).coerceAtLeast(4f)
        var btnCopyRef: ImageButton? = null
        var btnCloseRef: ImageButton? = null
        var tvTranslatedRef: TextView? = null

        val popupWrapper = object : LinearLayout(context) {
            private var downRawX = 0f
            private var downRawY = 0f
            private var startParamX = 0
            private var startParamY = 0
            private var isDragging = false
            private var touchedActionBtn = false

            private fun isPointInChild(child: View?, rawX: Float, rawY: Float): Boolean {
                if (child == null || child.visibility != View.VISIBLE) return false
                val loc = IntArray(2)
                child.getLocationOnScreen(loc)
                val x = rawX.toInt()
                val y = rawY.toInt()
                return x in loc[0]..(loc[0] + child.width) && y in loc[1]..(loc[1] + child.height)
            }

            override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downRawX = ev.rawX
                        downRawY = ev.rawY
                        startParamX = params.x
                        startParamY = params.y
                        isDragging = false
                        touchedActionBtn = isPointInChild(btnCopyRef, ev.rawX, ev.rawY) ||
                            isPointInChild(btnCloseRef, ev.rawX, ev.rawY)
                        return false
                    }
                    MotionEvent.ACTION_MOVE -> {
                        if (touchedActionBtn) return false
                        val dx = ev.rawX - downRawX
                        val dy = ev.rawY - downRawY
                        if (!isDragging && (abs(dx) > dragSlopPx || abs(dy) > dragSlopPx)) {
                            val tv = tvTranslatedRef
                            val canTextScroll = tv != null &&
                                (tv.canScrollVertically(-1) || tv.canScrollVertically(1)) &&
                                isPointInChild(tv, downRawX, downRawY) &&
                                abs(dy) > abs(dx)
                            if (canTextScroll) return false
                            isDragging = true
                            return true
                        }
                        return isDragging
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        isDragging = false
                        touchedActionBtn = false
                    }
                }
                return false
            }

            override fun onTouchEvent(event: MotionEvent): Boolean {
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downRawX = event.rawX
                        downRawY = event.rawY
                        startParamX = params.x
                        startParamY = params.y
                        isDragging = false
                        return true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val dx = event.rawX - downRawX
                        val dy = event.rawY - downRawY
                        if (!isDragging && (abs(dx) > dragSlopPx || abs(dy) > dragSlopPx)) {
                            isDragging = true
                        }
                        if (isDragging) {
                            hasUserDragged = true
                            val vp = resolveSafeViewport(density)
                            val w = scrim.width.takeIf { it > 0 } ?: scrim.measuredWidth.coerceAtLeast(1)
                            val h = scrim.height.takeIf { it > 0 } ?: scrim.measuredHeight.coerceAtLeast(1)
                            val maxX = (vp.screenW - w - vp.horizontalMargin).coerceAtLeast(vp.horizontalMargin)
                            val maxY = (vp.screenH - h - vp.bottomMargin).coerceAtLeast(vp.minTopY)
                            params.x = (startParamX + dx.toInt()).coerceIn(vp.horizontalMargin, maxX)
                            params.y = (startParamY + dy.toInt()).coerceIn(vp.minTopY, maxY)
                            val wm = activeOverlayWindowManager ?: windowManager
                            runCatching { wm.updateViewLayout(scrim, params) }
                        }
                        return true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        isDragging = false
                        touchedActionBtn = false
                        return true
                    }
                }
                return super.onTouchEvent(event)
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = false
            clipToPadding = false
        }

        val wrapperLp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.START
        )

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            elevation = 14f * density
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16f * density
                setColor(Color.parseColor("#0F172A"))
                setStroke((1.5f * density).toInt().coerceAtLeast(1), accentColor)
            }
            setPadding(
                (12 * density).toInt(),
                (8 * density).toInt(),
                (8 * density).toInt(),
                (8 * density).toInt()
            )
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val tvTranslated = TextView(context).apply {
            id = R.id.tv_mini_translate_result
            tag = "mini_translate_text"
            text = context.getString(R.string.screen_translate_translating)
            textSize = 14f
            setTextColor(Color.parseColor("#F8FAFC"))
            setLineSpacing(2f * density, 1.15f)
            minWidth = (36 * density).toInt()
            maxWidth = maxTextW
            minHeight = (30 * density).toInt()
            gravity = Gravity.CENTER_VERTICAL or Gravity.START
            maxLines = 10
            isVerticalScrollBarEnabled = true
            movementMethod = ScrollingMovementMethod()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = (6 * density).toInt()
            }
        }
        resultTextView = tvTranslated
        tvTranslatedRef = tvTranslated

        lastUsedOnlineEngine = translateHelperProvider().shouldUseOnlineEngine(context)

        val actionSizePx = (30 * density).toInt()
        val copyPadPx = (7 * density).toInt()
        val btnCopy = ImageButton(context).apply {
            id = R.id.btn_mini_translate_copy
            tag = "mini_translate_copy"
            setImageResource(R.drawable.ic_ocr_copy)
            setColorFilter(accentColor, PorterDuff.Mode.SRC_IN)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            contentDescription = "Copy"
            TooltipCompat.setTooltipText(this, "Copy")
            isClickable = true
            isFocusable = true
            setPadding(copyPadPx, copyPadPx, copyPadPx, copyPadPx)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#1E293B"))
            }
            layoutParams = LinearLayout.LayoutParams(actionSizePx, actionSizePx).apply {
                gravity = Gravity.CENTER_VERTICAL
                marginEnd = (6 * density).toInt()
            }
            setOnClickListener {
                val textToCopy = currentTranslatedText.trim()
                if (textToCopy.isNotEmpty()) {
                    copyAndSave(textToCopy, serviceScope)
                    Toast.makeText(context, context.getString(R.string.screen_copy_copied), Toast.LENGTH_SHORT).show()
                }
            }
        }
        btnCopyRef = btnCopy

        val closePadPx = (8 * density).toInt()
        val btnClose = ImageButton(context).apply {
            id = R.id.btn_mini_translate_close
            tag = "mini_translate_close"
            setImageResource(R.drawable.ic_app_close)
            setColorFilter(Color.parseColor("#F8FAFC"), PorterDuff.Mode.SRC_IN)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            contentDescription = "Close"
            TooltipCompat.setTooltipText(this, "Close")
            isClickable = true
            isFocusable = true
            setPadding(closePadPx, closePadPx, closePadPx, closePadPx)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#334155"))
            }
            layoutParams = LinearLayout.LayoutParams(actionSizePx, actionSizePx).apply {
                gravity = Gravity.CENTER_VERTICAL
            }
            setOnClickListener {
                dismiss()
                onDismiss?.invoke()
            }
        }
        btnCloseRef = btnClose

        card.addView(tvTranslated)
        card.addView(btnCopy)
        card.addView(btnClose)
        card.post {
            val minTouchPx = (48 * density).toInt()
            val extra = ((minTouchPx - btnClose.width).coerceAtLeast(0) / 2).coerceAtLeast((6 * density).toInt())
            val hitRect = Rect()
            btnClose.getHitRect(hitRect)
            hitRect.inset(-extra, -extra)
            card.touchDelegate = TouchDelegate(hitRect, btnClose)
        }

        popupWrapper.addView(card)
        scrim.addView(popupWrapper, wrapperLp)

        val maxMeasureW = (viewport.screenW - viewport.horizontalMargin * 2).coerceAtLeast((180 * density).toInt())
        val maxMeasureH = (viewport.screenH - viewport.minTopY - viewport.bottomMargin).coerceAtLeast((120 * density).toInt())
        scrim.measure(
            View.MeasureSpec.makeMeasureSpec(maxMeasureW, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(maxMeasureH, View.MeasureSpec.AT_MOST)
        )
        val initW = scrim.measuredWidth.coerceAtLeast((120 * density).toInt())
        val initH = scrim.measuredHeight.coerceAtLeast((44 * density).toInt())
        val (initX, initY) = computeAnchoredWindowPosition(activeSelectionBounds, initW, initH, density)

        params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            initX,
            initY,
            SmartDotAccessibilityService.defaultAppOverlayType(),
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            dimAmount = 0f
            flags = flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND.inv()
            setTitle("SmartDotMiniTranslate")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                layoutInDisplayCutoutMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                } else {
                    WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                fitInsetsTypes = 0
            }
        }

        rootScrim = scrim
        cardContainer = card
        activeLayoutParams = params
        try {
            activeOverlayWindowManager = SmartDotAccessibilityService.addViewOnTopWithFallback(
                fallbackWindowManager = windowManager,
                view = scrim,
                params = params
            )
            ViewCompat.requestApplyInsets(scrim)
            scrim.requestFocus()
        } catch (e: Exception) {
            Log.e(TAG, "Failed adding MiniTextTranslatePopupOverlay", e)
            dismiss()
            onDismiss?.invoke()
            return
        }

        activeJob?.cancel()
        val job = Job(serviceScope.coroutineContext[Job])
        activeJob = job
        val popupScope = CoroutineScope(Dispatchers.Main.immediate + job)

        popupScope.launch {
            val outcome = translateHelperProvider().translateOnlineOrOffline(context, cleanSource)
            if (token != requestToken || rootScrim == null) return@launch
            if (outcome != null && outcome.result.translatedText.isNotBlank()) {
                lastUsedOnlineEngine = outcome.usedOnline
                currentTranslatedText = outcome.result.translatedText
                currentTargetLanguageCode = outcome.result.targetLanguageTag
                resultTextView?.text = outcome.result.translatedText
            } else {
                currentTranslatedText = ""
                resultTextView?.text = "Translation failed. Check internet connection."
            }
            repositionPopupToSelectionBounds(density)
        }
    }

    private fun repositionPopupToSelectionBounds(density: Float) {
        if (hasUserDragged) return
        val scrim = rootScrim ?: return
        val params = activeLayoutParams ?: return
        val vp = resolveSafeViewport(density)
        val maxMeasureW = (vp.screenW - vp.horizontalMargin * 2).coerceAtLeast((180 * density).toInt())
        val maxMeasureH = (vp.screenH - vp.minTopY - vp.bottomMargin).coerceAtLeast((120 * density).toInt())
        scrim.measure(
            View.MeasureSpec.makeMeasureSpec(maxMeasureW, View.MeasureSpec.AT_MOST),
            View.MeasureSpec.makeMeasureSpec(maxMeasureH, View.MeasureSpec.AT_MOST)
        )
        val measuredW = scrim.measuredWidth.coerceAtLeast((120 * density).toInt())
        val measuredH = scrim.measuredHeight.coerceAtLeast((44 * density).toInt())
        val (newX, newY) = computeAnchoredWindowPosition(activeSelectionBounds, measuredW, measuredH, density)
        if (params.x != newX || params.y != newY) {
            params.x = newX
            params.y = newY
            val wm = activeOverlayWindowManager ?: windowManager
            runCatching { wm.updateViewLayout(scrim, params) }
        }
    }

    private data class SafeViewport(
        val screenW: Int,
        val screenH: Int,
        val horizontalMargin: Int,
        val minTopY: Int,
        val bottomMargin: Int
    )

    private fun resolveSafeViewport(density: Float): SafeViewport {
        val dm = context.resources.displayMetrics
        val screenW = dm.widthPixels.coerceAtLeast((300 * density).toInt())
        val screenH = dm.heightPixels.coerceAtLeast((480 * density).toInt())
        var statusTopPx = 0
        var navBottomPx = 0
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                val insets = windowManager.currentWindowMetrics.windowInsets.getInsetsIgnoringVisibility(
                    WindowInsets.Type.statusBars() or
                        WindowInsets.Type.navigationBars() or
                        WindowInsets.Type.displayCutout()
                )
                statusTopPx = insets.top
                navBottomPx = insets.bottom
            }
        }
        if (statusTopPx <= 0) {
            val resId = context.resources.getIdentifier("status_bar_height", "dimen", "android")
            if (resId > 0) {
                statusTopPx = runCatching { context.resources.getDimensionPixelSize(resId) }.getOrDefault(0)
            }
        }
        val horizontalMargin = (12f * density).toInt()
        val minTopY = (statusTopPx + (4f * density).toInt()).coerceAtLeast((12f * density).toInt())
        val bottomMargin = navBottomPx + (12f * density).toInt()
        return SafeViewport(screenW, screenH, horizontalMargin, minTopY, bottomMargin)
    }

    private fun computeAnchoredWindowPosition(
        selectionBounds: Rect?,
        popupW: Int,
        popupH: Int,
        density: Float
    ): Pair<Int, Int> {
        val vp = resolveSafeViewport(density)
        val minX = vp.horizontalMargin
        val maxX = (vp.screenW - popupW - vp.horizontalMargin).coerceAtLeast(minX)
        val minY = vp.minTopY
        val maxY = (vp.screenH - popupH - vp.bottomMargin).coerceAtLeast(minY)

        if (selectionBounds == null) {
            val centerX = ((vp.screenW - popupW) / 2).coerceIn(minX, maxX)
            val centerY = ((vp.screenH - popupH) / 2).coerceIn(minY, maxY)
            return centerX to centerY
        }

        val anchorGap = (8f * density).toInt()
        val targetX = selectionBounds.left.coerceIn(minX, maxX)
        val aboveY = selectionBounds.top - popupH - anchorGap
        val belowY = selectionBounds.bottom + anchorGap
        val targetY = if (selectionBounds.centerY() > vp.screenH / 2) {
            minY.coerceIn(minY, maxY)
        } else {
            when {
                aboveY >= minY -> aboveY.coerceAtMost(maxY)
                belowY <= maxY -> belowY.coerceAtLeast(minY)
                else -> {
                    val spaceAbove = selectionBounds.top - minY
                    val spaceBelow = (vp.screenH - vp.bottomMargin) - selectionBounds.bottom
                    (if (spaceBelow >= spaceAbove) belowY else aboveY).coerceIn(minY, maxY)
                }
            }
        }
        return targetX to targetY
    }

    private fun copyAndSave(text: String, serviceScope: CoroutineScope? = null) {
        val dbText = if (text.length > 20000) text.take(20000) else text
        ClipboardSyncHelper.markCaptured(dbText)
        runCatching {
            clipboardManager.setPrimaryClip(ClipData.newPlainText("Translated text", text))
        }
        val scope = serviceScope ?: CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope.launch(Dispatchers.IO) {
            runCatching {
                SmartDotDatabase.getDatabase(context)
                    .smartDotDao()
                    .insertClip(ClipEntry(text = dbText))
            }
        }
    }

    fun dismiss() {
        requestToken++
        activeJob?.cancel()
        activeJob = null
        val ownerWm = activeOverlayWindowManager ?: windowManager
        rootScrim?.let { view ->
            runCatching { ownerWm.removeView(view) }
        }
        activeOverlayWindowManager = null
        activeLayoutParams = null
        activeSelectionBounds = null
        hasUserDragged = false
        rootScrim = null
        cardContainer = null
        resultTextView = null
        currentTranslatedText = ""
    }

    companion object {
        private const val TAG = "MiniTextTranslate"
    }
}
