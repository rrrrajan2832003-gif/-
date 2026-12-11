package com.example

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.PorterDuff
import android.graphics.Rect
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.content.res.AppCompatResources

/**
 * Shared Panel & Icon Style engine applied identically across:
 * 1) Floating Shortcuts Sidebar / Popup Panel ([FloatingService])
 * 2) Screen Text Copy & Selection Toolbar ([InlineTextOverlayController])
 *
 * Enforces circular icon rings (no outer square/rounded-rect tiles), pure bare
 * neon-glowing icons for "Neo Glow", Android "Quick Settings" circular tiles,
 * distinct metallic/gloss/duo-tone/outline styles, high-contrast Copy icon tinting,
 * and dynamic circular icon sizing.
 */
object PanelIconStyleHelper {

    const val DEFAULT_STYLE = "Quick Settings"
    const val PREF_ICON_CIRCLE_SIZE = "icon_circle_size_dp"
    const val MIN_ICON_CIRCLE_SIZE_DP = 24
    const val MAX_ICON_CIRCLE_SIZE_DP = 46
    const val DEFAULT_ICON_CIRCLE_SIZE_DP = 32

    private val HIGH_CONTRAST_DARK_INK = Color.parseColor("#111827")

    val ICON_STYLES = listOf(
        "Quick Settings",
        "Pure Liquid",
        "Chrome Metallic",
        "Sapphire Gloss",
        "Vibrant Duo-Tone",
        "Neo Glow",
        "Chrome Gloss Circle",
        "Aurora Crystal",
        "Solar Neon Ring",
        "Neon Glow Icons",
        "Duo-Tone Vibrant",
        "Bold Sharp Outline",
        "Liquid Chrome / Metallic",
        "Soft Pastel Pill"
    )

    val LEGACY_STYLES = listOf(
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

    fun isBareIconStyle(style: String): Boolean = style == "Neo Glow"

    fun isRoundedSquareOutlineStyle(style: String): Boolean = style == "Cyber Outline"

    fun isLightPanelStyle(style: String): Boolean = false

    fun getDarkAdaptiveColor(accentColor: Int): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(accentColor, hsv)
        hsv[1] = (hsv[1] * 0.85f).coerceIn(0.25f, 0.90f)
        hsv[2] = 0.24f
        return Color.HSVToColor(255, hsv)
    }

