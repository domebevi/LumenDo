package dev.odinportal.lumen.home.screens

import dev.odinportal.lumen.home.ui.SettingsItem

/** LumenDo: Settings > Games' Folders rows (user, 2026-12-13): every folder Lumen reads, in one place. */
object FolderSettingsKeys {
    const val GAMES = "folders:games"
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
    val gameNative: String?,
    val gameNativeInstalled: Boolean,
    /** Each platform's games and saves folders are found by name. */
    val matchByName: Boolean,
)

/** What the rows do. */
internal class FolderActions(
    val chooseGames: () -> Unit,
    val chooseSaves: () -> Unit,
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
        key = FolderSettingsKeys.GAMES,
        label = "Roms folder",
        about = GAMES_FOLDER_ABOUT,
        onActivate = actions.chooseGames,
        trailingText = state.games?.let(::treeFolderLabel) ?: "Not set",
    ),
    SettingsItem.Action(
        key = PlatformKeys.SAVES_ROOT,
        label = "Saves folder",
        about = "A folder per platform (gc, ps2, psx...) for the saves.",
        onActivate = actions.chooseSaves,
        trailingText = state.saves?.let(::treeFolderLabel) ?: "Not set",
    ),
    SettingsItem.Toggle(
        key = PlatformKeys.AUTO,
        label = "Match folders by name",
        about = "Each platform uses the folder named for it (gc, ps2, snes...) in Roms and in Saves.",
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
