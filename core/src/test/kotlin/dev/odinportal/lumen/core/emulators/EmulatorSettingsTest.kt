package dev.odinportal.lumen.core.emulators

import android.net.Uri
import dev.odinportal.lumen.core.library.SafLocation
import dev.odinportal.lumen.core.retro.EmulatorFiles
import dev.odinportal.lumen.privileged.LeftoverEnd
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** LumenDo: the emulators' own settings from a platform's page; everything else in their files stays as it was. */
@RunWith(RobolectricTestRunner::class)
class EmulatorSettingsTest {
    private val disk = mutableMapOf<String, String>()
    private var leftover = LeftoverEnd.ENDED
    private var spoil = false

    private val files = object : EmulatorFiles {
        override suspend fun read(paths: List<String>) = paths.map { disk[it]?.toByteArray() }
        override suspend fun copy(files: List<Pair<String, String>>) = true.also { files.forEach { (from, to) -> disk[from]?.let { disk[to] = it } } }
        override suspend fun write(files: List<Pair<String, ByteArray>>) = true.also {
            files.forEach { (path, bytes) -> disk[path] = if (spoil) "half" else String(bytes) }
            spoil = false
        }
    }
    private val settings = EmulatorSettings(EmulatorFileEditor(files) { leftover }) { null }
    private val data = "/storage/emulated/0/Android/data"

    private fun read(choice: String, system: String) = runBlocking { settings.read(choice, system) }
    private fun resolution(choice: String, system: String, value: EmulatorResolution) = runBlocking { settings.setResolution(choice, system, value) }
    private fun shape(choice: String, system: String, value: ScreenShape) = runBlocking { settings.setShape(choice, system, value) }

    @Test
    fun dolphinsShapeIsGameCubesAloneAndItsResolutionBoths() {
        val app = "com.joeyos.dolphinemu"
        val user = "$data/$app/files"
        assertNull("never opened", read(app, "gc"))
        assertEquals(EmulatorEdit.NOT_SET_UP, resolution(app, "gc", EmulatorResolution.P1080))
        disk["$user/Config/Dolphin.ini"] = "[Core]\n"
        assertEquals(EmulatorDisplay(EmulatorResolution.ORIGINAL, ScreenShape.ORIGINAL), read(app, "gc")!!.display)
        disk["$user/Config/GFX.ini"] = "[Settings]\nShaderCompilationMode = 2\nInternalResolution = 5\n"
        assertNull("5x is the player's own", read(app, "gc")!!.display.resolution)
        assertEquals(EmulatorEdit.DONE, resolution(app, "wii", EmulatorResolution.P1080))
        assertEquals("[Settings]\nShaderCompilationMode = 2\nInternalResolution = 3\n", disk["$user/Config/GFX.ini"])
        assertEquals(EmulatorEdit.DONE, shape(app, "gc", ScreenShape.WIDESCREEN))
        assertEquals("[Video_Settings]\nAspectRatio = 1\nwideScreenHack = True\n", disk["$user/GameSettings/G.ini"])
        assertEquals(EmulatorDisplay(EmulatorResolution.P1080, ScreenShape.WIDESCREEN), read(app, "gc")!!.display)
        val wii = read(app, "wii")!!
        assertTrue("Wii games are wide themselves", wii.shapes.isEmpty())
        assertEquals(EmulatorEdit.FAILED, shape(app, "wii", ScreenShape.FILL))
        assertEquals("$user/GC", read(app, "gc")!!.savesFolder)
        assertEquals("$user/Wii/title", wii.savesFolder)
    }

    @Test
    fun armsx2KeepsItsOtherSettingsInTheSameText() {
        val path = "/data/user/0/com.armsx2/shared_prefs/ARMSX2.xml"
        disk[path] = "<map>\n    <string name=\"systemDir\">/storage/1234-ABCD/PS2 è</string>\n</map>"
        assertEquals("nothing chosen in it yet", EmulatorEdit.NOT_SET_UP, resolution("com.armsx2", "ps2", EmulatorResolution.P720))
        disk[path] = "<map>\n    <string name=\"systemDir\">/storage/1234-ABCD/PS2 è</string>\n" +
            "    <string name=\"config.global\">{&quot;name&quot;:&quot;è &lt;b&gt; &amp;&quot;,&quot;upscaleFloat&quot;:1.75}</string>\n    <boolean name=\"x\" value=\"true\" />\n</map>"
        assertEquals(EmulatorDisplay(null, ScreenShape.ORIGINAL), read("com.armsx2", "ps2")!!.display)
        assertEquals(EmulatorEdit.DONE, resolution("com.armsx2", "ps2", EmulatorResolution.P1080))
        assertEquals(EmulatorEdit.DONE, shape("com.armsx2", "ps2", ScreenShape.WIDESCREEN))
        val now = read("com.armsx2", "ps2")!!
        assertEquals(EmulatorDisplay(EmulatorResolution.P1080, ScreenShape.WIDESCREEN), now.display)
        assertEquals("/storage/1234-ABCD/PS2 è/memcards", now.savesFolder)
        val xml = disk.getValue(path)
        assertTrue(xml, "&quot;name&quot;:&quot;è &lt;b&gt; &amp;&quot;" in xml)
        assertTrue(xml, xml.startsWith("<map>\n    <string name=\"systemDir\">/storage/1234-ABCD/PS2 è</string>\n") && xml.endsWith("</string>\n    <boolean name=\"x\" value=\"true\" />\n</map>"))
    }

