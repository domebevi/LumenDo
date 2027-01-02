package dev.odinportal.lumen.home.screens

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.odinportal.lumen.core.emulators.EmulatorSettingsState
import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.core.library.GameEntry
import dev.odinportal.lumen.core.library.GameSource
import dev.odinportal.lumen.home.input.InputAction
import dev.odinportal.lumen.home.shell.BackStackEntry
import dev.odinportal.lumen.home.shell.Destination
import dev.odinportal.lumen.home.shell.Hint
import dev.odinportal.lumen.home.shell.HintSet
import dev.odinportal.lumen.home.shell.ShellController
import dev.odinportal.lumen.home.shell.rememberScreenFocus
import dev.odinportal.lumen.home.sound.UiSound
import dev.odinportal.lumen.home.ui.SettingsItem
import dev.odinportal.lumen.home.ui.SettingsScreenFrame
import dev.odinportal.lumen.home.ui.isFocusable
import dev.odinportal.lumen.home.ui.rememberSettingsRowSteps
import dev.odinportal.lumen.home.shell.choosePlatformLogo
import dev.odinportal.lumen.home.shell.getPlatformSaves
import dev.odinportal.lumen.home.shell.removePlatformLogo
import dev.odinportal.lumen.home.shell.romMPlatformLogo
import dev.odinportal.lumen.home.shell.sendPlatformSaves
import dev.odinportal.lumen.home.shell.setSaveSync
import dev.odinportal.lumen.home.shell.setSystemEmulator
import dev.odinportal.lumen.home.shell.useSteamFolder

/**
 * LumenDo (user, 2026-12-20): Settings > Games, one page per platform with its games folder, its emulator, its
 * saves folder, its logo and its games.
 */
object PlatformKeys {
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

