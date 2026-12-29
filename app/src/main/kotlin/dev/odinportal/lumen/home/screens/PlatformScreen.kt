package dev.odinportal.lumen.home.screens

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.core.library.GameEntry
import dev.odinportal.lumen.core.library.PlatformFolders
import dev.odinportal.lumen.home.input.InputAction
import dev.odinportal.lumen.home.shell.BackStackEntry
import dev.odinportal.lumen.home.shell.Hint
import dev.odinportal.lumen.home.shell.HintSet
import dev.odinportal.lumen.home.shell.ShellController
import dev.odinportal.lumen.home.shell.rememberScreenFocus
import dev.odinportal.lumen.home.theme.Lumen
import dev.odinportal.lumen.home.ui.SettingsItem
import dev.odinportal.lumen.home.ui.SettingsScreenFrame
import dev.odinportal.lumen.home.ui.isFocusable
import dev.odinportal.lumen.home.ui.rememberSettingsRowSteps
import dev.odinportal.lumen.home.shell.choosePlatformLogo
import dev.odinportal.lumen.home.shell.clearPlatformFolder
import dev.odinportal.lumen.home.shell.clearPlatformSavesFolder
import dev.odinportal.lumen.home.shell.getPlatformSaves
import dev.odinportal.lumen.home.shell.pickPlatformFolder
import dev.odinportal.lumen.home.shell.pickPlatformSavesFolder
import dev.odinportal.lumen.home.shell.removePlatformLogo
import dev.odinportal.lumen.home.shell.romMPlatformLogo
import dev.odinportal.lumen.home.shell.sendPlatformSaves
import dev.odinportal.lumen.home.shell.setSaveSync
import dev.odinportal.lumen.home.shell.setSystemEmulator

/**
 * LumenDo (user, 2026-12-20): Settings > Platforms, one page per platform with its games folder, its emulator, its
 * saves folder, its logo and its games. Platforms and Paths are one group.
 */
object PlatformKeys {
    const val AUTO = "platforms:auto"
    const val FOLDER = "platform:folder"
    const val FOLDER_RESET = "platform:folder_reset"
    const val EMULATOR = "platform:emulator"
    const val GAMES = "platform:games"
    const val SAVES = "platform:saves"
    const val LOGO = "platform:logo"
    const val SAVE_SYNC = "platform:save_sync"
    const val SAVES_SEND = "platform:saves_send"
    const val SAVES_GET = "platform:saves_get"
    const val LOGO_ROMM = "platform:logo_romm"
    const val LOGO_REMOVE = "platform:logo_remove"
    const val SAVES_RESET = "platform:saves_reset"

    /** Settings > Platforms > Folders: the Saves folder and whether each platform's is found in it by name. */
    const val SAVES_ROOT = "platforms:saves"
    const val SAVES_AUTO = "platforms:saves_auto"

    /** The row in Settings > Platforms that opens [system]'s page. */
    fun row(system: String) = "platforms:$system"
}

/** How many of a platform's games are on this device, and how many only on the RomM server. */
internal data class PlatformGames(val local: Int, val server: Int)

internal fun platformGames(system: String, games: List<GameEntry>): PlatformGames {
    val mine = games.filter { it.launchExtras[Emulation.EXTRA_SYSTEM] == system }
    return PlatformGames(local = mine.count { it.id.startsWith("rom:") }, server = mine.count { it.id.startsWith("romm:") })
}

internal fun platformGamesLabel(count: PlatformGames): String = when (count.local) {
    0 -> "No games"
    1 -> "1 game"
    else -> "${count.local} games"
}

/**
 * Where [system]'s games are read from: its chosen folder; else, with [PlatformFolders.auto] on, the folder named for it
 * in the ROMs folder ([found] by system id); else nowhere.
 */
internal fun platformFolderLabel(system: String, folders: PlatformFolders, romsFolder: String?, found: Map<String, String>): String? =
    folders.chosen[system]?.let(::treeFolderLabel)
        ?: if (folders.auto && romsFolder != null) found[system]?.let { "${treeFolderLabel(romsFolder).trimEnd('/')}/$it" } else null

/** Settings' Saves folder rows: the folder, then whether each platform's saves folder is found in it by name. */
internal fun savesFolderItems(root: String?, folders: PlatformFolders, pick: () -> Unit, setAuto: (Boolean) -> Unit): List<SettingsItem> = listOf(
    SettingsItem.Action(
        key = PlatformKeys.SAVES_ROOT,
        label = "Saves folder",
        about = "A folder per platform (gc, ps2, psx...) for the saves.",
        onActivate = pick,
        trailingText = root?.let(::treeFolderLabel) ?: "Not set",
    ),
    SettingsItem.Toggle(
        key = PlatformKeys.SAVES_AUTO,
        label = "Find save folders",
        about = "Each platform's saves in the folder named for it in your Saves folder.",
        checked = folders.auto,
        onToggle = setAuto,
    ),
)

