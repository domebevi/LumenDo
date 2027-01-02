package dev.odinportal.lumen.core.emulators

import android.view.MotionEvent
import dev.odinportal.lumen.core.library.GameEntry
import dev.odinportal.lumen.core.library.GameSource
import dev.odinportal.lumen.core.retro.ConfigText
import dev.odinportal.lumen.core.retro.EmulatorFiles
import dev.odinportal.lumen.core.saves.SaveBundle
import dev.odinportal.lumen.core.saves.SavesFolder
import dev.odinportal.lumen.privileged.LeftoverEnd
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** LumenDo (user, 2027-01-01): what emulators are given before their games start, and RetroArch's saves by platform. */
@RunWith(RobolectricTestRunner::class)
class EmulatorEssentialsTest {
    private val disk = mutableMapOf<String, String>()
    private var leftover = LeftoverEnd.ENDED
    private var writes = 0
    private val files = object : EmulatorFiles {
        override suspend fun read(paths: List<String>) = paths.map { disk[it]?.toByteArray() }
        override suspend fun copy(files: List<Pair<String, String>>) = true.also { files.forEach { (from, to) -> disk[from]?.let { disk[to] = it } } }
        override suspend fun write(files: List<Pair<String, ByteArray>>) = true.also { files.forEach { (path, bytes) -> disk[path] = String(bytes); writes++ } }
    }
    private val editor = EmulatorFileEditor(files) { leftover }
    private val axes = mapOf(
        MotionEvent.AXIS_X to -1f..1f, MotionEvent.AXIS_Y to -1f..1f, MotionEvent.AXIS_Z to -1f..1f, MotionEvent.AXIS_RZ to -1f..1f,
        MotionEvent.AXIS_GAS to 0f..1f, MotionEvent.AXIS_BRAKE to 0f..1f, MotionEvent.AXIS_HAT_X to -1f..1f, MotionEvent.AXIS_HAT_Y to -1f..1f,
    )
    private val odin = PadDevice("Odin Controller", 1, emptySet(), axes)
    private val pro = PadDevice("Pro Controller", 2, emptySet(), axes)
    private var pads: Pads? = Pads(odin, listOf(odin))
    private val data = "/storage/emulated/0/Android/data"

    private fun launch(app: String) = runBlocking { EmulatorEssentials(editor, { null }) { pads }.beforeLaunch(app) }

    private val dolphin = "$data/com.joeyos.dolphinemu/files/Config"
    private fun pad(key: String, section: String = "GCPad1") = ConfigText.get(disk.getValue("$dolphin/GCPadNew.ini"), section, key)

    @Test
    fun dolphinGetsVulkanAndTheBuiltInControls() {
        assertEquals("never opened", EmulatorEdit.NOT_SET_UP, launch("com.joeyos.dolphinemu"))
        assertTrue(disk.isEmpty())
        disk["$dolphin/Dolphin.ini"] = "[Core]\nCPUThread = True\nGFXBackend = OGL\n"
        assertEquals(EmulatorEdit.DONE, launch("com.joeyos.dolphinemu"))
        assertEquals("[Core]\nCPUThread = True\nGFXBackend = Vulkan\n", disk["$dolphin/Dolphin.ini"])
        assertEquals("Android/1/Odin Controller", pad("Device"))
        assertEquals("by place, as on GameCube's", "`Button X`" to "`Button B`", pad("Buttons/B") to pad("Buttons/X"))
        assertEquals("`Axis 1-`" to "`Axis 14-`", pad("Main Stick/Up") to pad("C-Stick/Up"))
        assertEquals("`Axis 23+`" to "`Axis 16-`", pad("Triggers/L-Analog") to pad("D-Pad/Up"))
        val wii = disk.getValue("$dolphin/WiimoteNew.ini")
        assertEquals("Nunchuk" to "`Axis 22+`", ConfigText.get(wii, "Wiimote1", "Extension") to ConfigText.get(wii, "Wiimote1", "Buttons/B"))
        writes = 0
        assertEquals(EmulatorEdit.DONE, launch("com.joeyos.dolphinemu"))
        assertEquals("nothing left to write", 0, writes)
    }

