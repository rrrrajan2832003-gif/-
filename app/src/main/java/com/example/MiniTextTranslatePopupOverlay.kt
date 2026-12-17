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
    private var activeJob: Job? = null
    private var requestToken: Long = 0L
    private var currentTranslatedText: String = ""
    private var currentTargetLanguageCode: String = "hi"
    private var lastUsedOnlineEngine: Boolean = true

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

    @SuppressLint("ClickableViewAccessibility")
    fun show(
        selectedText: String,
        accentColor: Int,
        serviceScope: CoroutineScope,
        onDismiss: (() -> Unit)? = null
    ) {
        dismiss()
        val cleanSource = selectedText.trim()
        if (cleanSource.isEmpty()) return

        val token = ++requestToken
        currentTargetLanguageCode = ScreenTranslateHelper.resolveTargetLanguage(cleanSource)
        val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
        val screenW = context.resources.displayMetrics.widthPixels.coerceAtLeast((300 * density).toInt())
        val maxCardW = (screenW * 0.86f).toInt().coerceIn((220 * density).toInt(), (340 * density).toInt())

        val scrim = object : FrameLayout(context) {
            override fun dispatchKeyEvent(event: KeyEvent?): Boolean {
                if (event?.keyCode == KeyEvent.KEYCODE_BACK && event.action == KeyEvent.ACTION_UP) {
                    dismiss()
                    onDismiss?.invoke()
                    return true
                }
                return super.dispatchKeyEvent(event)
            }
        }.apply {
            setBackgroundColor(Color.TRANSPARENT)
            isFocusableInTouchMode = true
            setOnClickListener {
                dismiss()
                onDismiss?.invoke()
            }
        }

        val maxTextW = (maxCardW - (96 * density).toInt()).coerceAtLeast((150 * density).toInt())

        val popupWrapper = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            clipChildren = false
            clipToPadding = false
        }

        val wrapperLp = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.WRAP_CONTENT,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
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

        var downRawX = 0f
        var downRawY = 0f
        var startTx = 0f
        var startTy = 0f
        card.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    startTx = popupWrapper.translationX
                    startTy = popupWrapper.translationY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downRawX
                    val dy = ev.rawY - downRawY
                    if (abs(dx) > 4f * density || abs(dy) > 4f * density) {
                        popupWrapper.translationX = startTx + dx
                        popupWrapper.translationY = startTy + dy
                    }
                    true
                }
                else -> false
            }
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            0,
            0,
            SmartDotAccessibilityService.defaultAppOverlayType(),
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            dimAmount = 0f
            flags = flags and WindowManager.LayoutParams.FLAG_DIM_BEHIND.inv()
            setTitle("SmartDotMiniTranslate")
        }

        rootScrim = scrim
        cardContainer = card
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
        }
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
        rootScrim = null
        cardContainer = null
        resultTextView = null
        currentTranslatedText = ""
    }

    companion object {
        private const val TAG = "MiniTextTranslate"
    }
}
