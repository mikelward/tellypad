package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class ProfileThemeTest {
    @Test
    fun `null profile color slot returns default navy palette`() {
        assertEquals(ProfileTheme.DEFAULT, ProfileTheme.paletteFor(null))
    }

    @Test
    fun `swatch count matches Profiles COLOR_COUNT`() {
        assertEquals(Profiles.COLOR_COUNT, ProfileTheme.PROFILE_COLORS.size)
    }

    @Test
    fun `every profile color produces a distinct dark palette with legible contrast`() {
        val palettes = (0 until Profiles.COLOR_COUNT).map { ProfileTheme.paletteFor(it) }
        assertEquals(Profiles.COLOR_COUNT, palettes.map { it.background }.toSet().size)
        assertEquals(Profiles.COLOR_COUNT, palettes.map { it.surface }.toSet().size)

        val primaryText = 0xFFF8FAFCL
        val secondaryText = 0xFF94A3B8L
        val accent = 0xFF38BDF8L

        palettes.forEachIndexed { slot, palette ->
            assertNotEquals("slot $slot background should differ from default", ProfileTheme.DEFAULT.background, palette.background)
            assertTrue(
                "slot $slot primary text contrast on background too low: ${contrastRatio(primaryText, palette.background)}",
                contrastRatio(primaryText, palette.background) >= 12.0,
            )
            assertTrue(
                "slot $slot primary text contrast on surface too low: ${contrastRatio(primaryText, palette.surface)}",
                contrastRatio(primaryText, palette.surface) >= 9.0,
            )
            assertTrue(
                "slot $slot secondary text contrast on background too low: ${contrastRatio(secondaryText, palette.background)}",
                contrastRatio(secondaryText, palette.background) >= 5.5,
            )
            assertTrue(
                "slot $slot secondary text contrast on surface too low: ${contrastRatio(secondaryText, palette.surface)}",
                contrastRatio(secondaryText, palette.surface) >= 4.5,
            )
            assertTrue(
                "slot $slot accent contrast on background too low: ${contrastRatio(accent, palette.background)}",
                contrastRatio(accent, palette.background) >= 7.0,
            )
            assertTrue(
                "slot $slot surface should stay lighter than background",
                relativeLuminance(palette.surface) > relativeLuminance(palette.background),
            )
        }
    }

    @Test
    fun `out of range color slots wrap safely`() {
        assertEquals(ProfileTheme.paletteFor(0), ProfileTheme.paletteFor(Profiles.COLOR_COUNT))
        assertEquals(ProfileTheme.paletteFor(Profiles.COLOR_COUNT - 1), ProfileTheme.paletteFor(-1))
    }

    private fun contrastRatio(fg: Long, bg: Long): Double {
        val l1 = relativeLuminance(fg)
        val l2 = relativeLuminance(bg)
        val lighter = maxOf(l1, l2)
        val darker = minOf(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    private fun relativeLuminance(argb: Long): Double {
        fun channel(shift: Int): Double {
            val v = (((argb shr shift) and 0xFF).toDouble()) / 255.0
            return if (v <= 0.03928) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4)
        }
        return 0.2126 * channel(16) + 0.7152 * channel(8) + 0.0722 * channel(0)
    }
}
