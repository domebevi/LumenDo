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
import dev.odinportal.lumen.core.emulators.EmulatorPlan
import dev.odinportal.lumen.core.emulators.EmulatorSettings
import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.home.shell.BackStackEntry
import dev.odinportal.lumen.home.shell.ShellController
import dev.odinportal.lumen.home.shell.makeEmulatorFolders
import dev.odinportal.lumen.home.shell.setEmulatorFolders
import dev.odinportal.lumen.home.ui.SettingsItem

internal const val PEANUTS = "dev.nxnative.android.peanuts"

/** The installed emulators, once each; of the Switch's only Peanuts Native: Eden keeps its data its own way (user, 2026-12-30). */
internal fun foldersEmulators(installed: (String) -> List<String>): List<String> =
    Emulation.systems.flatMap { system -> installed(system.id).filter { system.id != "switch" || it == PEANUTS } }.map { it.substringBefore('/') }.distinct()

/** A path as the player knows it: without where the storage is mounted. */
internal fun storageLabel(path: String): String {
    val inside = path.removePrefix("/storage/").let { if (it.startsWith("emulated/0")) it.removePrefix("emulated/0") else it.substringAfter('/', "") }
    return inside.trim('/').ifEmpty { path }
}

/** Where an emulator's data is ([folders]; null when Lumen can't tell) and what its row does about it. */
internal data class EmulatorPlace(val folders: EmulatorFolders?, val plan: EmulatorPlan)

/** One row per emulator: in SYSTEMS ([systems]) or where else, and what [activate] does: sets its folders, or opens it. */
internal fun emulatorFolderItems(
    packages: List<String>,
    places: Map<String, EmulatorPlace>,
    systems: String?,
    bios: String?,
    activate: (String, EmulatorPlan) -> Unit,
): List<SettingsItem> {
    if (packages.isEmpty()) return listOf(SettingsItem.Text("emulator_folders:none", "No emulators installed."))
    fun isIn(root: String?, path: String) = root != null && EmulatorSettings.folderInside(root.toUri(), path) != null
    return packages.mapNotNull { name ->
        val (found, plan) = places[name] ?: return@mapNotNull null
        val inSystems = found != null && found.there && isIn(systems, found.data)
        val biosAbout = found?.bios?.let { if (isIn(bios, it)) "BIOS files in BIOS." else "BIOS files in ${storageLabel(it)}." }
        SettingsItem.Action(
            key = "emulator_folders:$name",
            label = Emulation.emulatorName(name),
            about = (plan as? EmulatorPlan.ChooseInApp)?.takeIf { name == PEANUTS }?.let { "A opens it. " + peanutsFolders(it.name) } ?: emulatorPlanAbout(plan, retroArch = name.startsWith("com.retroarch")) ?: biosAbout,
            onActivate = { activate(name, plan) },
            trailingText = when {
                plan == EmulatorPlan.Stays -> "Its own folder"
                found == null -> "Unknown"
                !found.there -> "Not found"
                inSystems -> "In SYSTEMS"
                else -> storageLabel(found.data)
            },
            trailingCheck = inSystems && plan == EmulatorPlan.InPlace,
        )
    }
}

/** Where Peanuts Native's folders are chosen, [saves] in SYSTEMS and the builds beside it; it copies the saves it has there and keeps the old ones. */
internal fun peanutsFolders(saves: String): String =
    "In Settings > Library, set the Saves folder to SYSTEMS/$saves, then the Builds folder to SYSTEMS/${saves.substringBeforeLast('/')}/builds."

/** What an emulator's row says it needs; null when everything is in its place. */
internal fun emulatorPlanAbout(plan: EmulatorPlan, retroArch: Boolean): String? = when (plan) {
    EmulatorPlan.InPlace -> null
    is EmulatorPlan.Set -> when {
        plan.savesStay -> "A sets its other folders. Its saves have to be in SYSTEMS/RetroArch/saves first."
        retroArch -> "A sets its folders to SYSTEMS and BIOS."
        else -> "A sets it to its folder in SYSTEMS."
    }
    is EmulatorPlan.ChooseInApp -> "A opens it: choose SYSTEMS/${plan.name} in its settings."
    is EmulatorPlan.MakeFolder -> "A makes ${plan.name} in SYSTEMS."
    is EmulatorPlan.MoveSaves -> "Move its files to SYSTEMS/${plan.name} first."
    EmulatorPlan.AllowFiles -> "A opens Android's page: let it use your files there, or in Permissions, or it can't reach SYSTEMS."
    EmulatorPlan.Stays -> "Android doesn't let its data be moved."
    EmulatorPlan.NoSystemsFolder -> "Choose the SYSTEMS folder first."
    EmulatorPlan.Unknown -> "A opens it: LumenDo reads its folders once it has been set up."
}

/** LumenDo (user, 2026-12-30): Settings > Games > Emulators' folders, read from the emulators' own settings. A sets one that is elsewhere, or opens it. */
@Composable
fun EmulatorFoldersScreen(controller: ShellController, entry: BackStackEntry) {
    val library = controller.deps.libraryActions
    val systems by library.savesFolder.collectAsStateWithLifecycle()
    val bios by library.biosFolder.collectAsStateWithLifecycle()
    var visits by remember { mutableIntStateOf(0) }
    // back from an emulator, where the folder may have been changed
    OnResume { visits++ }
    val packages = remember(visits) { foldersEmulators { library.installedEmulators(it) } }
    val places by produceState<Map<String, EmulatorPlace>?>(null, packages, visits, systems, bios) {
        val folder = controller.deps.systemsFolder
        value = packages.associateWith { EmulatorPlace(folder?.folders(it), folder?.plan(it) ?: EmulatorPlan.Unknown) }
    }
    val items = places?.let { found ->
        emulatorFolderItems(packages, found, systems, bios) { name, plan ->
            when (plan) {
                is EmulatorPlan.Set -> controller.setEmulatorFolders(name) { visits++ }
                is EmulatorPlan.MakeFolder -> controller.makeEmulatorFolders(name) { visits++ }
                EmulatorPlan.AllowFiles -> controller.openSystemScreen { controller.deps.systemActions.openAllFilesAccess(name) }
                else -> controller.openApp(name, Emulation.emulatorName(name))
            }
        }
    }
    PlatformPage(controller, entry, "Emulators' folders", items.orEmpty())
}
