package com.example

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.PorterDuff
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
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
 * Includes original Minimal White (strict default), Pure White, distinct shiny/3D/glowing
 * icon-changing styles, and dynamic circular icon badge sizing.
 */
object PanelIconStyleHelper {

    const val DEFAULT_STYLE = "Minimal White"
    const val PREF_ICON_CIRCLE_SIZE = "icon_circle_size_dp"
    const val MIN_ICON_CIRCLE_SIZE_DP = 24
    const val MAX_ICON_CIRCLE_SIZE_DP = 46
    const val DEFAULT_ICON_CIRCLE_SIZE_DP = 32

    val ICON_STYLES = listOf(
        "Minimal White",
        "Pure White",
        "Prism 3D Bevel",
        "Chrome Gloss Circle",
        "3D Ceramic Pop",
        "Solar Neon Ring",
        "Neon Glow Icons",
        "Duo-Tone Vibrant",
        "Bold Sharp Outline",
        "Liquid Chrome / Metallic",
        "Soft Pastel Pill"
    )

    val LEGACY_STYLES = listOf(
        "Neo Glow",
        "Liquid Glass",
        "Cyber Outline"
    )

    val ALL_STYLES: List<String> = ICON_STYLES + LEGACY_STYLES

    fun getSelectedStyle(context: Context): String {
        val prefs = context.getSharedPreferences(SelectionToolbarHelper.PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString("icon_pack", DEFAULT_STYLE)
        return if (!raw.isNullOrBlank() && ALL_STYLES.contains(raw)) raw else DEFAULT_STYLE
    }

    fun getIconCircleSizeDp(context: Context): Int {
        val prefs = context.getSharedPreferences(SelectionToolbarHelper.PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getInt(PREF_ICON_CIRCLE_SIZE, DEFAULT_ICON_CIRCLE_SIZE_DP)
            .coerceIn(MIN_ICON_CIRCLE_SIZE_DP, MAX_ICON_CIRCLE_SIZE_DP)
    }

    fun isLightPanelStyle(style: String): Boolean =
        style == "Minimal White" || style == "Pure White" || style == "3D Ceramic Pop"

    fun getDarkAdaptiveColor(accentColor: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(accentColor, hsv)
        hsv[1] = (hsv[1] * 0.85f).coerceIn(0.25f, 0.90f)
        hsv[2] = 0.24f
        return Color.HSVToColor(255, hsv)
    }

    fun getRichLightInkColor(color: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        if (hsv[2] > 0.78f) hsv[2] = 0.62f
        if (hsv[1] < 0.35f) hsv[1] = 0.55f
        return Color.HSVToColor(255, hsv)
    }

    fun getPreviewSwatchColor(style: String, accentColor: Int): Int = when (style) {
        "Minimal White" -> Color.WHITE
        "Pure White" -> Color.parseColor("#E2E8F0")
        "Prism 3D Bevel" -> Color.parseColor("#38BDF8")
        "Chrome Gloss Circle" -> Color.parseColor("#CBD5E1")
        "3D Ceramic Pop" -> Color.parseColor("#F1F5F9")
        "Solar Neon Ring" -> Color.parseColor("#F59E0B")
        "Neon Glow Icons" -> Color.parseColor("#22D3EE")
        "Duo-Tone Vibrant" -> Color.parseColor("#A855F7")
        "Bold Sharp Outline" -> Color.parseColor("#F8FAFC")
        "Liquid Chrome / Metallic" -> Color.parseColor("#93C5FD")
        "Soft Pastel Pill" -> Color.parseColor("#C4B5FD")
        "Liquid Glass" -> Color.parseColor("#E2E8F0")
        else -> accentColor
    }

    fun buildPanelBackground(
        style: String,
        accentColor: Int,
        density: Float,
        cornerRadiusDp: Float = 16f
    ): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            when (style) {
                "Minimal White" -> {
                    setColor(Color.parseColor("#F5FFFFFF"))
                    cornerRadius = cornerRadiusDp.coerceAtLeast(18f) * density
                    setStroke((1.2f * density).toInt().coerceAtLeast(1), Color.parseColor("#CBD5E1"))
                }
                "Pure White" -> {
                    setColor(Color.parseColor("#FFFFFFFF"))
                    cornerRadius = cornerRadiusDp.coerceAtLeast(18f) * density
                    setStroke((1.4f * density).toInt().coerceAtLeast(1), Color.parseColor("#94A3B8"))
                }
                "Prism 3D Bevel" -> {
                    orientation = GradientDrawable.Orientation.TOP_BOTTOM
                    colors = intArrayOf(
                        Color.parseColor("#F51E293B"),
                        Color.parseColor("#F50B1120")
                    )
                    cornerRadius = cornerRadiusDp.coerceAtLeast(16f) * density
                    setStroke((1.8f * density).toInt().coerceAtLeast(1), accentColor)
                }
                "Chrome Gloss Circle" -> {
                    orientation = GradientDrawable.Orientation.TL_BR
                    colors = intArrayOf(
                        Color.parseColor("#F4263244"),
                        Color.parseColor("#F4131A26"),
                        Color.parseColor("#F42C3B52")
                    )
                    cornerRadius = cornerRadiusDp.coerceAtLeast(22f) * density
                    setStroke((1.6f * density).toInt().coerceAtLeast(1), Color.parseColor("#E2E8F0"))
                }
                "3D Ceramic Pop" -> {
                    orientation = GradientDrawable.Orientation.TOP_BOTTOM
                    colors = intArrayOf(
                        Color.parseColor("#F7F8FAFC"),
                        Color.parseColor("#F7E2E8F0")
                    )
                    cornerRadius = cornerRadiusDp.coerceAtLeast(20f) * density
                    setStroke((1.6f * density).toInt().coerceAtLeast(1), Color.parseColor("#94A3B8"))
                }
                "Solar Neon Ring" -> {
                    setColor(Color.parseColor("#F5090D18"))
                    cornerRadius = cornerRadiusDp.coerceAtLeast(20f) * density
                    setStroke((2.2f * density).toInt().coerceAtLeast(1), Color.parseColor("#F59E0B"))
                }
                "Neon Glow Icons" -> {
                    setColor(Color.parseColor("#F5070B18"))
                    cornerRadius = 14f * density
                    setStroke((2.2f * density).toInt().coerceAtLeast(1), Color.parseColor("#22D3EE"))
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
                "Liquid Glass" -> {
                    setColor(Color.parseColor("#CC0E1A2B"))
                    cornerRadius = 26f * density
                    setStroke((1.5f * density).toInt().coerceAtLeast(1), Color.argb(125, 255, 255, 255))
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
        if (isHighlighted && (style == "Minimal White" || style == "Pure White" || style == "3D Ceramic Pop")) {
            return if (isColorLight(accentColor)) Color.parseColor("#0F172A") else Color.WHITE
        }
        return when (style) {
            // Original Minimal White preserves colorful vibrant accent/action icon tints on crisp white tiles
            "Minimal White" -> {
                val chosen = if (defaultTint != Color.WHITE && defaultTint != Color.parseColor("#F8FAFC")) {
                    defaultTint
                } else {
                    accentColor
                }
                getRichLightInkColor(chosen)
            }
            // Renamed Pure White keeps deep monochrome ink across all icons
            "Pure White" -> getDarkAdaptiveColor(accentColor)
            "Prism 3D Bevel" -> Color.WHITE
            "Chrome Gloss Circle" -> Color.parseColor("#F8FAFC")
            "3D Ceramic Pop" -> getDarkAdaptiveColor(accentColor)
            "Solar Neon Ring" -> Color.parseColor("#FDE68A")
            "Neon Glow Icons" -> Color.parseColor("#22D3EE")
            "Duo-Tone Vibrant" -> if (defaultTint == Color.WHITE || defaultTint == Color.parseColor("#F8FAFC")) accentColor else defaultTint
            "Bold Sharp Outline" -> Color.WHITE
            "Liquid Chrome / Metallic" -> Color.parseColor("#E0F2FE")
            "Soft Pastel Pill" -> Color.parseColor("#EDE9FE")
            "Liquid Glass" -> Color.WHITE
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
        cornerRadiusDp: Float = 14f,
        isCircularRing: Boolean = false
    ): Drawable {
        val r = Color.red(accentColor)
        val g = Color.green(accentColor)
        val b = Color.blue(accentColor)

        fun applyBadgeGeometry(gd: GradientDrawable, radiusDp: Float = cornerRadiusDp) {
            if (isCircularRing) {
                gd.shape = GradientDrawable.OVAL
            } else {
                gd.shape = GradientDrawable.RECTANGLE
                gd.cornerRadius = radiusDp * density
            }
        }

        val baseDrawable: Drawable = when (style) {
            "Minimal White" -> GradientDrawable().apply {
                applyBadgeGeometry(this)
                if (isHighlighted) {
                    setColor(accentColor)
                    setStroke((1.1f * density).toInt().coerceAtLeast(1), getDarkAdaptiveColor(accentColor))
                } else {
                    setColor(if (isEmpty) Color.parseColor("#F1F5F9") else Color.argb(28, r, g, b))
                    setStroke((1.0f * density).toInt().coerceAtLeast(1), Color.argb(if (isEmpty) 80 else 120, r, g, b))
                }
            }
            "Pure White" -> GradientDrawable().apply {
                applyBadgeGeometry(this)
                if (isHighlighted) {
                    setColor(accentColor)
                    setStroke((1f * density).toInt().coerceAtLeast(1), getDarkAdaptiveColor(accentColor))
                } else {
                    setColor(if (isEmpty) Color.parseColor("#F1F5F9") else Color.parseColor("#F8FAFC"))
                    setStroke((1.1f * density).toInt().coerceAtLeast(1), if (isEmpty) Color.parseColor("#E2E8F0") else Color.parseColor("#CBD5E1"))
                }
            }
            "Prism 3D Bevel" -> {
                val shadowLayer = GradientDrawable().apply {
                    applyBadgeGeometry(this, 10f)
                    setColor(Color.parseColor("#FF090F1D"))
                    setStroke((1f * density).toInt().coerceAtLeast(1), Color.argb(120, r, g, b))
                }
                val topFace = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(
                        if (isHighlighted) accentColor else Color.argb(215, (r + 45).coerceAtMost(255), (g + 45).coerceAtMost(255), (b + 45).coerceAtMost(255)),
                        if (isEmpty) Color.parseColor("#1E293B") else Color.parseColor("#FF16233B")
                    )
                ).apply {
                    applyBadgeGeometry(this, 10f)
                    setStroke((1.1f * density).toInt().coerceAtLeast(1), Color.argb(180, 255, 255, 255))
                }
                val bottomDepth = (2.5f * density).toInt().coerceAtLeast(2)
                LayerDrawable(arrayOf(shadowLayer, topFace)).apply {
                    setLayerInset(1, 0, 0, 0, bottomDepth)
                }
            }
            "Chrome Gloss Circle" -> {
                val metallicBase = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(
                        Color.parseColor("#FF94A3B8"),
                        Color.parseColor("#FF1E293B"),
                        Color.parseColor("#FF64748B"),
                        Color.parseColor("#FF0F172A")
                    )
                ).apply {
                    shape = if (isCircularRing) GradientDrawable.OVAL else GradientDrawable.RECTANGLE
                    if (!isCircularRing) cornerRadius = 22f * density
                    setStroke((1.5f * density).toInt().coerceAtLeast(1), Color.parseColor("#F1F5F9"))
                }
                val glossSheen = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(
                        Color.argb(if (isHighlighted) 170 else 130, 255, 255, 255),
                        Color.argb(16, 255, 255, 255),
                        Color.TRANSPARENT
                    )
                ).apply {
                    shape = if (isCircularRing) GradientDrawable.OVAL else GradientDrawable.RECTANGLE
                    if (!isCircularRing) cornerRadius = 22f * density
                }
                LayerDrawable(arrayOf(metallicBase, glossSheen)).apply {
                    val pad = (1.5f * density).toInt().coerceAtLeast(1)
                    setLayerInset(1, pad, pad, pad, pad * 2)
                }
            }
            "3D Ceramic Pop" -> {
                val rimShadow = GradientDrawable().apply {
                    applyBadgeGeometry(this, 18f)
                    setColor(Color.parseColor("#94A3B8"))
                }
                val pillowTop = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(
                        if (isHighlighted) accentColor else Color.parseColor("#FFFFFFFF"),
                        if (isEmpty) Color.parseColor("#E2E8F0") else Color.parseColor("#FFE2E8F0")
                    )
                ).apply {
                    applyBadgeGeometry(this, 18f)
                    setStroke((1.2f * density).toInt().coerceAtLeast(1), Color.WHITE)
                }
                LayerDrawable(arrayOf(rimShadow, pillowTop)).apply {
                    setLayerInset(1, 0, 0, 0, (2f * density).toInt().coerceAtLeast(1))
                }
            }
            "Solar Neon Ring" -> {
                val outerHalo = GradientDrawable().apply {
                    shape = if (isCircularRing) GradientDrawable.OVAL else GradientDrawable.RECTANGLE
                    if (!isCircularRing) cornerRadius = (cornerRadiusDp + 2f) * density
                    setColor(Color.argb(if (isHighlighted) 96 else 44, 245, 158, 11))
                    setStroke((1.6f * density).toInt().coerceAtLeast(1), Color.parseColor("#FBBF24"))
                }
                val innerCore = GradientDrawable().apply {
                    shape = if (isCircularRing) GradientDrawable.OVAL else GradientDrawable.RECTANGLE
                    if (!isCircularRing) cornerRadius = cornerRadiusDp * density
                    setColor(Color.parseColor("#F20F172A"))
                    setStroke((1.4f * density).toInt().coerceAtLeast(1), Color.parseColor("#22D3EE"))
                }
                val insetPx = (2f * density).toInt().coerceAtLeast(1)
                LayerDrawable(arrayOf(outerHalo, innerCore)).apply {
                    setLayerInset(1, insetPx, insetPx, insetPx, insetPx)
                }
            }
            "Neon Glow Icons" -> {
                val aura = GradientDrawable().apply {
                    applyBadgeGeometry(this, cornerRadiusDp + 2f)
                    setColor(Color.argb(if (isHighlighted) 90 else 44, 34, 211, 238))
                    setStroke((1.6f * density).toInt().coerceAtLeast(1), Color.argb(130, 168, 85, 247))
                }
                val core = GradientDrawable().apply {
                    applyBadgeGeometry(this, cornerRadiusDp)
                    setColor(Color.parseColor("#EB090F20"))
                    setStroke((1.5f * density).toInt().coerceAtLeast(1), if (isEmpty) Color.parseColor("#334155") else Color.parseColor("#22D3EE"))
                }
                val insetPx = (1.5f * density).toInt().coerceAtLeast(1)
                LayerDrawable(arrayOf(aura, core)).apply {
                    setLayerInset(1, insetPx, insetPx, insetPx, insetPx)
                }
            }
            "Duo-Tone Vibrant" -> GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(
                    if (isHighlighted) accentColor else Color.argb(125, r, g, b),
                    Color.argb(125, 168, 85, 247)
                )
            ).apply {
                applyBadgeGeometry(this)
                setStroke((1.4f * density).toInt().coerceAtLeast(1), if (isEmpty) Color.parseColor("#334155") else accentColor)
            }
            "Bold Sharp Outline" -> GradientDrawable().apply {
                if (isCircularRing) {
                    shape = GradientDrawable.OVAL
                } else {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = 5f * density
                }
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
                    applyBadgeGeometry(this)
                    setStroke((1.5f * density).toInt().coerceAtLeast(1), if (isEmpty) Color.parseColor("#475569") else Color.parseColor("#93C5FD"))
                }
                val rim = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(
                        Color.argb(95, 224, 242, 254),
                        Color.TRANSPARENT
                    )
                ).apply {
                    applyBadgeGeometry(this)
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
                applyBadgeGeometry(this, 22f)
                setStroke((1.3f * density).toInt().coerceAtLeast(1), if (isEmpty) Color.parseColor("#475569") else Color.parseColor("#DDD6FE"))
            }
            "Liquid Glass" -> GradientDrawable().apply {
                applyBadgeGeometry(this, 18f)
                setColor(Color.argb(if (isEmpty) 22 else if (isHighlighted) 120 else 46, 255, 255, 255))
                setStroke((1f * density).toInt().coerceAtLeast(1), Color.argb(if (isEmpty) 50 else 115, 255, 255, 255))
            }
            "Cyber Outline" -> GradientDrawable().apply {
                applyBadgeGeometry(this, 12f)
                setColor(if (isHighlighted) Color.argb(72, r, g, b) else Color.TRANSPARENT)
                setStroke((1.5f * density).toInt().coerceAtLeast(1), if (isEmpty) Color.parseColor("#334155") else accentColor)
            }
            else -> GradientDrawable().apply {
                applyBadgeGeometry(this)
                setColor(if (isHighlighted) accentColor else Color.argb(38, r, g, b))
                setStroke((1.1f * density).toInt().coerceAtLeast(1), Color.argb(85, r, g, b))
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
            SelectionToolbarHelper.ToolbarAction.SAVE_IMAGE -> Color.parseColor("#10B981")
            SelectionToolbarHelper.ToolbarAction.COPY_IMAGE -> Color.parseColor("#0EA5E9")
            SelectionToolbarHelper.ToolbarAction.GOOGLE_AI_MODE -> accentColor
            SelectionToolbarHelper.ToolbarAction.FLOATING_BROWSER -> Color.parseColor("#3B82F6")
            SelectionToolbarHelper.ToolbarAction.CHATGPT -> Color.parseColor("#059669")
            SelectionToolbarHelper.ToolbarAction.FULL_SCREEN_TRANSLATE -> Color.parseColor("#F59E0B")
            SelectionToolbarHelper.ToolbarAction.SEARCH -> Color.parseColor("#6366F1")
            SelectionToolbarHelper.ToolbarAction.SPEAK -> Color.parseColor("#EC4899")
            SelectionToolbarHelper.ToolbarAction.TRANSLATE -> Color.parseColor("#06B6D4")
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
            cornerRadiusDp = 16f,
            isCircularRing = true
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
                cornerRadiusDp = 12f,
                isCircularRing = true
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