    /** Settings > Games > Folders: the SYSTEMS folder (Saves before). */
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

/** Where [system]'s games are read from: the folder named for it in the ROMS folder ([found] by system id); null when it isn't there. */
internal fun platformFolderLabel(system: String, romsFolder: String?, found: Map<String, String>): String? =
    if (romsFolder == null) null else found[system]?.let { "${treeFolderLabel(romsFolder).trimEnd('/')}/$it" }

/** A platform page's games folder: always the one named for it in ROMS, so there is nothing to choose (user, 2026-12-30). */
internal fun platformFolderItem(system: String, romsFolder: String?, found: Map<String, String>): SettingsItem {
    val label = platformFolderLabel(system, romsFolder, found)
    return SettingsItem.Action(
        key = PlatformKeys.FOLDER,
        label = "Games folder",
        about = when {
            romsFolder == null -> "Choose the ROMS folder first, in Games > Folders."
            label == null -> "Make a ${Emulation.system(system)?.folders?.first() ?: system} folder in ROMS."
            else -> null
        },
        onActivate = null,
        trailingText = label ?: "Not there",
    )
}

/**
 * A platform page's saves folder: where its emulator keeps them ([emulators], a path). They sync when that is inside SYSTEMS
 * or ROMS ([location]); A opens the emulators' folders, to set it. [switch]: only Peanuts Native's sync (user, 2027-01-01).
 */
internal fun platformSavesItem(emulators: String?, location: String?, switch: Boolean = false, openEmulators: (() -> Unit)?): SettingsItem = SettingsItem.Action(
    key = PlatformKeys.SAVES,
    label = "Saves folder",
    about = when {
        switch -> if (location != null) "Peanuts Native's. Eden's don't sync." else "Only Peanuts Native's sync, once its saves folder is in SYSTEMS."
        location != null -> null
        emulators != null -> "Not in SYSTEMS, so they don't sync."
        else -> "LumenDo can't tell where the emulator keeps them, so they don't sync."
    },
    onActivate = openEmulators,
    trailingText = emulators?.let(::storageLabel) ?: location?.let(::treeFolderLabel) ?: "Unknown",
)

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

/** The platforms Settings lists: those with games or an emulator installed, in Lumen's order. */
internal fun listedPlatforms(games: List<GameEntry>, installed: Map<String, List<String>>): List<String> =
    Emulation.systems.map { it.id }.filter { id ->
        installed[id].orEmpty().isNotEmpty() || games.any { it.launchExtras[Emulation.EXTRA_SYSTEM] == id }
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

/** The emulator whose settings a platform's page has: on Automatic the one after Peanuts Native, which keeps its own in itself. */
internal fun settingsEmulator(packages: List<String>, chosen: String?): String? =
    platformEmulator(packages.minus(PEANUTS).ifEmpty { packages }.takeIf { Emulation.choiceAmong(chosen, packages) == null } ?: packages, chosen)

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
    useRomsFolder: () -> Unit,
    rescan: () -> Unit,
): List<SettingsItem> {
    val inRoms = steamIsInGamesFolder(romsFolder, folder)
    return listOfNotNull(
        SettingsItem.Action(
            key = PlatformKeys.FOLDER,
            label = "Games folder",
            about = when {
                inRoms -> "DroidDeck exports its Frontend files here."
                folder != null -> "Not in your ROMS folder."
                else -> "Choose the ROMS folder first, in Games > Folders."
            },
            onActivate = null,
            trailingText = folder?.let(::treeFolderLabel) ?: "Not set",
        ),
        SettingsItem.Action(
            key = PlatformKeys.FOLDER_RESET,
            label = "Use the ROMS folder's",
            about = "Reads steam inside your ROMS folder, made if missing. Then export from DroidDeck again.",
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

/** Whether LumenDo looks after an emulator ([choice], its id) or only starts it (user, 2027-01-01). */
internal fun emulatorCare(choice: String): String = if (Emulation.isRecommended(choice)) "Recommended, set up by LumenDo." else "LumenDo only starts it."

/** The emulator choices for one platform: Automatic, then each installed emulator; A goes to the next. */
internal fun emulatorRow(system: String, packages: List<String>, chosen: String?, select: (String?) -> Unit): SettingsItem? {
    if (packages.isEmpty()) return null
    val options = listOf(EMULATOR_AUTOMATIC) + packages.map { Emulation.emulatorLabel(it, packages) }
    val index = packages.indexOf(Emulation.choiceAmong(chosen, packages)) + 1
    return SettingsItem.Action(
        key = PlatformKeys.EMULATOR,
        label = "Emulator",
        about = when {
            index == 0 && packages.first() == PEANUTS && packages.size > 1 -> "Peanuts Native for the games it built, ${Emulation.emulatorName(packages[1])} for the others."
            else -> emulatorCare(packages[maxOf(index - 1, 0)])
        } + " A goes to the next one.",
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
            useRomsFolder = controller::useSteamFolder,
            rescan = controller::refreshLibrary,
        ),
    )
}

@Composable
private fun EmulatedPlatformScreen(controller: ShellController, entry: BackStackEntry, system: String) {
    val deps = controller.deps
    val games by deps.library.games.collectAsStateWithLifecycle()
    val romsFolder by deps.libraryActions.romsFolder.collectAsStateWithLifecycle()
    val choices by deps.libraryActions.emulatorChoices.collectAsStateWithLifecycle()
    val found by produceState(emptyMap<String, String>(), romsFolder) { value = deps.libraryActions.systemFolderNames() }
    val savesRoot by deps.libraryActions.savesFolder.collectAsStateWithLifecycle()
    val packages = deps.libraryActions.installedEmulators(system)
    val emulator = platformEmulator(packages, choices.systems[system])
    val withSettings = settingsEmulator(packages, choices.systems[system])
    val emulatorSettings by produceState<EmulatorSettingsState?>(null, withSettings) {
        value = null
        value = withSettings?.let { deps.emulatorSettings?.read(it, system) }
    }
    val emulatorSaves by produceState<String?>(null, emulator) {
        value = null
        value = emulator?.let { deps.emulatorSettings?.savesFolder(it, system) }
    }
    val saves by produceState<String?>(null, emulator, savesRoot, romsFolder) { value = deps.systemsFolder?.savesOf(system) }
    val logos by deps.platformLogos.logos.collectAsStateWithLifecycle()
    val romM by deps.romm.state.collectAsStateWithLifecycle()
    val syncing by deps.saveSync.systems.collectAsStateWithLifecycle()
    val savesPlace by deps.saveSync.place.collectAsStateWithLifecycle()
    val drive by deps.drive.state.collectAsStateWithLifecycle()
    val name = Emulation.system(system)?.name ?: system
    val count = platformGames(system, games)

    val items = listOfNotNull(
        platformFolderItem(system, romsFolder, found),
        emulatorRow(system, packages, choices.systems[system]) { controller.setSystemEmulator(system, it) },
        SettingsItem.Action(
            key = PlatformKeys.EMULATOR_SETTINGS,
            label = "Emulator settings",
            trailingText = withSettings?.takeIf { it != emulator }?.let { Emulation.emulatorLabel(it, packages) },
            onActivate = { controller.navigate(Destination.EmulatorSettings(system)) },
        ).takeIf { emulatorSettings?.hasDisplay == true },
        platformSavesItem(
            emulatorSaves,
            saves,
            switch = system == "switch",
            openEmulators = { controller.navigate(Destination.EmulatorFolders) }.takeIf { system != "switch" || PEANUTS in packages },
        ).takeIf { emulator != null },
        *platformSaveSyncItems(
            place = savesPlace,
            on = system in syncing,
            ready = savesPlace in savesPlaces(romM = romM.address != null, drive = drive.connected) && saves != null,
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
