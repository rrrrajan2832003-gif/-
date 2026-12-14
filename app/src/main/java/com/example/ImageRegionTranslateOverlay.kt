package com.example

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.Log
import android.util.TypedValue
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
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Instant, zero-WebView in-place image region translator overlay.
 *
 * Opens immediately upon tapping Translate on a cropped screen cutout (or full-screen fallback):
 * 1. Runs in-memory ML Kit OCR (Devanagari + Latin) on the cropped Bitmap to extract lines + exact boundingBox rects.
 * 2. Translates each line concurrently on Dispatchers.IO via resolveTargetLanguage() (Hindi -> English, English/Other -> Hindi)
 *    using translate.googleapis.com/translate_a/single with instant ML Kit local fallback.
 * 3. Renders translated text pills directly over the cropped image preview at each line's exact boundingBox coordinates,
 *    alongside Copy All, Listen (TTS), and Close (X) controls.
 */
class ImageRegionTranslateOverlay(
    private val context: Context,
    private val windowManager: WindowManager,
    private val clipboardManager: ClipboardManager,
    private val ocrHelperProvider: () -> ScreenOcrHelper,
    private val translateHelperProvider: () -> ScreenTranslateHelper,
    private val customSpeakHandler: ((String) -> Unit)? = null
) {

    private var rootScrim: FrameLayout? = null
    private var cardContainer: LinearLayout? = null
    private var langBadgeView: TextView? = null
    private var statusBannerView: TextView? = null
    private var canvasView: ImageRegionTranslatedCanvasView? = null
    private var ownedBitmap: Bitmap? = null
    private var activeJob: Job? = null
    private var requestToken: Long = 0L
    private var detectedTargetCode: String = "hi"
    private var currentTranslatedNodes: List<ScreenTranslateHelper.TranslatedNode> = emptyList()

    fun isShowing(): Boolean = rootScrim != null

    @VisibleForTesting
    internal fun getOverlayRootView(): View? = rootScrim

    @VisibleForTesting
    internal fun getRenderedTranslatedNodes(): List<ScreenTranslateHelper.TranslatedNode> =
        currentTranslatedNodes.toList()

    @VisibleForTesting
    internal fun getRenderedTranslatedBoxesCount(): Int =
        canvasView?.getRenderedBoxesCount() ?: 0

    @VisibleForTesting
    internal fun getDetectedTargetLanguageCode(): String = detectedTargetCode

    fun getCombinedTranslatedText(): String {
        return currentTranslatedNodes
            .map { it.result.translatedText.trim() }
            .filter { it.isNotEmpty() }
            .joinToString("\n")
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
        val maxCardW = (screenW * 0.92f).toInt().coerceAtLeast((260 * density).toInt())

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
            setBackgroundColor(Color.argb(148, 8, 13, 26))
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
                cornerRadius = 18f * density
                setColor(Color.parseColor("#0F172A"))
                setStroke((1.5f * density).toInt().coerceAtLeast(1), accentColor)
            }
            setPadding(
                (10 * density).toInt(),
                (8 * density).toInt(),
                (10 * density).toInt(),
                (10 * density).toInt()
            )
        }

        val cardLp = FrameLayout.LayoutParams(
            maxCardW,
            FrameLayout.LayoutParams.WRAP_CONTENT,
            Gravity.CENTER
        )

        // Header Bar: Lang badge + Copy All + Listen (TTS) + Close (X)
        val header = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = (8 * density).toInt()
            }
        }

        val badge = TextView(context).apply {
            tag = "region_translate_lang_badge"
            text = context.getString(R.string.screen_translate_translating)
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(accentColor)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12f * density
                setColor(Color.argb(38, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)))
                setStroke((1f * density).toInt().coerceAtLeast(1), Color.argb(90, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)))
            }
            setPadding((10 * density).toInt(), (5 * density).toInt(), (10 * density).toInt(), (5 * density).toInt())
        }
        langBadgeView = badge

        val spacer = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        }

        val btnCopyAll = LinearLayout(context).apply {
            id = R.id.btn_region_translate_copy
            tag = "region_translate_copy_all"
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            isClickable = true
            isFocusable = true
            contentDescription = "Copy all translated text"
            TooltipCompat.setTooltipText(this, "Copy All")
            minimumWidth = (48 * density).toInt()
            minimumHeight = (48 * density).toInt()
            setPadding((10 * density).toInt(), (6 * density).toInt(), (10 * density).toInt(), (6 * density).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12f * density
                setColor(Color.parseColor("#1E293B"))
            }
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                (40 * density).toInt()
            ).apply {
                marginEnd = (6 * density).toInt()
            }

            val icon = ImageView(context).apply {
                setImageResource(R.drawable.ic_ocr_copy)
                setColorFilter(accentColor, PorterDuff.Mode.SRC_IN)
                contentDescription = null
                layoutParams = LinearLayout.LayoutParams((16 * density).toInt(), (16 * density).toInt()).apply {
                    marginEnd = (5 * density).toInt()
                }
            }
            val label = TextView(context).apply {
                text = "Copy"
                textSize = 11.5f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor("#F8FAFC"))
            }
            addView(icon)
            addView(label)
            setOnClickListener {
                copyAllTranslatedText(serviceScope)
            }
        }

        val btnSpeak = ImageButton(context).apply {
            id = R.id.btn_region_translate_speak
            tag = "region_translate_listen"
            setImageResource(R.drawable.ic_toolbar_speak)
            setColorFilter(Color.parseColor("#F8FAFC"), PorterDuff.Mode.SRC_IN)
            scaleType = ImageView.ScaleType.CENTER_INSIDE
            contentDescription = "Listen to translation"
            TooltipCompat.setTooltipText(this, "Listen")
            isClickable = true
            isFocusable = true
            setPadding((10 * density).toInt(), (10 * density).toInt(), (10 * density).toInt(), (10 * density).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#1E293B"))
            }
            layoutParams = LinearLayout.LayoutParams((40 * density).toInt(), (40 * density).toInt()).apply {
                marginEnd = (6 * density).toInt()
            }
            setOnClickListener {
                speakCombinedTranslation()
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
            setPadding((11 * density).toInt(), (11 * density).toInt(), (11 * density).toInt(), (11 * density).toInt())
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#334155"))
            }
            layoutParams = LinearLayout.LayoutParams((40 * density).toInt(), (40 * density).toInt())
            setOnClickListener {
                dismiss()
                onDismiss?.invoke()
            }
        }

        header.addView(badge)
        header.addView(spacer)
        header.addView(btnCopyAll)
        header.addView(btnSpeak)
        header.addView(btnClose)

        val previewFrame = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12f * density
                setColor(Color.parseColor("#020617"))
            }
            clipToOutline = true
        }

        val previewCanvas = ImageRegionTranslatedCanvasView(
            context = context,
            bitmap = bitmapCopy,
            maxCanvasWidthPx = maxCardW - (20 * density).toInt(),
            maxCanvasHeightPx = (screenH * 0.58f).toInt().coerceAtLeast((220 * density).toInt()),
            onLineTapped = { lineText ->
                copyTextAndRecord(lineText)
                Toast.makeText(context, context.getString(R.string.screen_copy_copied), Toast.LENGTH_SHORT).show()
            }
        )
        canvasView = previewCanvas

        val statusBanner = TextView(context).apply {
            tag = "region_translate_status"
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#F8FAFC"))
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12f * density
                setColor(Color.argb(220, 15, 23, 42))
            }
            setPadding((12 * density).toInt(), (6 * density).toInt(), (12 * density).toInt(), (6 * density).toInt())
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            ).apply {
                bottomMargin = (10 * density).toInt()
            }
            visibility = View.GONE
        }
        statusBannerView = statusBanner

        previewFrame.addView(previewCanvas)
        previewFrame.addView(statusBanner)

        card.addView(header)
        card.addView(previewFrame)
        scrim.addView(card, cardLp)

        // Allow dragging the floating card around by its header row
        var dragDownX = 0f
        var dragDownY = 0f
        var startTransX = 0f
        var startTransY = 0f
        header.setOnTouchListener { _, ev ->
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    dragDownX = ev.rawX
                    dragDownY = ev.rawY
                    startTransX = card.translationX
                    startTransY = card.translationY
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - dragDownX
                    val dy = ev.rawY - dragDownY
                    if (abs(dx) > 4f * density || abs(dy) > 4f * density) {
                        card.translationX = startTransX + dx
                        card.translationY = startTransY + dy
                        true
                    } else {
                        false
                    }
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
        cardContainer = card

        try {
            windowManager.addView(scrim, params)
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
            serviceScope = serviceScope
        )
    }

    private fun startOcrAndTranslatePipeline(
        token: Long,
        bitmap: Bitmap?,
        fallbackNodes: List<SmartDotAccessibilityService.ScreenTextNode>,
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
                        ocrHelperProvider().recognizeInMemoryBitmap(
                            bitmap = bitmap,
                            targetScreenWidth = bitmap.width,
                            targetScreenHeight = bitmap.height
                        ).lineNodes
                    }.getOrElse { e ->
                        Log.w(TAG, "Cropped region OCR failed", e)
                        emptyList()
                    }
                } else {
                    emptyList()
                }
                fromOcr.ifEmpty { fallbackNodes }
            }

            if (token != requestToken || rootScrim == null) return@launch

            if (recognizedLines.isEmpty()) {
                langBadgeView?.text = "Region Translate"
                statusBannerView?.apply {
                    text = context.getString(R.string.cutout_no_text)
                    visibility = View.VISIBLE
                }
                return@launch
            }

            val combinedSource = recognizedLines.joinToString("\n") { it.text.trim() }
            detectedTargetCode = ScreenTranslateHelper.resolveTargetLanguage(combinedSource)
            langBadgeView?.text = if (detectedTargetCode == "en") {
                "HI → EN • Translating..."
            } else {
                "Auto → HI • Translating..."
            }

            val helper = translateHelperProvider()
            val finalResults = try {
                helper.translateLinesBatchOnlineOnly(recognizedLines)
            } catch (e: Exception) {
                Log.w(TAG, "In-place batch online translation failed", e)
                emptyList()
            }

            if (token != requestToken || rootScrim == null) return@launch

            if (finalResults.isNotEmpty()) {
                currentTranslatedNodes = finalResults
                canvasView?.setTranslatedNodes(finalResults)
                langBadgeView?.text = if (detectedTargetCode == "en") {
                    "Hindi → English"
                } else {
                    "Auto → Hindi"
                }
                statusBannerView?.visibility = View.GONE
            } else {
                langBadgeView?.text = "Region Translate"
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

    private fun speakCombinedTranslation() {
        val text = getCombinedTranslatedText()
        if (text.isEmpty()) {
            Toast.makeText(context, context.getString(R.string.cutout_no_text), Toast.LENGTH_SHORT).show()
            return
        }
        customSpeakHandler?.let { handler ->
            handler(text)
            return
        }
        SmartDotTtsWarmup.speak(context, text) {
            Toast.makeText(context, "Text-to-Speech unavailable on this device.", Toast.LENGTH_SHORT).show()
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
        cardContainer = null
        langBadgeView = null
        statusBannerView = null
        canvasView = null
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

/**
 * Displays the cropped screen Bitmap and draws translated line text directly on top of
 * each original line's scaled boundingBox with high-contrast background-matched pills.
 */
@SuppressLint("ViewConstructor")
internal class ImageRegionTranslatedCanvasView(
    context: Context,
    private val bitmap: Bitmap?,
    private val maxCanvasWidthPx: Int,
    private val maxCanvasHeightPx: Int,
    private val onLineTapped: (String) -> Unit
) : View(context) {

    data class RenderedBox(
        val translatedText: String,
        val rect: RectF,
        val bgColor: Int,
        val strokeColor: Int,
        val textColor: Int,
        val layout: StaticLayout,
        val textOffsetY: Float
    )

    private val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
    private val bitmapDrawRect = RectF()
    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val pillStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = (1f * density).coerceAtLeast(1f)
    }
    private val baseTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
    }

    private var translatedNodes: List<ScreenTranslateHelper.TranslatedNode> = emptyList()
    private val renderedBoxes = ArrayList<RenderedBox>()

    fun setTranslatedNodes(nodes: List<ScreenTranslateHelper.TranslatedNode>) {
        translatedNodes = nodes
        rebuildRenderedBoxes()
        invalidate()
    }

    fun getRenderedBoxesCount(): Int = renderedBoxes.size

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val availW = MeasureSpec.getSize(widthMeasureSpec).takeIf { it > 0 } ?: maxCanvasWidthPx
        val bmp = bitmap?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }
        if (bmp == null) {
            val fallbackH = (180 * density).toInt().coerceAtMost(maxCanvasHeightPx)
            setMeasuredDimension(availW.coerceAtMost(maxCanvasWidthPx), fallbackH)
            return
        }

        val maxW = availW.coerceAtMost(maxCanvasWidthPx).coerceAtLeast(100)
        val aspect = bmp.width.toFloat() / bmp.height.toFloat()
        var targetW = maxW
        var targetH = (targetW / aspect).roundToInt()
        if (targetH > maxCanvasHeightPx) {
            targetH = maxCanvasHeightPx
            targetW = (targetH * aspect).roundToInt().coerceIn((120 * density).toInt(), maxW)
        }
        val minH = (100 * density).toInt().coerceAtMost(maxCanvasHeightPx)
        setMeasuredDimension(targetW, targetH.coerceAtLeast(minH))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildRenderedBoxes()
    }

    private fun rebuildRenderedBoxes() {
        renderedBoxes.clear()
        val vw = width.toFloat().takeIf { it > 0f } ?: measuredWidth.toFloat().takeIf { it > 0f } ?: maxCanvasWidthPx.toFloat()
        val vh = height.toFloat().takeIf { it > 0f } ?: measuredHeight.toFloat().takeIf { it > 0f } ?: (180f * density)

        val bmp = bitmap?.takeIf { !it.isRecycled && it.width > 0 && it.height > 0 }
        if (bmp != null) {
            val scale = minOf(vw / bmp.width.toFloat(), vh / bmp.height.toFloat())
            val drawW = bmp.width * scale
            val drawH = bmp.height * scale
            val left = (vw - drawW) * 0.5f
            val top = (vh - drawH) * 0.5f
            bitmapDrawRect.set(left, top, left + drawW, top + drawH)
        } else {
            bitmapDrawRect.set(0f, 0f, vw, vh)
        }

        if (translatedNodes.isEmpty()) return

        val srcW = (bmp?.width ?: vw.roundToInt()).toFloat().coerceAtLeast(1f)
        val srcH = (bmp?.height ?: vh.roundToInt()).toFloat().coerceAtLeast(1f)
        val mapScaleX = bitmapDrawRect.width() / srcW
        val mapScaleY = bitmapDrawRect.height() / srcH
        val padX = 3f * density
        val padY = 2f * density

        for (item in translatedNodes) {
            val text = item.result.translatedText.trim()
            if (text.isEmpty()) continue
            val rawBox = item.node.boundsInScreen

            val mappedLeft = (bitmapDrawRect.left + rawBox.left * mapScaleX - padX)
                .coerceIn(bitmapDrawRect.left, (bitmapDrawRect.right - 24f * density).coerceAtLeast(bitmapDrawRect.left))
            val mappedTop = (bitmapDrawRect.top + rawBox.top * mapScaleY - padY)
                .coerceIn(bitmapDrawRect.top, (bitmapDrawRect.bottom - 18f * density).coerceAtLeast(bitmapDrawRect.top))
            val mappedRight = (bitmapDrawRect.left + rawBox.right * mapScaleX + padX)
                .coerceIn(mappedLeft + 24f * density, bitmapDrawRect.right.coerceAtLeast(mappedLeft + 24f * density))
            val mappedBottom = (bitmapDrawRect.top + rawBox.bottom * mapScaleY + padY)
                .coerceIn(mappedTop + 18f * density, bitmapDrawRect.bottom.coerceAtLeast(mappedTop + 18f * density))

            val boxW = (mappedRight - mappedLeft).coerceAtLeast(28f * density)
            val boxH = (mappedBottom - mappedTop).coerceAtLeast(18f * density)

            val (pillBg, pillStroke, txtColor) = sampleRegionPillPalette(bmp, rawBox)
            val paintCopy = TextPaint(baseTextPaint).apply { color = txtColor }
            val innerMaxW = (boxW - padX * 2f).roundToInt().coerceAtLeast((16 * density).toInt())
            val layout = buildFittedStaticLayout(text, paintCopy, innerMaxW, boxH)
            val finalRectH = maxOf(boxH, layout.height + padY * 2f)
            val finalBottom = (mappedTop + finalRectH).coerceAtMost(bitmapDrawRect.bottom)
            val finalRect = RectF(mappedLeft, mappedTop, mappedRight, finalBottom.coerceAtLeast(mappedTop + 18f * density))
            val offsetY = ((finalRect.height() - layout.height) * 0.5f).coerceAtLeast(padY * 0.5f)

            renderedBoxes.add(
                RenderedBox(
                    translatedText = text,
                    rect = finalRect,
                    bgColor = pillBg,
                    strokeColor = pillStroke,
                    textColor = txtColor,
                    layout = layout,
                    textOffsetY = offsetY
                )
            )
        }
    }

    private fun sampleRegionPillPalette(bmp: Bitmap?, box: Rect): Triple<Int, Int, Int> {
        if (bmp == null || bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) {
            return Triple(Color.argb(255, 15, 23, 42), Color.argb(140, 148, 163, 184), Color.parseColor("#F8FAFC"))
        }
        val x0 = box.left.coerceIn(0, bmp.width - 1)
        val x1 = box.right.coerceIn(x0, bmp.width - 1)
        val y0 = box.top.coerceIn(0, bmp.height - 1)
        val y1 = box.bottom.coerceIn(y0, bmp.height - 1)

        val sampleCoords = listOf(
            x0 to y0,
            x1 to y0,
            x0 to y1,
            x1 to y1,
            (x0 + x1) / 2 to y0,
            (x0 + x1) / 2 to y1
        )
        var rSum = 0L
        var gSum = 0L
        var bSum = 0L
        for ((sx, sy) in sampleCoords) {
            val px = bmp.getPixel(sx, sy)
            rSum += Color.red(px)
            gSum += Color.green(px)
            bSum += Color.blue(px)
        }
        val n = sampleCoords.size
        val r = (rSum / n).toInt().coerceIn(0, 255)
        val g = (gSum / n).toInt().coerceIn(0, 255)
        val b = (bSum / n).toInt().coerceIn(0, 255)
        val lum = (0.299 * r + 0.587 * g + 0.114 * b) / 255.0

        return if (lum >= 0.52) {
            val bg = Color.argb(255, maxOf(r, 244), maxOf(g, 246), maxOf(b, 250))
            val stroke = Color.argb(95, 15, 23, 42)
            Triple(bg, stroke, Color.parseColor("#0F172A"))
        } else {
            val bg = Color.argb(255, minOf(r, 22), minOf(g, 28), minOf(b, 42))
            val stroke = Color.argb(110, 248, 250, 252)
            Triple(bg, stroke, Color.parseColor("#F8FAFC"))
        }
    }

    private fun buildFittedStaticLayout(
        text: String,
        paint: TextPaint,
        maxWidthPx: Int,
        maxHeightPx: Float
    ): StaticLayout {
        val minTextSizePx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 8.5f, resources.displayMetrics)
            .coerceAtLeast(10f)
        val maxCapPx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 20f, resources.displayMetrics)
        val startSize = (maxHeightPx * 0.72f).coerceIn(minTextSizePx, maxCapPx)

        var currentSize = startSize
        while (currentSize >= minTextSizePx) {
            paint.textSize = currentSize
            val candidate = StaticLayout.Builder.obtain(text, 0, text.length, paint, maxWidthPx)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setIncludePad(false)
                .setMaxLines(Int.MAX_VALUE)
                .build()
            if (candidate.height <= maxHeightPx + 4f * density) {
                return candidate
            }
            currentSize -= 1.1f * density
        }
        paint.textSize = minTextSizePx
        val approxLines = (maxHeightPx / (minTextSizePx * 1.12f)).toInt().coerceAtLeast(1)
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, maxWidthPx)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(false)
            .setMaxLines(approxLines)
            .setEllipsize(TextUtils.TruncateAt.END)
            .build()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val bmp = bitmap?.takeIf { !it.isRecycled }
        if (bmp != null) {
            canvas.drawBitmap(bmp, null, bitmapDrawRect, bitmapPaint)
        }

        val cornerR = 6f * density
        val innerPadX = 3f * density
        for (box in renderedBoxes) {
            pillPaint.color = box.bgColor
            pillStrokePaint.color = box.strokeColor
            canvas.drawRoundRect(box.rect, cornerR, cornerR, pillPaint)
            canvas.drawRoundRect(box.rect, cornerR, cornerR, pillStrokePaint)

            val save = canvas.save()
            canvas.clipRect(box.rect)
            canvas.translate(box.rect.left + innerPadX, box.rect.top + box.textOffsetY)
            box.layout.draw(canvas)
            canvas.restoreToCount(save)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_UP) {
            val hit = renderedBoxes.firstOrNull { it.rect.contains(event.x, event.y) }
            if (hit != null) {
                onLineTapped(hit.translatedText)
                return true
            }
        }
        return event.actionMasked == MotionEvent.ACTION_DOWN || super.onTouchEvent(event)
    }
}
