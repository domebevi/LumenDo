package dev.odinportal.lumen.home.screens

import dev.odinportal.lumen.core.settings.LibrarySettings
import dev.odinportal.lumen.core.settings.NoticeTime
import dev.odinportal.lumen.core.settings.NotificationSettings
import dev.odinportal.lumen.core.settings.TrailerDelay
import dev.odinportal.lumen.core.settings.UiSettings
import dev.odinportal.lumen.home.ui.SettingsItem

/** The Shelf's rows in Settings > Look; the keys keep the names of the layouts they were first made for. */
object LibrarySettingsKeys {
    const val BACKGROUND_SHADE = "spotlight_background_shade"
    const val TRAILER_DELAY = "spotlight_trailer_delay"
    const val GENRES = "library_genres"
    const val ACHIEVEMENTS = "library_achievements"
    const val LOGOS = "shelf_logos"
}

/** Settings > Notifications' rows (Selene's Notifications group and its "Notification sound"). */
object NotificationSettingsKeys {
    const val SESSION_CARD = "notify_session_card"
    const val PROGRESS_CARDS = "notify_progress_cards"
    const val UPDATE_CHECKS = "notify_update_checks"
    const val SOUND = "notify_sound"
    const val TIME = "notify_time"
}

internal fun TrailerDelay.label(): String = when (this) {
    TrailerDelay.S1 -> "1 second"
    TrailerDelay.S2_5 -> "2.5 seconds"
    TrailerDelay.S5 -> "5 seconds"
    TrailerDelay.NEVER -> "Never"
}

internal fun NoticeTime.label(): String = when (this) {
    NoticeTime.SHORT -> "Short"
    NoticeTime.NORMAL -> "Normal"
    NoticeTime.LONG -> "Long"
}

internal const val SHADE_STEP = 25

/** The Shelf's own rows in Settings > Look: what it shows around its covers, the art's shade and the trailers' delay. */
internal fun shelfItems(
    settings: LibrarySettings,
    change: ((LibrarySettings) -> LibrarySettings) -> Unit,
): List<SettingsItem> = listOf(
    SettingsItem.Toggle(
        key = LibrarySettingsKeys.LOGOS,
        label = "Game logos",
        about = "Off: the game's name.",
        checked = settings.logos,
        onToggle = { on -> change { it.copy(logos = on) } },
    ),
    SettingsItem.Toggle(
        key = LibrarySettingsKeys.GENRES,
        label = "Genres",
        checked = settings.genres,
        onToggle = { on -> change { it.copy(genres = on) } },
    ),
    SettingsItem.Toggle(
        key = LibrarySettingsKeys.ACHIEVEMENTS,
        label = "Achievements",
        checked = settings.achievements,
        onToggle = { on -> change { it.copy(achievements = on) } },
    ),
    SettingsItem.Choice(
        key = LibrarySettingsKeys.BACKGROUND_SHADE,
        label = "Background shade",
        about = "How much the art darkens behind text.",
        options = volumeOptions(SHADE_STEP),
        selected = volumeIndex(settings.backgroundShade, SHADE_STEP),
        onSelect = { i -> change { it.copy(backgroundShade = i * SHADE_STEP) } },
        slider = true,
    ),
    SettingsItem.Choice(
        key = LibrarySettingsKeys.TRAILER_DELAY,
        label = "Trailer delay",
        about = "Never: trailers play only when opened.",
        options = TrailerDelay.entries.map { it.label() },
        selected = settings.trailerDelay.ordinal,
        onSelect = { i -> change { it.copy(trailerDelay = TrailerDelay.entries[i]) } },
    ),
)

/** Settings > Notifications' own rows; Update notifications only where Lumen checks for updates ([updates]). */
internal fun notificationItems(
    settings: NotificationSettings,
    updates: Boolean,
    change: ((NotificationSettings) -> NotificationSettings) -> Unit,
): List<SettingsItem> = listOfNotNull(
    SettingsItem.Toggle(
        key = NotificationSettingsKeys.SESSION_CARD,
        label = "Session card",
        about = "How long you played, after a game closes.",
        checked = settings.sessionCard,
        onToggle = { on -> change { it.copy(sessionCard = on) } },
    ),
    SettingsItem.Toggle(
        key = NotificationSettingsKeys.PROGRESS_CARDS,
        label = "Progress cards",
        about = "Game media and GameNative downloads.",
        checked = settings.progressCards,
        onToggle = { on -> change { it.copy(progressCards = on) } },
    ),
    if (updates) {
        SettingsItem.Toggle(
            key = NotificationSettingsKeys.UPDATE_CHECKS,
            label = "Update notifications",
            about = "Checks for a new LumenDo once a day.",
            checked = settings.updateChecks,
            onToggle = { on -> change { it.copy(updateChecks = on) } },
        )
    } else {
        null
    },
    SettingsItem.Toggle(
        key = NotificationSettingsKeys.SOUND,
        label = "Notification sound",
        checked = settings.sound,
        onToggle = { on -> change { it.copy(sound = on) } },
    ),
    SettingsItem.Choice(
        key = NotificationSettingsKeys.TIME,
        label = "Notification time",
        options = NoticeTime.entries.map { it.label() },
        selected = settings.time.ordinal,
        onSelect = { i -> change { it.copy(time = NoticeTime.entries[i]) } },
    ),
)

/** The Shelf, Notifications and start-up sound rows that differ from how Lumen ships. */
internal fun changedShelfAndNotifications(settings: UiSettings): Set<String> = buildSet {
    val ui = UiSettings()
    if (settings.startUpSound != ui.startUpSound) add(SettingsKeys.START_UP_SOUND)
    val l = settings.library
    val ld = ui.library
    if (l.backgroundShade != ld.backgroundShade) add(LibrarySettingsKeys.BACKGROUND_SHADE)
    if (l.trailerDelay != ld.trailerDelay) add(LibrarySettingsKeys.TRAILER_DELAY)
    if (l.genres != ld.genres) add(LibrarySettingsKeys.GENRES)
    if (l.achievements != ld.achievements) add(LibrarySettingsKeys.ACHIEVEMENTS)
    if (l.logos != ld.logos) add(LibrarySettingsKeys.LOGOS)
    if (settings.steamAutoSync != ui.steamAutoSync) add(SettingsKeys.STEAM_AUTO_SYNC)
    if (settings.storeHideOwned != ui.storeHideOwned) add(SettingsKeys.STORE_HIDE_OWNED)
    if (settings.hideNotInstalled != ui.hideNotInstalled) add(SettingsKeys.HIDE_NOT_INSTALLED)
    if (settings.secondScreen != ui.secondScreen) add(SettingsKeys.SECOND_SCREEN)
    if (settings.storeArtBackground != ui.storeArtBackground) add(SettingsKeys.STORE_ART_BACKGROUND)
    val n = settings.notifications
    val nd = ui.notifications
    if (n.sessionCard != nd.sessionCard) add(NotificationSettingsKeys.SESSION_CARD)
    if (n.progressCards != nd.progressCards) add(NotificationSettingsKeys.PROGRESS_CARDS)
    if (n.updateChecks != nd.updateChecks) add(NotificationSettingsKeys.UPDATE_CHECKS)
    if (n.sound != nd.sound) add(NotificationSettingsKeys.SOUND)
    if (n.time != nd.time) add(NotificationSettingsKeys.TIME)
}
