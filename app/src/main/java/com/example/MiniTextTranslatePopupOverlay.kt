package com.example

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.method.ScrollingMovementMethod
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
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
 * Contains ONLY the translated text and 3 small icon buttons (Listen, Copy, Close X) —
 * never opens any WebView or browser page, and never uses ML Kit offline Translation.
 */
class MiniTextTranslatePopupOverlay(
    private val context: Context,
    private val windowManager: WindowManager,
    private val clipboardManager: ClipboardManager,
    private val translateHelperProvider: () -> ScreenTranslateHelper,
    private val customSpeakHandler: ((String) -> Unit)? = null
) {

    private var rootScrim: FrameLayout? = null
    private var resultTextView: TextView? = null
    private var activeJob: Job? = null
    private var requestToken: Long = 0L
    private var currentTranslatedText: String = ""
    private var currentTargetLanguageCode: String = "hi"

    fun isShowing(): Boolean = rootScrim != null

    @VisibleForTesting
    internal fun getOverlayRootView(): View? = rootScrim

    @VisibleForTesting
    internal fun getTranslatedText(): String = currentTranslatedText

    @VisibleForTesting
    internal fun getTargetLanguageCode(): String = currentTargetLanguageCode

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
            setBackgroundColor(Color.argb(64, 8, 13, 26))
            isFocusableInTouchMode = true
            setOnClickListener {
                dismiss()
                onDismiss?.invoke()
            }
        }

        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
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
                (14 * density).toInt(),
                (12 * density).toInt(),
                (12 * density).toInt(),
                (10 * density).toInt()
            )
        }

        val cardLp = FrameLayout.LayoutParams(
            maxCardW,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        )

        val tvTranslated = TextView(context).apply {
            id = R.id.tv_mini_translate_result
            tag = "mini_translate_text"
            text = context.getString(R.string.screen_translate_translating)
            textSize = 14.5f
            setTextColor(Color.parseColor("#F8FAFC"))
            setLineSpacing(2f * density, 1.15f)
            maxLines = 8
            isVerticalScrollBarEnabled = true
            movementMethod = ScrollingMovementMethod()
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = (10 * density).toInt()
            }
        }
        resultTextView = tvTranslated

        // Compact row with strictly 3 small icon buttons: Listen, Copy, Close (X)
        val actionsRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        fun makeActionIconButton(
            viewId: Int,
            tagStr: String,
            iconRes: Int,
            iconTint: Int,
            bgColor: Int,
            desc: String,
            marginEndDp: Int,
            onClick: () -> Unit
        ): ImageButton {
            val sizePx = (38 * density).toInt()
            val padPx = (9 * density).toInt()
            return ImageButton(context).apply {
                id = viewId
                tag = tagStr
                setImageResource(iconRes)
                setColorFilter(iconTint, PorterDuff.Mode.SRC_IN)
                scaleType = ImageView.ScaleType.CENTER_INSIDE
                contentDescription = desc
                TooltipCompat.setTooltipText(this, desc)
                isClickable = true
                isFocusable = true
                minimumWidth = (48 * density).toInt()
                minimumHeight = (48 * density).toInt()
                setPadding(padPx, padPx, padPx, padPx)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(bgColor)
                }
                layoutParams = LinearLayout.LayoutParams(sizePx, sizePx).apply {
                    if (marginEndDp > 0) {
                        marginEnd = (marginEndDp * density).toInt()
                    }
                }
                setOnClickListener { onClick() }
            }
        }

        val btnListen = makeActionIconButton(
            viewId = R.id.btn_mini_translate_listen,
            tagStr = "mini_translate_listen",
            iconRes = R.drawable.ic_toolbar_speak,
            iconTint = Color.parseColor("#F8FAFC"),
            bgColor = Color.parseColor("#1E293B"),
            desc = "Listen",
            marginEndDp = 8
        ) {
            val textToSpeak = currentTranslatedText.trim()
            if (textToSpeak.isNotEmpty()) {
                val custom = customSpeakHandler
                if (custom != null) {
                    custom(textToSpeak)
                } else {
                    SmartDotTtsWarmup.speak(context, textToSpeak) {
                        Toast.makeText(context, "Text-to-Speech unavailable on this device.", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        }

        val btnCopy = makeActionIconButton(
            viewId = R.id.btn_mini_translate_copy,
            tagStr = "mini_translate_copy",
            iconRes = R.drawable.ic_ocr_copy,
            iconTint = accentColor,
            bgColor = Color.parseColor("#1E293B"),
            desc = "Copy",
            marginEndDp = 8
        ) {
            val textToCopy = currentTranslatedText.trim()
            if (textToCopy.isNotEmpty()) {
                copyAndSave(textToCopy, serviceScope)
                Toast.makeText(context, context.getString(R.string.screen_copy_copied), Toast.LENGTH_SHORT).show()
            }
        }

        val btnClose = makeActionIconButton(
            viewId = R.id.btn_mini_translate_close,
            tagStr = "mini_translate_close",
            iconRes = R.drawable.ic_app_close,
            iconTint = Color.parseColor("#F8FAFC"),
            bgColor = Color.parseColor("#334155"),
            desc = "Close",
            marginEndDp = 0
        ) {
            dismiss()
            onDismiss?.invoke()
        }

        actionsRow.addView(btnListen)
        actionsRow.addView(btnCopy)
        actionsRow.addView(btnClose)

        card.addView(tvTranslated)
        card.addView(actionsRow)
        scrim.addView(card, cardLp)

        var downRawX = 0f
        var downRawY = 0f
        var startTx = 0f
        var startTy = 0f
        card.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                    startTx = card.translationX
                    startTy = card.translationY
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downRawX
                    val dy = ev.rawY - downRawY
                    if (abs(dx) > 4f * density || abs(dy) > 4f * density) {
                        card.translationX = startTx + dx
                        card.translationY = startTy + dy
                    }
                    true
                }
                else -> false
            }
        }

        val layoutType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            0,
            0,
            layoutType,
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
        }

        rootScrim = scrim
        try {
            windowManager.addView(scrim, params)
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
            val result = translateHelperProvider().translateOnlineOnly(cleanSource)
            if (token != requestToken || rootScrim == null) return@launch
            if (result != null && result.translatedText.isNotBlank()) {
                currentTranslatedText = result.translatedText
                currentTargetLanguageCode = result.targetLanguageTag
                resultTextView?.text = result.translatedText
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
        SmartDotTtsWarmup.stop()
        rootScrim?.let { view ->
            runCatching { windowManager.removeView(view) }
        }
        rootScrim = null
        resultTextView = null
        currentTranslatedText = ""
    }

    companion object {
        private const val TAG = "MiniTextTranslate"
    }
}
