package dev.odinportal.lumen.home.screens

import android.net.Uri
import dev.odinportal.lumen.core.settings.TrailerDelay
import dev.odinportal.lumen.core.settings.UiSettings

/** Settings' rows by key: what they are saved, found and tested by. */
object SettingsKeys {
    const val ACCENT = "accent"
    const val BASE = "base"
    const val BACKGROUND = "home_background"

    /** The rows of the pictures' grids, by number. */
    const val PICTURES = "pictures:"
    const val OWN_PICTURES = "own_pictures:"
    const val WALLPAPERS_FOLDER = "wallpapers_folder"
    const val CLOCK = "top_bar_clock"
    const val BATTERY = "top_bar_battery"
    const val PLAYS = "game_page_plays"
    const val STICK_LIGHT_FADE = "stick_light_fade"
    const val STICK_LIGHT_DELAY = "stick_light_delay"
    const val HINTS_AUTO_HIDE = "button_guide"
    const val HIGH_CONTRAST = "high_contrast"
    const val HIDDEN_GAMES = "hidden_games"
    const val EFFECTS = "sound_volume"
    const val BACKGROUND_MUSIC = "background_music"
    const val SYSTEM_STATUS = "system_status"
    const val RESET = "reset_settings"
    const val START_UP_SOUND = "start_up_sound"
    const val WHO_AT_START = "who_at_start"
    const val COLLECTION_ORDER = "collection_order"
    const val COLLECTIONS = "collections"
    const val STORE_START_TAB = "store_start_tab"
    const val REPORT_PROBLEM = "report_problem"
    const val STEAM_AUTO_SYNC = "steam_auto_sync"
    const val STORE_HIDE_OWNED = "store_hide_owned"
    const val HIDE_NOT_INSTALLED = "hide_not_installed"
    const val SECOND_SCREEN = "second_screen"
    const val TAB_ORDER = "tab_order"
    const val STORE_ART_BACKGROUND = "store_art_background"
    const val PROFILES = "profiles"
    const val PROFILE_EDIT = "profile_edit"
    const val PLAYERS = "controllers_as_players"
    fun emulator(systemId: String) = "emulator:$systemId"
}

/** A system's emulator row's first option: the first installed one plays it. */
internal const val EMULATOR_AUTOMATIC = "Automatic"

internal const val SOUND_VOLUME_STEP = 10
internal const val MUSIC_VOLUME_STEP = 25

/** A volume slider's stops, 0 to 100 % [step] apart: "Off", then the percentages. */
internal fun volumeOptions(step: Int): List<String> = (0..100 step step).map { if (it == 0) "Off" else "$it%" }

/** The stop nearest [percent]. */
internal fun volumeIndex(percent: Int, step: Int): Int = ((percent.coerceIn(0, 100) + step / 2) / step)

/**
 * Readable name of a folder's URI: `…/tree/primary%3AGameNative%2FSync` becomes `GameNative/Sync`, and a folder inside a
 * tree (`…/tree/primary%3ALumen/document/primary%3ALumen%2Fgamenative`) `Lumen/gamenative`.
 */
fun treeFolderLabel(treeUri: String): String {
    val segments = Uri.parse(treeUri).pathSegments
    val treeIndex = segments.indexOf("tree")
    val documentIndex = segments.indexOf("document")
    val documentId = (if (documentIndex >= 0) segments.getOrNull(documentIndex + 1) else null)
        ?: if (treeIndex >= 0) segments.getOrNull(treeIndex + 1) else null
    if (documentId.isNullOrBlank()) return treeUri
    val volume = documentId.substringBefore(':', missingDelimiterValue = "")
    val path = documentId.substringAfter(':').trim('/')
    return when {
        path.isNotEmpty() -> path
        volume == "primary" -> "Internal storage"
        volume.isNotEmpty() -> volume
        else -> documentId
    }
}

/** Settings > System > Stick lights > Lights after wake: how long they stay dark, in ms. */
internal val STICK_LIGHT_DELAYS = listOf(0, 1000, 2000, 3000, 5000)

internal fun stickLightDelayLabel(ms: Int): String = when {
    ms <= 0 -> "At once"
    ms == 1000 -> "1 second"
    ms % 1000 == 0 -> "${ms / 1000} seconds"
    else -> "${ms / 1000.0} seconds"
}

/** LumenDo: the game page's trailers play only when both switches Lumen kept for them are on; one row shows them. */
internal fun trailersOn(settings: UiSettings): Boolean = settings.playTrailers && settings.library.trailers

/** LumenDo: Look > Game page > Trailers switches both of Lumen's trailer switches together. */
internal fun withTrailers(settings: UiSettings, on: Boolean): UiSettings =
    settings.copy(playTrailers = on, library = settings.library.copy(trailers = on))

/** LumenDo: what a game's page plays, one choice (user, 2026-12-29) over the switches Lumen keeps for it. */
internal enum class GamePagePlays(val label: String, val trailers: Boolean, val music: Boolean) {
    TRAILER("Trailer", trailers = true, music = false),
    TRAILER_WITH_MUSIC("Trailer with music", trailers = true, music = true),
    MUSIC("Music only", trailers = false, music = true),
    NOTHING("Nothing", trailers = false, music = false),
    ;

    companion object {
        fun of(settings: UiSettings, gameSongs: Boolean): GamePagePlays {
            val trailers = trailersOn(settings) && settings.library.trailerDelay != TrailerDelay.NEVER
            return entries.first { it.trailers == trailers && it.music == gameSongs }
        }
    }
}

/** When the game page's trailer may start: never is [GamePagePlays]' own choice. */
internal val TRAILER_DELAYS = TrailerDelay.entries.filter { it != TrailerDelay.NEVER }

/** The game page set to [plays]: both of Lumen's trailer switches, and a delay that lets a trailer start. */
internal fun withPlays(settings: UiSettings, plays: GamePagePlays): UiSettings {
    val next = withTrailers(settings, plays.trailers)
    if (!plays.trailers || next.library.trailerDelay != TrailerDelay.NEVER) return next
    return next.copy(library = next.library.copy(trailerDelay = UiSettings().library.trailerDelay.takeIf { it != TrailerDelay.NEVER } ?: TrailerDelay.S2_5))
}