    @Test
    fun triggersOnZAndRzLeaveTheRightStickOnRxAndRy() {
        val other = axes - MotionEvent.AXIS_GAS - MotionEvent.AXIS_BRAKE +
            mapOf(MotionEvent.AXIS_Z to 0f..1f, MotionEvent.AXIS_RZ to 0f..1f, MotionEvent.AXIS_RX to -1f..1f, MotionEvent.AXIS_RY to -1f..1f)
        pads = odin.copy(axes = other).let { Pads(it, listOf(it)) }
        disk["$dolphin/Dolphin.ini"] = "[Core]\n"
        launch("com.joeyos.dolphinemu")
        assertEquals("`Axis 13-`" to "`Button L2`", pad("C-Stick/Up") to pad("Triggers/L-Analog"))
    }

    @Test
    fun thePlayersOwnMappingStaysAndOnlyItsNumberFollows() {
        disk["$dolphin/Dolphin.ini"] = "[Core]\nGFXBackend = Vulkan\n"
        disk["$dolphin/GCPadNew.ini"] = "[GCPad1]\nDevice = Android/1/Odin Controller\nButtons/A = `Button Y`\n"
        pads = odin.copy(number = 3).let { Pads(it, listOf(it)) }
        launch("com.joeyos.dolphinemu")
        assertEquals("[GCPad1]\nDevice = Android/3/Odin Controller\nButtons/A = `Button Y`\n", disk["$dolphin/GCPadNew.ini"])
        // mapped to one that isn't connected: nothing would answer
        disk["$dolphin/GCPadNew.ini"] = "[GCPad1]\nDevice = Android/1/Pro Controller\nButtons/A = `Button Y`\nOptions/Always Connected = True\n"
        launch("com.joeyos.dolphinemu")
        assertEquals("Android/3/Odin Controller" to "`Button A`", pad("Device") to pad("Buttons/A"))
        assertEquals("what Lumen doesn't set stays", "True", pad("Options/Always Connected"))
        disk["$dolphin/GCPadNew.ini"] = "[GCPad1]\nDevice = Android/2/Pro Controller\nButtons/A = `Button Y`\n"
        pads = Pads(odin, listOf(odin, pro))
        launch("com.joeyos.dolphinemu")
        assertEquals("connected, it is the player's choice", "Android/2/Pro Controller", pad("Device"))
    }

    /** As in the user's own file: each key names its controller, and Players 2 to 4 wait for one like the built-in one. */
    @Test
    fun keysThatNameTheirControllerFollowItToo() {
        disk["$dolphin/Dolphin.ini"] = "[Core]\nGFXBackend = Vulkan\n"
        fun section(player: Int, built: Int = player) = "[GCPad$player]\nDevice = Android/$built/Odin Controller\n" +
            "Buttons/A = `Android/$built/Odin Controller:Button A` | `Android/$player/Pro Controller:Button B`\n"
        disk["$dolphin/GCPadNew.ini"] = section(1) + section(2)
        val moved = odin.copy(number = 3)
        pads = Pads(moved, listOf(moved))
        launch("com.joeyos.dolphinemu")
        assertEquals(section(1, built = 3) + section(2), disk["$dolphin/GCPadNew.ini"])
        // the built-in one doesn't become Player 2 too
        pads = Pads(moved, listOf(moved, pro), Pads.made(listOf(2), moved, listOf(moved, pro)))
        launch("com.joeyos.dolphinemu")
        assertEquals("Android/1/LumenDo Player 2" to "`Button A`", pad("Device", "GCPad2") to pad("Buttons/A", "GCPad2"))
    }

