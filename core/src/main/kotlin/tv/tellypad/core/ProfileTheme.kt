package tv.tellypad.core

import kotlin.math.roundToInt

/**
 * Background, surface, and foreground colors (as 0xAARRGGBB values) for the active household profile.
 *
 * Profiles default to a dark tint of their swatch, and can opt into a light pastel tint with dark
 * text and a high-contrast accent ring so the active profile stays unmistakable across the room.
 */
data class ProfilePalette(
    val background: Long,
    val panel: Long,
    val surface: Long,
    val settingTile: Long,
    val key: Long,
    val liveTv: Long,
    val onNow: Long,
    val onLater: Long,
    val text: Long = ProfileTheme.DARK_TEXT,
    val textSecondary: Long = ProfileTheme.DARK_TEXT_SECONDARY,
    val accent: Long = ProfileTheme.DARK_ACCENT,
    val onLiveTv: Long = ProfileTheme.DARK_ACCENT,
    val star: Long = ProfileTheme.DARK_STAR,
    val isLight: Boolean = false,
)

/** Derives dark- and light-theme background, surface, and foreground shades for household profiles. */
object ProfileTheme {
    const val DARK_TEXT = 0xFFF8FAFCL
    const val DARK_TEXT_SECONDARY = 0xFF94A3B8L
    const val DARK_ACCENT = 0xFF38BDF8L
    const val DARK_STAR = 0xFFFFCC4DL

    const val LIGHT_TEXT = 0xFF0F172AL
    const val LIGHT_TEXT_SECONDARY = 0xFF445166L
    const val LIGHT_ACCENT = 0xFF075985L
    const val LIGHT_STAR = 0xFFB45309L

    /** Swatch colors for household profile avatars, indexed by [UserProfile.colorSlot]. */
    val PROFILE_COLORS: List<Long> = listOf(
        0xFF2563EBL, // Blue
        0xFF0D9488L, // Teal
        0xFFD97706L, // Amber
        0xFF7C3AEDL, // Purple
        0xFFE11D48L, // Rose
        0xFF16A34AL, // Green
        0xFF4F46E5L, // Indigo
        0xFFEA580CL, // Coral
    )

    /** Default dark navy palette used when no household profiles are configured. */
    val DEFAULT = ProfilePalette(
        background = 0xFF0A0F18L,
        panel = 0xFF111927L,
        surface = 0xFF1B2539L,
        settingTile = 0xFF27314BL,
        key = 0xFF23304BL,
        liveTv = 0xFF27314BL,
        onNow = 0xFF27314BL,
        onLater = 0xFF141C2CL,
    )

    /** Default light slate palette used when light theme is requested without a profile color slot. */
    val DEFAULT_LIGHT = ProfilePalette(
        background = 0xFFE2E8F0L,
        panel = 0xFFEDF2F7L,
        surface = 0xFFF8FAFCL,
        settingTile = 0xFFFFFFFFL,
        key = 0xFFFDFEFEL,
        liveTv = 0xFFFFFFFFL,
        onNow = 0xFFFFFFFFL,
        onLater = 0xFFE9EFF6L,
        text = LIGHT_TEXT,
        textSecondary = LIGHT_TEXT_SECONDARY,
        accent = LIGHT_ACCENT,
        onLiveTv = LIGHT_ACCENT,
        star = LIGHT_STAR,
        isLight = true,
    )

    private const val NEUTRAL_BACKGROUND = 0xFF0A0B0EL
    private const val NEUTRAL_PANEL = 0xFF121418L
    private const val NEUTRAL_ON_LATER = 0xFF16181EL
    private const val NEUTRAL_SURFACE = 0xFF1E2129L
    private const val NEUTRAL_KEY = 0xFF272B36L
    private const val NEUTRAL_ELEVATED = 0xFF2A2E3AL

    private const val LIGHT_BASE_BACKDROP = 0xFFFDFCFAL
    private const val LIGHT_BASE_SURFACE = 0xFFFFFFFFL

    /**
     * Light-mode tint anchors indexed by [UserProfile.colorSlot]. Close hue pairs (Amber/Coral,
     * Blue/Indigo, Teal/Green) are nudged slightly apart so pastel backgrounds stay distinct.
     */
    private val LIGHT_TINT_COLORS: List<Long> = listOf(
        0xFF1D82F5L, // Blue (sky)
        0xFF0D9E8FL, // Teal (aqua)
        0xFFE8A80CL, // Amber (golden honey)
        0xFF9333EAL, // Purple (violet)
        0xFFF43F5EL, // Rose (pink)
        0xFF65A30DL, // Green (sage/leaf)
        0xFF5B4CE6L, // Indigo (periwinkle)
        0xFFEA580CL, // Coral (peach)
    )

    /** Returns a dark or light palette tinted with [colorSlot], or the default palette when null. */
    fun paletteFor(colorSlot: Int?, lightTheme: Boolean = false): ProfilePalette {
        if (colorSlot == null) return if (lightTheme) DEFAULT_LIGHT else DEFAULT
        val normalized = ((colorSlot % PROFILE_COLORS.size) + PROFILE_COLORS.size) % PROFILE_COLORS.size
        if (lightTheme) {
            val tint = LIGHT_TINT_COLORS[normalized]
            val elevated = blend(LIGHT_BASE_SURFACE, tint, 0.05f)
            return ProfilePalette(
                background = blend(LIGHT_BASE_BACKDROP, tint, 0.22f),
                panel = blend(LIGHT_BASE_BACKDROP, tint, 0.15f),
                surface = blend(LIGHT_BASE_SURFACE, tint, 0.09f),
                settingTile = elevated,
                key = blend(LIGHT_BASE_SURFACE, tint, 0.06f),
                liveTv = elevated,
                onNow = elevated,
                onLater = blend(LIGHT_BASE_BACKDROP, tint, 0.17f),
                text = LIGHT_TEXT,
                textSecondary = LIGHT_TEXT_SECONDARY,
                accent = LIGHT_ACCENT,
                onLiveTv = LIGHT_ACCENT,
                star = LIGHT_STAR,
                isLight = true,
            )
        }
        val swatch = PROFILE_COLORS[normalized]
        val elevated = blend(NEUTRAL_ELEVATED, swatch, 0.18f)
        return ProfilePalette(
            background = blend(NEUTRAL_BACKGROUND, swatch, 0.16f),
            panel = blend(NEUTRAL_PANEL, swatch, 0.17f),
            surface = blend(NEUTRAL_SURFACE, swatch, 0.18f),
            settingTile = elevated,
            key = blend(NEUTRAL_KEY, swatch, 0.18f),
            liveTv = elevated,
            onNow = elevated,
            onLater = blend(NEUTRAL_ON_LATER, swatch, 0.17f),
        )
    }

    internal fun blend(base: Long, tint: Long, fraction: Float): Long {
        val br = ((base shr 16) and 0xFF).toInt()
        val bg = ((base shr 8) and 0xFF).toInt()
        val bb = (base and 0xFF).toInt()
        val tr = ((tint shr 16) and 0xFF).toInt()
        val tg = ((tint shr 8) and 0xFF).toInt()
        val tb = (tint and 0xFF).toInt()
        val r = (br + (tr - br) * fraction).roundToInt().coerceIn(0, 255)
        val g = (bg + (tg - bg) * fraction).roundToInt().coerceIn(0, 255)
        val b = (bb + (tb - bb) * fraction).roundToInt().coerceIn(0, 255)
        return (0xFFL shl 24) or (r.toLong() shl 16) or (g.toLong() shl 8) or b.toLong()
    }
}
