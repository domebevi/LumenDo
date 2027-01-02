package dev.odinportal.lumen.core.emulators

import android.net.Uri
import dev.odinportal.lumen.core.library.FolderEntry
import dev.odinportal.lumen.core.retro.Armsx2Profile
import dev.odinportal.lumen.core.retro.ConfigText
import dev.odinportal.lumen.core.retro.DolphinCsProfile
import dev.odinportal.lumen.core.retro.EmulatorProfile
import dev.odinportal.lumen.core.retro.PpssppProfile
import dev.odinportal.lumen.core.retro.RetroArchProfile
import dev.odinportal.lumen.privileged.EmulatorOwnFolder

/** LumenDo: what an emulator's folder in SYSTEMS is called and holds, laid out as the emulator itself does it. */
internal class EmulatorHome(
    /** Its folder's names, the one to suggest first; case, spaces and dashes don't count. */
    val names: List<String>,
    /** A file that says the emulator's data is really there; null for one whose settings Lumen can't read. */
    val signature: String? = null,
    /** Where the saves are in it, for one whose settings Lumen can't read. */
    val saves: String? = null,
    /** The folder in its own that holds everything, when the player keeps one (`dolphin/dolphin-emu`). */
    val inner: String? = null,
) {
    /** What to call its folder when it has to be made. */
    val suggested: String get() = listOfNotNull(names.first(), inner).joinToString("/")

    fun isNamed(folder: String): Boolean = names.any { plain(it) == plain(folder) }

    private fun plain(name: String) = name.lowercase().filter { it.isLetterOrDigit() }

    companion object {
        /** Null for an emulator whose data can't leave its own folder (Dolphin, DuckStation, NetherSX2, Flycast). */
        fun of(packageName: String): EmulatorHome? = when (packageName) {
            "com.retroarch.aarch64", "com.retroarch", "com.retroarch.ra32" -> EmulatorHome(listOf("RetroArch"))
            "org.ppsspp.ppsspp", "org.ppsspp.ppssppgold" -> EmulatorHome(listOf("ppsspp"), "PSP/SYSTEM/ppsspp.ini")
            "com.joeyos.dolphinemu" -> EmulatorHome(listOf("dolphin", "DolphinCS", "dolphin-emu"), "Config/Dolphin.ini", inner = "dolphin-emu")
            "com.armsx2", "com.armsx2.nightly" -> EmulatorHome(listOf("armsx2"), "PCSX2-Android.ini")
            "me.magnum.melonds" -> EmulatorHome(listOf("melonDS"), saves = "")
            "org.azahar_emu.azahar" -> EmulatorHome(listOf("Azahar"), saves = "sdmc/Nintendo 3DS")
            PEANUTS -> EmulatorHome(listOf("peanuts", "Peanuts Native"), saves = PEANUTS_SAVES)
            else -> null
        }

        /**
         * Peanuts Native: its saves and the games it builds, in the folders its own settings name. Each has a folder of its
         * own (user, 2027-01-02): Peanuts refuses a saves folder with its builds inside.
         */
        const val PEANUTS = "dev.nxnative.android.peanuts"
        const val PEANUTS_SAVES = "saves"
        const val PEANUTS_BUILDS = "builds"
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

    /** Files of its own are still elsewhere: they go to [name] in SYSTEMS first, or its games would start without them. */
    data class MoveSaves(val name: String) : EmulatorPlan

    /** Its folders are set, but Android doesn't let it use them yet: it needs the files permission it asks for. */
    data object AllowFiles : EmulatorPlan

    /** Its data can't be moved out of the app's own folder. */
    data object Stays : EmulatorPlan
    data object NoSystemsFolder : EmulatorPlan

    /** It was never opened, or its settings can't be read. */
    data object Unknown : EmulatorPlan
}

/**
 * LumenDo (user, 2026-12-30): SYSTEMS holds a folder per emulator with its saves and settings; from it come where each
 * platform's saves are and which folders to set in the emulators. Never moves or deletes a file; a folder that isn't there
 * is made for an emulator LumenDo sets up ([makeFolders]).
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
    /** Makes a folder in a location by its name; its own location, or null when it can't be made. */
    private val make: suspend (String, String) -> String? = { _, _ -> null },
    /** Whether an emulator has any file in a folder of its own; null when Lumen can't tell. */
    private val holdsFiles: suspend (EmulatorOwnFolder) -> Boolean? = { null },
    /** Whether Android lets an app use every folder of the storage; null when Lumen can't tell, or it has no need of it. */
    private val allFiles: suspend (String) -> Boolean? = { null },
) {
    /** Where [packageName] keeps its data now; null when Lumen can't tell. */
    suspend fun folders(packageName: String): EmulatorFolders? = if (packageName == EmulatorHome.PEANUTS) {
        peanutsSaves()?.path?.let { EmulatorFolders(it, there = exists(it) != false) }
    } else {
        settings.folders(packageName)?.let { if (exists(it.data) == false) it.copy(there = false) else it }
    }

    private class PeanutsFolder(val path: String?)

    /** The saves folder Peanuts was given, without a path when it has none; null when Lumen can't read its settings. */
    private suspend fun peanutsSaves(): PeanutsFolder? = editor.read(listOf(PEANUTS_SETTINGS))
        ?.let { PeanutsFolder(it.single()?.let { xml -> ConfigText.preference(xml, "save_dir") }?.let(::utf8)?.trimEnd('/')?.ifEmpty { null }) }

    /**
     * Where [system]'s saves are, as a location: where its emulator keeps them, when that is inside SYSTEMS or ROMS. Null
     * when they are elsewhere or Lumen can't tell, and then they don't sync.
     */
    suspend fun savesOf(system: String): String? {
        if (system == "switch") {
            // Peanuts Native's whatever plays the platform: Eden's don't sync (user, 2027-01-01)
            // without its settings, the folder it should have; the whole of its own is where the saves went at first
            val saves = peanutsSaves() ?: return homeOf(EmulatorHome.PEANUTS)?.let { inside(it, EmulatorHome.PEANUTS_SAVES) ?: it.location }
            return saves.path?.let { inGranted(it) }
        }
        val choice = emulatorOf(system) ?: return null
        settings.savesFolder(choice, system)?.let { path ->
            return inGranted(path)
        }
        val saves = EmulatorHome.of(choice.substringBefore('/'))?.saves ?: return null
        return homeOf(choice.substringBefore('/'))?.let { inside(it, saves) }
    }

    /** [path] as a location inside SYSTEMS or ROMS; null when it is elsewhere. */
    private suspend fun inGranted(path: String): String? =
        listOfNotNull(systems(), roms()).firstNotNullOfOrNull { EmulatorSettings.folderInside(Uri.parse(it), path) }?.toString()

    /** What pressing [packageName]'s row does ([EmulatorPlan.Set]), or why there is nothing to do. */
    suspend fun plan(packageName: String): EmulatorPlan {
        val plan = planned(packageName)
        return if (plan == EmulatorPlan.InPlace && allFiles(packageName) == false) EmulatorPlan.AllowFiles else plan
    }

    private suspend fun planned(packageName: String): EmulatorPlan {
        if (systems() == null) return EmulatorPlan.NoSystemsFolder
        val home = EmulatorHome.of(packageName) ?: return EmulatorPlan.Stays
        val name = home.suggested
        val profile = EmulatorProfile.of(packageName)
        if (profile == RetroArchProfile) return retroArchPlan(packageName, name)
        if (packageName == EmulatorHome.PEANUTS) return peanutsPlan(name)
        if (profile != null) {
            val now = folders(packageName)
            if (now != null && now.there && isIn(systems(), now.data)) return EmulatorPlan.InPlace
            if (repointed(packageName) != null) return EmulatorPlan.Set()
        }
        val folder = homeOf(packageName) ?: return EmulatorPlan.MakeFolder(name)
        // never opened: it makes its settings as it starts
        if (profile == DolphinCsProfile && profile.settingsPath(packageName)?.let { readText(it) } == null) return EmulatorPlan.Unknown
        return EmulatorPlan.ChooseInApp(folder.name)
    }

    /** Peanuts Native is given its folders in its own settings, which copies the saves it has to the new one. */
    private suspend fun peanutsPlan(name: String): EmulatorPlan {
        val home = homeOf(EmulatorHome.PEANUTS)
        val now = folders(EmulatorHome.PEANUTS)
        // the whole of its folder leaves no room for the builds
        val isWhole = now != null && home != null && now.data.equals(EmulatorSettings.pathOf(home.location), ignoreCase = true)
        if (now != null && now.there && !isWhole && isIn(systems(), now.data)) return EmulatorPlan.InPlace
        val folder = "${home?.name ?: name}/${EmulatorHome.PEANUTS_SAVES}"
        return if (home != null && inside(home, EmulatorHome.PEANUTS_SAVES) != null) EmulatorPlan.ChooseInApp(folder) else EmulatorPlan.MakeFolder(folder)
    }

    /** Makes [packageName]'s folder in SYSTEMS, as it lays it out itself; one that is there stays as it is. False when it can't. */
    suspend fun makeFolders(packageName: String): Boolean {
        val home = EmulatorHome.of(packageName) ?: return false
        val systems = systems() ?: return false
        val there = list(systems) ?: return false
        val folder = homeOf(packageName)?.location ?: there.firstOrNull { it.isDirectory && home.isNamed(it.name) }?.location
            ?: make(systems, home.names.first()) ?: return false
        if (home.inner != null && !folder.trimEnd('/').endsWith(home.inner) && list(folder).isNullOrEmpty()) return make(folder, home.inner) != null
        val parts = when {
            packageName == EmulatorHome.PEANUTS -> listOf(EmulatorHome.PEANUTS_SAVES, EmulatorHome.PEANUTS_BUILDS)
            EmulatorProfile.of(packageName) == RetroArchProfile -> RETROARCH_FOLDERS
            else -> emptyList()
        }
        return parts.all { inside(folder, it) != null || make(folder, it) != null }
    }

    /** Writes the folders [plan] found in [packageName]'s settings; the emulator has to be closed. */
    suspend fun apply(packageName: String): EmulatorEdit {
        if (EmulatorProfile.of(packageName) == RetroArchProfile) {
            val cfg = retroArchCfg(packageName)
            val found = retroArchValues(packageName, readText(cfg) ?: return EmulatorEdit.NOT_SET_UP)
            if (found.values.isEmpty()) return EmulatorEdit.NOT_SET_UP
            return editor.edit(packageName, listOf(cfg)) { texts -> mapOf(cfg to ConfigText.set(texts[cfg].orEmpty(), null, found.values, quoted = true)) }
        }
        val pointed = repointed(packageName) ?: return EmulatorEdit.NOT_SET_UP
        val target = bytes(pointed.target)
        if (!pointed.isNew) return editor.edit(packageName, listOf(pointed.path)) { texts -> mapOf(pointed.path to withPointer(packageName, texts[pointed.path].orEmpty(), target)) }
        // its settings go with it: they are what LumenDo sets its graphics and controllers in
        val own = "${EmulatorProfile.appFolder(packageName)}/$DOLPHIN_INI"
        val new = "${pointed.target}/$DOLPHIN_INI"
        if (inside(pointed.location, "Config") == null) make(pointed.location, "Config") ?: return EmulatorEdit.FAILED
        return editor.edit(packageName, listOf(pointed.path, own, new)) { texts ->
            buildMap {
                val xml = ConfigText.putPreference(texts[pointed.path].orEmpty(), DOLPHIN_MODE, "3", isNumber = true)
                put(pointed.path, ConfigText.putPreference(xml, DOLPHIN_KEY, target))
                if (texts[new] == null) texts[own]?.let { put(new, it) }
            }
        }
    }

    private class RetroArchValues(
        val values: Map<String, String>,
        val savesInSystems: Boolean,
        val savesFolderMissing: Boolean,
    )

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
     * the new folder is there, and it has something in it or nothing would stay behind: the one in use is gone, or it is
     * RetroArch's own and empty. It doesn't move the files itself.
     */
    private suspend fun retroArchValues(packageName: String, cfg: String): RetroArchValues {
        val home = homeOf(packageName)
        val values = mutableMapOf<String, String>()
        suspend fun move(key: String, now: String?, target: String?, own: EmulatorOwnFolder? = null) {
            if (target == null) return
            val path = EmulatorSettings.pathOf(target) ?: return
            if (now.equals(path, ignoreCase = true)) return
            val isOwn = own != null && (now == null || own.folders.any { it.equals(now, ignoreCase = true) })
            val inNew = list(target) ?: return
            if (inNew.isNotEmpty() || (now != null && exists(now) == false) || (isOwn && holdsFiles(own) == false)) values[key] = bytes(path)
        }
        val saves = home?.let { inside(it.location, SAVES) }
        val savesNow = RetroArchOptions.savesIn(cfg)
        val savesStand = savesNow != null && isIn(systems(), savesNow) && exists(savesNow) != false
        if (!savesStand) {
            move(SAVES_KEY, savesNow, saves, EmulatorOwnFolder.RETROARCH_SAVES.takeIf { savesNow != null })
            // beside the games until now
            if (savesNow == null && SAVES_KEY in values) values["savefiles_in_content_dir"] = "false"
        }
        for ((key, folder, own) in listOf(
            Triple("savestate_directory", "states", EmulatorOwnFolder.RETROARCH_STATES),
            Triple("rgui_config_directory", "config", EmulatorOwnFolder.RETROARCH_CONFIG),
        )) {
            val now = RetroArchOptions.folderIn(cfg, key)
            if (now != null && isIn(systems(), now) && exists(now) != false) continue
            move(key, now, home?.let { inside(it.location, folder) }, own)
        }
        val biosNow = RetroArchOptions.biosIn(cfg)
        if (biosNow != null && !(isIn(bios(), biosNow) && exists(biosNow) != false)) move("system_directory", biosNow, bios())
        return RetroArchValues(values, savesStand || SAVES_KEY in values, savesFolderMissing = saves == null)
    }

    /** [path]: the file that names an emulator's folder; [target]: the folder in SYSTEMS to name there, at [location]. */
    private class Pointed(val path: String, val target: String, val location: String, val isNew: Boolean = false)

    /** Null when Lumen can't change [packageName]'s folder. */
    private suspend fun repointed(packageName: String): Pointed? {
        val signature = EmulatorHome.of(packageName)?.signature ?: return null
        val path = EmulatorProfile.of(packageName)?.settingsPath(packageName) ?: return null
        val settings = editor.read(listOf(path))?.single() ?: return null
        val home = homeOf(packageName) ?: return null
        val target = EmulatorSettings.pathOf(home.location) ?: return null
        val signed = inside(home.location, signature) != null
        if (EmulatorProfile.of(packageName) == DolphinCsProfile && (ConfigText.preference(settings, DOLPHIN_MODE) ?: "0") == "0") {
            // still in the app's own folder: it leaves it only with nothing saved there
            val free = signed || list(home.location).orEmpty().all { it.name == "Config" }
            return if (free && holdsFiles(EmulatorOwnFolder.DOLPHIN_CS) == false) Pointed(path, target, home.location, isNew = true) else null
        }
        // one picked with Android's picker is a permission of the emulator's own: a new path there would be refused
        val now = pointer(packageName, settings)?.takeIf { it.startsWith("/") } ?: return null
        if (!signed) return null
        return Pointed(path, target, home.location).takeUnless { utf8(now).trimEnd('/').equals(target, ignoreCase = true) }
    }

    private fun pointer(packageName: String, text: String): String? = when (EmulatorProfile.of(packageName)) {
        PpssppProfile -> text.trim()
        DolphinCsProfile -> ConfigText.preference(text, DOLPHIN_KEY).takeIf { ConfigText.preference(text, DOLPHIN_MODE) == "3" }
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
        val folder = systems()?.let { list(it) }?.filter { it.isDirectory && home.isNamed(it.name) }?.minByOrNull { folder ->
            home.names.indexOfFirst { it.equals(folder.name, ignoreCase = true) }.let { if (it < 0) home.names.size else it }
        } ?: return null
        val inner = home.inner?.let { name -> list(folder.location)?.firstOrNull { it.isDirectory && it.name.equals(name, ignoreCase = true) } }
        return inner?.copy(name = "${folder.name}/${inner.name}") ?: folder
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
        val RETROARCH_FOLDERS = listOf(SAVES, "states", "config")
        const val DOLPHIN_INI = "Config/Dolphin.ini"
        const val DOLPHIN_MODE = "userDirectoryMode"
        const val DOLPHIN_KEY = "customUserDirPath"
        const val ARMSX2_KEY = "systemDir"
        const val PEANUTS_SETTINGS = "/data/user/0/${EmulatorHome.PEANUTS}/shared_prefs/peanuts.xml"
    }
}