    @Test
    fun ppssppOffersOnlyTheResolution() {
        disk["/storage/emulated/0/PSP/SYSTEM/ppsspp.ini"] = "[Graphics]\r\nInternalResolution = 2\r\n[Sound]\r\n"
        val before = read("org.ppsspp.ppsspp", "psp")!!
        assertNull(before.display.resolution)
        assertTrue(before.shapes.isEmpty())
        assertEquals("/storage/emulated/0/PSP/SAVEDATA", before.savesFolder)
        assertEquals(EmulatorEdit.DONE, resolution("org.ppsspp.ppsspp", "psp", EmulatorResolution.P1080))
        assertEquals("[Graphics]\r\nInternalResolution = 4\r\n[Sound]\r\n", disk["/storage/emulated/0/PSP/SYSTEM/ppsspp.ini"])
    }

    @Test
    fun edenReadsAValueOnlyOnceItIsNotItsDefault() {
        val app = "dev.eden.eden_emulator"
        val path = "$data/$app/files/config/config.ini"
        disk[path] = "[Renderer]\nresolution_setup\\default=true\nresolution_setup=3\n[System]\nuse_docked_mode\\default=true\nuse_docked_mode=0\n"
        assertEquals(EmulatorResolution.P720, read(app, "switch")!!.display.resolution)
        assertEquals(EmulatorEdit.DONE, resolution(app, "switch", EmulatorResolution.P1080))
        assertEquals("[Renderer]\nresolution_setup\\default = false\nresolution_setup = 5\n[System]\nuse_docked_mode\\default=true\nuse_docked_mode=0\n", disk[path])
        // docked, the same scale draws more
        disk[path] = "[Renderer]\n[System]\nuse_docked_mode\\default=false\nuse_docked_mode=1\n[Paths]\nsave_directory=/storage/1234-ABCD/SYSTEMS/Eden\n"
        val docked = read(app, "switch")!!
        assertEquals(EmulatorResolution.P1080, docked.display.resolution)
        assertEquals("/storage/1234-ABCD/SYSTEMS/Eden/user/save", docked.savesFolder)
    }

    @Test
    fun retroArchChangesOnlyTheCoreThePlatformPlaysIn() {
        val app = "com.retroarch.aarch64"
        val main = "$data/$app/files/retroarch.cfg"
        val core = "/storage/emulated/0/RetroArch/config/Flycast/Flycast"
        disk[main] = "aspect_ratio_index = \"22\"\nrgui_config_directory = \"default\"\nsavefile_directory = \"/storage/1234-ABCD/SYSTEMS/RetroArch\"\n"
        assertNull("no game played with the core yet", read("$app/flycast", "dreamcast"))
        assertFalse("a 2D core has nothing to choose", settings.supports("$app/mgba", "gba"))
        disk["$core.opt"] = "reicast_region = \"Europe\"\nreicast_internal_resolution = \"640x480\"\n"
        assertEquals(EmulatorDisplay(EmulatorResolution.ORIGINAL, ScreenShape.ORIGINAL), read("$app/flycast", "dreamcast")!!.display)
        assertEquals(EmulatorEdit.DONE, resolution("$app/flycast", "dreamcast", EmulatorResolution.P1080))
        assertEquals(EmulatorEdit.DONE, shape("$app/flycast", "dreamcast", ScreenShape.FILL))
        assertEquals("reicast_region = \"Europe\"\nreicast_internal_resolution = \"1440x1080\"\n", disk["$core.opt"])
        assertEquals("aspect_ratio_index = \"24\"", disk.getValue("$core.cfg").trim())
        assertTrue("other platforms keep theirs", disk.getValue(main).startsWith("aspect_ratio_index = \"22\""))
        assertEquals("/storage/1234-ABCD/SYSTEMS/RetroArch", read("$app/flycast", "dreamcast")!!.savesFolder)
    }

    @Test
    fun anOpenEmulatorAndAFailedWriteLeaveTheFileAsItWas() {
        val path = "/storage/emulated/0/PSP/SYSTEM/ppsspp.ini"
        val ini = "[Graphics]\nInternalResolution = 2\n"
        disk[path] = ini
        leftover = LeftoverEnd.OPEN
        assertEquals(EmulatorEdit.OPEN, resolution("org.ppsspp.ppsspp", "psp", EmulatorResolution.P720))
        assertEquals(ini, disk[path])
        leftover = LeftoverEnd.ENDED
        spoil = true
        assertEquals(EmulatorEdit.FAILED, resolution("org.ppsspp.ppsspp", "psp", EmulatorResolution.P720))
        assertEquals(ini, disk[path])
        assertEquals(ini, disk["$path.lumendo.bak"])
    }