/** A platform page's saves rows: the folder in use (A picks another), then going back to the Saves folder's. */
internal fun platformSavesItems(
    system: String,
    name: String,
    folders: PlatformFolders,
    savesRoot: String?,
    found: Map<String, String>,
    pick: () -> Unit,
    reset: () -> Unit,
): List<SettingsItem> {
    val chosen = folders.chosen[system]
    val label = platformFolderLabel(system, folders, savesRoot, found)
    return listOfNotNull(
        SettingsItem.Action(
            key = PlatformKeys.SAVES,
            label = "Saves folder",
            about = when {
                chosen != null -> "Chosen for $name. A picks another."
                label != null -> "Found in your Saves folder. A picks another."
                else -> "A picks the folder with the $name saves."
            },
            onActivate = pick,
            trailingText = label ?: "Not set",
        ),
        SettingsItem.Action(
            key = PlatformKeys.SAVES_RESET,
            label = "Use the Saves folder's",
            about = "Uses the $name folder inside your Saves folder again.",
            onActivate = reset,
            chevron = false,
        ).takeIf { chosen != null },
    )
}

/**
 * A platform page's RomM saves rows (user, 2026-12-20): sync on or off, then (on) send every game's saves now, or take
 * the server's now. Only with a RomM server and a saves folder.
 */
internal fun platformSaveSyncItems(on: Boolean, ready: Boolean, toggle: (Boolean) -> Unit, send: () -> Unit, get: () -> Unit): List<SettingsItem> {
    if (!ready) return emptyList()
    return listOfNotNull(
        SettingsItem.Toggle(
            key = PlatformKeys.SAVE_SYNC,
            label = "Sync saves with RomM",
            about = "Sent when a game closes, fetched before it starts when newer.",
            checked = on,
            onToggle = toggle,
        ),
        SettingsItem.Action(key = PlatformKeys.SAVES_SEND, label = "Send saves to RomM", onActivate = send, chevron = false).takeIf { on },
        SettingsItem.Action(
            key = PlatformKeys.SAVES_GET,
            label = "Get saves from RomM",
            about = "Your saves here are backed up first.",
            onActivate = get,
            chevron = false,
        ).takeIf { on },
    )
}

/**
 * A platform page's logo rows (user, 2026-12-20): a picture from the device; the RomM server's, when one is connected;
 * back to LumenDo's icon, when it has one. SteamGridDB has no platform logos, only games'.
 */
internal fun platformLogoItems(hasLogo: Boolean, romM: Boolean, pick: () -> Unit, fromRomM: () -> Unit, remove: () -> Unit): List<SettingsItem> = listOfNotNull(
    SettingsItem.Action(
        key = PlatformKeys.LOGO,
        label = "Logo",
        about = "A picks a picture.",
        onActivate = pick,
        trailingText = if (hasLogo) "Yours" else "LumenDo's",
    ),
    SettingsItem.Action(
        key = PlatformKeys.LOGO_ROMM,
        label = "Logo from RomM",
        onActivate = fromRomM,
        chevron = false,
    ).takeIf { romM },
    SettingsItem.Action(
        key = PlatformKeys.LOGO_REMOVE,
        label = "Use LumenDo's icon",
        onActivate = remove,
        chevron = false,
    ).takeIf { hasLogo },
)

/** The platforms Settings lists: those with games, a chosen folder or an emulator installed, in Lumen's order. */
internal fun listedPlatforms(games: List<GameEntry>, folders: PlatformFolders, installed: Map<String, List<String>>): List<String> =
    Emulation.systems.map { it.id }.filter { id ->
        id in folders.chosen || installed[id].orEmpty().isNotEmpty() || games.any { it.launchExtras[Emulation.EXTRA_SYSTEM] == id }
    }

/** Settings > Platforms' rows: one per listed platform, with how many games it has here. */
internal fun platformRows(
    listed: List<String>,
    games: List<GameEntry>,
    open: (String) -> Unit,
): List<SettingsItem> = listed.mapNotNull { id ->
    val system = Emulation.system(id) ?: return@mapNotNull null
    SettingsItem.Action(
        key = PlatformKeys.row(id),
        label = system.name,
        onActivate = { open(id) },
        trailingText = platformGamesLabel(platformGames(id, games)),
    )
}

/** The emulator choices for one platform: Automatic, then each installed emulator; A goes to the next. */
internal fun emulatorRow(system: String, packages: List<String>, chosen: String?, select: (String?) -> Unit): SettingsItem? {
    if (packages.isEmpty()) return null
    val options = listOf(EMULATOR_AUTOMATIC) + packages.map { Emulation.emulatorLabel(it, packages) }
    val index = packages.indexOf(Emulation.choiceAmong(chosen, packages)) + 1
    return SettingsItem.Action(
        key = PlatformKeys.EMULATOR,
        label = "Emulator",
        about = "A goes to the next one.",
        onActivate = { select(packages.getOrNull(index % options.size)) },
        trailingText = options[index],
        chevron = false,
    )
}

