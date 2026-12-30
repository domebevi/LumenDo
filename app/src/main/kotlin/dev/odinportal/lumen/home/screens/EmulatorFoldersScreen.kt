package dev.odinportal.lumen.home.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.odinportal.lumen.core.emulators.EmulatorFolders
import dev.odinportal.lumen.core.emulators.EmulatorSettings
import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.home.shell.BackStackEntry
import dev.odinportal.lumen.home.shell.ShellController
import dev.odinportal.lumen.home.ui.SettingsItem

/** The installed emulators, once each; the Switch's aren't here: Eden keeps its data its own way (user, 2026-12-30). */
internal fun foldersEmulators(installed: (String) -> List<String>): List<String> =
    Emulation.systems.filter { it.id != "switch" }.flatMap { installed(it.id) }.map { it.substringBefore('/') }.distinct()

/** A path as the player knows it: without where the storage is mounted. */
internal fun storageLabel(path: String): String {
    val inside = path.removePrefix("/storage/").let { if (it.startsWith("emulated/0")) it.removePrefix("emulated/0") else it.substringAfter('/', "") }
    return inside.trim('/').ifEmpty { path }
}

/** One row per emulator: in the Systems folder ([systems]) or where else, and RetroArch's BIOS folder against [bios]. */
internal fun emulatorFolderItems(packages: List<String>, folders: Map<String, EmulatorFolders?>, systems: String?, bios: String?): List<SettingsItem> {
    if (packages.isEmpty()) return listOf(SettingsItem.Text("emulator_folders:none", "No emulators installed."))
    fun isIn(root: String?, path: String) = root != null && EmulatorSettings.folderInside(root.toUri(), path) != null
    return packages.map { name ->
        val found = folders[name]
        val biosAbout = found?.bios?.let { if (isIn(bios, it)) "BIOS files in your BIOS folder." else "BIOS files in ${storageLabel(it)}." }
        SettingsItem.Action(
            key = "emulator_folders:$name",
            label = Emulation.emulatorName(name),
            about = if (found == null) "LumenDo can't tell where its data is." else biosAbout,
            onActivate = null,
            trailingText = when {
                found == null -> "Unknown"
                isIn(systems, found.data) -> "In Systems"
                else -> storageLabel(found.data)
            },
            trailingCheck = found != null && isIn(systems, found.data),
        )
    }
}

/** LumenDo (user, 2026-12-30): Settings > Games > Emulators' folders, read from the emulators' own settings. Changes nothing. */
@Composable
fun EmulatorFoldersScreen(controller: ShellController, entry: BackStackEntry) {
    val library = controller.deps.libraryActions
    val systems by library.savesFolder.collectAsStateWithLifecycle()
    val bios by library.biosFolder.collectAsStateWithLifecycle()
    var visits by remember { mutableIntStateOf(0) }
    // back from an emulator, where the folder may have been changed
    OnResume { visits++ }
    val packages = remember(visits) { foldersEmulators { library.installedEmulators(it) } }
    val folders by produceState<Map<String, EmulatorFolders?>?>(null, packages, visits) {
        value = packages.associateWith { controller.deps.emulatorSettings?.folders(it) }
    }
    PlatformPage(controller, entry, "Emulators' folders", folders?.let { emulatorFolderItems(packages, it, systems, bios) }.orEmpty())
}
