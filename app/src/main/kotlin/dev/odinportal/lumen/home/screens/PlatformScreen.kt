package dev.odinportal.lumen.home.screens

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.odinportal.lumen.core.emulators.EmulatorSettings
import dev.odinportal.lumen.core.emulators.EmulatorSettingsState
import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.core.library.GameEntry
import dev.odinportal.lumen.core.library.GameSource
import dev.odinportal.lumen.core.library.PlatformFolders
import dev.odinportal.lumen.home.input.InputAction
import dev.odinportal.lumen.home.shell.BackStackEntry
import dev.odinportal.lumen.home.shell.Destination
import dev.odinportal.lumen.home.shell.Hint
import dev.odinportal.lumen.home.shell.HintSet
import dev.odinportal.lumen.home.shell.ShellController
import dev.odinportal.lumen.home.shell.rememberScreenFocus
import dev.odinportal.lumen.home.sound.UiSound
import dev.odinportal.lumen.home.theme.Lumen
import dev.odinportal.lumen.home.ui.SettingsItem
import dev.odinportal.lumen.home.ui.SettingsScreenFrame
import dev.odinportal.lumen.home.ui.isFocusable
import dev.odinportal.lumen.home.ui.rememberSettingsRowSteps
import dev.odinportal.lumen.home.shell.choosePlatformLogo
import dev.odinportal.lumen.home.shell.clearPlatformFolder
import dev.odinportal.lumen.home.shell.clearPlatformSavesFolder
import dev.odinportal.lumen.home.shell.getPlatformSaves
import dev.odinportal.lumen.home.shell.pickDroidDeckFolder
import dev.odinportal.lumen.home.shell.pickPlatformFolder
import dev.odinportal.lumen.home.shell.pickPlatformSavesFolder
import dev.odinportal.lumen.home.shell.removePlatformLogo
import dev.odinportal.lumen.home.shell.romMPlatformLogo
import dev.odinportal.lumen.home.shell.sendPlatformSaves
import dev.odinportal.lumen.home.shell.setSaveSync
import dev.odinportal.lumen.home.shell.setSystemEmulator
import dev.odinportal.lumen.home.shell.useEmulatorSavesFolder
import dev.odinportal.lumen.home.shell.useSteamFolder

/**
 * LumenDo (user, 2026-12-20): Settings > Games, one page per platform with its games folder, its emulator, its
 * saves folder, its logo and its games.
 */
object PlatformKeys {
    /** Whether each platform's games and saves folders are found by name in the Roms and Saves folders. */
    const val AUTO = "platforms:auto"

    /** LumenDo: the PC games' platform (DroidDeck's exports), `steam` in the Roms folder like the others (user, 2026-12-29). */
    const val STEAM = "steam"
    const val FOLDER = "platform:folder"
    const val FOLDER_RESET = "platform:folder_reset"
    const val EMULATOR = "platform:emulator"
    const val EMULATOR_SETTINGS = "platform:emulator_settings"
    const val GAMES = "platform:games"
    const val SAVES = "platform:saves"
    const val LOGO = "platform:logo"
    const val SAVE_SYNC = "platform:save_sync"
    const val SAVES_SEND = "platform:saves_send"
    const val SAVES_GET = "platform:saves_get"
    const val LOGO_ROMM = "platform:logo_romm"
    const val LOGO_REMOVE = "platform:logo_remove"
    const val SAVES_RESET = "platform:saves_reset"

    /** Settings > Games > Folders: the Systems folder (Saves before). */
    const val SAVES_ROOT = "platforms:saves"

