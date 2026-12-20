package dev.odinportal.lumen.home.screens

import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.home.ui.LumenIcon
import dev.odinportal.lumen.home.ui.SettingsItem

/**
 * Settings' groups (after Selene's `SettingsScreen.Listed` and its icons): the groups that hold Lumen settings, Home
 * first, then Recently Changed and Search.
 */
enum class SettingsGroup(val label: String, val icon: LumenIcon) {
    // LumenDo: the categories the user agreed (2026-12-17): Home, Look, Sound, Platforms, Paths, Connections, Media,
    // Notifications, Accessibility, Store, System. Names kept for saved places and tests.
    START_UP("Home", LumenIcon.HOME),
    LOOK("Look", LumenIcon.THEME),
    SOUND("Sound", LumenIcon.SOUND),
    GAMES("Platforms", LumenIcon.EMULATION),
    FOLDERS("Paths", LumenIcon.FOLDER),
    ACCOUNTS("Connections", LumenIcon.ACCOUNT),
    DOWNLOADS("Media", LumenIcon.DOWNLOADING),
    NOTIFICATIONS("Notifications", LumenIcon.NOTIFICATIONS),
    ACCESSIBILITY("Accessibility", LumenIcon.ACCESSIBILITY),
    STORE("Store", LumenIcon.STORE),
    ADVANCED("System", LumenIcon.SETTINGS),
    CHANGED("Recently Changed", LumenIcon.HISTORY),
    SEARCH("Search", LumenIcon.SEARCH),
    ;

    /** A group of settings rows (not Search or Changed, which gather them). */
    val holdsSettings: Boolean get() = this != SEARCH && this != CHANGED

    /** The group row's focus key (and test tag). */
    val key: String get() = GROUP_KEY_PREFIX + name.lowercase()

    companion object {
        const val GROUP_KEY_PREFIX = "settings_group:"

        fun fromKey(key: String?): SettingsGroup? =
            if (key == null || !key.startsWith(GROUP_KEY_PREFIX)) null else entries.firstOrNull { it.key == key }
    }
}

/** A run of rows in a group under [title] (no heading when null), in Selene's order (`SettingsScreen.Sections`). */
class SettingsSection(val title: String?, val keys: List<String>)

