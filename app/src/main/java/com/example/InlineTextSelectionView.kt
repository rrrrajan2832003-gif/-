package com.example

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PointF
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.SystemClock
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.util.AttributeSet
import android.util.TypedValue
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.abs
import kotlin.math.hypot

/**
 * 100% transparent overlay view aligned 1:1 over the live screen with ZERO unselected boxes,
 * ZERO borders, and ZERO strokes.
 *
 * Both COPY and TRANSLATE modes share the exact same sleek thin (4dp) highlighter pen gesture:
 * - Single tap on any word highlights strictly that word (2dp inward-padded RoundRect inside its box,
 *   matching exact bounds or closest word within 12dp) and anchors the action toolbar.
 * - Double-tap anywhere on screen highlights ALL detected screen words in reading order and pops up
 *   the 5+5 Action Toolbar + Question Boxes right away.
 * - Dragging a finger draws a slim 4dp highlighter stroke and selects ONLY words whose inner 50%
 *   core bounding box intersects the finger path, preventing adjacent lines from being grabbed.
 */
class InlineTextSelectionView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    enum class DisplayMode {
        COPY,
        TRANSLATE
    }

    data class MappedCopyNode(
        val node: SmartDotAccessibilityService.ScreenTextNode,
        val rect: RectF
    )

    data class RenderedTranslatedLabel(
        val item: ScreenTranslateHelper.TranslatedNode,
        val rect: RectF,
        val layout: StaticLayout,
        val textOffsetY: Float
    )

    private var mode: DisplayMode = DisplayMode.COPY
    private var rawNodes: List<SmartDotAccessibilityService.ScreenTextNode> = emptyList()
    private var translatedItems: List<ScreenTranslateHelper.TranslatedNode> = emptyList()
    private var accentColor: Int = Color.parseColor("#00E5FF")

    private var selectedWordIds = LinkedHashSet<Int>()
    private val mappedCopyNodes = mutableListOf<MappedCopyNode>()
    private val mappedTranslatedWordNodes = mutableListOf<MappedCopyNode>()
    private val renderedTranslatedLabels = mutableListOf<RenderedTranslatedLabel>()

    private enum class CutoutDragMode {
        NONE,
        MOVE,
        RESIZE_TL,
        RESIZE_TR,
        RESIZE_BL,
        RESIZE_BR
    }

    private var onCopySelectionChanged: ((selectedText: String, anchorRect: RectF?) -> Unit)? = null
    private var onScrollDismissRequested: (() -> Unit)? = null
    private var onCutoutChanged: ((cutoutRect: RectF?) -> Unit)? = null

    private val density = context.resources.displayMetrics.density
    private val tapTouchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat().coerceIn(8f * density, 14f * density)
    private val scrollDismissThresholdPx = 72f * density
    private val pillCornerRadius = 6f * density
    private val highlightCornerRadius = 4f * density
    private val highlightInsetPad = 2f * density
    private val labelPadX = 2.5f * density
    private val labelPadY = 1.5f * density

    // Generous +14dp tap tolerance so small words/lines never drop taps
    private val tapHitPaddingPx = 14f * density
    private val singleTapMaxMovePx = maxOf(tapTouchSlop, 14f * density)

    // Translucent selection fills (alpha ~0.32f) + subtle border + slim 3dp highlighter pen
    private val selectedHighlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val selectedHighlightBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f * density
    }
    private val highlighterStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 3f * density
    }
    private val translatedLabelBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val baseTranslateTextPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
    }

    private val cutoutScrimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(104, 15, 23, 42)
    }
    private val cutoutBorderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2.5f * density
    }
    private val cutoutHandlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private val cutoutHandleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = Color.WHITE
    }

    private val highlighterPath = Path()
    private val strokePoints = ArrayList<PointF>(64)
    private var cutoutRect: RectF? = null
    private var cutoutDragMode: CutoutDragMode = CutoutDragMode.NONE
    private val minCutoutSizePx = 56f * density
    private val cornerHandleHitRadiusPx = 26f * density
    private val handleDotRadiusPx = 7f * density

    private var isHighlighterDragging = false
    private var downX = 0f
    private var downY = 0f
    private var lastTouchX = 0f
    private var lastTouchY = 0f
    private var downHitNodeId: Int? = null
    private var doubleTapTriggeredThisGesture = false
    private var isAwaitingInitialNodes = false
    private var pendingTapOffset: PointF? = null
    private var pendingTapTimeMs: Long = 0L
    var isFullScreenImageSelected: Boolean = false
        private set

    private val gestureDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = true

            override fun onDoubleTap(e: MotionEvent): Boolean {
                return if (mode == DisplayMode.COPY) {
                    if (isAwaitingInitialNodes && mappedCopyNodes.isEmpty()) {
                        bufferPendingTap(e.x, e.y)
                        true
                    } else {
                        val activeBox = cutoutRect
                        if (activeBox != null && !isFullScreenImageSelected && activeBox.contains(e.x, e.y)) {
                            selectAllWordsInsideCutout(activeBox)
                        } else {
                            selectFullScreenCutout()
                        }
                    }
                } else {
                    selectAllScreenWords()
                }
            }
        }
    )

    init {
        setWillNotDraw(false)
        setBackgroundColor(Color.TRANSPARENT)
        isClickable = true
        isFocusable = false
        isFocusableInTouchMode = false
    }

    private fun bufferPendingTap(x: Float, y: Float) {
        pendingTapOffset = PointF(x, y)
        pendingTapTimeMs = SystemClock.uptimeMillis()
    }

    private fun clearPendingTap() {
        pendingTapOffset = null
        pendingTapTimeMs = 0L
    }

    @androidx.annotation.VisibleForTesting
    internal fun getPendingTapOffset(): PointF? = pendingTapOffset?.let { PointF(it.x, it.y) }

    fun markCopyScanComplete() {
        isAwaitingInitialNodes = false
        if (mappedCopyNodes.isEmpty()) {
            clearPendingTap()
        }
    }

    fun configureCopyMode(
        nodes: List<SmartDotAccessibilityService.ScreenTextNode>,
        accentColor: Int,
        onCopySelectionChanged: (selectedText: String, anchorRect: RectF?) -> Unit,
        onScrollDismissRequested: () -> Unit,
        onCutoutChanged: ((cutoutRect: RectF?) -> Unit)? = null,
        awaitingInitialNodes: Boolean = nodes.isEmpty()
    ) {
        this.mode = DisplayMode.COPY
        this.rawNodes = nodes
        this.translatedItems = emptyList()
        this.accentColor = accentColor
        this.selectedWordIds.clear()
        this.cutoutRect = null
        this.isFullScreenImageSelected = false
        this.cutoutDragMode = CutoutDragMode.NONE
        this.strokePoints.clear()
        this.isHighlighterDragging = false
        this.highlighterPath.reset()
        this.isAwaitingInitialNodes = awaitingInitialNodes
        clearPendingTap()
        this.onCopySelectionChanged = onCopySelectionChanged
        this.onScrollDismissRequested = onScrollDismissRequested
        this.onCutoutChanged = onCutoutChanged

        applyAccentPaints(accentColor)
        recomputeAllRects()
        invalidate()
    }

    fun updateCopyNodes(nodes: List<SmartDotAccessibilityService.ScreenTextNode>) {
        this.mode = DisplayMode.COPY
        this.rawNodes = nodes
        this.selectedWordIds.clear()
        this.isAwaitingInitialNodes = false
        recomputeAllRects()

        val bufferedTap = pendingTapOffset
        val bufferedAt = pendingTapTimeMs
        clearPendingTap()
        if (bufferedTap != null &&
            mappedCopyNodes.isNotEmpty() &&
            (SystemClock.uptimeMillis() - bufferedAt) <= PENDING_TAP_TTL_MS
        ) {
            val hitId = findTappedNodeId(bufferedTap.x, bufferedTap.y)
            if (hitId != null) {
                selectedWordIds.add(hitId)
                invalidate()
                emitCurrentSelectionToController()
                return
            }
        }
        invalidate()
    }

    fun configureTranslateMode(
        accentColor: Int,
        onCopySelectionChanged: (selectedText: String, anchorRect: RectF?) -> Unit,
        onScrollDismissRequested: () -> Unit
    ) {
        this.mode = DisplayMode.TRANSLATE
        this.rawNodes = emptyList()
        this.translatedItems = emptyList()
        this.accentColor = accentColor
        this.selectedWordIds.clear()
        this.isHighlighterDragging = false
        this.highlighterPath.reset()
        this.isAwaitingInitialNodes = false
        clearPendingTap()
        this.onCopySelectionChanged = onCopySelectionChanged
        this.onScrollDismissRequested = onScrollDismissRequested

        applyAccentPaints(accentColor)
        recomputeAllRects()
        invalidate()
    }

    private fun applyAccentPaints(color: Int) {
        selectedHighlightPaint.color = Color.argb(
            82, // ~0.32f translucent highlight
            Color.red(color),
            Color.green(color),
            Color.blue(color)
        )
        selectedHighlightBorderPaint.color = Color.argb(
            148,
            Color.red(color),
            Color.green(color),
            Color.blue(color)
        )
        highlighterStrokePaint.color = Color.argb(
            135,
            Color.red(color),
            Color.green(color),
            Color.blue(color)
        )
        cutoutBorderPaint.color = color
        cutoutHandlePaint.color = color
    }

    fun setBulkTranslations(items: List<ScreenTranslateHelper.TranslatedNode>) {
        this.mode = DisplayMode.TRANSLATE
        this.translatedItems = items
        this.selectedWordIds.clear()
        this.isHighlighterDragging = false
        this.highlighterPath.reset()
        recomputeAllRects()
        invalidate()
        onCopySelectionChanged?.invoke("", null)
    }

    private fun activeWordList(): List<MappedCopyNode> =
        if (mode == DisplayMode.COPY) mappedCopyNodes else mappedTranslatedWordNodes

    private fun getSelectedMappedNodesOrdered(): List<MappedCopyNode> {
        if (selectedWordIds.isEmpty()) return emptyList()
        val selected = activeWordList().filter { it.node.id in selectedWordIds }
        if (selected.size <= 1) return selected
        val avgHeight = selected
            .map { it.rect.height().coerceAtLeast(8f) }
            .average()
            .toFloat()
            .coerceAtLeast(12f)
        val rowTolerance = (avgHeight * 0.55f).coerceAtLeast(8f)
        return sortNodesInReadingOrder(selected, rowTolerance)
    }

    fun getSelectedWordNodes(): List<SmartDotAccessibilityService.ScreenTextNode> =
        getSelectedMappedNodesOrdered().map { it.node }

    fun getSelectedCopyNodes(): List<SmartDotAccessibilityService.ScreenTextNode> =
        getSelectedWordNodes()

    fun getSelectedCopyNode(): SmartDotAccessibilityService.ScreenTextNode? =
        getSelectedWordNodes().firstOrNull()

    fun getCombinedSelectedText(): String =
        getSelectedWordNodes().joinToString(" ") { it.text }

    fun getCombinedSelectedCopyText(): String = getCombinedSelectedText()

    fun isHighlighterTrailActive(): Boolean = isHighlighterDragging

    fun getHighlighterStrokeWidthPx(): Float = highlighterStrokePaint.strokeWidth

    fun getMappedRectForCopyNode(nodeId: Int): RectF? =
        activeWordList().firstOrNull { it.node.id == nodeId }?.rect?.let { RectF(it) }

    fun getHighlightDrawRect(nodeId: Int): RectF? =
        getMappedRectForCopyNode(nodeId)?.let { computeExpandedHighlightRect(it) }

    fun getMergedHighlightDrawRects(): List<RectF> =
        computeContinuousHighlightRects(activeWordList(), selectedWordIds)

    fun getRenderedTranslatedLabelsSnapshot(): List<RenderedTranslatedLabel> =
        renderedTranslatedLabels.toList()

    fun getMappedCopyNodesSnapshot(): List<MappedCopyNode> = mappedCopyNodes.toList()

    fun getMappedTranslatedWordNodesSnapshot(): List<MappedCopyNode> = mappedTranslatedWordNodes.toList()

    fun clearSelection() {
        clearPendingTap()
        val hadState = selectedWordIds.isNotEmpty() || isHighlighterDragging || cutoutRect != null
        if (!hadState) return
        selectedWordIds.clear()
        cutoutRect = null
        isFullScreenImageSelected = false
        cutoutDragMode = CutoutDragMode.NONE
        strokePoints.clear()
        isHighlighterDragging = false
        highlighterPath.reset()
        invalidate()
        onCopySelectionChanged?.invoke("", null)
        onCutoutChanged?.invoke(null)
    }

    fun getActiveCutoutRect(): RectF? = cutoutRect?.let { RectF(it) }

    fun clearCutout() {
        if (cutoutRect == null) return
        cutoutRect = null
        isFullScreenImageSelected = false
        cutoutDragMode = CutoutDragMode.NONE
        invalidate()
        onCutoutChanged?.invoke(null)
    }

    fun selectFullScreenCutout(): Boolean {
        if (mode != DisplayMode.COPY) return false
        val viewW = width.toFloat().takeIf { it > minCutoutSizePx }
            ?: context.resources.displayMetrics.widthPixels.toFloat().coerceAtLeast(minCutoutSizePx)
        val viewH = height.toFloat().takeIf { it > minCutoutSizePx }
            ?: context.resources.displayMetrics.heightPixels.toFloat().coerceAtLeast(minCutoutSizePx)
        val fullRect = RectF(0f, 0f, viewW, viewH)
        selectedWordIds.clear()
        isHighlighterDragging = false
        highlighterPath.reset()
        strokePoints.clear()
        cutoutDragMode = CutoutDragMode.NONE
        cutoutRect = fullRect
        isFullScreenImageSelected = true
        doubleTapTriggeredThisGesture = true
        invalidate()
        onCopySelectionChanged?.invoke("", null)
        onCutoutChanged?.invoke(RectF(fullRect))
        return true
    }

    fun selectAllScreenWords(): Boolean {
        val candidates = activeWordList()
        if (candidates.isEmpty()) return false
        if (mode == DisplayMode.COPY && cutoutRect != null) {
            clearCutout()
        }
        val avgHeight = candidates
            .map { it.rect.height().coerceAtLeast(8f) }
            .average()
            .toFloat()
            .coerceAtLeast(12f)
        val rowTolerance = (avgHeight * 0.55f).coerceAtLeast(8f)

        val sorted = sortNodesInReadingOrder(candidates, rowTolerance)
        selectedWordIds.clear()
        for (mapped in sorted) {
            selectedWordIds.add(mapped.node.id)
        }
        isHighlighterDragging = false
        highlighterPath.reset()
        strokePoints.clear()
        doubleTapTriggeredThisGesture = true
        invalidate()
        emitCurrentSelectionToController()
        return true
    }

    private fun sortNodesInReadingOrder(
        nodes: List<MappedCopyNode>,
        rowTolerancePx: Float
    ): List<MappedCopyNode> {
        if (nodes.size <= 1) return nodes
        val byTop = nodes.sortedBy { it.rect.centerY() }
        val rows = ArrayList<MutableList<MappedCopyNode>>()
        for (item in byTop) {
            val cy = item.rect.centerY()
            val targetRow = rows.lastOrNull()?.takeIf { row ->
                abs(row.first().rect.centerY() - cy) <= rowTolerancePx
            }
            if (targetRow != null) {
                targetRow.add(item)
            } else {
                rows.add(mutableListOf(item))
            }
        }
        val ordered = ArrayList<MappedCopyNode>(nodes.size)
        for (row in rows) {
            row.sortBy { it.rect.left }
            ordered.addAll(row)
        }
        return ordered
    }

    fun selectAllWordsInsideCutout(box: RectF = cutoutRect ?: RectF()): Boolean {
        if (mode != DisplayMode.COPY || box.isEmpty) return false
        val matching = mappedCopyNodes.filter { RectF.intersects(box, it.rect) }
        if (matching.isEmpty()) return false

        val avgHeight = matching
            .map { it.rect.height().coerceAtLeast(8f) }
            .average()
            .toFloat()
            .coerceAtLeast(12f)
        val rowTolerance = (avgHeight * 0.55f).coerceAtLeast(8f)
        val sorted = sortNodesInReadingOrder(matching, rowTolerance)

        selectedWordIds.clear()
        for (mapped in sorted) {
            selectedWordIds.add(mapped.node.id)
        }
        cutoutRect = null
        isFullScreenImageSelected = false
        cutoutDragMode = CutoutDragMode.NONE
        isHighlighterDragging = false
        highlighterPath.reset()
        strokePoints.clear()
        doubleTapTriggeredThisGesture = true
        invalidate()
        onCutoutChanged?.invoke(null)
        emitCurrentSelectionToController()
        return true
    }

    fun getWordsInsideCutout(): List<SmartDotAccessibilityService.ScreenTextNode> {
        val box = cutoutRect ?: return emptyList()
        return mappedCopyNodes
            .filter { RectF.intersects(box, it.rect) }
            .map { it.node }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        recomputeAllRects()
        if (selectedWordIds.isNotEmpty() && !isHighlighterDragging) {
            emitCurrentSelectionToController()
        }
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        recomputeAllRects()
        if (changed && selectedWordIds.isNotEmpty() && !isHighlighterDragging) {
            emitCurrentSelectionToController()
        }
    }

    internal fun recomputeAllRects() {
        mappedCopyNodes.clear()
        mappedTranslatedWordNodes.clear()
        renderedTranslatedLabels.clear()

        val loc = IntArray(2)
        getLocationOnScreen(loc)

        if (mode == DisplayMode.COPY) {
            for (node in rawNodes) {
                val local = RectF(
                    node.boundsInScreen.left.toFloat() - loc[0],
                    node.boundsInScreen.top.toFloat() - loc[1],
                    node.boundsInScreen.right.toFloat() - loc[0],
                    node.boundsInScreen.bottom.toFloat() - loc[1]
                )
                mappedCopyNodes.add(MappedCopyNode(node, local))
            }
            return
        }

        if (translatedItems.isEmpty()) return

        val (bgColor, textColor) = resolveAdaptiveLabelColors()
        translatedLabelBgPaint.color = bgColor
        val labelPaint = TextPaint(baseTranslateTextPaint).apply {
            color = textColor
        }

        val innerPadX = 2f * density
        val edgeMarginPx = 8f * density
        val viewW = width.toFloat().takeIf { it > 0f }
            ?: resources.displayMetrics.widthPixels.toFloat().coerceAtLeast(240f * density)
        val viewH = height.toFloat().takeIf { it > 0f }
            ?: resources.displayMetrics.heightPixels.toFloat().coerceAtLeast(320f * density)
        val maxBoxRight = (viewW - edgeMarginPx).coerceAtLeast(edgeMarginPx + 24f * density)
        val maxBoxWidth = (viewW - edgeMarginPx * 2f).coerceAtLeast(24f * density)
        val wordRegex = Regex("[^\\s_]+")
        var nextTranslatedWordId = 0

        val sortedItems = translatedItems.sortedWith { a, b ->
            val cmpY = a.node.boundsInScreen.top.compareTo(b.node.boundsInScreen.top)
            if (cmpY != 0) cmpY else a.node.boundsInScreen.left.compareTo(b.node.boundsInScreen.left)
        }

        for ((itemIdx, item) in sortedItems.withIndex()) {
            val bounds = item.node.boundsInScreen
            val local = RectF(
                bounds.left.toFloat() - loc[0],
                bounds.top.toFloat() - loc[1],
                bounds.right.toFloat() - loc[0],
                bounds.bottom.toFloat() - loc[1]
            )
            local.inset(-labelPadX, -labelPadY)
            // Keep exact original bounding box coordinates while strictly clamping inside screenWidth - 8dp
            val clampedLeft = local.left.coerceIn(edgeMarginPx, (maxBoxRight - 24f * density).coerceAtLeast(edgeMarginPx))
            val clampedRight = local.right.coerceIn(clampedLeft + 24f * density, maxBoxRight)
            local.left = clampedLeft
            local.right = clampedRight

            val availW = (local.width() - innerPadX * 2f).toInt()
                .coerceIn((24 * density).toInt(), (maxBoxWidth - innerPadX * 2f).toInt().coerceAtLeast((24 * density).toInt()))
            val origAvailH = (local.height() - 2f * density).coerceAtLeast(12f * density)

            val layout = buildFittedStaticLayout(item.result.translatedText, labelPaint, availW, origAvailH)
            val neededBoxHeight = layout.height + labelPadY * 2f + 2f * density
            var maxSafeBottom = (viewH - 4f * density).coerceAtLeast(local.top + 12f * density)
            for (nextIdx in (itemIdx + 1) until sortedItems.size) {
                val nb = sortedItems[nextIdx].node.boundsInScreen
                val nextTop = nb.top.toFloat() - loc[1] - labelPadY
                val nextLeft = nb.left.toFloat() - loc[0]
                val nextRight = nb.right.toFloat() - loc[0]
                val overlapsHoriz = nextLeft < local.right - 2f && nextRight > local.left + 2f
                if (overlapsHoriz && nextTop > local.top + 12f) {
                    maxSafeBottom = minOf(maxSafeBottom, nextTop - 1f * density)
                    break
                }
            }
            if (neededBoxHeight > local.height()) {
                local.bottom = (local.top + neededBoxHeight).coerceAtMost(maxSafeBottom)
            }
            val textOffsetY = ((local.height() - layout.height) / 2f).coerceAtLeast(labelPadY)

            val rendered = RenderedTranslatedLabel(
                item = item,
                rect = local,
                layout = layout,
                textOffsetY = textOffsetY
            )
            renderedTranslatedLabels.add(rendered)

            val translatedText = item.result.translatedText
            val originX = local.left + innerPadX
            val originY = local.top + textOffsetY
            val lineCount = layout.lineCount.coerceAtLeast(1)

            for (match in wordRegex.findAll(translatedText)) {
                val word = match.value
                val startIdx = match.range.first
                val endIdx = (match.range.last + 1).coerceAtMost(translatedText.length)
                val lineIdx = layout.getLineForOffset(startIdx).coerceIn(0, lineCount - 1)
                val lineTop = (originY + layout.getLineTop(lineIdx)).coerceIn(local.top, local.bottom - 2f)
                val lineBottom = (originY + layout.getLineBottom(lineIdx)).coerceIn(lineTop + 2f, local.bottom)

                val lineStart = layout.getLineStart(lineIdx).coerceIn(0, translatedText.length)
                val lineEnd = layout.getLineEnd(lineIdx).coerceIn(lineStart, translatedText.length)

                var leftX = originX + layout.getPrimaryHorizontal(startIdx)
                var rightX = if (endIdx <= lineEnd) {
                    originX + layout.getPrimaryHorizontal(endIdx)
                } else {
                    originX + layout.getPrimaryHorizontal(lineEnd)
                }

                // Fallback when Robolectric/headless StaticLayout returns 0f for getPrimaryHorizontal
                val rawSpan = abs(rightX - leftX)
                if (rawSpan < 1f || (startIdx > lineStart && abs(leftX - originX) < 0.5f)) {
                    val lineSlice = translatedText.substring(lineStart, lineEnd)
                    val relStart = (startIdx - lineStart).coerceIn(0, lineSlice.length)
                    val relEnd = (endIdx - lineStart).coerceIn(relStart, lineSlice.length)
                    val prefixText = lineSlice.substring(0, relStart)
                    val wordText = lineSlice.substring(relStart, relEnd)
                    val totalLineW = measureTextCompat(layout.paint, lineSlice).coerceAtLeast(1f)
                    val prefixW = measureTextCompat(layout.paint, prefixText)
                    val wordW = measureTextCompat(layout.paint, wordText).coerceAtLeast(4f)
                    val maxDrawW = (local.width() - innerPadX * 2f).coerceAtLeast(4f)
                    val scale = if (totalLineW > maxDrawW) maxDrawW / totalLineW else 1f
                    leftX = originX + prefixW * scale
                    rightX = leftX + wordW * scale
                }

                val wordLeft = minOf(leftX, rightX).coerceIn(local.left, (local.right - 2f).coerceAtLeast(local.left))
                val wordRight = maxOf(leftX, rightX).coerceIn(wordLeft + 2f, local.right.coerceAtLeast(wordLeft + 2f))
                val wordRectF = RectF(wordLeft, lineTop, wordRight, lineBottom)

                val id = nextTranslatedWordId++
                mappedTranslatedWordNodes.add(
                    MappedCopyNode(
                        node = SmartDotAccessibilityService.ScreenTextNode(
                            id = id,
                            text = word,
                            boundsInScreen = Rect(
                                wordRectF.left.toInt(),
                                wordRectF.top.toInt(),
                                wordRectF.right.toInt(),
                                wordRectF.bottom.toInt()
                            ),
                            hasVisibleText = true
                        ),
                        rect = wordRectF
                    )
                )
            }
        }
    }

    private fun measureTextCompat(paint: TextPaint, text: String): Float {
        if (text.isEmpty()) return 0f
        val measured = paint.measureText(text)
        if (paint.textSize >= 8f && paint.measureText("MMMM") < paint.textSize) {
            return text.length * paint.textSize * 0.54f
        }
        return measured
    }

    private fun computeExpandedHighlightRect(source: RectF): RectF {
        val padY = 1f * density
        return RectF(
            source.left,
            source.top - padY,
            source.right,
            source.bottom + padY
        )
    }

    internal fun computeContinuousHighlightRects(
        mappedNodes: List<MappedCopyNode>,
        selectedIds: Set<Int>
    ): List<RectF> {
        if (selectedIds.isEmpty()) return emptyList()
        val lineTolerance = 12f * density
        val selectedOrdered = mappedNodes
            .filter { it.node.id in selectedIds }
            .sortedWith { a, b ->
                if (abs(a.rect.centerY() - b.rect.centerY()) < lineTolerance) {
                    a.rect.left.compareTo(b.rect.left)
                } else {
                    a.rect.centerY().compareTo(b.rect.centerY())
                }
            }
        return selectedOrdered.map { computeExpandedHighlightRect(it.rect) }
    }

    private fun resolveAdaptiveLabelColors(): Pair<Int, Int> {
        val isDarkMode = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
        return if (isDarkMode) {
            Color.argb(246, 15, 23, 42) to Color.parseColor("#F8FAFC")
        } else {
            Color.argb(246, 250, 251, 252) to Color.parseColor("#0F172A")
        }
    }

    private fun buildFittedStaticLayout(
        text: String,
        paint: TextPaint,
        maxWidthPx: Int,
        maxHeightPx: Float
    ): StaticLayout {
        val minTextSizePx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            7.5f,
            resources.displayMetrics
        ).coerceAtLeast(9f)
        val maxCapPx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            20f,
            resources.displayMetrics
        )
        val maxTextSizePx = (maxHeightPx * 0.78f).coerceIn(minTextSizePx, maxCapPx)

        var currentSize = maxTextSizePx

        while (currentSize >= minTextSizePx) {
            paint.textSize = currentSize
            val candidate = createStaticLayout(text, paint, maxWidthPx, maxLines = Int.MAX_VALUE)
            if (candidate.height <= maxHeightPx + 2f) {
                return candidate
            }
            currentSize -= 0.75f * density.coerceAtLeast(1f)
        }

        paint.textSize = minTextSizePx
        return createStaticLayout(text, paint, maxWidthPx, maxLines = Int.MAX_VALUE)
    }

    private fun createStaticLayout(
        text: String,
        paint: TextPaint,
        maxWidthPx: Int,
        maxLines: Int
    ): StaticLayout {
        val builder = StaticLayout.Builder.obtain(text, 0, text.length, paint, maxWidthPx)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setIncludePad(false)
            .setMaxLines(maxLines)
        if (maxLines != Int.MAX_VALUE) {
            builder.setEllipsize(TextUtils.TruncateAt.END)
        }
        return builder.build()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)

        if (mode == DisplayMode.COPY) {
            val activeBox = cutoutRect
            if (activeBox != null) {
                val vw = width.toFloat().coerceAtLeast(1f)
                val vh = height.toFloat().coerceAtLeast(1f)
                // Darken outer region around the transparent Circle-to-Search cutout window
                canvas.drawRect(0f, 0f, vw, activeBox.top, cutoutScrimPaint)
                canvas.drawRect(0f, activeBox.bottom, vw, vh, cutoutScrimPaint)
                canvas.drawRect(0f, activeBox.top, activeBox.left, activeBox.bottom, cutoutScrimPaint)
                canvas.drawRect(activeBox.right, activeBox.top, vw, activeBox.bottom, cutoutScrimPaint)

                canvas.drawRoundRect(activeBox, 10f * density, 10f * density, cutoutBorderPaint)

                // Corner drag handles
                val corners = listOf(
                    activeBox.left to activeBox.top,
                    activeBox.right to activeBox.top,
                    activeBox.left to activeBox.bottom,
                    activeBox.right to activeBox.bottom
                )
                for ((cx, cy) in corners) {
                    canvas.drawCircle(cx, cy, handleDotRadiusPx, cutoutHandlePaint)
                    canvas.drawCircle(cx, cy, handleDotRadiusPx, cutoutHandleStrokePaint)
                }
                return
            }

            // Translucent rounded highlights with subtle border over selected words
            for (drawRect in computeContinuousHighlightRects(mappedCopyNodes, selectedWordIds)) {
                canvas.drawRoundRect(drawRect, highlightCornerRadius, highlightCornerRadius, selectedHighlightPaint)
                canvas.drawRoundRect(drawRect, highlightCornerRadius, highlightCornerRadius, selectedHighlightBorderPaint)
            }
            if (isHighlighterDragging && !highlighterPath.isEmpty) {
                canvas.drawPath(highlighterPath, highlighterStrokePaint)
            }
            return
        }

        // 1. Draw borderless background-matched translated line pills in place
        for (rendered in renderedTranslatedLabels) {
            canvas.drawRoundRect(rendered.rect, pillCornerRadius, pillCornerRadius, translatedLabelBgPaint)
        }

        // 2. Draw straight axis-aligned highlights under selected translated words
        for (drawRect in computeContinuousHighlightRects(mappedTranslatedWordNodes, selectedWordIds)) {
            canvas.drawRect(drawRect, selectedHighlightPaint)
        }

        // 3. Draw translated text cleanly on top
        val innerPadX = 2f * density
        for (rendered in renderedTranslatedLabels) {
            val saveCount = canvas.save()
            canvas.clipRect(rendered.rect)
            canvas.translate(rendered.rect.left + innerPadX, rendered.rect.top + rendered.textOffsetY)
            rendered.layout.draw(canvas)
            canvas.restoreToCount(saveCount)
        }

        // 4. Draw thin 6dp highlighter stroke while dragging over translated words
        if (isHighlighterDragging && !highlighterPath.isEmpty) {
            canvas.drawPath(highlighterPath, highlighterStrokePaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN) {
            doubleTapTriggeredThisGesture = false
        }
        val doubleTapHandled = gestureDetector.onTouchEvent(event)
        if (doubleTapTriggeredThisGesture) {
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                doubleTapTriggeredThisGesture = false
                cutoutDragMode = CutoutDragMode.NONE
                strokePoints.clear()
                isHighlighterDragging = false
                highlighterPath.reset()
            }
            return true
        }
        if (doubleTapHandled && event.actionMasked != MotionEvent.ACTION_DOWN) {
            return true
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = event.x
                downY = event.y
                lastTouchX = event.x
                lastTouchY = event.y
                strokePoints.clear()
                strokePoints.add(PointF(event.x, event.y))

                val activeBox = cutoutRect
                if (mode == DisplayMode.COPY && activeBox != null) {
                    val hitMode = detectCutoutHitMode(activeBox, event.x, event.y)
                    if (hitMode != CutoutDragMode.NONE) {
                        cutoutDragMode = hitMode
                        return true
                    }
                    // Drag or tap outside cutout clears cutout so user can select again
                    clearCutout()
                }

                downHitNodeId = findTappedNodeId(downX, downY)
                isHighlighterDragging = false
                highlighterPath.reset()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val x = event.x
                val y = event.y

                if (mode == DisplayMode.COPY && cutoutDragMode != CutoutDragMode.NONE && cutoutRect != null) {
                    updateCutoutRectForDrag(x - lastTouchX, y - lastTouchY)
                    lastTouchX = x
                    lastTouchY = y
                    invalidate()
                    cutoutRect?.let { onCutoutChanged?.invoke(RectF(it)) }
                    return true
                }

                strokePoints.add(PointF(x, y))
                if (!isHighlighterDragging) {
                    val moved = hypot(x - downX, y - downY)
                    if (moved >= tapTouchSlop) {
                        isHighlighterDragging = true
                        selectedWordIds.clear()
                        onCopySelectionChanged?.invoke("", null)
                        highlighterPath.moveTo(downX, downY)
                        highlightWordsIntersectingSegment(downX, downY, x, y)
                    }
                }
                if (isHighlighterDragging) {
                    val midX = (lastTouchX + x) * 0.5f
                    val midY = (lastTouchY + y) * 0.5f
                    highlighterPath.quadTo(lastTouchX, lastTouchY, midX, midY)
                    highlightWordsIntersectingSegment(lastTouchX, lastTouchY, x, y)
                    lastTouchX = x
                    lastTouchY = y
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                val dx = event.x - downX
                val dy = event.y - downY

                if (mode == DisplayMode.COPY && cutoutDragMode != CutoutDragMode.NONE) {
                    updateCutoutRectForDrag(event.x - lastTouchX, event.y - lastTouchY)
                    cutoutDragMode = CutoutDragMode.NONE
                    invalidate()
                    cutoutRect?.let { onCutoutChanged?.invoke(RectF(it)) }
                    return true
                }

                if (isHighlighterDragging) {
                    strokePoints.add(PointF(event.x, event.y))
                    highlightWordsIntersectingSegment(lastTouchX, lastTouchY, event.x, event.y)
                    highlighterPath.reset()
                    isHighlighterDragging = false

                    val loopBounds = if (mode == DisplayMode.COPY) {
                        CircleCutoutAndMediaHelper.detectCircleLoopBounds(strokePoints, density)
                    } else {
                        null
                    }
                    strokePoints.clear()

                    if (loopBounds != null) {
                        selectedWordIds.clear()
                        val clamped = clampCutoutToView(loopBounds)
                        cutoutRect = clamped
                        isFullScreenImageSelected = false
                        invalidate()
                        onCopySelectionChanged?.invoke("", null)
                        onCutoutChanged?.invoke(RectF(clamped))
                        return true
                    }

                    invalidate()

                    if (selectedWordIds.isNotEmpty()) {
                        emitCurrentSelectionToController()
                    } else {
                        onCopySelectionChanged?.invoke("", null)
                        if (downHitNodeId == null &&
                            abs(dy) >= scrollDismissThresholdPx &&
                            abs(dy) > abs(dx) * 1.8f
                        ) {
                            onScrollDismissRequested?.invoke()
                        }
                    }
                    return true
                }

                strokePoints.clear()
                val totalMovePx = hypot(dx, dy)
                if (totalMovePx >= singleTapMaxMovePx) {
                    // Moved slightly past single-tap threshold without crossing highlighter drag
                    val hitId = findTappedNodeId(event.x, event.y) ?: downHitNodeId
                    if (hitId != null) {
                        clearPendingTap()
                        toggleTappedNodeSelection(hitId)
                    } else if (mode == DisplayMode.COPY && mappedCopyNodes.isEmpty() && isAwaitingInitialNodes) {
                        bufferPendingTap(event.x, event.y)
                    }
                    return true
                }
                // Single tap -> toggle that specific word without clearing other selected words
                performClick()
                val hitId = findTappedNodeId(event.x, event.y) ?: downHitNodeId
                if (hitId != null) {
                    clearPendingTap()
                    toggleTappedNodeSelection(hitId)
                } else if (mode == DisplayMode.COPY && mappedCopyNodes.isEmpty() && isAwaitingInitialNodes) {
                    bufferPendingTap(event.x, event.y)
                } else if (selectedWordIds.isNotEmpty()) {
                    clearSelection()
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                cutoutDragMode = CutoutDragMode.NONE
                strokePoints.clear()
                if (isHighlighterDragging) {
                    isHighlighterDragging = false
                    highlighterPath.reset()
                    invalidate()
                }
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun toggleTappedNodeSelection(hitId: Int) {
        if (selectedWordIds.contains(hitId)) {
            selectedWordIds.remove(hitId)
        } else {
            selectedWordIds.add(hitId)
        }
        invalidate()
        emitCurrentSelectionToController()
    }

    private fun detectCutoutHitMode(box: RectF, x: Float, y: Float): CutoutDragMode {
        return when {
            hypot(x - box.left, y - box.top) <= cornerHandleHitRadiusPx -> CutoutDragMode.RESIZE_TL
            hypot(x - box.right, y - box.top) <= cornerHandleHitRadiusPx -> CutoutDragMode.RESIZE_TR
            hypot(x - box.left, y - box.bottom) <= cornerHandleHitRadiusPx -> CutoutDragMode.RESIZE_BL
            hypot(x - box.right, y - box.bottom) <= cornerHandleHitRadiusPx -> CutoutDragMode.RESIZE_BR
            box.contains(x, y) -> CutoutDragMode.MOVE
            else -> CutoutDragMode.NONE
        }
    }

    private fun updateCutoutRectForDrag(deltaX: Float, deltaY: Float) {
        val box = cutoutRect ?: return
        val maxW = width.toFloat().takeIf { it > minCutoutSizePx }
            ?: context.resources.displayMetrics.widthPixels.toFloat().coerceAtLeast(minCutoutSizePx)
        val maxH = height.toFloat().takeIf { it > minCutoutSizePx }
            ?: context.resources.displayMetrics.heightPixels.toFloat().coerceAtLeast(minCutoutSizePx)

        when (cutoutDragMode) {
            CutoutDragMode.MOVE -> {
                val w = box.width()
                val h = box.height()
                val newLeft = (box.left + deltaX).coerceIn(0f, (maxW - w).coerceAtLeast(0f))
                val newTop = (box.top + deltaY).coerceIn(0f, (maxH - h).coerceAtLeast(0f))
                box.set(newLeft, newTop, newLeft + w, newTop + h)
            }
            CutoutDragMode.RESIZE_TL -> {
                box.left = (box.left + deltaX).coerceIn(0f, box.right - minCutoutSizePx)
                box.top = (box.top + deltaY).coerceIn(0f, box.bottom - minCutoutSizePx)
            }
            CutoutDragMode.RESIZE_TR -> {
                box.right = (box.right + deltaX).coerceIn(box.left + minCutoutSizePx, maxW)
                box.top = (box.top + deltaY).coerceIn(0f, box.bottom - minCutoutSizePx)
            }
            CutoutDragMode.RESIZE_BL -> {
                box.left = (box.left + deltaX).coerceIn(0f, box.right - minCutoutSizePx)
                box.bottom = (box.bottom + deltaY).coerceIn(box.top + minCutoutSizePx, maxH)
            }
            CutoutDragMode.RESIZE_BR -> {
                box.right = (box.right + deltaX).coerceIn(box.left + minCutoutSizePx, maxW)
                box.bottom = (box.bottom + deltaY).coerceIn(box.top + minCutoutSizePx, maxH)
            }
            CutoutDragMode.NONE -> Unit
        }
    }

    private fun clampCutoutToView(raw: RectF): RectF {
        val maxW = width.toFloat().takeIf { it > minCutoutSizePx }
            ?: context.resources.displayMetrics.widthPixels.toFloat().coerceAtLeast(minCutoutSizePx)
        val maxH = height.toFloat().takeIf { it > minCutoutSizePx }
            ?: context.resources.displayMetrics.heightPixels.toFloat().coerceAtLeast(minCutoutSizePx)

        val left = raw.left.coerceIn(0f, (maxW - minCutoutSizePx).coerceAtLeast(0f))
        val top = raw.top.coerceIn(0f, (maxH - minCutoutSizePx).coerceAtLeast(0f))
        val right = raw.right.coerceIn(left + minCutoutSizePx, maxW)
        val bottom = raw.bottom.coerceIn(top + minCutoutSizePx, maxH)
        return RectF(left, top, right, bottom)
    }

    override fun performClick(): Boolean {
        return super.performClick()
    }

    private fun emitCurrentSelectionToController() {
        val selectedMapped = getSelectedMappedNodesOrdered()
        if (selectedMapped.isEmpty()) {
            onCopySelectionChanged?.invoke("", null)
            return
        }
        val combinedText = selectedMapped.joinToString(" ") { it.node.text }
        val unionRect = RectF(selectedMapped[0].rect)
        for (i in 1 until selectedMapped.size) {
            unionRect.union(selectedMapped[i].rect)
        }
        onCopySelectionChanged?.invoke(combinedText, unionRect)
    }

    private fun highlightWordsIntersectingSegment(x1: Float, y1: Float, x2: Float, y2: Float) {
        val candidates = activeWordList()
        if (candidates.isEmpty()) return

        for (mapped in candidates) {
            val id = mapped.node.id
            if (selectedWordIds.contains(id)) continue
            if (segmentIntersectsRect(x1, y1, x2, y2, mapped.rect, expandPx = 0f)) {
                selectedWordIds.add(id)
            }
        }
    }

    private fun segmentIntersectsRect(
        x1: Float,
        y1: Float,
        x2: Float,
        y2: Float,
        rect: RectF,
        expandPx: Float
    ): Boolean {
        val left = rect.left - expandPx
        val top = rect.top - expandPx
        val right = rect.right + expandPx
        val bottom = rect.bottom + expandPx

        val dx = x2 - x1
        val dy = y2 - y1
        var t0 = 0f
        var t1 = 1f

        val p = floatArrayOf(-dx, dx, -dy, dy)
        val q = floatArrayOf(x1 - left, right - x1, y1 - top, bottom - y1)

        for (i in 0 until 4) {
            if (p[i] == 0f) {
                if (q[i] < 0f) return false
            } else {
                val r = q[i] / p[i]
                if (p[i] < 0f) {
                    if (r > t1) return false
                    if (r > t0) t0 = r
                } else {
                    if (r < t0) return false
                    if (r < t1) t1 = r
                }
            }
        }
        return t0 <= t1
    }

    private fun findTappedNodeId(x: Float, y: Float): Int? {
        val candidates = activeWordList()

        // 1. Exact box hit (pick smallest bounding box if overlapping)
        var bestExactId: Int? = null
        var bestArea = Float.MAX_VALUE
        for (mapped in candidates) {
            val r = mapped.rect
            if (r.contains(x, y)) {
                val area = r.width().coerceAtLeast(1f) * r.height().coerceAtLeast(1f)
                if (area < bestArea) {
                    bestArea = area
                    bestExactId = mapped.node.id
                }
            }
        }
        if (bestExactId != null) return bestExactId

        // 2. Expanded +14dp hit box fallback (pick nearest word box within +14dp tolerance)
        var bestNearId: Int? = null
        var bestDistSq = Float.MAX_VALUE
        for (mapped in candidates) {
            val r = mapped.rect
            if (x >= r.left - tapHitPaddingPx &&
                x <= r.right + tapHitPaddingPx &&
                y >= r.top - tapHitPaddingPx &&
                y <= r.bottom + tapHitPaddingPx
            ) {
                val clampedX = x.coerceIn(r.left, r.right)
                val clampedY = y.coerceIn(r.top, r.bottom)
                val dx = x - clampedX
                val dy = y - clampedY
                val distSq = dx * dx + dy * dy
                if (distSq < bestDistSq) {
                    bestDistSq = distSq
                    bestNearId = mapped.node.id
                }
            }
        }
        return bestNearId
    }

    companion object {
        internal const val PENDING_TAP_TTL_MS = 2500L
    }
}