    @Test
    fun lumensPlayersHaveAPortEachAndTheNumberAndroidWillGiveThem() {
        val connected = listOf(odin, pro, pro.copy(number = 4))
        pads = Pads(odin, connected, Pads.made(listOf(3, 2), odin, connected))
        disk["$dolphin/Dolphin.ini"] = "[Core]\nSIDevice1 = 0\nSIDevice2 = 12\n"
        launch("com.joeyos.dolphinemu")
        assertEquals("Android/3/LumenDo Player 2", pad("Device", "GCPad2"))
        assertEquals("Android/5/LumenDo Player 3", pad("Device", "GCPad3"))
        assertEquals("`Button A`", pad("Buttons/A", "GCPad3"))
        val ini = disk.getValue("$dolphin/Dolphin.ini")
        assertEquals("an adapter stays", "6" to "12", ConfigText.get(ini, "Core", "SIDevice1") to ConfigText.get(ini, "Core", "SIDevice2"))
    }

    @Test
    fun anOpenEmulatorOrUnknownControllersChangeNothing() {
        disk["$dolphin/Dolphin.ini"] = "[Core]\nGFXBackend = Vulkan\n"
        pads = null
        assertEquals(EmulatorEdit.DONE, launch("com.joeyos.dolphinemu"))
        assertNull(disk["$dolphin/GCPadNew.ini"])
        pads = Pads(odin, listOf(odin))
        leftover = LeftoverEnd.OPEN
        assertEquals(EmulatorEdit.OPEN, launch("com.joeyos.dolphinemu"))
        assertNull(disk["$dolphin/GCPadNew.ini"])
    }

    @Test
    fun retroArchGetsVulkanAndAMemoryCardPerDreamcastGame() {
        val app = "$data/com.retroarch.aarch64/files"
        disk["$app/retroarch.cfg"] = "video_driver = \"gl\"\nrgui_config_directory = \"/storage/1234-ABCD/SYSTEMS/RetroArch/config\"\n"
        assertEquals(EmulatorEdit.DONE, launch("com.retroarch.aarch64"))
        assertEquals("vulkan", ConfigText.get(disk.getValue("$app/retroarch.cfg"), null, "video_driver"))
        val options = "/storage/1234-ABCD/SYSTEMS/RetroArch/config/Flycast/Flycast.opt"
        assertNull("its folder may not be there yet", disk[options])
        assertEquals("before the core has options of its own", "All VMUs", ConfigText.get(disk.getValue("$app/retroarch-core-options.cfg"), null, "reicast_per_content_vmus"))
        disk[options] = "reicast_internal_resolution = \"640x480\"\nreicast_per_content_vmus = \"disabled\"\n"
        launch("com.retroarch.aarch64")
        assertEquals("reicast_internal_resolution = \"640x480\"\nreicast_per_content_vmus = \"All VMUs\"\n", disk[options])
    }

    private fun gba(core: String = "mgba") = GameEntry(
        id = "rom:1", title = "Metroid", packageName = "com.retroarch.aarch64", component = null, source = GameSource.EMULATION,
        lastPlayedAtMillis = null, totalPlayMillis = 0L,
        launchExtras = mapOf("system" to "gba", "emulator" to "com.retroarch.aarch64/$core", "document_id" to "1234-ABCD:ROMS/gba/Metroid.gba"),
    )

    /** The window of the user's own `gba.png`: 960 x 720, with a grid over the game and a solid frame around it. */
    private fun frame() = OverlayPicture(960, 720) { i -> if (i % 960 in 30 until 930 && i / 960 in 60 until 660) 120 else 255 }

