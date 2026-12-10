package com.example

import android.content.Context
import android.util.AttributeSet
import android.view.GestureDetector
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import kotlin.math.abs

/**
 * Edge & restore gesture container used by all floating windows and the Floating Shortcuts popup:
 * - Taps and clicks pass cleanly to children (`minClickSlopPx = 25f`).
 * - Swipe Up from bottom edge (`dy < -60px`) immediately closes/dismisses the floating window or popup.
 * - Swipe Down from bottom edge (`dy > 60px`) toggles maximize-to-full-size above navigation bar.
 * - Bottom-left corner (`40dp x 40dp`) diagonal swipe up-right (`dx > 60px && dy < -60px`) collapses
 *   the window into the left edge mini-bubble (`onBottomLeftDiagonalShrink`).
 * - When maximized (`isMaximizedProvider() == true`):
 *   - Left-to-right horizontal swipe (`dx > 90px && abs(dy) < 50px`) restores previous size.
 *   - Double-tap on title bar / non-input header or center area restores previous size.
 */
class BottomEdgeSwipeLinearLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : android.widget.LinearLayout(context, attrs, defStyleAttr) {

    private val density = resources.displayMetrics.density.coerceAtLeast(1f)

    var bottomSwipeThresholdPx: Float = 60f
    var horizontalRestoreThresholdPx: Float = 90f
    var horizontalMaxVerticalDriftPx: Float = 50f
    var diagonalShrinkThresholdPx: Float = 60f
    var minClickSlopPx: Float = 25f
    var bottomEdgeZoneHeightPx: Float = 16f * density
    var bottomLeftCornerZonePx: Float = 40f * density
    var excludedRightCornerPx: Float = 36f * density

    var onBottomSwipeUpClose: (() -> Unit)? = null
    var onBottomSwipeDownMaximize: (() -> Unit)? = null
    var onBottomLeftDiagonalShrink: (() -> Unit)? = null
    var isMaximizedProvider: (() -> Boolean)? = null
    var onMaximizedRestoreGesture: (() -> Unit)? = null
    var onBeforeTouchDispatch: ((MotionEvent) -> Unit)? = null
    var onWindowBackKey: (() -> Boolean)? = null

    private var armedBottomBand = false
    private var armedBottomLeftCorner = false
    private var handled = false
    private var downRawX = 0f
    private var downRawY = 0f
    private var ignoreDoubleTapForCurrentGesture = false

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
            onBottomLeftDiagonalShrink != null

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

                    armedBottomBand = (onBottomSwipeUpClose != null || onBottomSwipeDownMaximize != null) &&
                        inBottomBand && !inResizeCorner
                    armedBottomLeftCorner = (onBottomLeftDiagonalShrink != null) && inBottomLeftCorner
                    handled = false
                    downRawX = ev.rawX
                    downRawY = ev.rawY
                }
                MotionEvent.ACTION_MOVE -> {
                    if ((armedBottomBand || armedBottomLeftCorner) && !handled) {
                        val dy = ev.rawY - downRawY
                        val dx = ev.rawX - downRawX

                        // 1. Bottom-left diagonal shrink to mini edge bubble (dx > 60px, dy < -60px)
                        if (armedBottomLeftCorner &&
                            dx > diagonalShrinkThresholdPx &&
                            dy < -diagonalShrinkThresholdPx
                        ) {
                            handled = true
                            disarmAll()
                            onBottomLeftDiagonalShrink?.invoke()
                            sendCancelToChildren(ev)
                            return true
                        }

                        // 2. Bottom edge vertical swipe up (close) / down (maximize)
                        // If touch started in the bottom-left corner and user is moving up-right, yield slightly
                        // so a diagonal shrink gesture isn't prematurely treated as a vertical close swipe.
                        val waitingForDiagonal = armedBottomLeftCorner && dx > 20f && dy < 0f
                        if (armedBottomBand &&
                            !waitingForDiagonal &&
                            abs(dy) >= minClickSlopPx &&
                            abs(dy) > bottomSwipeThresholdPx &&
                            abs(dy) > abs(dx) * 1.15f
                        ) {
                            handled = true
                            disarmAll()
                            if (dy < 0f) {
                                onBottomSwipeUpClose?.invoke()
                            } else {
                                onBottomSwipeDownMaximize?.invoke()
                            }
                            sendCancelToChildren(ev)
                            return true
                        }
                    } else if (handled) {
                        return true
                    }
                }
                MotionEvent.ACTION_UP -> {
                    val wasHandled = handled
                    disarmAll()
                    if (wasHandled) {
                        return true
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    disarmAll()
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    private fun disarmAll() {
        armedBottomBand = false
        armedBottomLeftCorner = false
        handled = false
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
