package tv.tellypad.core

import kotlin.math.roundToInt

/**
 * Dark-theme background and surface colors (as 0xAARRGGBB values) for the active household profile.
 *
 * Text, focus rings, and badges stay fixed; only the background and elevated surfaces shift toward
 * the active profile's swatch so the active profile is clear across the room without hurting contrast.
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
)

/** Derives dark-theme background and surface shades for household profiles. */
object ProfileTheme {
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

    private const val NEUTRAL_BACKGROUND = 0xFF0A0B0EL
    private const val NEUTRAL_PANEL = 0xFF121418L
    private const val NEUTRAL_ON_LATER = 0xFF16181EL
    private const val NEUTRAL_SURFACE = 0xFF1E2129L
    private const val NEUTRAL_KEY = 0xFF272B36L
    private const val NEUTRAL_ELEVATED = 0xFF2A2E3AL

    /** Returns [DEFAULT] when [colorSlot] is null, or a dark shade tinted with that profile's color. */
    fun paletteFor(colorSlot: Int?): ProfilePalette {
        if (colorSlot == null) return DEFAULT
        val normalized = ((colorSlot % PROFILE_COLORS.size) + PROFILE_COLORS.size) % PROFILE_COLORS.size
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
