package dev.odinportal.lumen.home.screens

import dev.odinportal.lumen.home.ui.SettingsItem

/** LumenDo: Settings > Games > Folders (user, 2026-12-30): ROMS, SYSTEMS and BIOS are all there is to choose. */
object FolderSettingsKeys {
    const val GAMES = "folders:games"
    const val BIOS = "folders:bios"
    const val EMULATORS = "folders:emulators"
    const val GAMENATIVE = "folders:gamenative"
    const val RESCAN = "folders:rescan"
    const val AUTO_BACKUP = "folders:auto_backup"
}

internal const val GAMES_FOLDER_ABOUT = "One folder per system inside, and steam for the PC games."
internal const val AUTO_BACKUP_ABOUT = "Once a day, to the lumendo folder in your ROMS folder."

/** Where the folders stand, as Settings reads them. */
internal class FolderState(
    val games: String?,
    val saves: String?,
    val bios: String?,
    val gameNative: String?,
    val gameNativeInstalled: Boolean,
    /** The ones chosen that aren't there any more. */
    val gone: Set<String> = emptySet(),
)

/** What the rows do. */
internal class FolderActions(
    val chooseGames: () -> Unit,
    val chooseSaves: () -> Unit,
    val chooseBios: () -> Unit,
    val openEmulators: () -> Unit,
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

private fun FolderState.label(location: String?): String = when (location) {
    null -> "Not set"
    in gone -> "Not found"
    else -> treeFolderLabel(location)
}

internal fun folderItems(state: FolderState, actions: FolderActions): List<SettingsItem> = listOfNotNull(
    SettingsItem.Action(
        key = FolderSettingsKeys.GAMES,
        label = "ROMS folder",
        about = GAMES_FOLDER_ABOUT,
        onActivate = actions.chooseGames,
        trailingText = state.label(state.games),
    ),
    SettingsItem.Action(
        key = PlatformKeys.SAVES_ROOT,
        label = "SYSTEMS folder",
        about = "A folder per emulator inside (RetroArch, ARMSX2...), with its saves and settings.",
        onActivate = actions.chooseSaves,
        trailingText = state.label(state.saves),
    ),
    SettingsItem.Action(
        key = FolderSettingsKeys.BIOS,
        label = "BIOS folder",
        onActivate = actions.chooseBios,
        trailingText = state.label(state.bios),
    ),
    SettingsItem.Action(
        key = FolderSettingsKeys.EMULATORS,
        label = "Emulators' folders",
        about = "Which ones use SYSTEMS and BIOS.",
        onActivate = actions.openEmulators,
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
