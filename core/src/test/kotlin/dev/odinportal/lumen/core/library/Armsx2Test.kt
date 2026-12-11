package dev.odinportal.lumen.core.library

import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** PS2 games in ARMSX2 (stable and nightly) when NetherSX2 isn't installed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class Armsx2Test {
    private val ps2 = Emulation.systemForFolder("ps2")!!
    private val disc = Uri.parse("content://x/document/primary%3AROMs%2Fps2%2FGame.chd")

    @Test
    fun armsx2PlaysPs2DiscsThroughItsPathExtra() {
        for ((pkg, name) in mapOf("com.armsx2" to "ARMSX2", "com.armsx2.nightly" to "ARMSX2 Nightly")) {
            val emulator = Emulation.resolveEmulator(ps2, { it == pkg }, fileName = "Game.chd")
            assertEquals(pkg, emulator?.packageName)
            assertEquals(name, Emulation.emulatorName(pkg))
            assertTrue("kept out of the Android tab", pkg in Emulation.emulatorPackages)
            val intent = Emulation.intent(emulator!!, disc, "primary:ROMs/ps2/Game.chd", "Game")
            assertEquals("$pkg/com.armsx2.Main", intent.component!!.flattenToString())
            assertEquals(Intent.ACTION_VIEW, intent.action)
            assertEquals(disc.toString(), intent.getStringExtra("path"))
            assertEquals(disc, intent.clipData!!.getItemAt(0).uri)
            assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        }
    }

    @Test
    fun netherSx2StaysFirstWhenBothAreInstalled() {
        assertEquals("xyz.aethersx2.android", Emulation.resolveEmulator(ps2, { true }, fileName = "Game.iso")?.packageName)
    }
}
