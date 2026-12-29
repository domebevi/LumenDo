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
    PROFILES("Profiles", LumenIcon.PERSON, SYSTEM),
    ACCESSIBILITY("Accessibility", LumenIcon.ACCESSIBILITY, SYSTEM),
    NOTIFICATIONS("Notifications", LumenIcon.NOTIFICATIONS, SYSTEM),
    STORE("Store", LumenIcon.STORE, SYSTEM),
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

/** A run of rows in a group under [title] (no heading when null). */
class SettingsSection(val title: String?, val keys: List<String>)

/** Where every setting lives: its group, and the section within it. A row not listed here goes under System > More. */
val SETTINGS_LAYOUT: Map<SettingsGroup, List<SettingsSection>> = linkedMapOf(
    SettingsGroup.LOOK to listOf(
        SettingsSection("Colour", listOf("theme", "oled_black")),
        SettingsSection("Background", listOf(SettingsKeys.BACKGROUND, SettingsGroup.PICTURE.pageKey, LibrarySettingsKeys.BACKGROUND_SHADE)),
        SettingsSection("Home", listOf(LibrarySettingsKeys.LOGOS, LibrarySettingsKeys.GENRES, LibrarySettingsKeys.ACHIEVEMENTS, SettingsKeys.CLOCK, SettingsKeys.BATTERY)),
        SettingsSection("Game page", listOf(SettingsKeys.PLAYS, LibrarySettingsKeys.TRAILER_DELAY)),
        SettingsSection("Second screen", listOf(SettingsKeys.SECOND_SCREEN)),
    ),
    SettingsGroup.PICTURE to listOf(
        SettingsSection(null, listOf("wallpaper_picture", SettingsKeys.WALLPAPERS_FOLDER, "wallpapers_clear", "shuffle_wallpapers")),
    ),
    SettingsGroup.GAMES to listOf(
        SettingsSection("Platforms", listOf(PlatformKeys.row(PlatformKeys.STEAM)) + Emulation.systems.map { PlatformKeys.row(it.id) }),
        SettingsSection("Home", listOf(SettingsKeys.TAB_ORDER, SettingsKeys.COLLECTIONS, SettingsKeys.COLLECTION_ORDER, SettingsKeys.HIDDEN_GAMES)),
        SettingsSection("Folders", listOf(FolderSettingsKeys.GAMES, PlatformKeys.SAVES_ROOT, PlatformKeys.AUTO, FolderSettingsKeys.GAMENATIVE, FolderSettingsKeys.RESCAN)),
        SettingsSection("Launching", listOf("launch_cover")),
    ),
    SettingsGroup.CONTROLLERS to listOf(
        SettingsSection("Players", listOf(SettingsKeys.PLAYERS)),
        SettingsSection("Buttons", listOf("swap_ab", SettingsKeys.HINTS_AUTO_HIDE)),
        SettingsSection("Stick lights", listOf(SettingsKeys.STICK_LIGHT_FADE, SettingsKeys.STICK_LIGHT_DELAY)),
    ),
    SettingsGroup.CONNECTIONS to listOf(
        SettingsSection("Servers", listOf(ConnectionKeys.row(ConnectionKeys.ROMM), ConnectionKeys.row(ConnectionKeys.PC))),
        SettingsSection("Accounts", listOf(ConnectionKeys.row(ConnectionKeys.STEAM), ConnectionKeys.row(ConnectionKeys.RETROACHIEVEMENTS))),
        SettingsSection("Artwork", listOf(ConnectionKeys.row(ConnectionKeys.STEAMGRIDDB), ConnectionKeys.row(ConnectionKeys.ART_SERVER))),
    ),
    SettingsGroup.SOUND to listOf(
        SettingsSection("Volume", listOf("music_volume", SettingsKeys.EFFECTS)),
        SettingsSection("Menus", listOf(SettingsKeys.BACKGROUND_MUSIC, SettingsKeys.START_UP_SOUND)),
    ),
    SettingsGroup.SYSTEM to listOf(
        SettingsSection(
            "You",
            listOf(SettingsGroup.PROFILES.pageKey, SettingsGroup.ACCESSIBILITY.pageKey, SettingsGroup.NOTIFICATIONS.pageKey, SettingsGroup.STORE.pageKey),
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
    SettingsGroup.STORE to listOf(
        SettingsSection(null, listOf(SettingsKeys.STORE_START_TAB, "store_trailers", SettingsKeys.STORE_HIDE_OWNED, SettingsKeys.STORE_ART_BACKGROUND, "store_currency")),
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

private val LISTED_KEYS: Set<String> = SETTINGS_LAYOUT.values.flatMap { sections -> sections.flatMap { it.keys } }.toSet()

/** The group a setting row lives in (System for a row not listed). */
fun settingsGroupOf(key: String): SettingsGroup =
    SETTINGS_LAYOUT.entries.firstOrNull { (_, sections) -> sections.any { key in it.keys } }?.key ?: SettingsGroup.SYSTEM

/** The section a setting row lives in, if its group has sections. */
fun settingsSectionOf(key: String): String? =
    SETTINGS_LAYOUT.values.firstNotNullOfOrNull { sections -> sections.firstOrNull { key in it.keys } }?.title ?: if (key in LISTED_KEYS) null else MORE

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
        val present = section.keys.mapNotNull(byKey::get)
        if (present.isEmpty()) emptyList() else listOfNotNull(section.title?.let { SettingsItem.Header(it) }) + present
    }
    if (group != SettingsGroup.SYSTEM) return rows
    val unlisted = items.filter { it.key !in LISTED_KEYS && it !is SettingsItem.Header }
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
