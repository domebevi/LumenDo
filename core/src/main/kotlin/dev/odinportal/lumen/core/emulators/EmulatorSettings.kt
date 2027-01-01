package dev.odinportal.lumen.core.emulators

import android.net.Uri
import dev.odinportal.lumen.core.library.SafLocation
import dev.odinportal.lumen.core.retro.EmulatorProfile
import dev.odinportal.lumen.core.retro.PpssppProfile
import dev.odinportal.lumen.core.retro.RetroArchProfile

/** LumenDo: what one platform's emulator is set to, and what can be chosen. */
data class EmulatorSettingsState(
    val display: EmulatorDisplay,
    val resolutions: List<EmulatorResolution>,
    val shapes: List<ScreenShape>,
    /** Where the emulator keeps the platform's saves, as a path; null when it isn't known. */
    val savesFolder: String?,
)

/**
 * LumenDo: where an emulator keeps its data and looks for BIOS files, as paths; [bios] is null when Lumen can't tell.
 * [there]: false when its settings name a folder that is gone.
 */
data class EmulatorFolders(val data: String, val bios: String? = null, val there: Boolean = true)

/** LumenDo: the emulators' own settings, read and changed from a platform's page (user, 2026-12-30). */
class EmulatorSettings(private val editor: EmulatorFileEditor, private val sdCard: () -> String?) {
    private class Found(val options: EmulatorOptions, val settings: String?, val paths: List<String>, val texts: List<String?>)

    /** Whether Lumen knows [choice]'s (an emulator's id) settings for [system]. */
    fun supports(choice: String, system: String): Boolean = EmulatorOptions.of(choice, system) != null

    /** Null when the emulator isn't supported or has no settings yet, or root can't read them. */
    suspend fun read(choice: String, system: String): EmulatorSettingsState? {
        val found = find(choice, system) ?: return null
        return EmulatorSettingsState(
            display = found.options.read(found.texts),
            resolutions = found.options.resolutions,
            shapes = found.options.shapes,
            savesFolder = found.options.saves(choice.substringBefore('/'), found.settings, sdCard(), found.texts),
        )
    }

    /** Where [packageName] keeps its data, by its own settings; null for one Lumen doesn't know or that was never opened, or without root. */
    suspend fun folders(packageName: String): EmulatorFolders? {
        suspend fun text(path: String): String? = editor.read(listOf(path))?.single()?.let(::utf8)
        return when (val profile = EmulatorProfile.of(packageName)) {
            null -> null
            RetroArchProfile -> text("${EmulatorProfile.appFolder(packageName)}/retroarch.cfg")
                ?.let { cfg -> RetroArchOptions.savesIn(cfg)?.let { EmulatorFolders(it, RetroArchOptions.biosIn(cfg)) } }
            else -> {
                val settings = profile.settingsPath(packageName)?.let { text(it) }
                val folder = profile.folder(packageName, settings, sdCard()) ?: return null
                val there = text("$folder/${profile.files.first()}") != null
                if (!there && settings == null) return null
                EmulatorFolders(folder.removeSuffix("/SYSTEM").takeIf { profile == PpssppProfile } ?: folder, there = there)
            }
        }
    }

    /** Where [choice] keeps [system]'s saves; RetroArch's are in one folder for every core. */
    suspend fun savesFolder(choice: String, system: String): String? {
        find(choice, system)?.let { return it.options.saves(choice.substringBefore('/'), it.settings, sdCard(), it.texts) }
        val packageName = choice.substringBefore('/')
        return if (EmulatorProfile.of(packageName) == RetroArchProfile) folders(packageName)?.data else null
    }

    suspend fun setResolution(choice: String, system: String, resolution: EmulatorResolution): EmulatorEdit =
        set(choice, system, EmulatorDisplay(resolution, null)) { resolution in it.resolutions }

    suspend fun setShape(choice: String, system: String, shape: ScreenShape): EmulatorEdit =
        set(choice, system, EmulatorDisplay(null, shape)) { shape in it.shapes }

    private suspend fun set(choice: String, system: String, display: EmulatorDisplay, offered: (EmulatorOptions) -> Boolean): EmulatorEdit {
        val found = find(choice, system) ?: return EmulatorEdit.NOT_SET_UP
        if (!offered(found.options)) return EmulatorEdit.FAILED
        val result = editor.edit(choice.substringBefore('/'), found.paths) { texts ->
            val written = found.options.write(found.paths.map(texts::get), display)
            found.paths.zip(written).mapNotNull { (path, text) -> text?.let { path to it } }.toMap()
        }
        if (result != EmulatorEdit.DONE) return result
        // ARMSX2 without settings of its own yet has nothing to change
        val now = find(choice, system)?.let { it.options.read(it.texts) } ?: return EmulatorEdit.FAILED
        val set = (display.resolution == null || now.resolution == display.resolution) && (display.shape == null || now.shape == display.shape)
        return if (set) EmulatorEdit.DONE else EmulatorEdit.NOT_SET_UP
    }

    private suspend fun find(choice: String, system: String): Found? {
        val options = EmulatorOptions.of(choice, system) ?: return null
        val packageName = choice.substringBefore('/')
        val settings = options.settingsPath(packageName)?.let { path -> (editor.read(listOf(path)) ?: return null).single()?.let(::utf8) }
        for (paths in options.places(packageName, settings, sdCard())) {
            val texts = editor.read(paths) ?: return null
            if (texts.first() != null) return Found(options, settings, paths, texts)
        }
        return null
    }

    companion object {
        /** Where the folder picker opens to show [path]; null for a folder it can't reach (an app's own). */
        fun pickerStart(path: String): Uri? {
            if (!path.startsWith("/storage/") || "/Android/data/" in path || "/Android/obb/" in path) return null
            val volume = if (path == PRIMARY || path.startsWith("$PRIMARY/")) PRIMARY else "/storage/" + path.removePrefix("/storage/").substringBefore('/')
            val id = if (volume == PRIMARY) "primary" else volume.removePrefix("/storage/")
            return SafLocation.storageFolder("$id:" + path.removePrefix(volume).trim('/'))
        }

        /** The path of the folder [location] names (a granted tree or a folder inside one); null for one that isn't on storage. */
        fun pathOf(location: String): String? = EmulatorProfile.pathOf(location)

        private const val PRIMARY = "/storage/emulated/0"

        /** [path] (`/storage/1234-ABCD/SYSTEMS/Dolphin/GC`) as a folder inside the granted [tree]; null when it is outside it. */
        fun folderInside(tree: Uri, path: String): Uri? {
            val top = EmulatorProfile.pathOf(tree.toString()) ?: return null
            // Android's shared storage doesn't tell Systems from SYSTEMS
            if (!path.equals(top, ignoreCase = true) && !path.startsWith("$top/", ignoreCase = true)) return null
            val base = SafLocation.documentId(tree)
            val rest = path.drop(top.length).trimStart('/')
            return SafLocation.folderInside(tree, if (rest.isEmpty() || base.endsWith(":")) base + rest else "$base/$rest")
        }
    }
}
