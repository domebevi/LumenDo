package dev.odinportal.lumen.home.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.odinportal.lumen.core.emulators.ArtemisSettings
import dev.odinportal.lumen.core.emulators.BiosGift
import dev.odinportal.lumen.core.emulators.BiosState
import dev.odinportal.lumen.core.emulators.EmulatorEdit
import dev.odinportal.lumen.core.emulators.SavesByPlatform
import dev.odinportal.lumen.home.shell.BackStackEntry
import dev.odinportal.lumen.home.shell.Destination
import dev.odinportal.lumen.home.shell.NoticeKind
import dev.odinportal.lumen.home.shell.ShellController
import dev.odinportal.lumen.home.shell.pickBiosFolder
import dev.odinportal.lumen.home.shell.pickRomsFolder
import dev.odinportal.lumen.home.shell.pickSavesFolder
import dev.odinportal.lumen.home.ui.SettingsItem
import dev.odinportal.lumen.home.update.CatalogApp
import dev.odinportal.lumen.home.update.CoreStep
import dev.odinportal.lumen.home.update.CoresEnd
import dev.odinportal.lumen.home.update.EmulatorCatalog
import dev.odinportal.lumen.home.update.EmulatorSetup
import dev.odinportal.lumen.home.update.InstallEnd
import dev.odinportal.lumen.home.update.InstallStep
import dev.odinportal.lumen.home.update.SetupNext
import dev.odinportal.lumen.home.update.waitsIn
import dev.odinportal.lumen.privileged.PrivilegedApi
import dev.odinportal.lumen.privileged.PrivilegedState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

object EmulatorsKeys {
    /** The row in Settings > Games. */
    const val OPEN = "games:emulators"
    const val SETUP = "emulators:setup"
    const val SKIP = "emulators:skip"
    const val NO_ROOT = "emulators:no_root"
    const val CORES = "emulators:retroarch_cores"
    const val SAVES = "emulators:retroarch_saves"

    fun row(packageName: String) = "emulators:$packageName"
}

/** What A on the first row does for [next]; null for nothing. */
internal fun setupItem(next: SetupNext, busy: Boolean, skipped: Boolean = false, go: () -> Unit): SettingsItem {
    val (about, state) = when (next) {
        is SetupNext.Install -> "Installs them one after the other. Android asks for each: cancel one to skip it." to "Install ${next.apps.size}"
        SetupNext.NoRoot -> null to "Installed"
        SetupNext.ChooseSystems -> "A folder per emulator goes inside, with its saves and settings. Make a new one if you have none." to "Choose SYSTEMS"
        is SetupNext.SetFolders -> "A makes their folders in SYSTEMS and sets them." to "Set folders"
        is SetupNext.Open -> "Let ${next.app.name} start once, then close it and come back here." to "Open ${next.app.name}"
        is SetupNext.Allow -> "A opens Android's page: let it use your files there, or in Permissions, or it can't reach SYSTEMS." to "Allow ${next.app.name}"
        is SetupNext.GiveBios -> "Copies them from BIOS/switch. The firmware can take a few minutes." to "Eden's ${if (BiosGift.FIRMWARE in next.gifts) "firmware" else "keys"}"
        is SetupNext.Cores -> "The RetroArch cores your games use." to "Install ${next.cores.size} ${if (next.cores.size == 1) "core" else "cores"}"
        is SetupNext.ChooseIn -> ("Choose SYSTEMS/${next.folder} as its folder" + (if (next.app.packageName == "com.armsx2") ", and your BIOS file in BIOS/ps2" else "") + ", then come back here.") to "Open ${next.app.name}"
        is SetupNext.MoveFiles -> "Move ${next.app.name}'s files to SYSTEMS/${next.folder} first." to "Folders"
        SetupNext.Ready -> if (skipped) "The ones you skipped come back when you open this page again." to "Some skipped" else "They use your folders." to "Ready"
    }
    val done = next == SetupNext.Ready || next == SetupNext.NoRoot
    return SettingsItem.Action(
        key = EmulatorsKeys.SETUP,
        label = "Set up the recommended ones",
        about = about,
        onActivate = go.takeUnless { done || busy },
        trailingText = if (busy) "Working" else state,
        trailingCheck = next == SetupNext.Ready && !skipped,
    )
}

/** Goes on without the emulator [next] waits for; no row when it waits for none. */
internal fun skipItem(next: SetupNext, skip: (CatalogApp) -> Unit): SettingsItem? = next.waitsIn()?.let { app ->
    SettingsItem.Action(EmulatorsKeys.SKIP, "Skip ${app.name} for now", "Goes on with the others.", onActivate = { skip(app) })
}

