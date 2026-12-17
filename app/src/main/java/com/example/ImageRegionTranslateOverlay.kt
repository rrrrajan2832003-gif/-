package com.example

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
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
import android.widget.ScrollView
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
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * Instant, zero-WebView in-place image region translator overlay.
 *
 * Merges OCR text lines inside the cropped image region into complete, natural unbroken sentences,
 * translates the unified full sentence(s) via Online Google Translate (`clients5.google.com`) when
 * internet is active (or Offline ML Kit ONLY when internet is OFF), and displays the complete
 * translated sentence cleanly in a readable scrollable card without clipped mini-boxes.
 */
class ImageRegionTranslateOverlay(
    private val context: Context,
    private val windowManager: WindowManager,
    private val clipboardManager: ClipboardManager,
    private val ocrHelperProvider: () -> ScreenOcrHelper,
    private val translateHelperProvider: () -> ScreenTranslateHelper
) {

    private var rootScrim: FrameLayout? = null
    private var cardContainer: LinearLayout? = null
    private var langBadgeView: TextView? = null
    private var statusBannerView: TextView? = null
    private var resultScrollView: ScrollView? = null
    private var resultTextView: TextView? = null
    private var activeOverlayWindowManager: WindowManager? = null
    private var ownedBitmap: Bitmap? = null
    private var activeJob: Job? = null
    private var requestToken: Long = 0L
    private var detectedTargetCode: String = "hi"
    private var lastUsedOnlineEngine: Boolean = true
    private var currentCombinedText: String = ""
    private var currentTranslatedNodes: List<ScreenTranslateHelper.TranslatedNode> = emptyList()

    fun isShowing(): Boolean = rootScrim != null

    @VisibleForTesting
    internal fun getOverlayRootView(): View? = rootScrim

    @VisibleForTesting
    internal fun getCardContainerView(): View? = cardContainer

    @VisibleForTesting
    internal fun getRenderedTranslatedNodes(): List<ScreenTranslateHelper.TranslatedNode> =
        currentTranslatedNodes.toList()

    @VisibleForTesting
    internal fun getRenderedTranslatedBoxesCount(): Int =
        currentTranslatedNodes.size

    @VisibleForTesting
    internal fun getDetectedTargetLanguageCode(): String = detectedTargetCode

    @VisibleForTesting
    internal fun isUsingOnlineEngine(): Boolean = lastUsedOnlineEngine

    fun getCombinedTranslatedText(): String {
        if (currentCombinedText.isNotBlank()) return currentCombinedText
        return currentTranslatedNodes
            .map { it.result.translatedText.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n\n")
    }

    @SuppressLint("ClickableViewAccessibility")
    fun show(
        croppedBitmap: Bitmap?,
        fallbackNodes: List<SmartDotAccessibilityService.ScreenTextNode> = emptyList(),
        accentColor: Int,
        serviceScope: CoroutineScope,
        onDismiss: (() -> Unit)? = null
    ) {
        dismiss()
        val token = ++requestToken

        val bitmapCopy = croppedBitmap?.takeIf { !it.isRecycled }?.let { bmp ->
            runCatching { bmp.copy(Bitmap.Config.ARGB_8888, false) }.getOrNull()
        }
        ownedBitmap = bitmapCopy

        val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
        val screenW = context.resources.displayMetrics.widthPixels.coerceAtLeast((320 * density).toInt())
        val screenH = context.resources.displayMetrics.heightPixels.coerceAtLeast((480 * density).toInt())
        val maxCardW = (screenW * 0.90f).toInt().coerceAtLeast((260 * density).toInt())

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
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            elevation = 14f * density
            minimumWidth = (240 * density).toInt().coerceAtMost(maxCardW)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 16f * density
                setColor(Color.parseColor("#0F172A"))
                setStroke((1.5f * density).toInt().coerceAtLeast(1), accentColor)
            }
            setPadding(
                (12 * density).toInt(),
                (8 * density).toInt(),
                (12 * density).toInt(),
                (12 * density).toInt()
            )
            layoutParams = LinearLayout.LayoutParams(
                maxCardW,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = (6 * density).toInt()
            }
        }

        val badge = TextView(context).apply {
            tag = "region_translate_lang_badge"
            text = context.getString(R.string.screen_translate_translating)
            visibility = View.GONE
        }
        langBadgeView = badge

        lastUsedOnlineEngine = translateHelperProvider().shouldUseOnlineEngine(context)

        val spacer = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }

        val inlineBtnPx = (30 * density).toInt()
        val btnCopyAll = ImageButton(context).apply {
            id = R.id.btn_region_translate_copy
            tag = "region_translate_copy_all"
            setImageResource(R.drawable.ic_ocr_copy)
            setColorFilter(accentColor, PorterDuff.Mode.SRC_IN)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            contentDescription = "Copy all translated text"
            TooltipCompat.setTooltipText(this, "Copy")
            isClickable = true
            isFocusable = true
            setPadding((7 * density).toInt(), (7 * density).toInt(), (7 * density).toInt(), (7 * density).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#1E293B"))
            }
            layoutParams = LinearLayout.LayoutParams(inlineBtnPx, inlineBtnPx).apply {
                marginEnd = (6 * density).toInt()
            }
            setOnClickListener {
                copyAllTranslatedText(serviceScope)
            }
        }

        val btnClose = ImageButton(context).apply {
            id = R.id.btn_region_translate_close
            tag = "region_translate_close"
            setImageResource(R.drawable.ic_app_close)
            setColorFilter(Color.parseColor("#F8FAFC"), PorterDuff.Mode.SRC_IN)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            contentDescription = "Close region translator"
            TooltipCompat.setTooltipText(this, "Close")
            isClickable = true
            isFocusable = true
            setPadding((8 * density).toInt(), (8 * density).toInt(), (8 * density).toInt(), (8 * density).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#334155"))
            }
            layoutParams = LinearLayout.LayoutParams(inlineBtnPx, inlineBtnPx)
            setOnClickListener {
                dismiss()
                onDismiss?.invoke()
            }
        }

        header.addView(badge)
        header.addView(spacer)
        header.addView(btnCopyAll)
        header.addView(btnClose)
        card.addView(header)

        // Optional clean thumbnail of the cropped region WITHOUT overlapping clipped text boxes
        if (bitmapCopy != null && !bitmapCopy.isRecycled) {
            val previewImage = ImageView(context).apply {
                tag = "region_translate_preview_image"
                setImageBitmap(bitmapCopy)
                scaleType = ImageView.ScaleType.FIT_CENTER
                adjustViewBounds = true
                maxHeight = (screenH * 0.24f).toInt().coerceIn((90 * density).toInt(), (180 * density).toInt())
                contentDescription = "Selected image region"
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 10f * density
                    setColor(Color.parseColor("#1E293B"))
                }
                setPadding((4 * density).toInt(), (4 * density).toInt(), (4 * density).toInt(), (4 * density).toInt())
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = (8 * density).toInt()
                }
            }
            card.addView(previewImage)
        }

        // Scrollable full-width translated text panel: never clips or cuts off words mid-sentence
        val maxScrollH = (screenH * 0.44f).toInt().coerceAtLeast((160 * density).toInt())
        val scrollPanel = object : ScrollView(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val cappedHSpec = MeasureSpec.makeMeasureSpec(maxScrollH, MeasureSpec.AT_MOST)
                super.onMeasure(widthMeasureSpec, cappedHSpec)
            }
        }.apply {
            isVerticalScrollBarEnabled = true
            isFillViewport = false
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12f * density
                setColor(Color.parseColor("#162033"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        }
        resultScrollView = scrollPanel

        val tvResult = TextView(context).apply {
            id = R.id.tv_region_translate_result
            tag = "region_translate_result_text"
            text = context.getString(R.string.screen_translate_translating)
            textSize = 14.5f
            setTextColor(Color.parseColor("#F8FAFC"))
            setLineSpacing(3f * density, 1.18f)
            maxLines = Int.MAX_VALUE
            ellipsize = null
            setPadding(
                (12 * density).toInt(),
                (10 * density).toInt(),
                (12 * density).toInt(),
                (10 * density).toInt()
            )
            setTextIsSelectable(true)
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.WRAP_CONTENT
            )
            setOnClickListener {
                val combined = getCombinedTranslatedText()
                if (combined.isNotEmpty()) {
                    copyTextAndRecord(combined, serviceScope)
                    Toast.makeText(context, context.getString(R.string.screen_copy_copied), Toast.LENGTH_SHORT).show()
                }
            }
        }
        resultTextView = tvResult
        scrollPanel.addView(tvResult)
        card.addView(scrollPanel)

        val statusBanner = TextView(context).apply {
            tag = "region_translate_status"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#F8FAFC"))
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 10f * density
                setColor(Color.parseColor("#1E293B"))
            }
            setPadding((10 * density).toInt(), (6 * density).toInt(), (10 * density).toInt(), (6 * density).toInt())
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                topMargin = (8 * density).toInt()
            }
            visibility = View.GONE
        }
        statusBannerView = statusBanner
        card.addView(statusBanner)

        popupWrapper.addView(card)
        scrim.addView(popupWrapper, wrapperLp)

        var dragDownX = 0f
        var dragDownY = 0f
        var startTransX = 0f
        var startTransY = 0f
        header.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragDownX = ev.rawX
                    dragDownY = ev.rawY
                    startTransX = popupWrapper.translationX
                    startTransY = popupWrapper.translationY
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - dragDownX
                    val dy = ev.rawY - dragDownY
                    if (abs(dx) > 4f * density || abs(dy) > 4f * density) {
                        popupWrapper.translationX = startTransX + dx
                        popupWrapper.translationY = startTransY + dy
                        true
                    } else {
                        false
                    }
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
            setTitle("SmartDotRegionTranslate")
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
            Log.e(TAG, "Failed adding ImageRegionTranslateOverlay", e)
            dismiss()
            onDismiss?.invoke()
            return
        }

        startOcrAndTranslatePipeline(
            token = token,
            bitmap = bitmapCopy,
            fallbackNodes = fallbackNodes,
            density = density,
            serviceScope = serviceScope
        )
    }

    private fun startOcrAndTranslatePipeline(
        token: Long,
        bitmap: Bitmap?,
        fallbackNodes: List<SmartDotAccessibilityService.ScreenTextNode>,
        density: Float,
        serviceScope: CoroutineScope
    ) {
        activeJob?.cancel()
        val job = Job(serviceScope.coroutineContext[Job])
        activeJob = job
        val overlayScope = CoroutineScope(Dispatchers.Main.immediate + job)

        overlayScope.launch {
            val recognizedLines: List<SmartDotAccessibilityService.ScreenTextNode> = withContext(Dispatchers.Default) {
                val fromOcr = if (bitmap != null && !bitmap.isRecycled) {
                    runCatching {
                        val ocr = ocrHelperProvider().recognizeInMemoryBitmap(
                            bitmap = bitmap,
                            targetScreenWidth = bitmap.width,
                            targetScreenHeight = bitmap.height
                        )
                        ocr.lineNodes.ifEmpty { ocr.blockNodes }
                    }.getOrElse { e ->
                        Log.w(TAG, "Cropped region OCR failed", e)
                        emptyList()
                    }
                } else {
                    emptyList()
                }
                val raw = fromOcr.ifEmpty { fallbackNodes }
                ScreenTranslateHelper.mergeNodesIntoCompleteSentences(raw)
            }

            if (token != requestToken || rootScrim == null) return@launch

            if (recognizedLines.isEmpty()) {
                langBadgeView?.text = "Region Translate"
                resultTextView?.text = context.getString(R.string.cutout_no_text)
                statusBannerView?.apply {
                    text = context.getString(R.string.cutout_no_text)
                    visibility = View.VISIBLE
                }
                return@launch
            }

            val combinedSource = recognizedLines.joinToString(" ") { it.text.trim() }
            detectedTargetCode = ScreenTranslateHelper.resolveTargetLanguage(combinedSource)
            langBadgeView?.text = if (detectedTargetCode == "en") {
                "HI → EN • Translating..."
            } else {
                "Auto → HI • Translating..."
            }

            val helper = translateHelperProvider()
            val unifiedResult = try {
                helper.translateUnifiedRegion(context, recognizedLines)
            } catch (e: Exception) {
                Log.w(TAG, "Unified image region translation failed", e)
                null
            }

            if (token != requestToken || rootScrim == null) return@launch

            if (unifiedResult != null && unifiedResult.combinedTranslatedText.isNotBlank()) {
                lastUsedOnlineEngine = unifiedResult.usedOnline
                detectedTargetCode = unifiedResult.targetLanguageTag
                currentTranslatedNodes = unifiedResult.nodes
                currentCombinedText = unifiedResult.combinedTranslatedText
                resultTextView?.text = unifiedResult.combinedTranslatedText
                langBadgeView?.text = if (detectedTargetCode == "en") {
                    "Hindi → English"
                } else {
                    "Auto → Hindi"
                }
                statusBannerView?.visibility = View.GONE
            } else {
                currentCombinedText = ""
                currentTranslatedNodes = emptyList()
                langBadgeView?.text = "Region Translate"
                resultTextView?.text = "Translation failed. Check internet connection."
                statusBannerView?.apply {
                    text = "Translation failed. Check internet connection."
                    visibility = View.VISIBLE
                }
            }
        }
    }

    private fun copyAllTranslatedText(serviceScope: CoroutineScope) {
        val text = getCombinedTranslatedText()
        if (text.isEmpty()) {
            Toast.makeText(context, context.getString(R.string.screen_translate_translating), Toast.LENGTH_SHORT).show()
            return
        }
        copyTextAndRecord(text, serviceScope)
        Toast.makeText(context, context.getString(R.string.screen_copy_copied), Toast.LENGTH_SHORT).show()
    }

    private fun copyTextAndRecord(text: String, serviceScope: CoroutineScope? = null) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val dbText = if (trimmed.length > 20000) trimmed.take(20000) else trimmed
        ClipboardSyncHelper.markCaptured(dbText)
        runCatching {
            clipboardManager.setPrimaryClip(ClipData.newPlainText("Translated Region", trimmed))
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
        langBadgeView = null
        statusBannerView = null
        resultScrollView = null
        resultTextView = null
        currentCombinedText = ""
        currentTranslatedNodes = emptyList()

        ownedBitmap?.let { bmp ->
            runCatching {
                if (!bmp.isRecycled) bmp.recycle()
            }
        }
        ownedBitmap = null
    }

    companion object {
        private const val TAG = "ImageRegionTranslate"
    }
}