    @Test
    fun anOverlayNamedAsItsConsoleIsUsedWithTheGameInItsWindow() {
        val app = "$data/com.retroarch.aarch64/files"
        val config = "/storage/1234-ABCD/SYSTEMS/RetroArch/config"
        val overlays = "/storage/emulated/0/RetroArch/overlays"
        disk["$app/retroarch.cfg"] = "rgui_config_directory = \"$config\"\n"
        disk["$overlays/gba.cfg"] = "overlays = 1\noverlay0_overlay = gba.png\noverlay0_full_screen = true\n"
        disk["$overlays/gba.png"] = "picture"
        fun play(game: GameEntry = gba()) = runBlocking { RetroArchOverlays(editor, { 1920 to 1080 }) { frame() }.beforeLaunch(game) }
        fun key(name: String) = ConfigText.get(disk.getValue("$config/mGBA/gba.cfg"), null, name)
        play()
        assertNull("mGBA's folder isn't there until it has run", disk["$config/mGBA/gba.cfg"])
        disk["$config/mGBA/mGBA.opt"] = "mgba_gb_colors = \"Grayscale\"\n"
        play()
        assertEquals("$overlays/gba.cfg", key("input_overlay"))
        // 4:3 on 16:9: three quarters of the width
        assertEquals("-0.333333", key("input_overlay_aspect_adjust_landscape"))
        assertEquals(listOf("23", "1350", "900", "285", "90"), listOf("aspect_ratio_index").plus(listOf("width", "height", "x", "y").map { "custom_viewport_$it" }).map(::key))
        // one chosen by hand stays, for the folder or for the core
        disk["$config/mGBA/gba.cfg"] = "input_overlay = \"/mine.cfg\"\n"
        play()
        assertEquals("input_overlay = \"/mine.cfg\"\n", disk["$config/mGBA/gba.cfg"])
        disk["$config/VBA Next/VBA Next.cfg"] = "input_overlay = \"/mine.cfg\"\n"
        play(gba("vba_next"))
        assertNull(disk["$config/VBA Next/gba.cfg"])
    }

    @Test
    fun ppssppAndArmsx2GetVulkanButSoftwareStays() {
        disk["/storage/emulated/0/PSP/SYSTEM/ppsspp.ini"] = "[Graphics]\nGraphicsBackend = 0 (OPENGL)\n"
        assertEquals(EmulatorEdit.DONE, launch("org.ppsspp.ppsspp"))
        assertEquals("[Graphics]\nGraphicsBackend = 3 (VULKAN)\n", disk["/storage/emulated/0/PSP/SYSTEM/ppsspp.ini"])
        val path = "/data/user/0/com.armsx2/shared_prefs/ARMSX2.xml"
        fun xml(renderer: String) = "<map>\n    <string name=\"config.global\">{&quot;renderer&quot;:&quot;$renderer&quot;}</string>\n</map>"
        disk[path] = xml("opengl")
        launch("com.armsx2")
        assertEquals(xml("vulkan"), disk[path])
        disk[path] = xml("software")
        launch("com.armsx2")
        assertEquals(xml("software"), disk[path])
    }

    private class Folder(val files: MutableMap<String, Pair<String, Long>>) : SavesFolder {
        var full = false
        var gone = false
        override suspend fun list() = if (gone) throw IllegalArgumentException("gone") else files.map { (path, file) -> SaveBundle.SaveFile(path, file.second) }
        override suspend fun read(path: String) = files[path]?.first?.toByteArray()
        override suspend fun write(path: String, bytes: ByteArray): Boolean {
            if (full) return false
            files[path] = String(bytes) to 99L
            return true
        }
    }

    private val cfg = "$data/com.retroarch.aarch64/files/retroarch.cfg"
    private val saves = Folder(
        mutableMapOf(
            "Snes9x/Zelda.srm" to ("new" to 20L), "bsnes/Zelda.srm" to ("old" to 10L), "Gambatte/Tetris.srm" to ("gb" to 1L),
            "FCEUmm/Tetris.srm" to ("nes" to 2L), "Flycast/Sonic.A1.bin" to ("vmu" to 1L), "Snes9x/Gone.srm" to ("x" to 1L),
        ),
    )
    private val states = Folder(mutableMapOf("Snes9x/Zelda.state.auto" to ("state" to 1L)))

    private var games = listOf("snes/Zelda.sfc", "gb/Tetris.gb", "nes/Tetris.nes", "dreamcast/Sonic.chd")