    @Test
    fun aSavesFolderIsReachedThroughTheGrantedFolderAroundIt() {
        val tree = Uri.parse("content://com.android.externalstorage.documents/tree/1234-ABCD%3ASYSTEMS")
        val inside = EmulatorSettings.folderInside(tree, "/storage/1234-ABCD/SYSTEMS/Dolphin/GC")!!
        assertEquals("1234-ABCD:SYSTEMS/Dolphin/GC", SafLocation.documentId(inside))
        assertEquals(tree, SafLocation.grantUri(inside))
        assertEquals("1234-ABCD:SYSTEMS", SafLocation.documentId(EmulatorSettings.folderInside(tree, "/storage/1234-ABCD/SYSTEMS")!!))
        assertNull(EmulatorSettings.folderInside(tree, "/storage/1234-ABCD/OTHER/x"))
        assertEquals("Android doesn't tell them apart", "1234-ABCD:SYSTEMS/GC", SafLocation.documentId(EmulatorSettings.folderInside(tree, "/storage/1234-ABCD/Systems/GC")!!))
        val card = Uri.parse("content://com.android.externalstorage.documents/tree/1234-ABCD%3A")
        assertEquals("1234-ABCD:PSP", SafLocation.documentId(EmulatorSettings.folderInside(card, "/storage/1234-ABCD/PSP")!!))
    }

    @Test
    fun thePickerOpensOnTheEmulatorsFolderOnlyWhereItCanGo() {
        val root = "content://com.android.externalstorage.documents/document/"
        assertEquals(root + "1234-ABCD%3ASYSTEMS%2FDolphin%2FGC", EmulatorSettings.pickerStart("/storage/1234-ABCD/SYSTEMS/Dolphin/GC").toString())
        assertEquals(root + "primary%3APSP", EmulatorSettings.pickerStart("/storage/emulated/0/PSP").toString())
        assertNull(EmulatorSettings.pickerStart("$data/dev.eden.eden_emulator/files/nand"))
        assertNull(EmulatorSettings.pickerStart("/data/user/0/com.armsx2/files"))
    }

    /** user, 2026-12-30: Systems holds a folder per emulator, BIOS the files RetroArch's cores need. */
    @Test
    fun eachEmulatorSaysWhereItsDataIs() {
        fun folders(app: String) = runBlocking { settings.folders(app) }
        val retroArch = "com.retroarch.aarch64"
        val cfg = "$data/$retroArch/files/retroarch.cfg"
        for (app in listOf(retroArch, "com.armsx2", "com.joeyos.dolphinemu", "org.ppsspp.ppsspp", "com.github.stenzek.duckstation")) assertNull(app, folders(app))

        disk[cfg] = "savefile_directory = \"/storage/1234-ABCD/Systems/RetroArch/saves è\"\nsystem_directory = \"/storage/1234-ABCD/BIOS\"\n"
        assertEquals(EmulatorFolders("/storage/1234-ABCD/Systems/RetroArch/saves è", "/storage/1234-ABCD/BIOS"), folders(retroArch))
        assertEquals("a core without settings here", "/storage/1234-ABCD/Systems/RetroArch/saves è", runBlocking { settings.savesFolder("$retroArch/snes9x", "snes") })
        disk[cfg] = "savefile_directory = \"default\"\n"
        assertEquals(EmulatorFolders("/storage/emulated/0/RetroArch/saves", "/storage/emulated/0/RetroArch/system"), folders(retroArch))
        disk[cfg] = "savefiles_in_content_dir = \"true\"\n"
        assertNull("beside the games", folders(retroArch))

        disk["/data/user/0/com.armsx2/shared_prefs/ARMSX2.xml"] = "<map><string name=\"systemDir\">/storage/1234-ABCD/Systems/ARMSX2</string></map>"
        disk["/storage/1234-ABCD/Systems/ARMSX2/PCSX2-Android.ini"] = "[UI]\n"
        assertEquals(EmulatorFolders("/storage/1234-ABCD/Systems/ARMSX2"), folders("com.armsx2"))
        disk["/data/user/0/org.ppsspp.ppsspp/files/memstick_dir.txt"] = "/storage/1234-ABCD/Systems/PPSSPP"
        disk["/storage/1234-ABCD/Systems/PPSSPP/PSP/SYSTEM/ppsspp.ini"] = "[Graphics]\n"
        assertEquals(EmulatorFolders("/storage/1234-ABCD/Systems/PPSSPP/PSP"), folders("org.ppsspp.ppsspp"))
        disk["/data/user/0/org.ppsspp.ppsspp/files/memstick_dir.txt"] = "/storage/1234-ABCD/Old/PPSSPP"
        assertEquals("the folder it names is gone", EmulatorFolders("/storage/1234-ABCD/Old/PPSSPP/PSP", there = false), folders("org.ppsspp.ppsspp"))
    }
}