/** The folders still to choose, the same rows as in Settings > Games > Folders. */
internal fun missingFolderItems(roms: String?, systems: String?, bios: String?, pickRoms: () -> Unit, pickSystems: () -> Unit, pickBios: () -> Unit): List<SettingsItem> = listOfNotNull(
    SettingsItem.Action(FolderSettingsKeys.GAMES, "ROMS folder", GAMES_FOLDER_ABOUT, onActivate = pickRoms, trailingText = "Not set").takeIf { roms == null },
    SettingsItem.Action(PlatformKeys.SAVES_ROOT, "SYSTEMS folder", "A folder per emulator inside, with its saves and settings.", onActivate = pickSystems, trailingText = "Not set").takeIf { systems == null },
    SettingsItem.Action(FolderSettingsKeys.BIOS, "BIOS folder", null, onActivate = pickBios, trailingText = "Not set").takeIf { bios == null },
)

/** One row per recommended emulator: its version or that it isn't there, and how far its download is. */
internal fun emulatorItems(versions: Map<String, String?>, steps: Map<String, InstallStep>, updates: Set<String> = emptySet(), install: (CatalogApp) -> Unit): List<SettingsItem> =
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
                app.packageName in updates -> "Update"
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

/**
 * LumenDo (user, 2027-01-01): Settings > Games > Emulators, also opened from the first setup: the recommended ones, installed
 * and updated from here. The first row leads through all of it on a new console, a step at a time.
 */
