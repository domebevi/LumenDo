package dev.odinportal.lumen.core.library

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Switch games as native ports (user, 2026-12-07): Peanuts Native and Banana Native play the `switch` folder's games. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class NativeSwitchTest {
    private val switch = Emulation.systemForFolder("switch")!!

    @Test
    fun theSwitchFolderHoldsNativePortsPlayedByPeanutsThenBanana() {
        assertTrue(Emulation.isGameFile(switch, "Pokémon Legends Z-A [0100F43008C44000].nutshell"))
        assertTrue(Emulation.isGameFile(switch, "Metroid Dread.nup"))
        assertEquals("Pokémon Legends Z-A", Emulation.titleOf("Pokémon Legends Z-A [0100F43008C44000].nutshell"))
        assertEquals("dev.nxnative.android.peanuts", Emulation.resolveEmulator(switch, { true }, fileName = "Game.nup")?.packageName)
        assertEquals("dev.bananative.android", Emulation.resolveEmulator(switch, { it == "dev.bananative.android" }, fileName = "Game.nup")?.packageName)
        assertEquals("Banana Native", Emulation.emulatorName("dev.bananative.android"))
        assertTrue("kept out of the Android tab", "dev.nxnative.android.peanuts" in Emulation.emulatorPackages)
    }

    /** Eden plays dumps (.nsp, .xci) first; a native port's .nup only Peanuts or Banana, which can't open an .xci. */
    @Test
    fun eachSwitchFileGoesToAnEmulatorThatOpensIt() {
        val all = { _: String -> true }
        assertEquals("dev.eden.eden_emulator", Emulation.resolveEmulator(switch, all, fileName = "Game.xci")?.packageName)
        assertEquals("dev.eden.eden_emulator", Emulation.resolveEmulator(switch, all, fileName = "Game.nsp")?.packageName)
        assertEquals("dev.nxnative.android.peanuts", Emulation.resolveEmulator(switch, all, fileName = "Game.nup")?.packageName)
        assertEquals("dev.nxnative.android.peanuts", Emulation.resolveEmulator(switch, all, gameChoice = "dev.eden.eden_emulator", fileName = "Game.nup")?.packageName)
        assertEquals(null, Emulation.resolveEmulator(switch, { it == "dev.nxnative.android.peanuts" }, fileName = "Game.xci"))
        assertEquals("Eden", Emulation.emulatorName("dev.eden.eden_emulator"))
    }

    /** LumenDo (user, 2027-01-02): Peanuts Native is the Switch's own; a dump it may not have built goes to Eden, unless it was chosen. */
    @Test
    fun peanutsIsTheSwitchsOwnAndEdenPlaysTheDumps() {
        val peanuts = "dev.nxnative.android.peanuts"
        val eden = "dev.eden.eden_emulator"
        assertEquals(peanuts, Emulation.resolveEmulator(switch, { true })?.packageName)
        assertEquals(listOf(eden, peanuts), Emulation.emulatorsFor(switch, "Game.nsp").map { it.packageName }.filter { it == eden || it == peanuts })
        assertEquals(peanuts, Emulation.resolveEmulator(switch, { true }, gameChoice = peanuts, fileName = "Game.nsp")?.packageName)
        assertEquals(peanuts, Emulation.resolveEmulator(switch, { it == peanuts }, fileName = "Game.nsp")?.packageName)
    }

    /** Reddit, 2.0.0: Eden Nightly installed, yet Play said no Switch emulator was installed. */
    @Test
    fun edenNightlyAndOtherEdenBuildsPlaySwitchDumps() {
        val builds = mapOf(
            "dev.eden.eden_emulator.nightly" to "Eden Nightly",
            "dev.legacy.eden_emulator" to "Eden Legacy",
            "dev.legacy.eden_emulator.nightly" to "Eden Legacy Nightly",
        )
        for ((pkg, name) in builds) {
            val eden = Emulation.resolveEmulator(switch, { it == pkg }, fileName = "Game.xci")
            assertEquals(pkg, eden?.packageName)
            assertEquals(name, Emulation.emulatorName(pkg))
            assertTrue("kept out of the Android tab", pkg in Emulation.emulatorPackages)
            val intent = Emulation.intent(eden!!, Uri.parse("content://x/document/primary%3AROMs%2Fswitch%2FGame.xci"), "primary:ROMs/switch/Game.xci", "Game")
            assertEquals("$pkg/org.yuzu.yuzu_emu.activities.EmulationActivity", intent.component!!.flattenToString())
            assertEquals("android.nfc.action.TECH_DISCOVERED", intent.action)
        }
        assertEquals("dev.eden.eden_emulator.nightly", Emulation.resolveEmulator(switch, { it == "dev.eden.eden_emulator.nightly" }, fileName = "Game.nsz")?.packageName)
    }

    @Test
    fun kenjiNxGetsTheGameInItsBootPath() {
        val kenji = Emulation.resolveEmulator(switch, { it == "org.kenjinx.android" }, fileName = "Game.nsp")!!
        val uri = Uri.parse("content://x/document/primary%3AROMs%2Fswitch%2FGame.nsp")
        val intent = Emulation.intent(kenji, uri, "primary:ROMs/switch/Game.nsp", "Game")
        assertEquals("org.kenjinx.android/org.kenjinx.android.MainActivity", intent.component!!.flattenToString())
        assertEquals("org.kenjinx.android.LAUNCH_GAME", intent.action)
        assertEquals(uri.toString(), intent.getStringExtra("bootPath"))
        assertEquals("Kenji-NX", Emulation.emulatorName("org.kenjinx.android"))
    }

    @Test
    fun noEmulatorNamesOnlyTheAppsThatOpenTheFile() {
        assertEquals("No emulator for Nintendo Switch is installed. Install Eden, Eden Duo or Kenji-NX.", Emulation.missingEmulatorMessage(switch, "Game.xci"))
        assertEquals("No emulator for Nintendo Switch is installed. Install Peanuts Native or Banana Native.", Emulation.missingEmulatorMessage(switch, "Game.nup"))
    }

    @Test
    fun aPeanutsEntryAlsoCarriesItsTitleId() {
        assertEquals("01007EF00011E000", Emulation.nutshellTitleId("/storage/emulated/0/ROMs/switch/Zelda [01007ef00011e000].nutshell"))
        assertEquals(null, Emulation.nutshellTitleId("/storage/emulated/0/ROMs/switch/Zelda [01007EF00011E000].nup"))
    }

    @Test
    fun aGameStartsThroughTheAppsLaunchAliasWithItsPath() {
        val banana = Emulation.resolveEmulator(switch, { it == "dev.bananative.android" })!!
        val intent = Emulation.intent(banana, Uri.parse("content://x/document/primary%3AROMs%2Fswitch%2Fgame.nup"), "primary:ROMs/switch/game.nup", "Game")

        assertEquals("dev.bananative.android/dev.bananative.android.Launch", intent.component!!.flattenToString())
        assertEquals("/storage/emulated/0/ROMs/switch/game.nup", intent.getStringExtra("game"))
    }

    /** LumenDo: Peanuts can't open an encrypted dump by its path; with the title ID it starts the game built from it. */
    @Test
    fun aDumpGivenToPeanutsCarriesItsGamesTitleId() {
        fun titleId(pkg: String, name: String): String? {
            val app = Emulation.resolveEmulator(switch, { it == pkg }, fileName = name)!!
            return Emulation.intent(app, Uri.parse("content://x/document/game"), "primary:ROMs/switch/$name", "Game").getStringExtra("title_id")
        }
        val peanuts = "dev.nxnative.android.peanuts"
        assertEquals("01007EF00011E000", titleId(peanuts, "Zelda [01007ef00011e000][v0].nsp"))
        assertEquals("0100152000022000", titleId(peanuts, "Mario Kart [0100152000022800+0100152000022000].nsp"))
        assertEquals(null, titleId(peanuts, "Zelda.nsp"))
        assertEquals(null, titleId("dev.bananative.android", "Zelda [01007EF00011E000].nsp"))
    }
}
