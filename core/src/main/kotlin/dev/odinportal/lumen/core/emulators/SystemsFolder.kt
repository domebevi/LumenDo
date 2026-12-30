package dev.odinportal.lumen.core.emulators

import android.net.Uri
import dev.odinportal.lumen.core.library.FolderEntry
import dev.odinportal.lumen.core.retro.Armsx2Profile
import dev.odinportal.lumen.core.retro.ConfigText
import dev.odinportal.lumen.core.retro.DolphinCsProfile
import dev.odinportal.lumen.core.retro.EmulatorProfile
import dev.odinportal.lumen.core.retro.PpssppProfile
import dev.odinportal.lumen.core.retro.RetroArchProfile

/** LumenDo: what an emulator's folder in SYSTEMS is called and holds, laid out as the emulator itself does it. */
internal class EmulatorHome(
    /** Its folder's names, the one to suggest first; case, spaces and dashes don't count. */
    val names: List<String>,
    /** A file that says the emulator's data is really there; null for one whose settings Lumen can't read. */
    val signature: String? = null,
    /** Where the saves are in it, for one whose settings Lumen can't read. */
    val saves: String? = null,
) {
    fun isNamed(folder: String): Boolean = names.any { plain(it) == plain(folder) }

    private fun plain(name: String) = name.lowercase().filter { it.isLetterOrDigit() }

    companion object {
        /** Null for an emulator whose data can't leave its own folder (Dolphin, DuckStation, NetherSX2, Flycast). */
        fun of(packageName: String): EmulatorHome? = when (packageName) {
            "com.retroarch.aarch64", "com.retroarch", "com.retroarch.ra32" -> EmulatorHome(listOf("RetroArch"))
            "org.ppsspp.ppsspp", "org.ppsspp.ppssppgold" -> EmulatorHome(listOf("PPSSPP"), "PSP/SYSTEM/ppsspp.ini")
            "com.joeyos.dolphinemu" -> EmulatorHome(listOf("DolphinCS", "Dolphin", "dolphin-emu"), "Config/Dolphin.ini")
            "com.armsx2", "com.armsx2.nightly" -> EmulatorHome(listOf("ARMSX2"), "PCSX2-Android.ini")
            "me.magnum.melonds" -> EmulatorHome(listOf("melonDS"), saves = "")
            "org.azahar_emu.azahar" -> EmulatorHome(listOf("Azahar"), saves = "sdmc/Nintendo 3DS")
            else -> null
        }
    }
}

/** LumenDo: how an emulator stands with SYSTEMS, and what can be done about it. */
sealed interface EmulatorPlan {
    /** Its data is in SYSTEMS (RetroArch: its BIOS files in BIOS too, when one is chosen). */
    data object InPlace : EmulatorPlan

    /** [SystemsFolder.apply] writes the folders in its settings; [savesStay]: not the saves, which have to be moved first. */
    data class Set(val savesStay: Boolean = false) : EmulatorPlan

    /** Only the emulator itself can be given its folder, [name] in SYSTEMS (Android gives access to the app that asks). */
    data class ChooseInApp(val name: String) : EmulatorPlan

    /** SYSTEMS has no folder [name] for it. */
    data class MakeFolder(val name: String) : EmulatorPlan

    /** Its saves are still elsewhere: they go to [name] in SYSTEMS first, or its games would start without them. */
    data class MoveSaves(val name: String) : EmulatorPlan

    /** Its data can't be moved out of the app's own folder. */
    data object Stays : EmulatorPlan
    data object NoSystemsFolder : EmulatorPlan

    /** It was never opened, or its settings can't be read. */
    data object Unknown : EmulatorPlan
}

/**
 * LumenDo (user, 2026-12-30): SYSTEMS holds a folder per emulator with its saves and settings; from it come where each
 * platform's saves are and which folders to set in the emulators. Never moves or deletes a file.
 */
