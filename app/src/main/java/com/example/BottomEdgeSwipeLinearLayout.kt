package com.example

import android.content.Context
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import kotlin.math.abs

/**
 * Edge & restore gesture container used by all floating windows and the Floating Shortcuts popup:
 * - Taps and clicks pass cleanly to children (`minClickSlopPx`).
 * - Swipe Up from bottom 24dp handle zone (`dy < -35dp` or fast upward flick) immediately
 *   animates/closes the floating window or popup on the very first swipe without being swallowed
 *   by inner WebView or scroll containers.
 * - Swipe Down from bottom edge toggles maximize-to-full-size above navigation bar.
 * - Dragging/flicking outward from the left/right window edge triggers `onSideEdgeSwipeMinimize`.
 * - Bottom-left corner (`40dp x 40dp`) diagonal swipe up-right (`dx > 60px && dy < -60px`) collapses
 *   the window into the left edge mini-bubble (`onBottomLeftDiagonalShrink`).
 * - When maximized (`isMaximizedProvider() == true`), double-tap on non-input header/chrome restores.
 */
class BottomEdgeSwipeLinearLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : android.widget.LinearLayout(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density.coerceAtLeast(1f)

    var bottomSwipeThresholdPx: Float = 35f * density
    var bottomSwipeUpVelocityPxPerSec: Float = 450f * density
    var bottomVelocityMinTravelPx: Float = 22f * density
    var horizontalRestoreThresholdPx: Float = 90f
    var horizontalMaxVerticalDriftPx: Float = 50f
    var diagonalShrinkThresholdPx: Float = 60f
    var minClickSlopPx: Float = 12f * density
    var bottomEdgeZoneHeightPx: Float = 24f * density
    var bottomLeftCornerZonePx: Float = 40f * density
    var excludedRightCornerPx: Float = 36f * density
    var sideEdgeZoneWidthPx: Float = 18f * density
    var sideEdgeSwipeThresholdPx: Float = 28f * density
    var sideEdgeVelocityPxPerSec: Float = 500f * density

    var onBottomSwipeUpClose: (() -> Unit)? = null
    var onBottomSwipeDownMaximize: (() -> Unit)? = null
    var onBottomLeftDiagonalShrink: (() -> Unit)? = null
    var onSideEdgeSwipeMinimize: ((isLeftEdge: Boolean) -> Unit)? = null
    var isMaximizedProvider: (() -> Boolean)? = null
    var onMaximizedRestoreGesture: (() -> Unit)? = null
    var onBeforeTouchDispatch: ((MotionEvent) -> Unit)? = null
    var onWindowBackKey: (() -> Boolean)? = null

    private var armedBottomBand = false
    private var armedBottomLeftCorner = false
    private var armedLeftEdge = false
    private var armedRightEdge = false
    private var draggingBottomUp = false
    private var handled = false
    private var downRawX = 0f
    private var downRawY = 0f
    private var ignoreDoubleTapForCurrentGesture = false
    private var velocityTracker: VelocityTracker? = null
    private var rawTrackingEvent: MotionEvent? = null

    private val doubleTapDetector = GestureDetector(
        context,
        object : GestureDetector.SimpleOnGestureListener() {
            override fun onDown(e: MotionEvent): Boolean = false

            override fun onDoubleTap(e: MotionEvent): Boolean {
                if (ignoreDoubleTapForCurrentGesture) return false
                if (isMaximizedProvider?.invoke() == true && onMaximizedRestoreGesture != null) {
                    onMaximizedRestoreGesture?.invoke()
                    return true
                }
                return false
            }
        }
    )

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (draggingBottomUp || handled) {
            return true
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        onBeforeTouchDispatch?.invoke(ev)

        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            ignoreDoubleTapForCurrentGesture = isInteractiveInputOrChromeTarget(ev.x, ev.y)
        }
        val dblHandled = if (onMaximizedRestoreGesture != null) {
            doubleTapDetector.onTouchEvent(ev)
        } else {
            false
        }
        if (dblHandled && ev.actionMasked == MotionEvent.ACTION_DOWN) {
            return true
        }

        val hasEdgeOrShrink = onBottomSwipeUpClose != null ||
            onBottomSwipeDownMaximize != null ||
            onBottomLeftDiagonalShrink != null ||
            onSideEdgeSwipeMinimize != null

        if (hasEdgeOrShrink) {
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    val effH = if (height > 0) height else (layoutParams?.height ?: 0)
                    val effW = if (width > 0) width else (layoutParams?.width ?: 0)
                    val inBottomBand = effH > 0 && ev.y >= (effH - bottomEdgeZoneHeightPx)
                    val inResizeCorner = effW > 0 && effH > 0 &&
                        ev.x >= (effW - excludedRightCornerPx) &&
                        ev.y >= (effH - excludedRightCornerPx)
                    val inBottomLeftCorner = effW > 0 && effH > 0 &&
                        ev.x < bottomLeftCornerZonePx &&
                        ev.y > (effH - bottomLeftCornerZonePx)
                    val inLeftEdgeStrip = effW > 0 && ev.x <= sideEdgeZoneWidthPx && !inBottomLeftCorner
                    val inRightEdgeStrip = effW > 0 && ev.x >= (effW - sideEdgeZoneWidthPx) && !inResizeCorner

                    armedBottomBand = (onBottomSwipeUpClose != null || onBottomSwipeDownMaximize != null) &&
                        inBottomBand && !inResizeCorner
                    armedBottomLeftCorner = (onBottomLeftDiagonalShrink != null) && inBottomLeftCorner
                    val allowSideMinimize = onSideEdgeSwipeMinimize != null && isMaximizedProvider?.invoke() != true
                    armedLeftEdge = allowSideMinimize && inLeftEdgeStrip && !ignoreDoubleTapForCurrentGesture
                    armedRightEdge = allowSideMinimize && inRightEdgeStrip && !ignoreDoubleTapForCurrentGesture
                    draggingBottomUp = false
                    handled = false
                    downRawX = ev.rawX
                    downRawY = ev.rawY

                    if (armedBottomBand) {
                        parent?.requestDisallowInterceptTouchEvent(true)
                    }
                    resetVelocityTracker()
                    trackRawMovement(ev)
                }
                MotionEvent.ACTION_MOVE -> {
                    trackRawMovement(ev)
                    if ((armedBottomBand || armedBottomLeftCorner || armedLeftEdge || armedRightEdge) && !handled) {
                        val dy = ev.rawY - downRawY
                        val dx = ev.rawX - downRawX

                        // 1. Bottom-left diagonal shrink to mini edge bubble (dx > 60px, dy < -60px)
                        if (armedBottomLeftCorner &&
                            dx > diagonalShrinkThresholdPx &&
                            dy < -diagonalShrinkThresholdPx
                        ) {
                            handled = true
                            resetVisualFeedback()
                            disarmAll()
                            onBottomLeftDiagonalShrink?.invoke()
                            sendCancelToChildren(ev)
                            return true
                        }

                        // 2. Side-edge outward swipe/flick to minimize into edge bubble
                        if ((armedLeftEdge || armedRightEdge) &&
                            abs(dx) >= minClickSlopPx &&
                            abs(dx) > abs(dy) * 1.25f
                        ) {
                            val swipeOutLeft = armedLeftEdge && dx < -sideEdgeSwipeThresholdPx
                            val swipeOutRight = armedRightEdge && dx > sideEdgeSwipeThresholdPx
                            if (swipeOutLeft || swipeOutRight) {
                                handled = true
                                val isLeft = swipeOutLeft
                                resetVisualFeedback()
                                disarmAll()
                                onSideEdgeSwipeMinimize?.invoke(isLeft)
                                sendCancelToChildren(ev)
                                return true
                            }
                        }

                        // 3. Bottom edge vertical swipe up (close) / down (maximize)
                        val waitingForDiagonal = armedBottomLeftCorner && dx > 20f && dy < 0f
                        if (armedBottomBand && !waitingForDiagonal) {
                            // Provide immediate tactile follow-through & steal from WebView/ScrollView on upward drag
                            if (dy < -minClickSlopPx && abs(dy) >= abs(dx)) {
                                if (!draggingBottomUp) {
                                    draggingBottomUp = true
                                    parent?.requestDisallowInterceptTouchEvent(true)
                                    sendCancelToChildren(ev)
                                }
                                translationY = (dy * 0.65f).coerceIn(-64f * density, 0f)
                                alpha = (1f + dy / (140f * density)).coerceIn(0.65f, 1f)
                            }

                            val crossedThreshold = abs(dy) >= minClickSlopPx &&
                                abs(dy) > bottomSwipeThresholdPx &&
                                abs(dy) > abs(dx) * 1.05f
                            if (crossedThreshold) {
                                handled = true
                                resetVisualFeedback()
                                disarmAll()
                                if (dy < 0f) {
                                    onBottomSwipeUpClose?.invoke()
                                } else {
                                    onBottomSwipeDownMaximize?.invoke()
                                }
                                sendCancelToChildren(ev)
                                return true
                            }
                        }
                        if (draggingBottomUp) {
                            return true
                        }
                    } else if (handled) {
                        return true
                    }
                }
                MotionEvent.ACTION_UP -> {
                    trackRawMovement(ev)
                    val dy = ev.rawY - downRawY
                    val dx = ev.rawX - downRawX
                    var vy = 0f
                    var vx = 0f
                    velocityTracker?.let { vt ->
                        vt.computeCurrentVelocity(1000)
                        vy = vt.yVelocity
                        vx = vt.xVelocity
                    }

                    val quickUpFlick = armedBottomBand &&
                        !handled &&
                        dy < -bottomVelocityMinTravelPx &&
                        vy <= -bottomSwipeUpVelocityPxPerSec &&
                        abs(dy) >= abs(dx)

                    val quickLeftFlick = armedLeftEdge &&
                        !handled &&
                        dx < -minClickSlopPx &&
                        vx <= -sideEdgeVelocityPxPerSec &&
                        abs(dx) > abs(dy) * 1.15f

                    val quickRightFlick = armedRightEdge &&
                        !handled &&
                        dx > minClickSlopPx &&
                        vx >= sideEdgeVelocityPxPerSec &&
                        abs(dx) > abs(dy) * 1.15f

                    val wasHandledOrDragging = handled || draggingBottomUp
                    resetVisualFeedback()
                    disarmAll()

                    if (quickUpFlick) {
                        onBottomSwipeUpClose?.invoke()
                        return true
                    }
                    if (quickLeftFlick || quickRightFlick) {
                        onSideEdgeSwipeMinimize?.invoke(quickLeftFlick)
                        return true
                    }
                    if (wasHandledOrDragging) {
                        return true
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    resetVisualFeedback()
                    disarmAll()
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun trackRawMovement(ev: MotionEvent) {
        val vt = velocityTracker ?: VelocityTracker.obtain().also { velocityTracker = it }
        rawTrackingEvent?.recycle()
        val copy = MotionEvent.obtain(ev)
        copy.setLocation(ev.rawX, ev.rawY)
        vt.addMovement(copy)
        rawTrackingEvent = copy
    }

    private fun resetVelocityTracker() {
        rawTrackingEvent?.recycle()
        rawTrackingEvent = null
        velocityTracker?.recycle()
        velocityTracker = null
    }

    private fun resetVisualFeedback() {
        if (translationY != 0f || alpha != 1f) {
            animate().cancel()
            translationY = 0f
            alpha = 1f
        }
    }

    private fun disarmAll() {
        armedBottomBand = false
        armedBottomLeftCorner = false
        armedLeftEdge = false
        armedRightEdge = false
        draggingBottomUp = false
        handled = false
        resetVelocityTracker()
    }

    override fun onDetachedFromWindow() {
        disarmAll()
        super.onDetachedFromWindow()
    }

    private fun sendCancelToChildren(ev: MotionEvent) {
        val cancelEv = MotionEvent.obtain(ev).apply {
            action = MotionEvent.ACTION_CANCEL
        }
        super.dispatchTouchEvent(cancelEv)
        cancelEv.recycle()
    }

    private fun isInteractiveInputOrChromeTarget(x: Float, y: Float): Boolean {
        return findTargetMatch(this, x, y)
    }

    private fun findTargetMatch(view: View, localX: Float, localY: Float): Boolean {
        if (view.visibility != View.VISIBLE) return false
        if (view is ViewGroup) {
            for (i in view.childCount - 1 downTo 0) {
                val child = view.getChildAt(i)
                if (child.visibility != View.VISIBLE) continue
                val cx = localX - child.left
                val cy = localY - child.top
                if (cx >= 0f && cx < child.width && cy >= 0f && cy < child.height) {
                    if (findTargetMatch(child, cx, cy)) return true
                }
            }
        }
        if (view is EditText) return true
        val tagStr = view.tag as? String ?: return false
        return tagStr.startsWith("fw_btn_")
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val handler = onWindowBackKey
        if (handler != null && event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (event.repeatCount == 0) event.startTracking()
                return true
            }
            if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) {
                if (handler.invoke()) return true
            }
        }
        return super.dispatchKeyEvent(event)
    }
}
