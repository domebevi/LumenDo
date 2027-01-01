package dev.odinportal.lumen.home.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.odinportal.lumen.core.emulators.EmulatorEdit
import dev.odinportal.lumen.core.emulators.SavesByPlatform
import dev.odinportal.lumen.home.shell.BackStackEntry
import dev.odinportal.lumen.home.shell.NoticeKind
import dev.odinportal.lumen.home.shell.ShellController
import dev.odinportal.lumen.home.ui.SettingsItem
import dev.odinportal.lumen.home.update.CatalogApp
import dev.odinportal.lumen.home.update.CoreStep
import dev.odinportal.lumen.home.update.CoresEnd
import dev.odinportal.lumen.home.update.EmulatorCatalog
import dev.odinportal.lumen.home.update.InstallStep
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

object EmulatorsKeys {
    /** The row in Settings > Games. */
    const val OPEN = "games:emulators"
    const val CORES = "emulators:retroarch_cores"
    const val SAVES = "emulators:retroarch_saves"

    fun row(packageName: String) = "emulators:$packageName"
}

/** One row per recommended emulator: its version or that it isn't there, and how far its download is. */
internal fun emulatorItems(versions: Map<String, String?>, steps: Map<String, InstallStep>, install: (CatalogApp) -> Unit): List<SettingsItem> =
    EmulatorCatalog.apps.map { app ->
        val version = versions[app.packageName]
        val step = steps[app.packageName]
        SettingsItem.Action(
            key = EmulatorsKeys.row(app.packageName),
            label = app.name,
            about = app.plays,
            onActivate = { install(app) },
            trailingText = when {
                step == InstallStep.Looking -> "Looking"
                step is InstallStep.Downloading -> "Downloading"
                step == InstallStep.HandedOver -> "Installing"
                version == null -> "Install"
                else -> version.ifEmpty { "Installed" }
            },
            progress = (step as? InstallStep.Downloading)?.progress,
        )
    }

/** The cores the player's games still need; null while it isn't known ([missing]), or RetroArch's folder can't be read. */
internal fun coresItem(missing: List<String>?, step: CoreStep?, install: () -> Unit): SettingsItem? = when {
    step != null -> SettingsItem.Action(EmulatorsKeys.CORES, "RetroArch cores", step.name, onActivate = null, trailingText = "Downloading", progress = step.progress)
    missing == null -> null
    missing.isEmpty() ->
        SettingsItem.Action(EmulatorsKeys.CORES, "RetroArch cores", "All the ones your games use.", onActivate = null, trailingText = "Installed", trailingCheck = true)
    else -> SettingsItem.Action(EmulatorsKeys.CORES, "RetroArch cores", "The ones your games use.", onActivate = install, trailingText = "Install ${missing.size}")
}

internal fun coresNotice(end: CoresEnd): Pair<String, Boolean> =
    if (end.failed.isEmpty()) "${end.installed} installed" to true else "Not installed: ${end.failed.joinToString(", ")}. Try again in a moment." to false

/** RetroArch's saves, by core or by platform; null while it isn't known, or there are no settings of its to change. */
internal fun savesByPlatformItem(state: SavesByPlatform?, set: () -> Unit): SettingsItem? = when (state) {
    null, is SavesByPlatform.Failed -> null
    SavesByPlatform.On, is SavesByPlatform.Set ->
        SettingsItem.Action(EmulatorsKeys.SAVES, "RetroArch saves", "A folder per platform.", onActivate = null, trailingText = "By platform", trailingCheck = true)
    SavesByPlatform.NotInSystems ->
        SettingsItem.Action(EmulatorsKeys.SAVES, "RetroArch saves", "Put them in SYSTEMS first, in Folders.", onActivate = null, trailingText = "Not in SYSTEMS")
    SavesByPlatform.Off ->
        SettingsItem.Action(EmulatorsKeys.SAVES, "RetroArch saves", "A copies them into a folder per platform. The old ones stay.", onActivate = set, trailingText = "By core")
}

/** What setting them came to, as a notice's line, and whether it went well. */
internal fun savesByPlatformNotice(result: SavesByPlatform): Pair<String, Boolean> = when (result) {
    SavesByPlatform.On -> "By platform" to true
    SavesByPlatform.Off, SavesByPlatform.NotInSystems -> "Put its saves in SYSTEMS first." to false
    is SavesByPlatform.Set -> ("${result.copied} files copied" + if (result.left > 0) ", ${result.left} left where they were" else "") to true
    is SavesByPlatform.Failed -> when (result.edit) {
        EmulatorEdit.OPEN -> "Close it, then try again."
        EmulatorEdit.NOT_SET_UP -> "Open it once, then try again."
        else -> "Nothing was changed. Its saves are where they were."
    } to false
}

/** LumenDo (user, 2027-01-01): Settings > Games > Emulators: the recommended ones, installed and updated from here. */
@Composable
fun EmulatorsScreen(controller: ShellController, entry: BackStackEntry) {
    val installs = controller.deps.emulatorInstalls ?: return
    val steps by installs.steps.collectAsStateWithLifecycle()
    var visits by remember { mutableIntStateOf(0) }
    // back from Android's installer, or from an emulator
    OnResume { visits++ }
    val versions = remember(visits, steps.isEmpty()) { EmulatorCatalog.apps.associate { it.packageName to installs.installedVersion(it.packageName) } }
    val retroArch = RETROARCH.firstOrNull { versions[it] != null || installs.installedVersion(it) != null }
    val saves by produceState<SavesByPlatform?>(null, visits, retroArch) { value = retroArch?.let { controller.deps.retroArchSaves?.state(it) } }

    val coreStep by remember(controller) { controller.deps.retroArchCores?.step ?: MutableStateFlow(null) }.collectAsStateWithLifecycle()
    val missing by produceState<List<String>?>(null, visits, retroArch) { value = retroArch?.let { controller.deps.retroArchCores?.missing(it) } }

    fun installCores() {
        val name = retroArch ?: return
        val cores = missing ?: return
        controller.deps.scope.launch {
            val end = controller.deps.retroArchCores?.install(name, cores) ?: return@launch
            val (words, done) = coresNotice(end)
            controller.showNotice("RetroArch cores", words, if (done) NoticeKind.DONE else NoticeKind.ALERT)
            visits++
        }
    }

    fun install(app: CatalogApp) {
        installs.install(app) { end -> controller.showNotice(end.app.name, end.words, if (end.done) NoticeKind.DONE else NoticeKind.ALERT) }
    }

    fun setSaves() {
        val name = retroArch ?: return
        controller.deps.scope.launch {
            val result = controller.deps.retroArchSaves?.set(name) ?: return@launch
            val (words, done) = savesByPlatformNotice(result)
            controller.showNotice("RetroArch saves", words, if (done) NoticeKind.DONE else NoticeKind.ALERT)
            visits++
        }
    }

    PlatformPage(controller, entry, "Emulators", emulatorItems(versions, steps, ::install) + listOfNotNull(coresItem(missing, coreStep, ::installCores), savesByPlatformItem(saves, ::setSaves)))
}

private val RETROARCH = listOf("com.retroarch.aarch64", "com.retroarch", "com.retroarch.ra32")