@Composable
fun PlatformScreen(controller: ShellController, entry: BackStackEntry, system: String) {
    val deps = controller.deps
    val games by deps.library.games.collectAsStateWithLifecycle()
    val folders by deps.libraryActions.platformFolders.collectAsStateWithLifecycle()
    val romsFolder by deps.libraryActions.romsFolder.collectAsStateWithLifecycle()
    val choices by deps.libraryActions.emulatorChoices.collectAsStateWithLifecycle()
    val found by produceState(emptyMap<String, String>(), romsFolder, folders) { value = deps.libraryActions.systemFolderNames() }
    val saveFolders by deps.libraryActions.saveFolders.collectAsStateWithLifecycle()
    val savesRoot by deps.libraryActions.savesFolder.collectAsStateWithLifecycle()
    val savesFound by produceState(emptyMap<String, String>(), savesRoot, saveFolders) { value = deps.libraryActions.saveFolderNames() }
    val packages = deps.libraryActions.installedEmulators(system)
    val logos by deps.platformLogos.logos.collectAsStateWithLifecycle()
    val romM by deps.romm.state.collectAsStateWithLifecycle()
    val syncing by deps.saveSync.systems.collectAsStateWithLifecycle()
    val name = Emulation.system(system)?.name ?: system
    val focus = rememberScreenFocus(entry)
    val colors = Lumen.colors
    val count = platformGames(system, games)
    val chosen = folders.chosen[system]
    val folderLabel = platformFolderLabel(system, folders, romsFolder, found)

    val items = listOfNotNull(
        SettingsItem.Action(
            key = PlatformKeys.FOLDER,
            label = "Games folder",
            about = when {
                chosen != null -> "Chosen for $name. A picks another."
                folderLabel != null -> "Found in your Roms folder. A picks another."
                else -> "A picks the folder with the $name games."
            },
            onActivate = { controller.pickPlatformFolder(system) },
            trailingText = folderLabel ?: "Not set",
            trailingColor = if (folderLabel == null) colors.ink60 else colors.ink85,
        ),
        SettingsItem.Action(
            key = PlatformKeys.FOLDER_RESET,
            label = "Use the Roms folder's",
            about = "Reads the $name folder inside your Roms folder again.",
            onActivate = { controller.clearPlatformFolder(system) },
            chevron = false,
        ).takeIf { chosen != null },
        emulatorRow(system, packages, choices.systems[system]) { controller.setSystemEmulator(system, it) },
        *platformSavesItems(
            system, name, saveFolders, savesRoot, savesFound,
            pick = { controller.pickPlatformSavesFolder(system) },
            reset = { controller.clearPlatformSavesFolder(system) },
        ).toTypedArray(),
        *platformSaveSyncItems(
            on = system in syncing,
            ready = romM.address != null && (saveFolders.chosen[system] != null || (saveFolders.auto && savesRoot != null)),
            toggle = { controller.setSaveSync(system, it) },
            send = { controller.sendPlatformSaves(system) },
            get = { controller.getPlatformSaves(system) },
        ).toTypedArray(),
        *platformLogoItems(
            hasLogo = system in logos,
            romM = romM.address != null,
            pick = { controller.choosePlatformLogo(system) },
            fromRomM = { controller.romMPlatformLogo(system) },
            remove = { controller.removePlatformLogo(system) },
        ).toTypedArray(),
        SettingsItem.Action(
            key = PlatformKeys.GAMES,
            label = "Games",
            about = if (count.server > 0) "${count.server} more on your RomM server. A reads the folders again." else "A reads the folders again.",
            onActivate = controller::refreshLibrary,
            trailingText = platformGamesLabel(count),
            chevron = false,
        ),
    )
    val keys = items.filter { it.isFocusable }.map { it.key }
    InitialFocus(focus, keys.size) { keys.take(1) }

    val listState = rememberLazyListState()
    val rowSteps = rememberSettingsRowSteps(items, focus, listState)
    ScreenInput(controller, entry) { action, _ ->
        when (action) {
            InputAction.UP, InputAction.DOWN -> rowSteps.move(action, keys.take(1))
            InputAction.CONFIRM -> focus.activateFocused()
            InputAction.LEFT, InputAction.RIGHT -> true
            else -> false
        }
    }
    ScreenHints(controller, entry, HintSet(left = listOf(Hint(InputAction.BACK, "Back")), right = listOf(Hint(InputAction.CONFIRM, "Select"))))

    SettingsScreenFrame(title = name, items = items, focus = focus, listState = listState)
}
