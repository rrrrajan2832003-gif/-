package com.example

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.view.View
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Shared Panel & Icon Style engine applied identically across:
 * 1) Floating Shortcuts Sidebar / Popup Panel ([FloatingService])
 * 2) Screen Text Copy & Selection Toolbar ([InlineTextOverlayController])
 *
 * Includes Minimal White (strict default), 7 distinct icon-focused styles, and 6 legacy styles.
 */
object PanelIconStyleHelper {

    const val DEFAULT_STYLE = "Minimal White"

    val ICON_STYLES = listOf(
        "Minimal White",
        "Glossy Shine Icons",
        "Neon Glow Icons",
        "3D Glass Icons",
        "Duo-Tone Vibrant",
        "Bold Sharp Outline",
        "Liquid Chrome / Metallic",
        "Soft Pastel Pill"
    )

    val LEGACY_STYLES = listOf(
        "Neo Glow",
        "Quick Settings",
        "Liquid Glass",
        "Neon Cyber",
        "Minimal Floating Pill",
        "Cyber Outline"
    )

    val ALL_STYLES: List<String> = ICON_STYLES + LEGACY_STYLES

    fun getSelectedStyle(context: Context): String {
        val prefs = context.getSharedPreferences(SelectionToolbarHelper.PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString("icon_pack", DEFAULT_STYLE)
        return if (!raw.isNullOrBlank() && ALL_STYLES.contains(raw)) raw else DEFAULT_STYLE
    }

    fun isLightPanelStyle(style: String): Boolean = style == "Minimal White"

    fun getDarkAdaptiveColor(accentColor: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(accentColor, hsv)
        // Produce a rich, crisp dark ink matching the accent hue so Minimal White icons stay sharp & readable
        hsv[1] = (hsv[1] * 0.85f).coerceIn(0.25f, 0.90f)
        hsv[2] = 0.24f
        return Color.HSVToColor(255, hsv)
    }

    fun getPreviewSwatchColor(style: String, accentColor: Int): Int = when (style) {
        "Minimal White" -> Color.WHITE
        "Glossy Shine Icons" -> Color.parseColor("#38BDF8")
        "Neon Glow Icons" -> Color.parseColor("#22D3EE")
        "3D Glass Icons" -> Color.parseColor("#E2E8F0")
        "Duo-Tone Vibrant" -> Color.parseColor("#A855F7")
        "Bold Sharp Outline" -> Color.parseColor("#F8FAFC")
        "Liquid Chrome / Metallic" -> Color.parseColor("#93C5FD")
        "Soft Pastel Pill" -> Color.parseColor("#C4B5FD")
        "Quick Settings" -> Color.parseColor("#38BDF8")
        "Liquid Glass" -> Color.parseColor("#E2E8F0")
        "Minimal Floating Pill" -> Color.parseColor("#A5B4FC")
        else -> accentColor
    }

    fun buildPanelBackground(
        style: String,
        accentColor: Int,
        density: Float,
        cornerRadiusDp: Float = 16f
    ): GradientDrawable {
        val r = Color.red(accentColor)
        val g = Color.green(accentColor)
        val b = Color.blue(accentColor)
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            when (style) {
                "Minimal White" -> {
                    setColor(Color.parseColor("#FAFFFFFF"))
                    cornerRadius = cornerRadiusDp.coerceAtLeast(18f) * density
                    setStroke((1.2f * density).toInt().coerceAtLeast(1), Color.parseColor("#CBD5E1"))
                }
                "Glossy Shine Icons" -> {
                    orientation = GradientDrawable.Orientation.TOP_BOTTOM
                    colors = intArrayOf(
                        Color.parseColor("#F21A263D"),
                        Color.parseColor("#F50B111E")
                    )
                    cornerRadius = cornerRadiusDp.coerceAtLeast(18f) * density
                    setStroke((1.4f * density).toInt().coerceAtLeast(1), Color.argb(140, 255, 255, 255))
                }
                "Neon Glow Icons" -> {
                    setColor(Color.parseColor("#F5070B18"))
                    cornerRadius = 14f * density
                    setStroke((2.2f * density).toInt().coerceAtLeast(1), Color.parseColor("#22D3EE"))
                }
                "3D Glass Icons" -> {
                    orientation = GradientDrawable.Orientation.TOP_BOTTOM
                    colors = intArrayOf(
                        Color.parseColor("#DF1F2E46"),
                        Color.parseColor("#D40F172A")
                    )
                    cornerRadius = cornerRadiusDp.coerceAtLeast(20f) * density
                    setStroke((1.6f * density).toInt().coerceAtLeast(1), Color.argb(150, 226, 232, 240))
                }
                "Duo-Tone Vibrant" -> {
                    orientation = GradientDrawable.Orientation.TL_BR
                    colors = intArrayOf(
                        Color.parseColor("#F4131C31"),
                        Color.parseColor("#F41E1336")
                    )
                    cornerRadius = cornerRadiusDp * density
                    setStroke((1.8f * density).toInt().coerceAtLeast(1), accentColor)
                }
                "Bold Sharp Outline" -> {
                    setColor(Color.parseColor("#F5090D16"))
                    cornerRadius = 6f * density
                    setStroke((2.4f * density).toInt().coerceAtLeast(1), Color.parseColor("#F8FAFC"))
                }
                "Liquid Chrome / Metallic" -> {
                    orientation = GradientDrawable.Orientation.TL_BR
                    colors = intArrayOf(
                        Color.parseColor("#F21B2432"),
                        Color.parseColor("#F22A374C"),
                        Color.parseColor("#F2141B26")
                    )
                    cornerRadius = cornerRadiusDp * density
                    setStroke((1.8f * density).toInt().coerceAtLeast(1), Color.parseColor("#93C5FD"))
                }
                "Soft Pastel Pill" -> {
                    setColor(Color.parseColor("#F21E1B3A"))
                    cornerRadius = cornerRadiusDp.coerceAtLeast(24f) * density
                    setStroke((1.5f * density).toInt().coerceAtLeast(1), Color.parseColor("#C4B5FD"))
                }
                "Quick Settings" -> {
                    setColor(Color.parseColor("#EB1C2536"))
                    cornerRadius = 24f * density
                    setStroke((1.2f * density).toInt().coerceAtLeast(1), Color.argb(95, r, g, b))
                }
                "Liquid Glass" -> {
                    setColor(Color.parseColor("#CC0E1A2B"))
                    cornerRadius = 26f * density
                    setStroke((1.5f * density).toInt().coerceAtLeast(1), Color.argb(125, 255, 255, 255))
                }
                "Neon Cyber" -> {
                    setColor(Color.parseColor("#F5070B14"))
                    cornerRadius = 10f * density
                    setStroke((2.5f * density).toInt().coerceAtLeast(1), accentColor)
                }
                "Minimal Floating Pill" -> {
                    setColor(Color.parseColor("#F0121822"))
                    cornerRadius = 28f * density
                    setStroke((1f * density).toInt().coerceAtLeast(1), Color.argb(72, 148, 163, 184))
                }
                "Cyber Outline" -> {
                    setColor(Color.parseColor("#F20F172A"))
                    cornerRadius = 16f * density
                    setStroke((3.5f * density).toInt().coerceAtLeast(1), accentColor)
                }
                else -> {
                    setColor(Color.parseColor("#F20F172A"))
                    cornerRadius = cornerRadiusDp * density
                    setStroke((1.5f * density).toInt().coerceAtLeast(1), accentColor)
                }
            }
        }
    }

