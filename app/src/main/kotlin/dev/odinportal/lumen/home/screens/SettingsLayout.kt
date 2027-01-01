package dev.odinportal.lumen.home.screens

import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.home.ui.LumenIcon
import dev.odinportal.lumen.home.ui.SettingsItem

/**
 * Settings' categories and pages (user, 2026-12-29: his approved design). The six categories are always on the left, what
 * changes often first in each; a page ([parent] set) holds what is set once, behind one row of its category.
 */
enum class SettingsGroup(val label: String, val icon: LumenIcon, val parent: SettingsGroup? = null) {
    LOOK("Look", LumenIcon.THEME),
    GAMES("Games", LumenIcon.COLLECTION),
    CONTROLLERS("Controllers", LumenIcon.EMULATION),
    CONNECTIONS("Connections", LumenIcon.WIFI),
    SOUND("Sound", LumenIcon.SOUND),
    SYSTEM("System", LumenIcon.SETTINGS),

    PICTURE("Picture", LumenIcon.CAPTURES, LOOK),
    PLATFORMS("Platforms", LumenIcon.EMULATION, GAMES),
    FOLDERS("Folders", LumenIcon.FOLDER, GAMES),
    PROFILES("Profiles", LumenIcon.PERSON, SYSTEM),
    ACCESSIBILITY("Accessibility", LumenIcon.ACCESSIBILITY, SYSTEM),
    NOTIFICATIONS("Notifications", LumenIcon.NOTIFICATIONS, SYSTEM),
    MEDIA("Game media", LumenIcon.DOWNLOADING, SYSTEM),
    SETUP("Setup", LumenIcon.BUILD, SYSTEM),
    BACKUPS("Backups", LumenIcon.HISTORY, SYSTEM),
    ;

    /** The category on the left: itself, or the one its page belongs to. */
    val category: SettingsGroup get() = parent ?: this

    /** The category row's focus key (and test tag). */
    val key: String get() = GROUP_KEY_PREFIX + name.lowercase()

    /** The key of the row that opens this page, in its category. */
    val pageKey: String get() = PAGE_KEY_PREFIX + name.lowercase()

    companion object {
        const val GROUP_KEY_PREFIX = "settings_group:"
        const val PAGE_KEY_PREFIX = "settings_page:"

        val CATEGORIES: List<SettingsGroup> = entries.filter { it.parent == null }

        /** The category whose row has [key]. */
        fun fromKey(key: String?): SettingsGroup? = CATEGORIES.firstOrNull { it.key == key }
    }
}

/** A run of rows in a group under [title] (no heading when null): [keys], then any whose key starts with [prefix]. */
class SettingsSection(val title: String?, val keys: List<String>, private val prefix: String? = null) {
    fun has(key: String): Boolean = key in keys || (prefix != null && key.startsWith(prefix))

    /** This section's rows of [items], in order. */
    fun rows(items: List<SettingsItem>, byKey: Map<String, SettingsItem>): List<SettingsItem> =
        keys.mapNotNull(byKey::get) + if (prefix == null) emptyList() else items.filter { it.key.startsWith(prefix) }
}