/** Where every Lumen setting lives: its group, and the section within it. A row not listed here goes under Advanced > More. */
val SETTINGS_LAYOUT: Map<SettingsGroup, List<SettingsSection>> = linkedMapOf(
    SettingsGroup.START_UP to listOf(
        // LumenDo (user, 2026-12-20): Use LumenDo as home went to System, the collections to Platforms, Tab logos is gone
        SettingsSection("Home", listOf(SettingsKeys.TAB_ORDER, SettingsKeys.COLLECTION_ORDER)),
        SettingsSection("Games shown", listOf(SettingsKeys.HIDE_NOT_INSTALLED, SettingsKeys.HIDDEN_GAMES)),
        SettingsSection("Top bar", listOf(SettingsKeys.TOP_BAR_CLOCK, SettingsKeys.CLOCK_24_HOUR, SettingsKeys.TOP_BAR_BATTERY, "battery_percent")),
        SettingsSection("Profiles", listOf(SettingsKeys.PROFILES, SettingsKeys.PROFILE_EDIT, SettingsKeys.WHO_AT_START)),
        SettingsSection("Start-up", listOf(SettingsKeys.START_UP_ANIMATION, SettingsKeys.START_UP_SOUND)),
    ),
    SettingsGroup.LOOK to listOf(
        SettingsSection(
            "Theme",
            // LumenDo: no UI size or Refresh rate rows (user, 2026-12-20)
            listOf("theme", "oled_black", SettingsKeys.SECOND_SCREEN, SettingsKeys.PARALLAX, SettingsKeys.PARALLAX_STRENGTH, SettingsKeys.HINTS_AUTO_HIDE),
        ),
        // LumenDo: the Shelf is the only home (user, 2026-12-12); its rows are named Info, before Background (user, 2026-12-20)
        SettingsSection("Info", listOf(LibrarySettingsKeys.LOGOS, LibrarySettingsKeys.GENRES, LibrarySettingsKeys.ACHIEVEMENTS)),
        // LumenDo: the background's rows together, the shade and the trailers last (user, 2026-12-17)
        SettingsSection(
            "Background",
            listOf(SettingsKeys.BACKGROUND, "wallpaper_picture", "wallpapers_clear", "shuffle_wallpapers", SpotlightSettingsKeys.BACKGROUND_SHADE, "play_trailers", SpotlightSettingsKeys.TRAILER_DELAY),
        ),
    ),
    SettingsGroup.SOUND to listOf(
        SettingsSection("Music", listOf(SettingsKeys.TRAILER_SOUND, "music_volume", SettingsKeys.BACKGROUND_MUSIC)),
        SettingsSection("Sound effects", listOf(SettingsKeys.INTERFACE_SOUNDS, SettingsKeys.SOUND_VOLUME)),
    ),
    SettingsGroup.GAMES to listOf(
        // LumenDo: a row for each system with an emulator installed (Custom emulators removed, user 2026-12-15)
        SettingsSection("Emulators", Emulation.systems.map { SettingsKeys.emulator(it.id) }),
        // LumenDo: the collections under the platforms (user, 2026-12-20)
        SettingsSection("Collections", listOf(SettingsKeys.COLLECTIONS)),
        SettingsSection("Launching", listOf("launch_cover")),
    ),
    // LumenDo: every folder Lumen reads; Game sources keeps the rest until Connections has it all
    SettingsGroup.FOLDERS to listOf(
        SettingsSection(null, listOf(FolderSettingsKeys.GAMES, FolderSettingsKeys.STEAM, FolderSettingsKeys.GAMENATIVE, "wallpapers_folder")),
        SettingsSection("Library", listOf(FolderSettingsKeys.RESCAN, FolderSettingsKeys.APP_DATA)),
    ),
    // LumenDo: one row per account or server, each opening the Connections panel (user, 2026-12-17)
    SettingsGroup.ACCOUNTS to listOf(
        SettingsSection("Servers", listOf(ConnectionKeys.row(ConnectionKeys.ROMM), ConnectionKeys.row(ConnectionKeys.ART_SERVER))),
        SettingsSection("Accounts", listOf(ConnectionKeys.row(ConnectionKeys.STEAM), ConnectionKeys.row(ConnectionKeys.RETROACHIEVEMENTS), ConnectionKeys.row(ConnectionKeys.STEAMGRIDDB))),
        SettingsSection("Streaming", listOf(ConnectionKeys.row(ConnectionKeys.PC))),
    ),
    SettingsGroup.DOWNLOADS to listOf(
        SettingsSection(
            "Downloads",
            listOf(
                DownloadSettingsKeys.STATUS, DownloadSettingsKeys.MEDIA, DownloadSettingsKeys.PAUSE,
                DownloadSettingsKeys.GAME_ART, DownloadSettingsKeys.TRAILERS, DownloadSettingsKeys.INSTALLED_ONLY,
                DownloadSettingsKeys.TRAILER_CACHE, DownloadSettingsKeys.CLEAR,
            ),
        ),
    ),
    SettingsGroup.NOTIFICATIONS to listOf(
        SettingsSection(
            null,
            listOf(
                NotificationSettingsKeys.SESSION_CARD, NotificationSettingsKeys.PROGRESS_CARDS, "gamenative_downloads",
                NotificationSettingsKeys.UPDATE_CHECKS, NotificationSettingsKeys.SOUND, NotificationSettingsKeys.TIME,
            ),
        ),
    ),
    SettingsGroup.ACCESSIBILITY to listOf(
        SettingsSection("Display", listOf("text_size", SettingsKeys.HIGH_CONTRAST, "reduced_motion")),
        SettingsSection("Controller", listOf("swap_ab")),
    ),
    SettingsGroup.STORE to listOf(
        SettingsSection(null, listOf(SettingsKeys.STORE_START_TAB, "store_trailers", SettingsKeys.STORE_HIDE_OWNED, SettingsKeys.STORE_ART_BACKGROUND, "store_currency")),
    ),
    SettingsGroup.ADVANCED to listOf(
        SettingsSection("Backups", listOf(FolderSettingsKeys.AUTO_BACKUP, "back_up", "restore")),
        SettingsSection("System software", listOf("check_updates", "about")),
        // LumenDo: Use LumenDo as home here (user, 2026-12-20)
        SettingsSection("Setup", listOf("use_as_home", "setup_check", "usage_access", SettingsKeys.SYSTEM_STATUS)),
        SettingsSection("Power saving", listOf("battery_saver")),
        SettingsSection("Stick lights", listOf(SettingsKeys.STICK_LIGHT_FADE, SettingsKeys.STICK_LIGHT_DELAY)),
        SettingsSection("Help", listOf(SettingsKeys.REPORT_PROBLEM)),
        SettingsSection("Reset", listOf(SettingsKeys.RESET)),
    ),
)

private val LISTED_KEYS: Set<String> = SETTINGS_LAYOUT.values.flatMap { sections -> sections.flatMap { it.keys } }.toSet()

/** The group a setting row lives in (Advanced for a row not listed). */
fun settingsGroupOf(key: String): SettingsGroup =
    SETTINGS_LAYOUT.entries.firstOrNull { (_, sections) -> sections.any { key in it.keys } }?.key ?: SettingsGroup.ADVANCED

/** The section a setting row lives in, if its group has sections. */
fun settingsSectionOf(key: String): String? =
    SETTINGS_LAYOUT.values.firstNotNullOfOrNull { sections -> sections.firstOrNull { key in it.keys } }?.title ?: if (key in LISTED_KEYS) null else MORE

private const val MORE = "More"

/**
 * [group]'s rows from [items] (every setting, no headings): each section's heading over the rows it has. Changed holds the
 * rows in [changed], under the name of the group each is in; Search has no rows.
 */
fun settingsRowsFor(group: SettingsGroup, items: List<SettingsItem>, changed: Set<String> = emptySet()): List<SettingsItem> {
    if (group == SettingsGroup.SEARCH) return emptyList()
    if (group == SettingsGroup.CHANGED) {
        if (changed.isEmpty()) return emptyList()
        return SettingsGroup.entries.flatMap { home ->
            val rows = if (home == SettingsGroup.CHANGED) emptyList() else settingsRowsFor(home, items).filter { it !is SettingsItem.Header && it.key in changed }
            if (rows.isEmpty()) emptyList() else listOf(SettingsItem.Header(home.label)) + rows
        }
    }
    val byKey = items.associateBy { it.key }
    val rows = SETTINGS_LAYOUT[group].orEmpty().flatMap { section ->
        val present = section.keys.mapNotNull(byKey::get)
        if (present.isEmpty()) emptyList() else listOfNotNull(section.title?.let { SettingsItem.Header(it) }) + present
    }
    if (group != SettingsGroup.ADVANCED) return rows
    val unlisted = items.filter { it.key !in LISTED_KEYS && it !is SettingsItem.Header }
    return if (unlisted.isEmpty()) rows else rows + SettingsItem.Header(MORE) + unlisted
}