    fun resolveIconTint(
        style: String,
        accentColor: Int,
        isEmpty: Boolean = false,
        isHighlighted: Boolean = false,
        defaultTint: Int = Color.WHITE
    ): Int {
        if (isEmpty) return Color.parseColor("#64748B")
        if (isHighlighted && style == "Minimal White") {
            return if (isColorLight(accentColor)) Color.parseColor("#0F172A") else Color.WHITE
        }
        return when (style) {
            "Minimal White" -> getDarkAdaptiveColor(accentColor)
            "Glossy Shine Icons" -> Color.WHITE
            "Neon Glow Icons" -> Color.parseColor("#22D3EE")
            "3D Glass Icons" -> Color.parseColor("#F8FAFC")
            "Duo-Tone Vibrant" -> if (defaultTint == Color.WHITE || defaultTint == Color.parseColor("#F8FAFC")) accentColor else defaultTint
            "Bold Sharp Outline" -> Color.WHITE
            "Liquid Chrome / Metallic" -> Color.parseColor("#E0F2FE")
            "Soft Pastel Pill" -> Color.parseColor("#EDE9FE")
            "Liquid Glass", "Quick Settings" -> Color.WHITE
            else -> if (defaultTint != Color.WHITE) defaultTint else accentColor
        }
    }

