package dev.odinportal.lumen.home.screens

import dev.odinportal.lumen.home.ui.SettingsItem

/** LumenDo: Settings > Folders' rows (user, 2026-12-13): every folder Lumen reads, in one place. */
object FolderSettingsKeys {
    const val GAMES = "folders:games"
    const val STEAM = "folders:steam"
    const val MORE_ROMS = "folders:more_roms"
    const val GAMENATIVE = "folders:gamenative"
    const val RESCAN = "folders:rescan"
    const val APP_DATA = "folders:app_data"
    const val AUTO_BACKUP = "folders:auto_backup"
}

internal const val GAMES_FOLDER_ABOUT = "One folder per system inside, and steam for DroidDeck."
internal const val STEAM_FOLDER_READY = "In DroidDeck, export Frontend files to this folder."
internal const val STEAM_FOLDER_USE = "Uses the steam folder in your games folder, made if missing."
internal const val AUTO_BACKUP_ABOUT = "Once a day, to the lumendo folder in your games folder."
internal const val APP_DATA_ABOUT = "Settings, art and trailers stay inside the app: fast, and private to it."

/** Where the folders stand, as Settings reads them. */
internal class FolderState(
    val games: String?,
    val steam: String?,
    val extraRoms: Int,
    val gameNative: String?,
    val droidDeckInstalled: Boolean,
    val gameNativeInstalled: Boolean,
    val mediaBytes: Long?,
)

/** What the rows do. */
internal class FolderActions(
    val chooseGames: () -> Unit,
    val useSteam: () -> Unit,
    val moreRoms: () -> Unit,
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

internal fun folderItems(state: FolderState, actions: FolderActions, formatBytes: (Long) -> String): List<SettingsItem> = listOfNotNull(
    SettingsItem.Action(
        key = FolderSettingsKeys.GAMES,
        label = "Games folder",
        about = GAMES_FOLDER_ABOUT,
        onActivate = actions.chooseGames,
        trailingText = state.games?.let(::treeFolderLabel) ?: "Not set",
    ),
    SettingsItem.Action(
        key = FolderSettingsKeys.STEAM,
        label = "Steam (DroidDeck)",
        about = if (steamIsInGamesFolder(state.games, state.steam)) STEAM_FOLDER_READY else STEAM_FOLDER_USE,
        onActivate = actions.useSteam,
        trailingText = state.steam?.let(::treeFolderLabel) ?: "Not set",
    ).takeIf { state.droidDeckInstalled || state.steam != null },
    SettingsItem.Action(
        key = FolderSettingsKeys.MORE_ROMS,
        label = "More ROM folders",
        onActivate = actions.moreRoms,
        trailingText = if (state.extraRoms == 0) "None" else state.extraRoms.toString(),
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
    ),
    SettingsItem.Action(
        key = FolderSettingsKeys.APP_DATA,
        label = "App data",
        about = APP_DATA_ABOUT,
        onActivate = null,
        trailingText = state.mediaBytes?.let(formatBytes),
    ),
)

/** LumenDo: Folders > Backups' switch; turning it on backs up at once. */
internal fun autoBackupItem(on: Boolean, lastDay: String?, set: (Boolean) -> Unit): SettingsItem = SettingsItem.Toggle(
    key = FolderSettingsKeys.AUTO_BACKUP,
    label = "Auto backup",
    about = if (on && lastDay != null) "$AUTO_BACKUP_ABOUT Last: $lastDay." else AUTO_BACKUP_ABOUT,
    checked = on,
    onToggle = set,
)
