package dev.odinportal.lumen.core.emulators

import android.net.Uri
import dev.odinportal.lumen.core.library.FolderEntry
import dev.odinportal.lumen.core.library.SafLocation
import dev.odinportal.lumen.core.retro.EmulatorFiles
import dev.odinportal.lumen.privileged.LeftoverEnd
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** LumenDo (user, 2026-12-30): everything comes from ROMS, SYSTEMS and BIOS, and no file is ever moved. */
@RunWith(RobolectricTestRunner::class)
class SystemsFolderTest {
    /** Every file there is, by path; a folder is there while something is in it. */
    private val disk = mutableMapOf<String, String>()
    private val files = object : EmulatorFiles {
        override suspend fun read(paths: List<String>) = paths.map { disk[it]?.toByteArray() }
        override suspend fun copy(files: List<Pair<String, String>>) = true.also { files.forEach { (from, to) -> disk[from]?.let { disk[to] = it } } }
        override suspend fun write(files: List<Pair<String, ByteArray>>) = true.also { files.forEach { (path, bytes) -> disk[path] = String(bytes) } }
    }
    private val card = "/storage/1234-ABCD"
    private var systems: String? = tree("SYSTEMS")
    private var emulator: String? = null
    private val editor = EmulatorFileEditor(files) { LeftoverEnd.ENDED }
    private val folder = SystemsFolder(
        editor = editor,
        settings = EmulatorSettings(editor) { null },
        systems = { systems },
        bios = { tree("BIOS") },
        roms = { tree("ROMS") },
        list = ::list,
        exists = { path -> if ("/Android/" in path) null else disk.keys.any { it.startsWith("$path/") } },
        emulatorOf = { emulator },
    )

    private fun tree(name: String) = "content://com.android.externalstorage.documents/tree/1234-ABCD%3A$name"

    private fun list(location: String): List<FolderEntry>? {
        val top = EmulatorSettings.pathOf(location)!!
        val inside = disk.keys.filter { it.startsWith("$top/") }.map { it.removePrefix("$top/") }.ifEmpty { return null }
        val id = SafLocation.documentId(Uri.parse(location))
        return inside.groupBy { it.substringBefore('/') }.map { (name, paths) ->
            FolderEntry(SafLocation.folderInside(Uri.parse(location), "$id/$name").toString(), name, isDirectory = paths.any { '/' in it })
        }
    }

    private fun plan(app: String) = runBlocking { folder.plan(app) }
    private fun apply(app: String) = runBlocking { folder.apply(app) }
    private fun saves(system: String) = runBlocking { folder.savesOf(system) }?.let(EmulatorSettings::pathOf)

    private val retroArch = "com.retroarch.aarch64"
    private val cfg = "/storage/emulated/0/Android/data/$retroArch/files/retroarch.cfg"
    private fun config() = disk.getValue(cfg)

    @Test
    fun retroArchLeavesAFolderThatIsGoneForTheOnesInSystemsAndBios() {
        disk[cfg] = "savefile_directory = \"$card/Saves/RetroArch\"\nsystem_directory = \"$card/Saves/bios\"\nvideo_smooth = \"true\"\n"
        disk["$card/SYSTEMS/RetroArch/saves/mGBA/Zelda.srm"] = "1"
        disk["$card/SYSTEMS/RetroArch/states/mGBA/Zelda.state"] = "1"
        disk["$card/BIOS/scph1001.bin"] = "1"
        val before = disk.keys.toSet()
        emulator = "$retroArch/mgba"
        assertNull("its saves are nowhere", saves("gba"))
        assertEquals(EmulatorPlan.Set(), plan(retroArch))
        assertEquals(EmulatorEdit.DONE, apply(retroArch))
        for ((key, path) in listOf("savefile_directory" to "SYSTEMS/RetroArch/saves", "savestate_directory" to "SYSTEMS/RetroArch/states", "system_directory" to "BIOS")) {
            assertTrue(config(), "$key = \"$card/$path\"" in config())
        }
        assertTrue("the rest stays", "video_smooth = \"true\"" in config())
        assertTrue("no config folder there", "rgui_config_directory" !in config())
        assertEquals("only a backup was made", before + "$cfg.lumendo.bak", disk.keys)
        assertEquals(EmulatorPlan.InPlace, plan(retroArch))
        assertEquals("$card/SYSTEMS/RetroArch/saves", saves("gba"))
    }

