package dev.odinportal.lumen.core.library

import android.content.Intent
import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** LumenDo: DolphinCS for GameCube and Wii, and a RetroArch core chosen per system (user, 2026-12-15). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LumenDoEmulatorsTest {
    private val gc = Emulation.system("gc")!!
    private val wii = Emulation.system("wii")!!
    private val gba = Emulation.system("gba")!!
    private val retro = "com.retroarch.aarch64"
    private val dolphinCs = "com.joeyos.dolphinemu"
    private val disc = Uri.parse("content://x/document/primary%3AROMs%2Fgc%2FGame.rvz")

    @Test
    fun dolphinCsPlaysGameCubeAndWiiLikeDolphin() {
        for (system in listOf(gc, wii)) {
            val emulator = Emulation.resolveEmulator(system, { it == dolphinCs }, fileName = "Game.rvz")!!
            assertEquals(dolphinCs, emulator.packageName)
            val intent = Emulation.intent(emulator, disc, "primary:ROMs/gc/Game.rvz", "Game")
            assertEquals("$dolphinCs/org.dolphinemu.dolphinemu.ui.main.TvMainActivity", intent.component!!.flattenToString())
            assertEquals(Intent.ACTION_MAIN, intent.action)
            assertEquals(disc.toString(), intent.getStringExtra("AutoStartFile"))
            assertEquals(disc, intent.clipData!!.getItemAt(0).uri)
            assertTrue(intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION != 0)
        }
        assertEquals("DolphinCS", Emulation.emulatorName(dolphinCs))
        assertTrue("kept out of the Android tab", dolphinCs in Emulation.emulatorPackages)
        // user, 2027-01-01: LumenDo's own comes first when both are installed; the choice picks the other
        val both = { pkg: String -> pkg == dolphinCs || pkg == "org.dolphinemu.dolphinemu" }
        assertEquals(dolphinCs, Emulation.resolveEmulator(gc, both)?.packageName)
        assertEquals("org.dolphinemu.dolphinemu", Emulation.resolveEmulator(gc, both, systemChoice = "org.dolphinemu.dolphinemu")?.packageName)
    }

    /** user, 2027-01-01: the ones LumenDo installs and sets up come first; any other is only started. */
    @Test
    fun theRecommendedEmulatorIsTheFirstOfEverySystem() {
        for (system in Emulation.systems) assertTrue(system.id, Emulation.isRecommended(Emulation.emulatorsOf(system).first().id))
        for (other in listOf("com.github.stenzek.duckstation", "dev.nxnative.android.peanuts", "xyz.aethersx2.android", "org.dolphinemu.dolphinemu")) {
            assertTrue(other, !Emulation.isRecommended(other) && other in Emulation.emulatorPackages)
        }
    }

    @Test
    fun dolphinMmjrOpensThroughItsMainActivity() {
        val emulator = Emulation.resolveEmulator(gc, { it == "org.mm.jr" })!!
        val intent = Emulation.intent(emulator, disc, "primary:ROMs/gc/Game.rvz", "Game")
        assertEquals("org.mm.jr/org.dolphinemu.dolphinemu.ui.main.MainActivity", intent.component!!.flattenToString())
        assertEquals(Intent.ACTION_VIEW, intent.action)
    }

    @Test
    fun retroArchIsOneChoicePerCoreAndTheChoiceStartsThatCore() {
        val cores = Emulation.emulatorsOf(gba).filter { it.packageName == retro }.map { it.id }
        assertEquals(listOf("$retro/mgba", "$retro/vbam", "$retro/vba_next", "$retro/gpsp"), cores)
        val installed = { pkg: String -> pkg == retro }
        assertEquals("$retro/mgba", Emulation.resolveEmulator(gba, installed)?.id)
        val chosen = Emulation.resolveEmulator(gba, installed, systemChoice = "$retro/gpsp")!!
        assertEquals("$retro/gpsp", chosen.id)
        val intent = Emulation.intent(chosen, Uri.parse("content://x"), "primary:ROMs/gba/Game.gba", "Game")
        assertEquals("/data/data/$retro/cores/gpsp_libretro_android.so", intent.getStringExtra("LIBRETRO"))
        assertEquals("/storage/emulated/0/ROMs/gba/Game.gba", intent.getStringExtra("ROM"))
        // a choice saved before (the package alone) still plays its first core
        assertEquals("$retro/mgba", Emulation.resolveEmulator(gba, installed, systemChoice = retro)?.id)
    }

    @Test
    fun coreChoicesHaveTheirNames() {
        assertEquals("RetroArch · mGBA", Emulation.emulatorName("$retro/mgba"))
        assertEquals("RetroArch · gpSP", Emulation.emulatorLabel("$retro/gpsp", listOf("$retro/mgba", "$retro/gpsp")))
        assertEquals(
            "RetroArch · mGBA (com.retroarch.ra32)",
            Emulation.emulatorLabel("com.retroarch.ra32/mgba", listOf("$retro/mgba", "com.retroarch.ra32/mgba")),
        )
        assertEquals("$retro/mgba", Emulation.choiceAmong(retro, listOf("$retro/mgba", "$retro/gpsp")))
        assertEquals("$retro/gpsp", Emulation.choiceAmong("$retro/gpsp", listOf("$retro/mgba", "$retro/gpsp")))
        assertEquals(null, Emulation.choiceAmong("com.retroarch.ra32", listOf("$retro/mgba")))
    }

    @Test
    fun everyCoreHasAName() {
        val cores = Emulation.systems.flatMap { it.emulators }.filterIsInstance<EmulatorLaunch.RetroArch>().map { it.core }.toSet()
        // a core missing from the names would show as itself; bsnes is its own name
        for (core in cores - "bsnes") assertTrue(core, Emulation.emulatorName("$retro/$core") != "RetroArch · $core")
    }
}
