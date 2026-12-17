package dev.odinportal.lumen.home.screens

import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.core.library.GameSource
import dev.odinportal.lumen.home.fakes.fakeGame
import dev.odinportal.lumen.home.ui.SystemShape
import dev.odinportal.lumen.home.ui.guessPlatformShape
import dev.odinportal.lumen.home.ui.platformShape
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Platforms of the player's own get a console icon (user, 2026-12-07), and Emulators a filter per console. */
class PlatformLookTest {
    @Test
    fun aPlatformsIconIsGuessedFromItsNameUntilOneIsPicked() {
        assertEquals(SystemShape.HANDHELD_WIDE, guessPlatformShape("Switch Ports"))
        assertEquals(SystemShape.DISC, guessPlatformShape("PS4"))
        assertEquals(SystemShape.MONITOR, guessPlatformShape("PC recomps"))
        assertEquals(SystemShape.CLAMSHELL, guessPlatformShape("3DS"))
        assertEquals(SystemShape.PAD_ROUND, guessPlatformShape("Favourite stuff"))
        assertEquals(SystemShape.JOYSTICK, platformShape("PS4", "JOYSTICK"))
    }

}