    @Test
    fun retroArchsSavesElsewhereArentLeftBehind() {
        disk[cfg] = "savefile_directory = \"$card/Old/saves\"\nsystem_directory = \"$card/BIOS\"\n"
        disk["$card/Old/saves/Zelda.srm"] = "1"
        disk["$card/BIOS/scph1001.bin"] = "1"
        disk["$card/SYSTEMS/ARMSX2/x"] = "1"
        assertEquals(EmulatorPlan.MakeFolder("RetroArch/saves"), plan(retroArch))
        // a states folder alone: the saves stay where they are
        disk["$card/SYSTEMS/RetroArch/states/a.state"] = "1"
        assertEquals(EmulatorPlan.Set(savesStay = true), plan(retroArch))
        assertEquals(EmulatorEdit.DONE, apply(retroArch))
        assertTrue(config(), "savefile_directory = \"$card/Old/saves\"" in config())
        // copied by the player: now they can be used from there
        disk["$card/SYSTEMS/RetroArch/saves/Zelda.srm"] = "1"
        assertEquals(EmulatorPlan.Set(), plan(retroArch))
    }

    @Test
    fun anEmulatorIsPointedAtItsFolderOnlyWhenItsDataIsThere() {
        val app = "com.armsx2"
        val prefs = "/data/user/0/$app/shared_prefs/ARMSX2.xml"
        disk[prefs] = "<map>\n    <string name=\"systemDir\">$card/Saves/ARMSX2</string>\n</map>"
        disk["$card/SYSTEMS/RetroArch/saves/a"] = "1"
        assertEquals(EmulatorPlan.MakeFolder("ARMSX2"), plan(app))
        disk["$card/SYSTEMS/armsx2/memcards/Mcd001.ps2"] = "1"
        assertEquals("saves alone aren't its data folder", EmulatorPlan.ChooseInApp("armsx2"), plan(app))
        disk["$card/SYSTEMS/armsx2/PCSX2-Android.ini"] = "[UI]\n"
        assertEquals(EmulatorPlan.Set(), plan(app))
        assertEquals(EmulatorEdit.DONE, apply(app))
        assertEquals("<map>\n    <string name=\"systemDir\">$card/SYSTEMS/armsx2</string>\n</map>", disk[prefs])
        assertEquals(EmulatorPlan.InPlace, plan(app))
        // picked with Android's picker: the access is the emulator's, so only it can change it
        disk[prefs] = "<map>\n    <string name=\"systemDir\">${tree("Saves")}</string>\n</map>"
        assertEquals(EmulatorPlan.ChooseInApp("armsx2"), plan(app))
        assertEquals(EmulatorEdit.NOT_SET_UP, apply(app))
    }

    @Test
    fun ppssppAndDolphinAreSetInTheirOwnWay() {
        val ppsspp = "/data/user/0/org.ppsspp.ppsspp/files/memstick_dir.txt"
        disk[ppsspp] = "$card/Saves/PPSSPP"
        disk["$card/SYSTEMS/PPSSPP/PSP/SYSTEM/ppsspp.ini"] = "[Graphics]\n"
        assertEquals(EmulatorEdit.DONE, apply("org.ppsspp.ppsspp"))
        assertEquals("$card/SYSTEMS/PPSSPP", disk[ppsspp])
        emulator = "org.ppsspp.ppsspp"
        assertEquals("$card/SYSTEMS/PPSSPP/PSP/SAVEDATA", saves("psp"))

        val dolphin = "com.joeyos.dolphinemu"
        val prefs = "/data/user/0/$dolphin/shared_prefs/${dolphin}_preferences.xml"
        disk["$card/SYSTEMS/Dolphin/Config/Dolphin.ini"] = "[Core]\n"
        disk[prefs] = "<map><string name=\"userDirectoryMode\">0</string></map>"
        assertEquals("in its own folder: chosen in the app", EmulatorPlan.ChooseInApp("Dolphin"), plan(dolphin))
        disk[prefs] = "<map><string name=\"userDirectoryMode\">3</string><string name=\"customUserDirPath\">$card/Saves/Dolphin</string></map>"
        assertEquals(EmulatorEdit.DONE, apply(dolphin))
        assertTrue(disk.getValue(prefs), "$card/SYSTEMS/Dolphin</string>" in disk.getValue(prefs))
        emulator = dolphin
        assertEquals("$card/SYSTEMS/Dolphin/GC", saves("gc"))
    }