/** Where every setting lives: its group, and the section within it. A row not listed here goes under System > More. */
val SETTINGS_LAYOUT: Map<SettingsGroup, List<SettingsSection>> = linkedMapOf(
    SettingsGroup.LOOK to listOf(
        SettingsSection("Colour", listOf(SettingsKeys.ACCENT, SettingsKeys.BASE)),
        SettingsSection("Background", listOf(SettingsKeys.BACKGROUND, SettingsGroup.PICTURE.pageKey, LibrarySettingsKeys.BACKGROUND_SHADE)),
        SettingsSection("Home", listOf(LibrarySettingsKeys.LOGOS, LibrarySettingsKeys.GENRES, LibrarySettingsKeys.ACHIEVEMENTS, SettingsKeys.CLOCK, SettingsKeys.BATTERY)),
        SettingsSection("Game page", listOf(SettingsKeys.PLAYS, LibrarySettingsKeys.TRAILER_DELAY)),
        SettingsSection("Second screen", listOf(SettingsKeys.SECOND_SCREEN)),
    ),
    SettingsGroup.PICTURE to listOf(
        SettingsSection(
            "Your own",
            listOf("wallpaper_picture", SettingsKeys.WALLPAPERS_FOLDER, "wallpapers_clear", "shuffle_wallpapers"),
            prefix = SettingsKeys.OWN_PICTURES,
        ),
        SettingsSection("Pictures", emptyList(), prefix = SettingsKeys.PICTURES),
    ),
    SettingsGroup.GAMES to listOf(
        SettingsSection("Library", listOf(SettingsGroup.PLATFORMS.pageKey, EmulatorsKeys.OPEN, SettingsGroup.FOLDERS.pageKey)),
        SettingsSection("Home", listOf(SettingsKeys.TAB_ORDER, SettingsKeys.COLLECTIONS, SettingsKeys.COLLECTION_ORDER, SettingsKeys.HIDDEN_GAMES)),
        SettingsSection("Launching", listOf("launch_cover")),
    ),
    SettingsGroup.PLATFORMS to listOf(SettingsSection(null, listOf(PlatformKeys.row(PlatformKeys.STEAM)) + Emulation.systems.map { PlatformKeys.row(it.id) })),
    SettingsGroup.FOLDERS to listOf(
        SettingsSection(
            null,
            listOf(
                FolderSettingsKeys.GAMES, PlatformKeys.SAVES_ROOT, FolderSettingsKeys.BIOS, FolderSettingsKeys.EMULATORS,
                FolderSettingsKeys.GAMENATIVE, FolderSettingsKeys.RESCAN,
            ),
        ),
    ),
    SettingsGroup.CONTROLLERS to listOf(
        SettingsSection("Players", listOf(SettingsKeys.PLAYERS, SettingsKeys.PLAYERS_ORDER)),
        SettingsSection("Buttons", listOf("swap_ab", SettingsKeys.HINTS_AUTO_HIDE)),
        SettingsSection("Stick lights", listOf(SettingsKeys.STICK_LIGHT_FADE, SettingsKeys.STICK_LIGHT_DELAY)),
    ),
    SettingsGroup.CONNECTIONS to listOf(
        SettingsSection("Saves", listOf(ConnectionKeys.SAVES_PLACE)),
        SettingsSection("Servers", listOf(ConnectionKeys.row(ConnectionKeys.ROMM), ConnectionKeys.row(ConnectionKeys.DRIVE), ConnectionKeys.row(ConnectionKeys.PC))),
        SettingsSection("Accounts", listOf(ConnectionKeys.row(ConnectionKeys.STEAM), ConnectionKeys.row(ConnectionKeys.RETROACHIEVEMENTS))),
        SettingsSection("Artwork", listOf(ConnectionKeys.row(ConnectionKeys.SCREENSCRAPER), ConnectionKeys.row(ConnectionKeys.STEAMGRIDDB), ConnectionKeys.row(ConnectionKeys.ART_SERVER))),
    ),
    SettingsGroup.SOUND to listOf(
        SettingsSection("Volume", listOf("music_volume", SettingsKeys.EFFECTS)),
        SettingsSection("Menus", listOf(SettingsKeys.BACKGROUND_MUSIC, SettingsKeys.START_UP_SOUND)),
    ),
    SettingsGroup.SYSTEM to listOf(
        SettingsSection(
            "You",
            listOf(SettingsGroup.PROFILES.pageKey, SettingsGroup.ACCESSIBILITY.pageKey, SettingsGroup.NOTIFICATIONS.pageKey),
        ),
        SettingsSection(
            "Device",
            listOf("battery_saver", SettingsGroup.MEDIA.pageKey, "use_as_home", SettingsGroup.SETUP.pageKey, SettingsGroup.BACKUPS.pageKey),
        ),
        SettingsSection("LumenDo", listOf("check_updates", SettingsKeys.REPORT_PROBLEM, "about", SettingsKeys.RESET)),
    ),
    SettingsGroup.PROFILES to listOf(SettingsSection(null, listOf(SettingsKeys.PROFILES, SettingsKeys.PROFILE_EDIT, SettingsKeys.WHO_AT_START))),
    SettingsGroup.ACCESSIBILITY to listOf(SettingsSection(null, listOf("text_size", SettingsKeys.HIGH_CONTRAST, "reduced_motion"))),
    SettingsGroup.NOTIFICATIONS to listOf(
        SettingsSection(
            null,
            listOf(
                NotificationSettingsKeys.SESSION_CARD, NotificationSettingsKeys.PROGRESS_CARDS, "gamenative_downloads",
                NotificationSettingsKeys.UPDATE_CHECKS, NotificationSettingsKeys.SOUND, NotificationSettingsKeys.TIME,
            ),
        ),
    ),
    SettingsGroup.MEDIA to listOf(
        SettingsSection(
            "Downloads",
            listOf(
                DownloadSettingsKeys.STATUS, DownloadSettingsKeys.MEDIA, DownloadSettingsKeys.PAUSE,
                DownloadSettingsKeys.GAME_ART, DownloadSettingsKeys.TRAILERS, DownloadSettingsKeys.INSTALLED_ONLY,
            ),
        ),
        SettingsSection("Space", listOf(DownloadSettingsKeys.TRAILER_CACHE, DownloadSettingsKeys.CLEAR)),
    ),
    SettingsGroup.SETUP to listOf(SettingsSection(null, listOf("setup_check", "usage_access", SettingsKeys.SYSTEM_STATUS))),
    SettingsGroup.BACKUPS to listOf(SettingsSection(null, listOf(FolderSettingsKeys.AUTO_BACKUP, "back_up", "restore"))),
)