    fun resolveTileLabelColor(style: String, isEmpty: Boolean = false): Int {
        if (isEmpty) return Color.parseColor("#64748B")
        return if (isLightPanelStyle(style)) Color.parseColor("#0F172A") else Color.WHITE
    }

    fun buildIconBadgeDrawable(
        style: String,
        accentColor: Int,
        density: Float,
        isEmpty: Boolean = false,
        isHighlighted: Boolean = false,
        cornerRadiusDp: Float = 14f
    ): Drawable {
        val r = Color.red(accentColor)
        val g = Color.green(accentColor)
        val b = Color.blue(accentColor)

        val baseDrawable: Drawable = when (style) {
            "Minimal White" -> GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = cornerRadiusDp * density
                if (isHighlighted) {
                    setColor(accentColor)
                    setStroke((1f * density).toInt().coerceAtLeast(1), getDarkAdaptiveColor(accentColor))
                } else {
                    setColor(if (isEmpty) Color.parseColor("#F1F5F9") else Color.parseColor("#F8FAFC"))
                    setStroke((1.1f * density).toInt().coerceAtLeast(1), if (isEmpty) Color.parseColor("#E2E8F0") else Color.parseColor("#CBD5E1"))
                }
            }
            "Glossy Shine Icons" -> {
                val base = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(
                        if (isHighlighted) accentColor else Color.argb(120, r, g, b),
                        if (isEmpty) Color.parseColor("#1E293B") else Color.parseColor("#E6162238")
                    )
                ).apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = cornerRadiusDp * density
                    setStroke((1.2f * density).toInt().coerceAtLeast(1), Color.argb(150, 255, 255, 255))
                }
                val sheen = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(
                        Color.argb(96, 255, 255, 255),
                        Color.argb(10, 255, 255, 255),
                        Color.TRANSPARENT
                    )
                ).apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = cornerRadiusDp * density
                }
                LayerDrawable(arrayOf(base, sheen))
            }
            "Neon Glow Icons" -> {
                val aura = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = (cornerRadiusDp + 2f) * density
                    setColor(Color.argb(if (isHighlighted) 90 else 44, 34, 211, 238))
                    setStroke((1.6f * density).toInt().coerceAtLeast(1), Color.argb(130, 168, 85, 247))
                }
                val core = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = cornerRadiusDp * density
                    setColor(Color.parseColor("#EB090F20"))
                    setStroke((1.5f * density).toInt().coerceAtLeast(1), if (isEmpty) Color.parseColor("#334155") else Color.parseColor("#22D3EE"))
                }
                val insetPx = (1.5f * density).toInt().coerceAtLeast(1)
                LayerDrawable(arrayOf(aura, core)).apply {
                    setLayerInset(1, insetPx, insetPx, insetPx, insetPx)
                }
            }
            "3D Glass Icons" -> {
                val outer = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(
                        Color.argb(if (isHighlighted) 170 else 92, 226, 232, 240),
                        Color.argb(54, 15, 23, 42)
                    )
                ).apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 18f * density
                    setStroke((1.5f * density).toInt().coerceAtLeast(1), Color.argb(165, 255, 255, 255))
                }
                val innerHighlight = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 16f * density
                    setColor(if (isHighlighted) Color.argb(120, r, g, b) else Color.argb(40, 255, 255, 255))
                    setStroke((1f * density).toInt().coerceAtLeast(1), Color.argb(90, 255, 255, 255))
                }
                val insetPx = (1.5f * density).toInt().coerceAtLeast(1)
                LayerDrawable(arrayOf(outer, innerHighlight)).apply {
                    setLayerInset(1, insetPx, insetPx, insetPx, (2.5f * density).toInt().coerceAtLeast(1))
                }
            }
            "Duo-Tone Vibrant" -> GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    if (isHighlighted) accentColor else Color.argb(110, r, g, b),
                    Color.argb(110, 168, 85, 247)
                )
            ).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = cornerRadiusDp * density
                setStroke((1.4f * density).toInt().coerceAtLeast(1), if (isEmpty) Color.parseColor("#334155") else accentColor)
            }
            "Bold Sharp Outline" -> GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 5f * density
                setColor(if (isHighlighted) Color.argb(220, r, g, b) else Color.parseColor("#EE0B101B"))
                setStroke((2.2f * density).toInt().coerceAtLeast(1), if (isEmpty) Color.parseColor("#475569") else Color.parseColor("#F8FAFC"))
            }
            "Liquid Chrome / Metallic" -> {
                val chrome = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(
                        Color.parseColor("#E61E293B"),
                        Color.parseColor("#E664748B"),
                        Color.parseColor("#E6334155"),
                        Color.parseColor("#E61E293B")
                    )
                ).apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = cornerRadiusDp * density
                    setStroke((1.5f * density).toInt().coerceAtLeast(1), if (isEmpty) Color.parseColor("#475569") else Color.parseColor("#93C5FD"))
                }
                val rim = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(
                        Color.argb(95, 224, 242, 254),
                        Color.TRANSPARENT
                    )
                ).apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = cornerRadiusDp * density
                }
                LayerDrawable(arrayOf(chrome, rim))
            }
            "Soft Pastel Pill" -> GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    if (isHighlighted) Color.argb(170, 165, 180, 252) else Color.parseColor("#CC312E59"),
                    Color.parseColor("#CC3B2E58")
                )
            ).apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 22f * density
                setStroke((1.3f * density).toInt().coerceAtLeast(1), if (isEmpty) Color.parseColor("#475569") else Color.parseColor("#DDD6FE"))
            }
            "Quick Settings" -> GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 14f * density
                setColor(if (isEmpty) Color.parseColor("#241E293B") else Color.argb(if (isHighlighted) 170 else 56, r, g, b))
                setStroke((1f * density).toInt().coerceAtLeast(1), Color.argb(if (isEmpty) 40 else 95, r, g, b))
            }
            "Liquid Glass" -> GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 18f * density
                setColor(Color.argb(if (isEmpty) 22 else if (isHighlighted) 120 else 46, 255, 255, 255))
                setStroke((1f * density).toInt().coerceAtLeast(1), Color.argb(if (isEmpty) 50 else 115, 255, 255, 255))
            }
            "Neon Cyber" -> GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 9f * density
                setColor(if (isHighlighted) Color.argb(90, r, g, b) else Color.parseColor("#D90A101F"))
                setStroke((1.4f * density).toInt().coerceAtLeast(1), if (isEmpty) Color.parseColor("#334155") else accentColor)
            }
            "Minimal Floating Pill" -> GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 24f * density
                setColor(if (isHighlighted) accentColor else Color.argb(if (isEmpty) 36 else 92, 30, 41, 59))
                setStroke((1f * density).toInt().coerceAtLeast(1), Color.argb(if (isEmpty) 35 else 68, 255, 255, 255))
            }
            "Cyber Outline" -> GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = 12f * density
                setColor(if (isHighlighted) Color.argb(72, r, g, b) else Color.TRANSPARENT)
                setStroke((1.5f * density).toInt().coerceAtLeast(1), if (isEmpty) Color.parseColor("#334155") else accentColor)
            }
            else -> GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = cornerRadiusDp * density
                setColor(if (isHighlighted) accentColor else Color.argb(32, r, g, b))
                setStroke((1f * density).toInt().coerceAtLeast(1), Color.argb(72, r, g, b))
            }
        }

        val rippleColor = ColorStateList.valueOf(
            if (isLightPanelStyle(style)) Color.argb(40, 15, 23, 42) else Color.argb(64, 255, 255, 255)
        )
        return RippleDrawable(rippleColor, baseDrawable, null)
    }

    fun styleToolbarIconButton(
        button: ImageButton,
        style: String,
        action: SelectionToolbarHelper.ToolbarAction,
        accentColor: Int,
        density: Float,
        isCopyAction: Boolean
    ) {
        val actionDefaultTint = when (action) {
            SelectionToolbarHelper.ToolbarAction.SAVE_IMAGE -> Color.parseColor("#34D399")
            SelectionToolbarHelper.ToolbarAction.COPY_IMAGE -> Color.parseColor("#38BDF8")
            SelectionToolbarHelper.ToolbarAction.GOOGLE_AI_MODE -> accentColor
            SelectionToolbarHelper.ToolbarAction.FLOATING_BROWSER -> Color.parseColor("#60A5FA")
            SelectionToolbarHelper.ToolbarAction.CHATGPT -> Color.parseColor("#10B981")
            SelectionToolbarHelper.ToolbarAction.FULL_SCREEN_TRANSLATE -> Color.parseColor("#FBBF24")
            else -> Color.parseColor("#F8FAFC")
        }
        val effectiveTint = if (isCopyAction) {
            resolveIconTint(style, accentColor, isEmpty = false, isHighlighted = true, defaultTint = Color.WHITE)
        } else {
            resolveIconTint(style, accentColor, isEmpty = false, isHighlighted = false, defaultTint = actionDefaultTint)
        }
        button.setColorFilter(effectiveTint, PorterDuff.Mode.SRC_IN)
        button.background = buildIconBadgeDrawable(
            style = style,
            accentColor = accentColor,
            density = density,
            isEmpty = false,
            isHighlighted = isCopyAction,
            cornerRadiusDp = 16f
        )
    }

    fun styleInlineOverlayContainers(
        context: Context,
        style: String,
        accentColor: Int,
        density: Float,
        controlsPill: LinearLayout,
        statusPill: TextView,
        wordActionBar: LinearLayout,
        wordTranslateBubble: LinearLayout,
        cutoutBar: LinearLayout,
        langDropdown: LinearLayout,
        btnRescan: ImageButton,
        btnClose: LinearLayout,
        tvWordTranslated: TextView,
        etWordBrowserAiQuestion: EditText,
        etCutoutBrowserAiQuestion: EditText,
        utilityButtons: List<ImageButton>
    ) {
        val isLight = isLightPanelStyle(style)
        val darkInk = getDarkAdaptiveColor(accentColor)
        val primaryTextColor = if (isLight) Color.parseColor("#0F172A") else Color.parseColor("#F8FAFC")
        val hintTextColor = if (isLight) Color.parseColor("#64748B") else Color.parseColor("#94A3B8")

        controlsPill.background = buildPanelBackground(style, accentColor, density, cornerRadiusDp = 24f)
        statusPill.background = buildPanelBackground(style, accentColor, density, cornerRadiusDp = 18f)
        statusPill.setTextColor(primaryTextColor)
        langDropdown.background = buildPanelBackground(style, accentColor, density, cornerRadiusDp = 14f)

        wordActionBar.tag = "word_toolbar_panel_$style"
        wordActionBar.background = buildPanelBackground(style, accentColor, density, cornerRadiusDp = 18f)

        wordTranslateBubble.background = buildPanelBackground(style, accentColor, density, cornerRadiusDp = 16f)
        tvWordTranslated.setTextColor(primaryTextColor)

        cutoutBar.tag = "cutout_toolbar_panel_$style"
        cutoutBar.background = buildPanelBackground(style, accentColor, density, cornerRadiusDp = 18f)

        val inputBg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 10f * density
            if (isLight) {
                setColor(Color.parseColor("#F1F5F9"))
                setStroke((1f * density).toInt().coerceAtLeast(1), Color.parseColor("#CBD5E1"))
            } else {
                setColor(Color.argb(235, 30, 41, 59))
                setStroke((1f * density).toInt().coerceAtLeast(1), Color.argb(120, 100, 116, 139))
            }
        }
        etWordBrowserAiQuestion.background = inputBg
        etWordBrowserAiQuestion.setTextColor(primaryTextColor)
        etWordBrowserAiQuestion.setHintTextColor(hintTextColor)

        val cutoutInputBg = inputBg.constantState?.newDrawable()?.mutate() ?: inputBg
        etCutoutBrowserAiQuestion.background = cutoutInputBg
        etCutoutBrowserAiQuestion.setTextColor(primaryTextColor)
        etCutoutBrowserAiQuestion.setHintTextColor(hintTextColor)

        btnRescan.setColorFilter(if (isLight) darkInk else Color.WHITE, PorterDuff.Mode.SRC_IN)
        for (i in 0 until btnClose.childCount) {
            when (val child = btnClose.getChildAt(i)) {
                is ImageView -> child.setColorFilter(if (isLight) darkInk else Color.WHITE, PorterDuff.Mode.SRC_IN)
                is TextView -> child.setTextColor(primaryTextColor)
            }
        }

        utilityButtons.forEach { btn ->
            btn.setColorFilter(
                resolveIconTint(style, accentColor, isEmpty = false, isHighlighted = false, defaultTint = accentColor),
                PorterDuff.Mode.SRC_IN
            )
            btn.background = buildIconBadgeDrawable(
                style = style,
                accentColor = accentColor,
                density = density,
                isEmpty = false,
                isHighlighted = false,
                cornerRadiusDp = 12f
            )
        }
    }

    private fun isColorLight(color: Int): Boolean {
        val luminance = (0.299 * Color.red(color) +
            0.587 * Color.green(color) +
            0.114 * Color.blue(color)) / 255.0
        return luminance > 0.68
    }
}