class SystemsFolder(
    private val editor: EmulatorFileEditor,
    private val settings: EmulatorSettings,
    /** The folders chosen in Settings, as locations. */
    private val systems: suspend () -> String?,
    private val bios: suspend () -> String?,
    private val roms: suspend () -> String?,
    /** What a location holds; null when it isn't there. */
    private val list: suspend (String) -> List<FolderEntry>?,
    /** Whether a folder is there, by its path; null when Lumen can't tell. */
    private val exists: (String) -> Boolean?,
    /** The emulator (its id) that plays a platform; null when none is installed. */
    private val emulatorOf: suspend (String) -> String?,
) {
    /** Where [packageName] keeps its data now; null when Lumen can't tell. */
    suspend fun folders(packageName: String): EmulatorFolders? =
        settings.folders(packageName)?.let { if (exists(it.data) == false) it.copy(there = false) else it }

    /**
     * Where [system]'s saves are, as a location: where its emulator keeps them, when that is inside SYSTEMS or ROMS. Null
     * when they are elsewhere or Lumen can't tell, and then they don't sync.
     */
    suspend fun savesOf(system: String): String? {
        val choice = emulatorOf(system) ?: return null
        settings.savesFolder(choice, system)?.let { path ->
            return listOfNotNull(systems(), roms()).firstNotNullOfOrNull { EmulatorSettings.folderInside(Uri.parse(it), path) }?.toString()
        }
        val saves = EmulatorHome.of(choice.substringBefore('/'))?.saves ?: return null
        return homeOf(choice.substringBefore('/'))?.let { inside(it, saves) }
    }

    /** What pressing [packageName]'s row does ([EmulatorPlan.Set]), or why there is nothing to do. */
    suspend fun plan(packageName: String): EmulatorPlan {
        if (systems() == null) return EmulatorPlan.NoSystemsFolder
        val home = EmulatorHome.of(packageName) ?: return EmulatorPlan.Stays
        val name = home.names.first()
        val profile = EmulatorProfile.of(packageName)
        if (profile == RetroArchProfile) return retroArchPlan(packageName, name)
        if (profile != null) {
            val now = folders(packageName)
            if (now != null && now.there && isIn(systems(), now.data)) return EmulatorPlan.InPlace
            if (repointed(packageName) != null) return EmulatorPlan.Set()
        }
        return homeOf(packageName)?.let { EmulatorPlan.ChooseInApp(it.name) } ?: EmulatorPlan.MakeFolder(name)
    }

    /** Writes the folders [plan] found in [packageName]'s settings; the emulator has to be closed. */
    suspend fun apply(packageName: String): EmulatorEdit {
        if (EmulatorProfile.of(packageName) == RetroArchProfile) {
            val cfg = retroArchCfg(packageName)
            val values = retroArchValues(packageName, readText(cfg) ?: return EmulatorEdit.NOT_SET_UP).values
            if (values.isEmpty()) return EmulatorEdit.NOT_SET_UP
            return editor.edit(packageName, listOf(cfg)) { mapOf(cfg to ConfigText.set(it.getValue(cfg).orEmpty(), null, values, quoted = true)) }
        }
        val (path, target) = repointed(packageName) ?: return EmulatorEdit.NOT_SET_UP
        return editor.edit(packageName, listOf(path)) { texts -> mapOf(path to withPointer(packageName, texts.getValue(path).orEmpty(), bytes(target))) }
    }

    private class RetroArchValues(val values: Map<String, String>, val savesInSystems: Boolean, val savesFolderMissing: Boolean)

    private suspend fun retroArchPlan(packageName: String, name: String): EmulatorPlan {
        val found = retroArchValues(packageName, readText(retroArchCfg(packageName)) ?: return EmulatorPlan.Unknown)
        return when {
            found.values.isNotEmpty() -> EmulatorPlan.Set(savesStay = !found.savesInSystems)
            found.savesInSystems -> EmulatorPlan.InPlace
            found.savesFolderMissing -> EmulatorPlan.MakeFolder("$name/$SAVES")
            else -> EmulatorPlan.MoveSaves("$name/$SAVES")
        }
    }

    /**
     * RetroArch's folders to change: saves, states and config to its folder in SYSTEMS, BIOS files to BIOS. Each only when
     * the new folder is there and has something in it, or the one in use is gone: it doesn't move the files itself.
     */
    private suspend fun retroArchValues(packageName: String, cfg: String): RetroArchValues {
        val home = homeOf(packageName)
        val values = mutableMapOf<String, String>()
        suspend fun move(key: String, now: String?, target: String?) {
            if (target == null) return
            val path = EmulatorSettings.pathOf(target) ?: return
            if (now.equals(path, ignoreCase = true)) return
            if (!list(target).isNullOrEmpty() || (now != null && exists(now) == false)) values[key] = bytes(path)
        }
        val saves = home?.let { inside(it.location, SAVES) }
        val savesNow = RetroArchOptions.savesIn(cfg)
        val savesStand = savesNow != null && isIn(systems(), savesNow) && exists(savesNow) != false
        if (!savesStand) {
            move(SAVES_KEY, savesNow, saves)
            // beside the games until now
            if (savesNow == null && SAVES_KEY in values) values["savefiles_in_content_dir"] = "false"
        }
        for ((key, folder) in listOf("savestate_directory" to "states", "rgui_config_directory" to "config")) {
            val now = RetroArchOptions.folderIn(cfg, key)
            if (now != null && isIn(systems(), now) && exists(now) != false) continue
            home?.let { inside(it.location, folder) }?.let { move(key, now, it) }
        }
        val biosNow = RetroArchOptions.biosIn(cfg)
        if (biosNow != null && !(isIn(bios(), biosNow) && exists(biosNow) != false)) move("system_directory", biosNow, bios())
        return RetroArchValues(values, savesInSystems = savesStand || SAVES_KEY in values, savesFolderMissing = saves == null)
    }

    /** The file that names [packageName]'s folder, and the folder in SYSTEMS to name there; null when Lumen can't change it. */
    private suspend fun repointed(packageName: String): Pair<String, String>? {
        val signature = EmulatorHome.of(packageName)?.signature ?: return null
        val path = EmulatorProfile.of(packageName)?.settingsPath(packageName) ?: return null
        // one picked with Android's picker is a permission of the emulator's own: a new path there would be refused
        val now = editor.read(listOf(path))?.single()?.let { pointer(packageName, it) }?.takeIf { it.startsWith("/") } ?: return null
        val home = homeOf(packageName) ?: return null
        inside(home.location, signature) ?: return null
        val target = EmulatorSettings.pathOf(home.location) ?: return null
        return (path to target).takeUnless { utf8(now).trimEnd('/').equals(target, ignoreCase = true) }
    }

    private fun pointer(packageName: String, text: String): String? = when (EmulatorProfile.of(packageName)) {
        PpssppProfile -> text.trim()
        DolphinCsProfile -> ConfigText.preference(text, DOLPHIN_KEY).takeIf { ConfigText.preference(text, "userDirectoryMode") == "3" }
        Armsx2Profile -> ConfigText.preference(text, ARMSX2_KEY)
        else -> null
    }

    private fun withPointer(packageName: String, text: String, target: String): String = when (EmulatorProfile.of(packageName)) {
        PpssppProfile -> target
        DolphinCsProfile -> ConfigText.setPreference(text, DOLPHIN_KEY, target)
        Armsx2Profile -> ConfigText.setPreference(text, ARMSX2_KEY, target)
        else -> text
    }

    private suspend fun homeOf(packageName: String): FolderEntry? {
        val home = EmulatorHome.of(packageName) ?: return null
        return systems()?.let { list(it) }?.filter { it.isDirectory && home.isNamed(it.name) }?.minByOrNull { folder ->
            home.names.indexOfFirst { it.equals(folder.name, ignoreCase = true) }.let { if (it < 0) home.names.size else it }
        }
    }

    private suspend fun inside(home: FolderEntry, path: String) = inside(home.location, path)

    /** The location of [path] inside [location], found by name; null when a part isn't there. */
    private suspend fun inside(location: String, path: String): String? =
        path.split('/').filter { it.isNotEmpty() }.fold(location as String?) { at, name ->
            at?.let { list(it) }?.firstOrNull { it.name.equals(name, ignoreCase = true) }?.location
        }

    private fun isIn(folder: String?, path: String) = folder != null && EmulatorSettings.folderInside(Uri.parse(folder), path) != null

    private suspend fun readText(path: String): String? = editor.read(listOf(path))?.single()?.let(::utf8)

    private fun retroArchCfg(packageName: String) = "${EmulatorProfile.appFolder(packageName)}/retroarch.cfg"

    /** [text] as the editor writes it, byte by byte. */
    private fun bytes(text: String) = String(text.toByteArray(), Charsets.ISO_8859_1)

    private companion object {
        const val SAVES = "saves"
        const val SAVES_KEY = "savefile_directory"
        const val DOLPHIN_KEY = "customUserDirPath"
        const val ARMSX2_KEY = "systemDir"
    }
}