    /** user, 2027-01-01: SAVES came back after it was renamed; everything of RetroArch's that isn't his stays at its default. */
    @Test
    fun nothingOfRetroArchsNamesTheOldSavesAnyMore() {
        disk[cfg] = "savefile_directory = \"$card/SYSTEMS/RetroArch/saves\"\nsavestate_directory = \"$card/SAVES/RetroArch/states\"\n" +
            "screenshot_directory = \"$card/Saves/RetroArch/screenshots\"\nplaylist_directory = \"$card/Other\"\nsystem_directory = \"$card/BIOS\"\n"
        disk["$card/SYSTEMS/RetroArch/saves/a.srm"] = "1"
        disk["$card/BIOS/scph1001.bin"] = "1"
        disk["$card/SAVES/RetroArch/states/a.state"] = "1"
        val core = "$card/SYSTEMS/RetroArch/config/mGBA/mGBA.cfg"
        disk[core] = "savefile_directory = \"$card/Saves/RetroArch/saves\"\naspect_ratio_index = \"22\"\n"
        assertEquals(EmulatorPlan.Set(), plan(retroArch))
        assertEquals(EmulatorEdit.DONE, apply(retroArch))
        assertEquals("the core's own folder goes, its other settings stay", "aspect_ratio_index = \"22\"\n", disk[core])
        assertTrue(config(), "screenshot_directory = \"default\"" in config() && "playlist_directory = \"$card/Other\"" in config())
        assertEquals("its states are still there", "1", disk["$card/SAVES/RetroArch/states/a.state"])
        assertEquals(EmulatorPlan.MakeFolder("RetroArch/states"), plan(retroArch))
        disk["$card/SYSTEMS/RetroArch/states/a.state"] = "1"
        assertEquals(EmulatorEdit.DONE, apply(retroArch))
        assertEquals(EmulatorPlan.InPlace, plan(retroArch))
        assertTrue(config(), "/saves/" !in config().lowercase())
    }

    @Test
    fun dolphinsFolderIsTheOneInsideAndASettingLeftInSavesIsNamed() {
        val dolphin = "com.joeyos.dolphinemu"
        val prefs = "/data/user/0/$dolphin/shared_prefs/${dolphin}_preferences.xml"
        disk["$card/SYSTEMS/RetroArch/saves/a"] = "1"
        assertEquals(EmulatorPlan.MakeFolder("dolphin/dolphin-emu"), plan(dolphin))
        disk["$card/SYSTEMS/dolphin/dolphin-emu/Config/Dolphin.ini"] = "[Core]\nSlotA = 8\nGCIFolderAPath = $card/Saves/Dolphin/GC\n"
        disk[prefs] = "<map><string name=\"userDirectoryMode\">3</string><string name=\"customUserDirPath\">$card/Saves/Dolphin</string></map>"
        assertEquals(EmulatorEdit.DONE, apply(dolphin))
        assertTrue(disk.getValue(prefs), "$card/SYSTEMS/dolphin/dolphin-emu</string>" in disk.getValue(prefs))
        emulator = dolphin
        assertEquals("$card/SYSTEMS/dolphin/dolphin-emu/GC", saves("gc"))
        assertEquals(EmulatorPlan.NamesOldSaves("GCIFolderAPath"), plan(dolphin))
        disk["$card/SYSTEMS/dolphin/dolphin-emu/Config/Dolphin.ini"] = "[Core]\nSlotA = 8\n"
        assertEquals(EmulatorPlan.InPlace, plan(dolphin))
    }

    @Test
    fun savesOutsideSystemsAndRomsDontSync() {
        emulator = "$retroArch/mgba"
        disk[cfg] = "savefile_directory = \"$card/Old/saves\"\n"
        assertNull(saves("gba"))
        disk[cfg] = "savefiles_in_content_dir = \"true\"\n"
        assertNull("beside each game: not one folder", saves("gba"))
        disk[cfg] = "savefile_directory = \"$card/ROMS/saves\"\n"
        assertEquals("$card/ROMS/saves", saves("gba"))
        // one whose settings Lumen can't read: the folder it has in SYSTEMS
        emulator = "me.magnum.melonds"
        assertNull(saves("nds"))
        disk["$card/SYSTEMS/melonDS/Mario.sav"] = "1"
        assertEquals("$card/SYSTEMS/melonDS", saves("nds"))
        emulator = null
        assertNull(saves("nds"))
    }

    @Test
    fun whatCantBeDoneSaysWhy() {
        assertEquals(EmulatorPlan.Unknown, plan(retroArch))
        assertEquals(EmulatorPlan.Stays, plan("com.github.stenzek.duckstation"))
        systems = null
        assertEquals(EmulatorPlan.NoSystemsFolder, plan(retroArch))
    }
}
