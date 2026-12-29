package dev.odinportal.lumen.home.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import dev.odinportal.lumen.core.settings.Accent
import dev.odinportal.lumen.core.settings.BaseTone
import dev.odinportal.lumen.core.settings.Look
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Settings > Look: the app's colours come from the accent and the base alone. */
class LookColorsTest {
    private fun contrast(a: Color, b: Color): Float {
        val (hi, lo) = listOf(a.luminance(), b.luminance()).sortedDescending()
        return (hi + 0.05f) / (lo + 0.05f)
    }

    @Test
    fun textReadsOnEveryAccentAndEveryBase() {
        val games = listOf(null, 0xFF0000AA.toInt(), 0xFF3B0A0A.toInt(), 0xFF203020.toInt(), 0xFFEEEEEE.toInt(), 0xFF000000.toInt())
        for (accent in Accent.entries) for (base in BaseTone.entries) for (game in games) {
            val colors = lumenColors(Look(accent, base), game)
            val what = "$accent on $base, game $game"
            assertTrue("$what: dark text on the focus", contrast(colors.onFocus, colors.focus) >= 4.5f)
            assertTrue("$what: the accent on the base", contrast(colors.accent, colors.base) >= 4.5f)
            assertTrue("$what: ink on the base", contrast(colors.ink, colors.base) >= 7f)
        }
    }

    @Test
    fun theGamesColourCountsOnlyWhenTheAccentFollowsIt() {
        val red = 0xFF800000.toInt()
        assertEquals(accentColour(Accent.TEAL), lumenColors(Look(Accent.TEAL), red).accent)
        val followed = lumenColors(Look(Accent.GAME), red).accent
        assertTrue("still red: $followed", followed.red > followed.green && followed.red > followed.blue)
        assertEquals("no art yet: Ice", accentColour(Accent.ICE), lumenColors(Look(Accent.GAME)).accent)
    }

    @Test
    fun blackIsPureBlackAndEveryPictureNamedIsBundled() {
        assertEquals(Color.Black, lumenColors(Look()).base)
        SeleneWallpapers.all.forEach { assertTrue(it, File("src/main/assets/${SeleneWallpapers.ASSET_DIR}/$it").isFile) }
        assertEquals("The backwater", SeleneWallpapers.name("gruvbox/1-the-backwater.jpg"))
    }
}
