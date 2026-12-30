package dev.odinportal.lumen.home.screens

import dev.odinportal.lumen.home.ui.SettingsItem

/** LumenDo: Settings > Games' Folders rows (user, 2026-12-13): every folder Lumen reads, in one place. */
object FolderSettingsKeys {
    const val MAIN = "folders:main"
    const val GAMES = "folders:games"
    const val BIOS = "folders:bios"
    const val EMULATORS = "folders:emulators"
    const val GAMENATIVE = "folders:gamenative"
    const val RESCAN = "folders:rescan"
    const val AUTO_BACKUP = "folders:auto_backup"
}

internal const val GAMES_FOLDER_ABOUT = "One folder per system inside, and steam for the PC games."
internal const val AUTO_BACKUP_ABOUT = "Once a day, to the lumendo folder in your Roms folder."

/** Where the folders stand, as Settings reads them. */
internal class FolderState(
    val games: String?,
    val saves: String?,
    val main: String?,
    val bios: String?,
    val gameNative: String?,
    val gameNativeInstalled: Boolean,
    /** Each platform's games and saves folders are found by name. */
    val matchByName: Boolean,
)

/** What the rows do. */
internal class FolderActions(
    val chooseMain: () -> Unit,
    val chooseGames: () -> Unit,
    val chooseSaves: () -> Unit,
    val chooseBios: () -> Unit,
    val openEmulators: () -> Unit,
    val setMatchByName: (Boolean) -> Unit,
    val chooseGameNative: () -> Unit,
    val rescan: () -> Unit,
)

/** Whether [steam] is the `steam` folder inside [games] (the games folder's own). */
internal fun steamIsInGamesFolder(games: String?, steam: String?): Boolean {
    if (games == null || steam == null) return false
    val gamesPath = treeFolderLabel(games).trimEnd('/')
    val steamPath = treeFolderLabel(steam).trimEnd('/')
    return steamPath.equals("$gamesPath/steam", ignoreCase = true) ||
        (gamesPath == "Internal storage" && steamPath.equals("steam", ignoreCase = true))
}

internal fun folderItems(state: FolderState, actions: FolderActions): List<SettingsItem> = listOfNotNull(
    SettingsItem.Action(
        key = FolderSettingsKeys.MAIN,
        label = "Main folder",
        about = "Holds Roms, Systems and BIOS. Android doesn't allow the top of a card or of the storage.",
        onActivate = actions.chooseMain,
        trailingText = state.main?.let(::treeFolderLabel) ?: "Not set",
    ),
    SettingsItem.Action(
        key = FolderSettingsKeys.GAMES,
        label = "Roms folder",
        about = GAMES_FOLDER_ABOUT,
        onActivate = actions.chooseGames,
        trailingText = state.games?.let(::treeFolderLabel) ?: "Not set",
    ),
    SettingsItem.Action(
        key = PlatformKeys.SAVES_ROOT,
        label = "Systems folder",
        about = "A folder per emulator, with its saves. An older Saves folder works too.",
        onActivate = actions.chooseSaves,
        trailingText = state.saves?.let(::treeFolderLabel) ?: "Not set",
    ),
    SettingsItem.Action(
        key = FolderSettingsKeys.BIOS,
        label = "BIOS folder",
        onActivate = actions.chooseBios,
        trailingText = state.bios?.let(::treeFolderLabel) ?: "Not set",
    ),
    SettingsItem.Action(
        key = FolderSettingsKeys.EMULATORS,
        label = "Emulators' folders",
        about = "Where each one keeps its data.",
        onActivate = actions.openEmulators,
    ),
    SettingsItem.Toggle(
        key = PlatformKeys.AUTO,
        label = "Match folders by name",
        about = "Each platform uses the folder named for it (gc, ps2, snes...) in Roms and in Systems.",
        checked = state.matchByName,
        onToggle = actions.setMatchByName,
    ),
    SettingsItem.Action(
        key = FolderSettingsKeys.GAMENATIVE,
        label = "GameNative folder",
        about = GAMENATIVE_SYNC_OPTIONAL,
        onActivate = actions.chooseGameNative,
        trailingText = state.gameNative?.let(::treeFolderLabel) ?: "Not set",
    ).takeIf { state.gameNativeInstalled || state.gameNative != null },
    SettingsItem.Action(
        key = FolderSettingsKeys.RESCAN,
        label = "Rescan",
        about = "Reads every folder again.",
        onActivate = actions.rescan,
        chevron = false,
    ),
)

/** LumenDo: Settings > System > Backups' switch; turning it on backs up at once. */
internal fun autoBackupItem(on: Boolean, lastDay: String?, set: (Boolean) -> Unit): SettingsItem = SettingsItem.Toggle(
    key = FolderSettingsKeys.AUTO_BACKUP,
    label = "Auto backup",
    about = if (on && lastDay != null) "$AUTO_BACKUP_ABOUT Last: $lastDay." else AUTO_BACKUP_ABOUT,
    checked = on,
    onToggle = set,
)