private fun sectionOf(key: String): SettingsSection? = SETTINGS_LAYOUT.values.firstNotNullOfOrNull { sections -> sections.firstOrNull { it.has(key) } }

/** The group a setting row lives in (System for a row not listed). */
fun settingsGroupOf(key: String): SettingsGroup =
    SETTINGS_LAYOUT.entries.firstOrNull { (_, sections) -> sections.any { it.has(key) } }?.key ?: SettingsGroup.SYSTEM

/** The section a setting row lives in, if its group has sections. */
fun settingsSectionOf(key: String): String? =
    sectionOf(key).let { if (it == null) MORE else it.title }

/** Where [key] lives, as the player reads it: "System · Store", "Look · Colour". */
internal fun settingsPlaceOf(key: String): String {
    val group = settingsGroupOf(key)
    return listOfNotNull(group.parent?.label, group.label, settingsSectionOf(key).takeIf { group.parent == null }).joinToString(" · ")
}

private const val MORE = "More"

/** [group]'s rows from [items] (every setting, no headings): each section's heading over the rows it has. */
fun settingsRowsFor(group: SettingsGroup, items: List<SettingsItem>): List<SettingsItem> {
    val byKey = items.associateBy { it.key }
    val rows = SETTINGS_LAYOUT[group].orEmpty().flatMap { section ->
        val present = section.rows(items, byKey)
        if (present.isEmpty()) emptyList() else listOfNotNull(section.title?.let { SettingsItem.Header(it) }) + present
    }
    if (group != SettingsGroup.SYSTEM) return rows
    val unlisted = items.filter { sectionOf(it.key) == null && it !is SettingsItem.Header }
    return if (unlisted.isEmpty()) rows else rows + SettingsItem.Header(MORE) + unlisted
}

/** Where Settings was left (Selene's lastGroup and lastKey), kept in `ShellController.lastSettingsKey` as `GROUP/row`. */
internal data class SettingsPlace(val group: SettingsGroup, val row: String?) {
    fun encode(): String = group.name + "/" + row.orEmpty()

    companion object {
        fun decode(value: String?): SettingsPlace? {
            val name = value?.substringBefore('/', missingDelimiterValue = "") ?: return null
            val group = SettingsGroup.entries.firstOrNull { it.name == name } ?: return null
            return SettingsPlace(group, value.substringAfter('/').ifEmpty { null })
        }
    }
}
