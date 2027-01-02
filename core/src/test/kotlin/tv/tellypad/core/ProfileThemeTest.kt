package tv.tellypad.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.pow

class ProfileThemeTest {
    @Test
    fun `null profile color slot returns default navy or default light palette`() {
        assertEquals(ProfileTheme.DEFAULT, ProfileTheme.paletteFor(null))
        assertEquals(ProfileTheme.DEFAULT_LIGHT, ProfileTheme.paletteFor(null, lightTheme = true))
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

        palettes.forEachIndexed { slot, palette ->
            assertNotEquals("slot $slot background should differ from default", ProfileTheme.DEFAULT.background, palette.background)
            assertTrue("slot $slot dark palette should not be marked light", !palette.isLight)
            assertTrue(
                "slot $slot primary text contrast on background too low: ${contrastRatio(palette.text, palette.background)}",
                contrastRatio(palette.text, palette.background) >= 12.0,
            )
            assertTrue(
                "slot $slot primary text contrast on surface too low: ${contrastRatio(palette.text, palette.surface)}",
                contrastRatio(palette.text, palette.surface) >= 9.0,
            )
            assertTrue(
                "slot $slot secondary text contrast on background too low: ${contrastRatio(palette.textSecondary, palette.background)}",
                contrastRatio(palette.textSecondary, palette.background) >= 5.5,
            )
            assertTrue(
                "slot $slot secondary text contrast on surface too low: ${contrastRatio(palette.textSecondary, palette.surface)}",
                contrastRatio(palette.textSecondary, palette.surface) >= 4.5,
            )
            assertTrue(
                "slot $slot accent contrast on background too low: ${contrastRatio(palette.accent, palette.background)}",
                contrastRatio(palette.accent, palette.background) >= 7.0,
            )
            assertTrue(
                "slot $slot surface should stay lighter than background",
                relativeLuminance(palette.surface) > relativeLuminance(palette.background),
            )
        }
    }

    @Test
    fun `every profile color produces a distinct light palette with legible contrast`() {
        val palettes = (0 until Profiles.COLOR_COUNT).map { ProfileTheme.paletteFor(it, lightTheme = true) }
        assertEquals(Profiles.COLOR_COUNT, palettes.map { it.background }.toSet().size)
        assertEquals(Profiles.COLOR_COUNT, palettes.map { it.surface }.toSet().size)

        palettes.forEachIndexed { slot, palette ->
            val dark = ProfileTheme.paletteFor(slot, lightTheme = false)
            assertTrue("slot $slot light palette should be marked light", palette.isLight)
            assertTrue(
                "slot $slot light background should be lighter than dark background",
                relativeLuminance(palette.background) > relativeLuminance(dark.background),
            )
            assertTrue(
                "slot $slot primary text contrast on light background too low: ${contrastRatio(palette.text, palette.background)}",
                contrastRatio(palette.text, palette.background) >= 12.0,
            )
            assertTrue(
                "slot $slot primary text contrast on light surface too low: ${contrastRatio(palette.text, palette.surface)}",
                contrastRatio(palette.text, palette.surface) >= 12.0,
            )
            assertTrue(
                "slot $slot secondary text contrast on light background too low: ${contrastRatio(palette.textSecondary, palette.background)}",
                contrastRatio(palette.textSecondary, palette.background) >= 5.5,
            )
            assertTrue(
                "slot $slot secondary text contrast on light surface too low: ${contrastRatio(palette.textSecondary, palette.surface)}",
                contrastRatio(palette.textSecondary, palette.surface) >= 5.5,
            )
            assertTrue(
                "slot $slot accent contrast on light background too low: ${contrastRatio(palette.accent, palette.background)}",
                contrastRatio(palette.accent, palette.background) >= 5.0,
            )
            assertTrue(
                "slot $slot star contrast on light surface too low: ${contrastRatio(palette.star, palette.surface)}",
                contrastRatio(palette.star, palette.surface) >= 4.0,
            )
            assertTrue(
                "slot $slot light surface should stay lighter than light background",
                relativeLuminance(palette.surface) > relativeLuminance(palette.background),
            )
        }
    }

    @Test
    fun `out of range color slots wrap safely`() {
        assertEquals(ProfileTheme.paletteFor(0), ProfileTheme.paletteFor(Profiles.COLOR_COUNT))
        assertEquals(ProfileTheme.paletteFor(Profiles.COLOR_COUNT - 1), ProfileTheme.paletteFor(-1))
        assertEquals(
            ProfileTheme.paletteFor(0, lightTheme = true),
            ProfileTheme.paletteFor(Profiles.COLOR_COUNT, lightTheme = true),
        )
        assertEquals(
            ProfileTheme.paletteFor(Profiles.COLOR_COUNT - 1, lightTheme = true),
            ProfileTheme.paletteFor(-1, lightTheme = true),
        )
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