    fun getPreviewSwatchColor(style: String, accentColor: Int): Int = when (style) {
        "Quick Settings" -> Color.parseColor("#38284E")
        "Pure Liquid" -> Color.argb(64, 224, 247, 255)
        "Chrome Metallic" -> Color.parseColor("#E2E8F0")
        "Sapphire Gloss" -> Color.parseColor("#2563EB")
        "Vibrant Duo-Tone" -> Color.parseColor("#EC4899")
        "Neo Glow" -> accentColor
        "Chrome Gloss Circle" -> Color.parseColor("#94A3B8")
        "Aurora Crystal" -> Color.parseColor("#67E8F9")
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
                "Quick Settings" -> {
                    orientation = GradientDrawable.Orientation.TOP_BOTTOM
                    colors = intArrayOf(
                        Color.parseColor("#F538284E"),
                        Color.parseColor("#F52E2240")
                    )
                    cornerRadius = cornerRadiusDp.coerceAtLeast(24f) * density
                    setStroke((1.2f * density).toInt().coerceAtLeast(1), Color.parseColor("#544070"))
                }
                "Pure Liquid" -> {
                    orientation = GradientDrawable.Orientation.TL_BR
                    colors = intArrayOf(
                        Color.argb(36, 255, 255, 255), // ~0.14f crystal refraction highlight
                        Color.argb(20, 232, 248, 255), // ~0.08f water-clear center
                        Color.argb(30, 255, 255, 255)  // ~0.12f lower rim sheen
                    )
                    cornerRadius = cornerRadiusDp.coerceAtLeast(24f) * density
                    setStroke((1.1f * density).toInt().coerceAtLeast(1), Color.argb(90, 255, 255, 255))
                }
                "Chrome Metallic" -> {
                    orientation = GradientDrawable.Orientation.TL_BR
                    colors = intArrayOf(
                        Color.parseColor("#F318202C"),
                        Color.parseColor("#F3263142"),
                        Color.parseColor("#F3151C26")
                    )
                    cornerRadius = cornerRadiusDp.coerceAtLeast(20f) * density
                    setStroke((1.5f * density).toInt().coerceAtLeast(1), Color.parseColor("#CBD5E1"))
                }
                "Sapphire Gloss" -> {
                    orientation = GradientDrawable.Orientation.TOP_BOTTOM
                    colors = intArrayOf(
                        Color.parseColor("#F40D1E42"),
                        Color.parseColor("#F4081229")
                    )
                    cornerRadius = cornerRadiusDp.coerceAtLeast(20f) * density
                    setStroke((1.6f * density).toInt().coerceAtLeast(1), Color.parseColor("#60A5FA"))
                }
                "Vibrant Duo-Tone" -> {
                    orientation = GradientDrawable.Orientation.TL_BR
                    colors = intArrayOf(
                        Color.parseColor("#F4190F2D"),
                        Color.parseColor("#F4111B33")
                    )
                    cornerRadius = cornerRadiusDp.coerceAtLeast(20f) * density
                    setStroke((1.6f * density).toInt().coerceAtLeast(1), Color.parseColor("#EC4899"))
                }
                "Neo Glow" -> {
                    setColor(Color.parseColor("#F0080C18"))
                    cornerRadius = cornerRadiusDp.coerceAtLeast(20f) * density
                    setStroke((1.5f * density).toInt().coerceAtLeast(1), accentColor)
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
                "Aurora Crystal" -> {
                    orientation = GradientDrawable.Orientation.TL_BR
                    colors = intArrayOf(
                        Color.parseColor("#F20F172A"),
                        Color.parseColor("#F2171A38"),
                        Color.parseColor("#F20E1E36")
                    )
                    cornerRadius = cornerRadiusDp.coerceAtLeast(20f) * density
                    setStroke((1.8f * density).toInt().coerceAtLeast(1), Color.parseColor("#67E8F9"))
                }
                "Solar Neon Ring" -> {
                    setColor(Color.parseColor("#F5090D18"))
                    cornerRadius = cornerRadiusDp.coerceAtLeast(20f) * density
                    setStroke((2.0f * density).toInt().coerceAtLeast(1), Color.parseColor("#F59E0B"))
                }
                "Neon Glow Icons" -> {
                    setColor(Color.parseColor("#F5070B18"))
                    cornerRadius = cornerRadiusDp.coerceAtLeast(18f) * density
                    setStroke((2.0f * density).toInt().coerceAtLeast(1), Color.parseColor("#22D3EE"))
                }
                "Duo-Tone Vibrant" -> {
                    orientation = GradientDrawable.Orientation.TL_BR
                    colors = intArrayOf(
                        Color.parseColor("#F4131C31"),
                        Color.parseColor("#F41E1336")
                    )
                    cornerRadius = cornerRadiusDp.coerceAtLeast(18f) * density
                    setStroke((1.6f * density).toInt().coerceAtLeast(1), accentColor)
                }
                "Bold Sharp Outline" -> {
                    setColor(Color.parseColor("#F5090D16"))
                    cornerRadius = cornerRadiusDp.coerceAtLeast(18f) * density
                    setStroke((2.0f * density).toInt().coerceAtLeast(1), Color.parseColor("#F8FAFC"))
                }
                "Liquid Chrome / Metallic" -> {
                    orientation = GradientDrawable.Orientation.TL_BR
                    colors = intArrayOf(
                        Color.parseColor("#F21B2432"),
                        Color.parseColor("#F22A374C"),
                        Color.parseColor("#F2141B26")
                    )
                    cornerRadius = cornerRadiusDp.coerceAtLeast(18f) * density
                    setStroke((1.6f * density).toInt().coerceAtLeast(1), Color.parseColor("#93C5FD"))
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
                    cornerRadius = cornerRadiusDp.coerceAtLeast(20f) * density
                    setStroke((2.0f * density).toInt().coerceAtLeast(1), accentColor)
                }
                else -> {
                    setColor(Color.parseColor("#F20F172A"))
                    cornerRadius = cornerRadiusDp * density
                    setStroke((1.5f * density).toInt().coerceAtLeast(1), accentColor)
                }
            }
        }
    }

    fun isBadgeFillLight(style: String, accentColor: Int, isHighlighted: Boolean): Boolean {
        return when (style) {
            "Chrome Metallic" -> true
            "Aurora Crystal" -> isColorLight(accentColor)
            "Quick Settings" -> isHighlighted
            "Pure Liquid", "Sapphire Gloss", "Vibrant Duo-Tone", "Chrome Gloss Circle",
            "Solar Neon Ring", "Neon Glow Icons", "Bold Sharp Outline", "Liquid Chrome / Metallic",
            "Soft Pastel Pill", "Neo Glow" -> false
            "Duo-Tone Vibrant", "Liquid Glass", "Cyber Outline" -> isHighlighted && isColorLight(accentColor)
            else -> isHighlighted && isColorLight(accentColor)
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
        if (isHighlighted) {
            return if (isBadgeFillLight(style, accentColor, isHighlighted = true)) {
                HIGH_CONTRAST_DARK_INK
            } else {
                Color.WHITE
            }
        }
        return when (style) {
            "Quick Settings" -> Color.WHITE
            "Pure Liquid" -> Color.WHITE
            "Chrome Metallic" -> HIGH_CONTRAST_DARK_INK
            "Sapphire Gloss" -> Color.WHITE
            "Vibrant Duo-Tone" -> Color.WHITE
            "Neo Glow" -> Color.WHITE
            "Chrome Gloss Circle" -> Color.parseColor("#F8FAFC")
            "Aurora Crystal" -> if (isColorLight(accentColor)) HIGH_CONTRAST_DARK_INK else Color.WHITE
            "Solar Neon Ring" -> Color.parseColor("#FDE68A")
            "Neon Glow Icons" -> Color.parseColor("#22D3EE")
            "Duo-Tone Vibrant" -> Color.WHITE
            "Bold Sharp Outline" -> Color.WHITE
            "Liquid Chrome / Metallic" -> Color.parseColor("#E0F2FE")
            "Soft Pastel Pill" -> Color.parseColor("#F5F3FF")
            "Liquid Glass" -> Color.WHITE
            "Cyber Outline" -> if (defaultTint != Color.WHITE && defaultTint != Color.parseColor("#F8FAFC")) {
                defaultTint
            } else {
                accentColor
            }
            else -> if (defaultTint != Color.WHITE) defaultTint else accentColor
        }
    }

    fun resolveTileLabelColor(style: String, isEmpty: Boolean = false): Int {
        if (isEmpty) return Color.parseColor("#64748B")
        return if (isLightPanelStyle(style)) Color.parseColor("#0F172A") else Color.WHITE
    }

    fun buildBorderlessRippleDrawable(style: String): RippleDrawable {
        val rippleColor = ColorStateList.valueOf(
            if (isLightPanelStyle(style)) Color.argb(40, 15, 23, 42) else Color.argb(64, 255, 255, 255)
        )
        return RippleDrawable(rippleColor, null, null)
    }

    fun buildIconBadgeDrawable(
        style: String,
        accentColor: Int,
        density: Float,
        isEmpty: Boolean = false,
        isHighlighted: Boolean = false,
        cornerRadiusDp: Float = 14f,
        isCircularRing: Boolean = true
    ): Drawable {
        if (isBareIconStyle(style)) {
            return buildBorderlessRippleDrawable(style)
        }

        val r = Color.red(accentColor)
        val g = Color.green(accentColor)
        val b = Color.blue(accentColor)

        fun applyCircleGeometry(gd: GradientDrawable) {
            // Circular ring across all ring styles (never outer square/rounded-rect box)
            gd.shape = GradientDrawable.OVAL
        }

        val baseDrawable: Drawable = when (style) {
            "Quick Settings" -> GradientDrawable().apply {
                applyCircleGeometry(this)
                when {
                    isEmpty -> {
                        setColor(Color.argb(26, 255, 255, 255))
                        setStroke((0.8f * density).toInt().coerceAtLeast(1), Color.argb(30, 255, 255, 255))
                    }
                    isHighlighted -> {
                        setColor(Color.parseColor("#A8C7FA"))
                        setStroke((1.0f * density).toInt().coerceAtLeast(1), Color.parseColor("#D3E3FD"))
                    }
                    else -> {
                        // Clean subtle neutral/translucent circle over the purple Quick Settings panel
                        setColor(Color.argb(46, 255, 255, 255))
                        setStroke((0.9f * density).toInt().coerceAtLeast(1), Color.argb(44, 255, 255, 255))
                    }
                }
            }
            "Pure Liquid" -> {
                val waterGlass = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(
                        Color.argb(if (isEmpty) 14 else 36, 255, 255, 255), // ~0.14f water specular
                        Color.argb(if (isEmpty) 10 else 20, 232, 248, 255), // ~0.08f clear water center
                        Color.argb(if (isEmpty) 14 else 30, 255, 255, 255)  // ~0.12f lower refraction
                    )
                ).apply {
                    applyCircleGeometry(this)
                    setStroke(
                        (1.1f * density).toInt().coerceAtLeast(1),
                        Color.argb(if (isEmpty) 50 else 90, 255, 255, 255) // ~0.35f water-droplet rim
                    )
                }
                val specularRim = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(
                        Color.argb(44, 255, 255, 255),
                        Color.argb(8, 255, 255, 255),
                        Color.TRANSPARENT
                    )
                ).apply { applyCircleGeometry(this) }
                LayerDrawable(arrayOf(waterGlass, specularRim)).apply {
                    val pad = (1.0f * density).toInt().coerceAtLeast(1)
                    setLayerInset(1, pad, pad, pad, pad * 3)
                }
            }
            "Chrome Metallic" -> {
                val baseSilver = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    intArrayOf(
                        if (isEmpty) Color.parseColor("#FF475569") else Color.parseColor("#FFF8FAFC"),
                        if (isEmpty) Color.parseColor("#FF334155") else Color.parseColor("#FFCBD5E1"),
                        if (isEmpty) Color.parseColor("#FF1E293B") else Color.parseColor("#FF94A3B8"),
                        if (isEmpty) Color.parseColor("#FF334155") else Color.parseColor("#FFE2E8F0")
                    )
                ).apply {
                    applyCircleGeometry(this)
                    setStroke(
                        (1.6f * density).toInt().coerceAtLeast(1),
                        if (isHighlighted) accentColor else Color.parseColor("#FFFFFF")
                    )
                }
                val topRim = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(Color.argb(135, 255, 255, 255), Color.TRANSPARENT)
                ).apply { applyCircleGeometry(this) }
                LayerDrawable(arrayOf(baseSilver, topRim))
            }
            "Sapphire Gloss" -> {
                val sapphireBase = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    if (isHighlighted) {
                        intArrayOf(
                            Color.parseColor("#FF38BDF8"),
                            Color.parseColor("#FF2563EB"),
                            Color.parseColor("#FF1D4ED8")
                        )
                    } else {
                        intArrayOf(
                            if (isEmpty) Color.parseColor("#FF1E293B") else Color.parseColor("#FF2563EB"),
                            if (isEmpty) Color.parseColor("#FF0F172A") else Color.parseColor("#FF1D4ED8"),
                            if (isEmpty) Color.parseColor("#FF0F172A") else Color.parseColor("#FF1E3A8A")
                        )
                    }
                ).apply {
                    applyCircleGeometry(this)
                    setStroke(
                        (1.5f * density).toInt().coerceAtLeast(1),
                        if (isEmpty) Color.parseColor("#334155") else Color.parseColor("#93C5FD")
                    )
                }
                val sheen = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(Color.argb(145, 255, 255, 255), Color.TRANSPARENT)
                ).apply { applyCircleGeometry(this) }
                LayerDrawable(arrayOf(sapphireBase, sheen)).apply {
                    val inset = (1.5f * density).toInt().coerceAtLeast(1)
                    setLayerInset(1, inset, inset, inset, inset * 3)
                }
            }
            "Vibrant Duo-Tone" -> GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                if (isHighlighted) {
                    intArrayOf(
                        Color.parseColor("#FFF43F5E"),
                        Color.parseColor("#FFA855F7"),
                        Color.parseColor("#FF06B6D4")
                    )
                } else {
                    intArrayOf(
                        if (isEmpty) Color.parseColor("#FF1E293B") else Color.parseColor("#FFEC4899"),
                        if (isEmpty) Color.parseColor("#FF0F172A") else Color.parseColor("#FF6366F1"),
                        if (isEmpty) Color.parseColor("#FF0F172A") else Color.parseColor("#FF06B6D4")
                    )
                }
            ).apply {
                applyCircleGeometry(this)
                setStroke(
                    (1.4f * density).toInt().coerceAtLeast(1),
                    if (isEmpty) Color.parseColor("#334155") else Color.parseColor("#F9A8D4")
                )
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
                    applyCircleGeometry(this)
                    setStroke(
                        (1.5f * density).toInt().coerceAtLeast(1),
                        if (isHighlighted) accentColor else Color.parseColor("#F1F5F9")
                    )
                }
                val glossSheen = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(
                        Color.argb(if (isHighlighted) 170 else 130, 255, 255, 255),
                        Color.argb(16, 255, 255, 255),
                        Color.TRANSPARENT
                    )
                ).apply { applyCircleGeometry(this) }
                LayerDrawable(arrayOf(metallicBase, glossSheen)).apply {
                    val pad = (1.5f * density).toInt().coerceAtLeast(1)
                    setLayerInset(1, pad, pad, pad, pad * 2)
                }
            }
            "Aurora Crystal" -> {
                val auroraSheen = GradientDrawable(
                    GradientDrawable.Orientation.TL_BR,
                    if (isEmpty) {
                        intArrayOf(Color.parseColor("#FF334155"), Color.parseColor("#FF475569"))
                    } else {
                        intArrayOf(
                            Color.parseColor("#FF22D3EE"),
                            Color.parseColor("#FFA855F7"),
                            Color.parseColor("#FFF472B6"),
                            Color.parseColor("#FF38BDF8")
                        )
                    }
                ).apply { applyCircleGeometry(this) }
                val lightCrystal = isColorLight(accentColor)
                val innerCrystal = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    when {
                        isEmpty -> intArrayOf(Color.parseColor("#FF1E293B"), Color.parseColor("#FF0F172A"))
                        lightCrystal -> intArrayOf(Color.parseColor("#FFF8FAFC"), Color.parseColor("#FFE0F2FE"))
                        else -> intArrayOf(Color.parseColor("#F5111827"), Color.parseColor("#F51E1B4B"))
                    }
                ).apply {
                    applyCircleGeometry(this)
                    setStroke(
                        (0.9f * density).toInt().coerceAtLeast(1),
                        Color.argb(145, 255, 255, 255)
                    )
                }
                val ringPx = (1.8f * density).toInt().coerceAtLeast(1)
                LayerDrawable(arrayOf(auroraSheen, innerCrystal)).apply {
                    setLayerInset(1, ringPx, ringPx, ringPx, ringPx)
                }
            }
            "Solar Neon Ring" -> {
                val outerHalo = GradientDrawable().apply {
                    applyCircleGeometry(this)
                    setColor(Color.argb(if (isHighlighted) 120 else 44, 245, 158, 11))
                    setStroke((1.6f * density).toInt().coerceAtLeast(1), Color.parseColor("#FBBF24"))
                }
                val innerCore = GradientDrawable().apply {
                    applyCircleGeometry(this)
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
                    applyCircleGeometry(this)
                    setColor(Color.argb(if (isHighlighted) 110 else 44, 34, 211, 238))
                    setStroke((1.6f * density).toInt().coerceAtLeast(1), Color.argb(145, 168, 85, 247))
                }
                val core = GradientDrawable().apply {
                    applyCircleGeometry(this)
                    setColor(Color.parseColor("#EB090F20"))
                    setStroke(
                        (1.5f * density).toInt().coerceAtLeast(1),
                        if (isEmpty) Color.parseColor("#334155") else Color.parseColor("#22D3EE")
                    )
                }
                val insetPx = (1.5f * density).toInt().coerceAtLeast(1)
                LayerDrawable(arrayOf(aura, core)).apply {
                    setLayerInset(1, insetPx, insetPx, insetPx, insetPx)
                }
            }
            "Duo-Tone Vibrant" -> GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                if (isHighlighted) {
                    intArrayOf(accentColor, Color.parseColor("#FF7C3AED"))
                } else {
                    intArrayOf(
                        Color.argb(145, r, g, b),
                        Color.argb(145, 168, 85, 247)
                    )
                }
            ).apply {
                applyCircleGeometry(this)
                setStroke(
                    (1.4f * density).toInt().coerceAtLeast(1),
                    if (isEmpty) Color.parseColor("#334155") else accentColor
                )
            }
            "Bold Sharp Outline" -> GradientDrawable().apply {
                applyCircleGeometry(this)
                setColor(if (isHighlighted) Color.parseColor("#FF1E293B") else Color.parseColor("#EE0B101B"))
                setStroke(
                    (2.2f * density).toInt().coerceAtLeast(1),
                    if (isEmpty) Color.parseColor("#475569") else if (isHighlighted) accentColor else Color.parseColor("#F8FAFC")
                )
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
                    applyCircleGeometry(this)
                    setStroke(
                        (1.5f * density).toInt().coerceAtLeast(1),
                        if (isEmpty) Color.parseColor("#475569") else if (isHighlighted) Color.WHITE else Color.parseColor("#93C5FD")
                    )
                }
                val rim = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(Color.argb(95, 224, 242, 254), Color.TRANSPARENT)
                ).apply { applyCircleGeometry(this) }
                LayerDrawable(arrayOf(chrome, rim))
            }
            "Soft Pastel Pill" -> GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                if (isHighlighted) {
                    intArrayOf(Color.parseColor("#FF4F46E5"), Color.parseColor("#FF7C3AED"))
                } else {
                    intArrayOf(Color.parseColor("#CC312E59"), Color.parseColor("#CC3B2E58"))
                }
            ).apply {
                applyCircleGeometry(this)
                setStroke(
                    (1.3f * density).toInt().coerceAtLeast(1),
                    if (isEmpty) Color.parseColor("#475569") else Color.parseColor("#DDD6FE")
                )
            }
            "Liquid Glass" -> GradientDrawable().apply {
                applyCircleGeometry(this)
                setColor(
                    if (isHighlighted) accentColor
                    else Color.argb(if (isEmpty) 22 else 46, 255, 255, 255)
                )
                setStroke(
                    (1.1f * density).toInt().coerceAtLeast(1),
                    Color.argb(if (isEmpty) 50 else 135, 255, 255, 255)
                )
            }
            "Cyber Outline" -> GradientDrawable().apply {
                // Only Cyber Outline keeps the rounded-square neon outline (no inner circle ring)
                shape = GradientDrawable.RECTANGLE
                cornerRadius = cornerRadiusDp.coerceAtLeast(10f) * density
                setColor(if (isHighlighted) accentColor else Color.TRANSPARENT)
                setStroke(
                    (1.8f * density).toInt().coerceAtLeast(1),
                    if (isEmpty) Color.parseColor("#334155") else accentColor
                )
            }
            else -> GradientDrawable().apply {
                applyCircleGeometry(this)
                setColor(if (isHighlighted) accentColor else Color.argb(42, r, g, b))
                setStroke((1.1f * density).toInt().coerceAtLeast(1), Color.argb(95, r, g, b))
            }
        }

        val rippleColor = ColorStateList.valueOf(
            if (isLightPanelStyle(style)) Color.argb(40, 15, 23, 42) else Color.argb(64, 255, 255, 255)
        )
        return RippleDrawable(rippleColor, baseDrawable, null)
    }

    /**
     * Renders an icon into [imageView], wrapping bare "Neo Glow" icons in a soft Gaussian
     * neon-glow aura drawable (with zero circle/square container) and applying crisp solid
     * vector tinting on all other styles.
     */
    fun applyIconDrawableWithStyle(
        imageView: ImageView,
        iconRes: Int,
        style: String,
        accentColor: Int,
        iconTint: Int,
        density: Float,
        isEmpty: Boolean = false
    ) {
        if ((isBareIconStyle(style) || style == "Pure Liquid") && !isEmpty) {
            val base = runCatching {
                AppCompatResources.getDrawable(imageView.context, iconRes)?.mutate()
            }.getOrNull()
            if (base != null) {
                val tinted = base.mutate().apply { setTint(iconTint) }
                val glowColor = if (style == "Pure Liquid") {
                    // Subtle dark crystal halo ensures crisp legibility on ultra-clear water glass over light wallpapers
                    Color.argb(115, 15, 23, 42)
                } else if (isColorLight(accentColor)) {
                    accentColor
                } else {
                    Color.parseColor("#22D3EE")
                }
                imageView.colorFilter = null
                imageView.imageTintList = null
                imageView.setImageDrawable(NeonGlowIconDrawable(tinted, glowColor, density))
                return
            }
        }
        imageView.imageTintList = null
        imageView.setImageResource(iconRes)
        imageView.setColorFilter(iconTint, PorterDuff.Mode.SRC_IN)
    }

    fun styleToolbarIconButton(
        button: ImageButton,
        style: String,
        action: SelectionToolbarHelper.ToolbarAction,
        accentColor: Int,
        density: Float,
        isCopyAction: Boolean = false
    ) {
        // Every button in the Screen Text Copy Toolbar (including Copy) uses the exact same
        // circular/rounded-square background, border, size, and icon tint with zero special highlight.
        val effectiveTint = resolveIconTint(
            style = style,
            accentColor = accentColor,
            isEmpty = false,
            isHighlighted = false,
            defaultTint = Color.WHITE
        )
        applyIconDrawableWithStyle(
            imageView = button,
            iconRes = action.iconRes,
            style = style,
            accentColor = accentColor,
            iconTint = effectiveTint,
            density = density,
            isEmpty = false
        )
        val isSquareOutline = isRoundedSquareOutlineStyle(style)
        button.background = buildIconBadgeDrawable(
            style = style,
            accentColor = accentColor,
            density = density,
            isEmpty = false,
            isHighlighted = false,
            cornerRadiusDp = if (isSquareOutline) 10f else 16f,
            isCircularRing = !isSquareOutline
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
            val isSquareOutline = isRoundedSquareOutlineStyle(style)
            btn.background = buildIconBadgeDrawable(
                style = style,
                accentColor = accentColor,
                density = density,
                isEmpty = false,
                isHighlighted = false,
                cornerRadiusDp = if (isSquareOutline) 10f else 12f,
                isCircularRing = !isSquareOutline
            )
        }
    }

    /**
     * Draws an icon vector with a soft luminous Gaussian neon glow halo underneath,
     * with no enclosing circle or rectangle container.
     */
    private class NeonGlowIconDrawable(
        private val iconDrawable: Drawable,
        private val glowColor: Int,
        private val density: Float
    ) : Drawable() {

        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            isFilterBitmap = true
        }
        private var cachedAlphaBitmap: Bitmap? = null
        private var cachedGlowColor: Int = Color.TRANSPARENT
        private var cachedW: Int = 0
        private var cachedH: Int = 0
        private val offsetXY = IntArray(2)

        private fun ensureGlowBitmap(w: Int, h: Int) {
            if (w <= 0 || h <= 0) return
            if (cachedAlphaBitmap != null && cachedW == w && cachedH == h && cachedGlowColor == glowColor) {
                return
            }
            cachedAlphaBitmap?.recycle()
            cachedAlphaBitmap = null
            val raw = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val c = Canvas(raw)
            val copy = iconDrawable.constantState?.newDrawable()?.mutate() ?: iconDrawable
            copy.setBounds(0, 0, w, h)
            copy.setTint(Color.WHITE)
            copy.draw(c)
            val blurPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                maskFilter = BlurMaskFilter((4.5f * density).coerceAtLeast(2f), BlurMaskFilter.Blur.NORMAL)
            }
            cachedAlphaBitmap = runCatching { raw.extractAlpha(blurPaint, offsetXY) }.getOrNull()
            raw.recycle()
            cachedW = w
            cachedH = h
            cachedGlowColor = glowColor
        }

        override fun draw(canvas: Canvas) {
            val b = bounds
            if (b.isEmpty) return
            ensureGlowBitmap(b.width(), b.height())
            cachedAlphaBitmap?.let { glowBmp ->
                glowPaint.color = glowColor
                glowPaint.alpha = 205
                canvas.drawBitmap(
                    glowBmp,
                    (b.left + offsetXY[0]).toFloat(),
                    (b.top + offsetXY[1]).toFloat(),
                    glowPaint
                )
            }
            iconDrawable.setBounds(b)
            iconDrawable.draw(canvas)
        }

        override fun setAlpha(alpha: Int) {
            iconDrawable.alpha = alpha
            glowPaint.alpha = alpha
            invalidateSelf()
        }

        override fun setColorFilter(colorFilter: ColorFilter?) {
            iconDrawable.colorFilter = colorFilter
            invalidateSelf()
        }

        @Deprecated("Deprecated in Java")
        override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

        override fun onBoundsChange(bounds: Rect) {
            super.onBoundsChange(bounds)
            iconDrawable.setBounds(bounds)
        }

        override fun getIntrinsicWidth(): Int = iconDrawable.intrinsicWidth
        override fun getIntrinsicHeight(): Int = iconDrawable.intrinsicHeight
    }

    private fun isColorLight(color: Int): Boolean {
        val luminance = (0.299 * Color.red(color) +
            0.587 * Color.green(color) +
            0.114 * Color.blue(color)) / 255.0
        return luminance > 0.68
    }
}