@Composable
fun EmulatorsScreen(controller: ShellController, entry: BackStackEntry) {
    val deps = controller.deps
    val installs = deps.emulatorInstalls ?: return
    val library = deps.libraryActions
    val steps by installs.steps.collectAsStateWithLifecycle()
    val updates by installs.updates.collectAsStateWithLifecycle()
    val roms by library.romsFolder.collectAsStateWithLifecycle()
    val systems by library.savesFolder.collectAsStateWithLifecycle()
    val bios by library.biosFolder.collectAsStateWithLifecycle()
    val privileged by deps.privileged.state.collectAsStateWithLifecycle()
    val root = (privileged as? PrivilegedState.Connected)?.info?.backend == PrivilegedApi.BACKEND_PSERVER
    var visits by remember { mutableIntStateOf(0) }
    // the ones that failed aren't tried again in the same go; a cancelled one isn't until it is asked for
    var failed by remember { mutableStateOf(emptySet<String>()) }
    // once started, what LumenDo can do by itself follows by itself
    var guided by rememberSaveable { mutableStateOf(false) }
    var refused by remember { mutableStateOf(emptySet<BiosGift>()) }
    var skipped by remember { mutableStateOf(emptySet<String>()) }
    var working by remember { mutableStateOf(false) }
    // back from Android's installer, or from an emulator
    OnResume { visits++ }
    val versions = remember(visits, steps.isEmpty()) { EmulatorCatalog.apps.associate { it.packageName to installs.installedVersion(it.packageName) } }
    val retroArch = RETROARCH.firstOrNull { versions[it] != null || installs.installedVersion(it) != null }
    val saves by produceState<SavesByPlatform?>(null, visits, retroArch, root) { value = retroArch?.let { deps.retroArchSaves?.state(it) } }

    val coreStep by remember(controller) { deps.retroArchCores?.step ?: MutableStateFlow(null) }.collectAsStateWithLifecycle()
    val games by deps.library.games.collectAsStateWithLifecycle()
    val missing by produceState<List<String>?>(null, visits, retroArch, root, games) { value = retroArch?.let { deps.retroArchCores?.missing(it) } }
    val next by produceState<SetupNext?>(null, visits, versions, failed, skipped, root, systems, bios, missing) {
        val apps = EmulatorCatalog.apps.filter { it.packageName !in skipped && versions[it.packageName] != null && deps.emulatorEssentials?.supports(it.packageName) == true }
        val plans = if (root) deps.systemsFolder?.let { folders -> apps.associateWith { folders.plan(it.packageName) } } else null
        val left = EmulatorSetup.missing({ versions[it] != null }, { it in failed || installs.isPassed(it) })
        val eden = deps.emulatorBios?.takeIf { root && bios != null && versions[EmulatorSetup.EDEN] != null && EmulatorSetup.EDEN !in skipped }
        value = EmulatorSetup.next(left, root, systems != null, plans.orEmpty(), missing, eden?.gifts().orEmpty() - refused, eden?.let { it.hasForEden() && !it.edenWasOpened() } == true)
    }

    val biosSystems = remember(games) { systemsIn(games) }
    val biosStates by produceState<List<BiosState>?>(null, visits, bios) { value = deps.emulatorBios?.scan() }

    fun installCores() {
        val name = retroArch ?: return
        val cores = missing ?: return
        deps.scope.launch {
            val end = deps.retroArchCores?.install(name, cores) ?: return@launch
            val (words, done) = coresNotice(end)
            controller.showNotice("RetroArch cores", words, if (done) NoticeKind.DONE else NoticeKind.ALERT)
            visits++
        }
    }

    fun install(app: CatalogApp, then: (InstallEnd) -> Unit = {}) {
        installs.install(app) { end ->
            controller.showNotice(end.app.name, end.words, if (end.done) NoticeKind.DONE else NoticeKind.ALERT)
            visits++
            then(end)
        }
    }

    fun installAll(apps: List<CatalogApp>) {
        install(apps.firstOrNull() ?: return) { end ->
            if (!end.done) failed = failed + end.app.packageName
            installAll(apps.drop(1))
        }
    }

    fun setFolders(apps: List<CatalogApp>) {
        val folders = deps.systemsFolder ?: return
        working = true
        deps.scope.launch {
            try {
                EmulatorSetup.setFolders(folders, apps).forEach { (app, edit) ->
                    emulatorEditNotice(edit, app.name)?.let { controller.showNotice(it.first, it.second) }
                }
            } finally {
                working = false
                visits++
            }
        }
    }

    fun giveBios(gifts: List<BiosGift>) {
        val files = deps.emulatorBios ?: return
        working = true
        deps.scope.launch {
            try {
                for (gift in gifts) {
                    val name = if (gift == BiosGift.KEYS) "Eden's keys" else "Eden's firmware"
                    if (files.give(gift)) controller.showNotice(name, "Copied", NoticeKind.DONE)
                    else {
                        // the rest of the setup goes on without it; asked again the next time the page opens
                        refused = refused + gift
                        controller.showNotice(name, "Not copied. Check the files in BIOS/switch, then open this page again.")
                    }
                }
            } finally {
                working = false
                visits++
            }
        }
    }

    fun go(step: SetupNext) {
        guided = true
        when (step) {
            is SetupNext.Install -> installAll(step.apps)
            SetupNext.ChooseSystems -> controller.pickSavesFolder()
            is SetupNext.SetFolders -> setFolders(step.apps)
            is SetupNext.Open -> controller.openApp(step.app.packageName, step.app.name)
            is SetupNext.Allow -> controller.openSystemScreen { deps.systemActions.openAllFilesAccess(step.app.packageName) }
            is SetupNext.GiveBios -> giveBios(step.gifts)
            is SetupNext.Cores -> installCores()
            is SetupNext.ChooseIn -> controller.openApp(step.app.packageName, step.app.name)
            is SetupNext.MoveFiles -> controller.navigate(Destination.EmulatorFolders)
            SetupNext.NoRoot, SetupNext.Ready -> Unit
        }
    }
    // each once: one that fails waits for A
    LaunchedEffect(next, guided) {
        next?.takeIf { guided && (it is SetupNext.SetFolders || it is SetupNext.GiveBios || it is SetupNext.Cores) }?.let(::go)
    }

    // once it was opened, and with no row to press: these are its options for this console, changed once
    LaunchedEffect(visits, versions, root) {
        val essentials = deps.emulatorEssentials?.takeIf { root && versions[ArtemisSettings.PACKAGE] != null && it.supports(ArtemisSettings.PACKAGE) } ?: return@LaunchedEffect
        if (essentials.beforeLaunch(ArtemisSettings.PACKAGE) == EmulatorEdit.DONE) controller.showNotice("Artemis", "Set for this console", NoticeKind.DONE)
    }

    fun setSaves() {
        val name = retroArch ?: return
        deps.scope.launch {
            val result = deps.retroArchSaves?.set(name) ?: return@launch
            val (words, done) = savesByPlatformNotice(result)
            controller.showNotice("RetroArch saves", words, if (done) NoticeKind.DONE else NoticeKind.ALERT)
            visits++
        }
    }

    val busy = working || coreStep != null || steps.values.any { it != InstallStep.HandedOver }
    val items = listOfNotNull(next?.let { step -> setupItem(step, busy, skipped.isNotEmpty()) { go(step) } }) +
        listOfNotNull(next?.let { step -> skipItem(step) { skipped = skipped + it.packageName } }) +
        listOfNotNull(SettingsItem.Text(EmulatorsKeys.NO_ROOT, NO_ROOT, strong = true).takeIf { !root && privileged != PrivilegedState.Connecting }) +
        missingFolderItems(roms, systems, bios, controller::pickRomsFolder, controller::pickSavesFolder, controller::pickBiosFolder) +
        emulatorItems(versions, steps, updates, ::install) +
        listOfNotNull(biosItem(biosStates?.let { biosMissing(it, biosSystems) }) { controller.navigate(Destination.BiosFiles) }.takeIf { bios != null }) +
        listOfNotNull(coresItem(missing, coreStep, ::installCores), savesByPlatformItem(saves, ::setSaves))
    PlatformPage(controller, entry, "Emulators", items.takeIf { next != null }.orEmpty())
}

private const val NO_ROOT = "This console gives LumenDo no root access (AYN's PServer wasn't found). It can install emulators, but not set their folders, controllers or cores."

private val RETROARCH = listOf("com.retroarch.aarch64", "com.retroarch", "com.retroarch.ra32")