    private fun retroArchSaves(systems: String = "content://com.android.externalstorage.documents/tree/1234-ABCD%3ASYSTEMS") = RetroArchSaves(
        editor, { leftover }, { systems },
        { if (it.toString().endsWith("states")) states else saves },
        { games.map { "1234-ABCD:ROMS/$it" } },
    )

    private fun set(from: RetroArchSaves = retroArchSaves()) = runBlocking { from.set("com.retroarch.aarch64") }

    private fun writeCfg() {
        val home = "/storage/1234-ABCD/SYSTEMS/RetroArch"
        disk[cfg] = "savefile_directory = \"$home/saves\"\nsavestate_directory = \"$home/states\"\nsort_savefiles_enable = \"true\"\n"
    }

    @Test
    fun savesAreCopiedToTheirPlatformsFolderBeforeRetroArchLooksThere() {
        writeCfg()
        val before = saves.files.toMap()
        assertEquals(SavesByPlatform.Set(copied = 5, left = 1), set())
        assertEquals("the last one played", "new", saves.files["snes/Zelda.srm"]?.first)
        assertEquals("gb" to "nes", saves.files["gb/Tetris.srm"]?.first to saves.files["nes/Tetris.srm"]?.first)
        assertEquals("vmu", saves.files["dreamcast/Sonic.A1.bin"]?.first)
        assertEquals("state", states.files["snes/Zelda.state.auto"]?.first)
        assertTrue("the old ones stay", before.all { (path, file) -> saves.files[path] == file })
        val text = disk.getValue(cfg)
        assertEquals("true" to "false", ConfigText.get(text, null, "sort_savefiles_by_content_enable") to ConfigText.get(text, null, "sort_savefiles_enable"))
        assertEquals(SavesByPlatform.On, set())
    }

    /** user, 2027-01-02: with no option for it. */
    @Test
    fun aGameStartsWithItsSavesByPlatformAndNoneIsWrittenOver() {
        writeCfg()
        saves.files["snes/Zelda.srm"] = "mine" to 5L
        fun start() = runBlocking { EmulatorEssentials(editor, { null }, saves = retroArchSaves()) { pads }.beforeLaunch("com.retroarch.aarch64", "snes") }
        games = emptyList()
        assertEquals(EmulatorEdit.DONE, start())
        assertFalse("whose they are isn't known yet", "gb/Tetris.srm" in saves.files)
        assertNull(ConfigText.get(disk.getValue(cfg), null, "sort_savefiles_by_content_enable"))
        games = listOf("snes/Zelda.sfc", "gb/Tetris.gb", "nes/Tetris.nes")
        start()
        assertEquals("mine" to "new", saves.files["snes/Zelda.srm"]?.first to saves.files["Snes9x/Zelda.srm"]?.first)
        assertEquals("gb", saves.files["gb/Tetris.srm"]?.first)
        assertEquals("true", ConfigText.get(disk.getValue(cfg), null, "sort_savefiles_by_content_enable"))
    }

    @Test
    fun withASaveThatCantBeCopiedNothingIsSet() {
        writeCfg()
        val text = disk.getValue(cfg)
        saves.gone = true
        assertEquals(SavesByPlatform.Failed(EmulatorEdit.FAILED), set())
        saves.gone = false
        states.full = true
        assertEquals(SavesByPlatform.Failed(EmulatorEdit.FAILED), set())
        leftover = LeftoverEnd.OPEN
        assertEquals(SavesByPlatform.Failed(EmulatorEdit.OPEN), set())
        assertEquals(SavesByPlatform.NotInSystems, set(retroArchSaves("content://com.android.externalstorage.documents/tree/primary%3ASYSTEMS")))
        assertEquals(text, disk[cfg])
        assertFalse("another platform's", RetroArchSaves.target("PSP/SAVEDATA/x/DATA.BIN", emptyMap()) != null)
    }
}
