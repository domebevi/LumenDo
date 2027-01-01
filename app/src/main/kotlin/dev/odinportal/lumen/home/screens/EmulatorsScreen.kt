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
import dev.odinportal.lumen.home.update.AppSource
import dev.odinportal.lumen.home.update.CatalogApp
import dev.odinportal.lumen.home.update.EmulatorCatalog
import dev.odinportal.lumen.home.update.InstallStep
import kotlinx.coroutines.launch

object EmulatorsKeys {
    /** The row in Settings > Games. */
    const val OPEN = "games:emulators"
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
                version == null -> if (app.source is AppSource.Page) "Get it" else "Install"
                else -> version.ifEmpty { "Installed" }
            },
            progress = (step as? InstallStep.Downloading)?.progress,
        )
    }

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

    fun install(app: CatalogApp) {
        val source = app.source
        if (source is AppSource.Page) {
            if (versions[app.packageName] != null) {
                controller.openApp(app.packageName, app.name)
            } else if (!controller.deps.systemActions.openUrl(source.url)) {
                controller.showNotice(app.name, "Couldn't open its page")
            }
            return
        }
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

    PlatformPage(controller, entry, "Emulators", emulatorItems(versions, steps, ::install) + listOfNotNull(savesByPlatformItem(saves, ::setSaves)))
}

private val RETROARCH = listOf("com.retroarch.aarch64", "com.retroarch", "com.retroarch.ra32")