    /** The row in Settings > Games that opens [system]'s page. */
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

/** A platform page's saves rows: the folder in use (A picks another), then going back to the Saves folder's. */
internal fun platformSavesItems(
    system: String,
    name: String,
    folders: PlatformFolders,
    savesRoot: String?,
    found: Map<String, String>,
    pick: () -> Unit,
    reset: () -> Unit,
    /** Where the emulator keeps them now, as a path; null when it isn't known. */
    emulators: String? = null,
): List<SettingsItem> {
    val chosen = folders.chosen[system]
    val elsewhere = emulators?.takeIf { path -> chosen?.let(EmulatorSettings::pathOf)?.let { !it.equals(path, ignoreCase = true) } == true }
    val label = platformFolderLabel(system, folders, savesRoot, found)
    return listOfNotNull(
        SettingsItem.Action(
            key = PlatformKeys.SAVES,
            label = "Saves folder",
            about = when {
                elsewhere != null -> "The emulator now uses ${storageLabel(elsewhere)}. A picks another."
                chosen != null -> "Chosen for $name. A picks another."
                label != null -> "Found in your Systems folder. A picks another."
                else -> "A picks the folder with the $name saves."
            },
            onActivate = pick,
            trailingText = label ?: "Not set",
        ),
        SettingsItem.Action(
            key = PlatformKeys.SAVES_RESET,
            label = "Use the Systems folder's",
            about = "Uses the $name folder inside your Systems folder again.",
            onActivate = reset,
            chevron = false,
        ).takeIf { chosen != null },
    )
}

/**
 * A platform page's saves sync rows (user, 2026-12-20): sync on or off, then (on) send every game's saves now, or take
 * those kept in [place] now. Only with that place connected and a saves folder.
 */
internal fun platformSaveSyncItems(place: String, on: Boolean, ready: Boolean, toggle: (Boolean) -> Unit, send: () -> Unit, get: () -> Unit): List<SettingsItem> {
    if (!ready) return emptyList()
    val name = dev.odinportal.lumen.core.saves.SaveServer.nameOf(place)
    return listOfNotNull(
        SettingsItem.Toggle(
            key = PlatformKeys.SAVE_SYNC,
            label = "Sync saves with $name",
            about = "Sent when a game closes, fetched before it starts when newer.",
            checked = on,
            onToggle = toggle,
        ),
        SettingsItem.Action(key = PlatformKeys.SAVES_SEND, label = "Send saves to $name", onActivate = send, chevron = false).takeIf { on },
        SettingsItem.Action(
            key = PlatformKeys.SAVES_GET,
            label = "Get saves from $name",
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

/** Settings > Games' platform rows: one per listed platform, with its emulator ([emulatorOf]) and how many games it has here. */
internal fun platformRows(
    listed: List<String>,
    games: List<GameEntry>,
    emulatorOf: (String) -> String? = { null },
    open: (String) -> Unit,
): List<SettingsItem> = listed.mapNotNull { id ->
    val system = Emulation.system(id) ?: return@mapNotNull null
    SettingsItem.Action(
        key = PlatformKeys.row(id),
        label = system.name,
        onActivate = { open(id) },
        trailingText = listOfNotNull(emulatorOf(id), platformGamesLabel(platformGames(id, games))).joinToString(", "),
    )
}

/** The emulator that plays a platform: the [chosen] one among [packages], else the first installed. */
internal fun platformEmulator(packages: List<String>, chosen: String?): String? = Emulation.choiceAmong(chosen, packages) ?: packages.firstOrNull()

/** The name of the emulator that plays a platform: the [chosen] one among [packages], else the first installed. */
internal fun platformEmulatorName(packages: List<String>, chosen: String?): String? =
    platformEmulator(packages, chosen)?.let { Emulation.emulatorLabel(it, packages) }

/** LumenDo: Settings > Games' row for the PC games, a platform like the others (user, 2026-12-29). */
internal fun steamPlatformRow(games: List<GameEntry>, open: (String) -> Unit): SettingsItem = SettingsItem.Action(
    key = PlatformKeys.row(PlatformKeys.STEAM),
    label = STEAM_PLATFORM,
    onActivate = { open(PlatformKeys.STEAM) },
    trailingText = "DroidDeck, ${platformGamesLabel(steamPlatformGames(games))}",
)

internal const val STEAM_PLATFORM = "Steam"

internal fun steamPlatformGames(games: List<GameEntry>) = PlatformGames(local = games.count { it.source == GameSource.DROIDDECK }, server = 0)

/** The Steam page's rows: its folder, back to the Roms folder's `steam` while another is used, and its games. */
internal fun steamPlatformItems(
    romsFolder: String?,
    folder: String?,
    games: PlatformGames,
    pick: () -> Unit,
    useRomsFolder: () -> Unit,
    rescan: () -> Unit,
): List<SettingsItem> {
    val inRoms = steamIsInGamesFolder(romsFolder, folder)
    return listOfNotNull(
        SettingsItem.Action(
            key = PlatformKeys.FOLDER,
            label = "Games folder",
            about = when {
                inRoms -> "DroidDeck exports its Frontend files here. A picks another."
                folder != null -> "Not in your Roms folder. A picks another."
                else -> "A picks the folder DroidDeck exports to."
            },
            onActivate = pick,
            trailingText = folder?.let(::treeFolderLabel) ?: "Not set",
        ),
        SettingsItem.Action(
            key = PlatformKeys.FOLDER_RESET,
            label = "Use the Roms folder's",
            about = "Reads steam inside your Roms folder, made if missing. Then export from DroidDeck again.",
            onActivate = useRomsFolder,
            chevron = false,
        ).takeIf { !inRoms && romsFolder != null },
        SettingsItem.Action(
            key = PlatformKeys.GAMES,
            label = "Games",
            about = "A reads the folders again.",
            onActivate = rescan,
            trailingText = platformGamesLabel(games),
            chevron = false,
        ),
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
    if (system == PlatformKeys.STEAM) SteamPlatformScreen(controller, entry) else EmulatedPlatformScreen(controller, entry, system)
}

@Composable
private fun SteamPlatformScreen(controller: ShellController, entry: BackStackEntry) {
    val deps = controller.deps
    val games by deps.library.games.collectAsStateWithLifecycle()
    val romsFolder by deps.libraryActions.romsFolder.collectAsStateWithLifecycle()
    val folder by deps.libraryActions.droidDeckFolder.collectAsStateWithLifecycle()
    PlatformPage(
        controller, entry, STEAM_PLATFORM,
        steamPlatformItems(
            romsFolder, folder, steamPlatformGames(games),
            pick = controller::pickDroidDeckFolder,
            useRomsFolder = controller::useSteamFolder,
            rescan = controller::refreshLibrary,
        ),
    )
}

@Composable
private fun EmulatedPlatformScreen(controller: ShellController, entry: BackStackEntry, system: String) {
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
    val emulator = platformEmulator(packages, choices.systems[system])
    val emulatorSettings by produceState<EmulatorSettingsState?>(null, emulator) {
        value = null
        value = emulator?.let { deps.emulatorSettings?.read(it, system) }
    }
    val emulatorSaves by produceState<String?>(null, emulator) {
        value = null
        value = emulator?.let { deps.emulatorSettings?.savesFolder(it, system) }
        value?.let { controller.useEmulatorSavesFolder(system, it) }
    }
    val logos by deps.platformLogos.logos.collectAsStateWithLifecycle()
    val romM by deps.romm.state.collectAsStateWithLifecycle()
    val syncing by deps.saveSync.systems.collectAsStateWithLifecycle()
    val savesPlace by deps.saveSync.place.collectAsStateWithLifecycle()
    val drive by deps.drive.state.collectAsStateWithLifecycle()
    val name = Emulation.system(system)?.name ?: system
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
        SettingsItem.Action(
            key = PlatformKeys.EMULATOR_SETTINGS,
            label = "Emulator settings",
            onActivate = { controller.navigate(Destination.EmulatorSettings(system)) },
        ).takeIf { emulatorSettings?.hasDisplay == true },
        *platformSavesItems(
            system, name, saveFolders, savesRoot, savesFound,
            pick = { controller.pickPlatformSavesFolder(system, emulatorSaves) },
            reset = { controller.clearPlatformSavesFolder(system) },
            emulators = emulatorSaves,
        ).toTypedArray(),
        *platformSaveSyncItems(
            place = savesPlace,
            on = system in syncing,
            ready = savesPlace in savesPlaces(romM = romM.address != null, drive = drive.connected) && (system in syncing || platformFolderLabel(system, saveFolders, savesRoot, savesFound) != null),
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
    PlatformPage(controller, entry, name, items)
}

/** A page of a platform's rows; on a choice Left / Right go along it and A to the next. */
@Composable
internal fun PlatformPage(controller: ShellController, entry: BackStackEntry, name: String, items: List<SettingsItem>) {
    val focus = rememberScreenFocus(entry)
    val keys = items.filter { it.isFocusable }.map { it.key }
    InitialFocus(focus, keys.size) { keys.take(1) }

    val listState = rememberLazyListState()
    val rowSteps = rememberSettingsRowSteps(items, focus, listState)
    fun select(choice: SettingsItem.Choice, index: Int) {
        choice.onSelect(index)
        controller.sounds.play(UiSound.MOVE)
    }
    ScreenInput(controller, entry) { action, _ ->
        when (action) {
            InputAction.UP, InputAction.DOWN -> rowSteps.move(action, keys.take(1))
            InputAction.CONFIRM -> focus.activateFocused()
            InputAction.LEFT, InputAction.RIGHT -> {
                val choice = items.firstOrNull { it.key == focus.focusedKey } as? SettingsItem.Choice
                choice?.stepped(if (action == InputAction.RIGHT) 1 else -1)?.let { select(choice, it) }
                true
            }
            else -> false
        }
    }
    ScreenHints(controller, entry, HintSet(left = listOf(Hint(InputAction.BACK, "Back")), right = listOf(Hint(InputAction.CONFIRM, "Select"))))

    SettingsScreenFrame(title = name, items = items, focus = focus, listState = listState, onOpenChoice = { select(it, it.next()) })
}
