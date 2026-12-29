package dev.odinportal.lumen.core.settings

import kotlinx.coroutines.flow.Flow

enum class UiSize(val scale: Float) { COMPACT(1.0f), DEFAULT(1.25f), LARGE(1.5f) }

enum class TextSize(val multiplier: Float) { P100(1.0f), P115(1.15f), P130(1.3f), P150(1.5f) }

data class UiSettings(
    val uiSize: UiSize = UiSize.DEFAULT,
    val textSize: TextSize = TextSize.P115,
    val reducedMotion: Boolean = false,
    val oledBlack: Boolean = false,
    /** Stronger text, opaque shades behind text over art and a thicker focus ring, through the theme's tokens. */
    val highContrast: Boolean = false,
    /** The battery's percentage inside its icon in the top bar (user, 2026-12-05). */
    val batteryPercent: Boolean = true,
    /** LumenDo: a backup of the settings written once a day to the games folder's `lumendo` folder (user, 2026-12-13). */
    val autoBackup: Boolean = false,
    /** LumenDo: the day ([java.time.LocalDate] text) the last automatic backup was written, or null. */
    val autoBackupDay: String? = null,
    /** The top bar's clock and battery, each shown or not (Reddit, 2026-12: "optionally hide/show different UI items"). */
    val topBarClock: Boolean = true,
    val topBarBattery: Boolean = true,
    /** The top bar's source logos (All, GameNative, …): always, only while their name shows, or never (Reddit, 2026-12). */
    val sourceLogos: SourceLogos = SourceLogos.ALWAYS,
    /** The sticks' lights fade out at screen off and back in on wake (AYN, root) (user, 2026-12-09). */
    val stickLightFade: Boolean = true,
    /** How long the sticks' lights stay dark after a wake, in ms (0: as soon as the device allows, about 0.6 s; user, 2026-12-09: 1 s was too long). */
    val stickLightWakeDelayMs: Int = 0,
    /** The top bar's clock: 24-hour (true), 12-hour (false), or as Android's own setting has it (null) (user, 2026-12-05). */
    val clock24Hour: Boolean? = null,
    /** The bottom button guide: always shown, gone a moment after the last input, or never shown (user, 2026-12-07). */
    val buttonGuide: ButtonGuide = ButtonGuide.AUTO_HIDE,
    /** One of Selene's palettes by id (`theme/Palettes`); unknown ids fall back to Selene's own. */
    val themeId: String = "selene",
    /**
     * Selene's background choice (`Profile.Wallpaper`): a bundled wallpaper as `<theme>/<file>`, one of the user's own as
     * its `content://` document URI, or null for the theme's own.
     */
    val wallpaper: String? = null,
    /** What the home shows behind the games (Selene's "Show"): the focused game's art, or the background only. */
    val homeBackground: HomeBackground = HomeBackground.GAME_ART,
    /** Selene's "Shuffle my wallpapers": when the background is one of the user's own, a different one of them each start. */
    val shuffleWallpapers: Boolean = false,
    /** Selene's "Start-up sound" (`startsound`): the chime as Lumen starts. */
    val startUpSound: Boolean = true,
    /** Master switch for trailer autoplay in every layout (user, 2026-12-08); off keeps every layout's art still. */
    val playTrailers: Boolean = true,
    val library: LibrarySettings = LibrarySettings(),
    val notifications: NotificationSettings = NotificationSettings(),
    /** A signed-in Steam account's owned games are fetched again by themselves when the list is old. */
    val steamAutoSync: Boolean = true,
    /** The Store leaves out games already in the library. */
    val storeHideOwned: Boolean = false,
    /** The home leaves out games that aren't installed (an owned Steam game that isn't on the device). */
    val hideNotInstalled: Boolean = false,
    /** Games get a platform tab of their own (each console's ROMs, PC, Android) without being put in one by hand. */
    /**
     * A second screen (the AYN Thor's lower panel) shows the focused or running game's art. On by default only on the Thor:
     * a device plugged into a TV can see the TV as a second screen, and games must go to the TV there.
     */
    val secondScreen: Boolean = DeviceModel.isThor,

    /** The performance overlay over games (root): 0 off, 1 frame rate only, up to 4 every figure. */
    val perfOverlay: Int = 0,
    /** The Store shows the focused game's art behind it. */
    val storeArtBackground: Boolean = false,
)

/** Selene's Trailer delay (`trailerdelay`): how long a game stays selected before its trailer plays; [NEVER]: only when opened. */
enum class TrailerDelay(val millis: Long?) { S1(1_000L), S2_5(2_500L), S5(5_000L), NEVER(null) }

/** When the bottom button guide shows. */
enum class ButtonGuide { ALWAYS, AUTO_HIDE, OFF }

/** When the top bar shows its source logos: always, only with the source's name (bar focused, or just after a switch), or never. */
enum class SourceLogos { ALWAYS, WITH_NAME, HIDDEN }

/** The Shelf (the home's row of covers) and what it shares with the game's page: the art's shade and the trailers. */
data class LibrarySettings(
    /** The trailer on the game's page. */
    val trailers: Boolean = true,
    val trailerDelay: TrailerDelay = TrailerDelay.S2_5,
    /** How much of the art's shade behind the text is drawn, 0 to 100 %. */
    val backgroundShade: Int = 100,
    /** The game's genres under its figures. */
    val genres: Boolean = true,
    /** The game's RetroAchievements progress at the right. */
    val achievements: Boolean = true,
    /** The game's logo above the covers; off, its name. */
    val logos: Boolean = true,
)

/** How long notices and the session card stay: a share of their usual time. */
enum class NoticeTime(val factor: Float) {
    SHORT(0.5f),
    NORMAL(1f),
    LONG(2f),
    ;

    /** [millis] (the usual time) at this length. */
    fun of(millis: Long): Long = (millis * factor).toLong()
}

/** Selene's Notifications group (`sessioncard`, `taskcards`, `updatecheck`) and its "Notification sound" (`notifysound`). */
data class NotificationSettings(
    val sessionCard: Boolean = true,
    /** The cards for game media and GameNative downloads. */
    val progressCards: Boolean = true,
    val sound: Boolean = true,
    val time: NoticeTime = NoticeTime.NORMAL,
    /** The daily check for a new Lumen and its notice. */
    val updateChecks: Boolean = true,
)

enum class HomeBackground { GAME_ART, BACKGROUND_ONLY }

/** Whether the user allowed game media downloads (Selene's DownloadConsent): asked once, Not now keeps them off. */
enum class MediaConsent { UNASKED, NOT_NOW, ALLOWED }

/** The trailer cache's cap. [OFF] streams trailers without keeping anything on disk. */
enum class TrailerCacheSize(val bytes: Long) {
    OFF(0L),
    MB_150(150L * 1024 * 1024),
    MB_300(300L * 1024 * 1024),
    GB_1(1024L * 1024 * 1024),
}

/**
 * What Lumen may download for the library. Downloads run while [consent] is [MediaConsent.ALLOWED], which a fresh
 * install starts with (no stored choice); a stored choice (Not now, Stop downloads, or an older install's unanswered
 * question) is kept. [gameArt] covers covers, backgrounds, logos and screenshots, and [trailers] covers trailer lookups
 * and playback. [installedOnly] keeps art and trailers to installed games (the rest show their source's own art). [paused] holds the background download queue (consent and the switches stay as they are); trailers
 * and art a screen asks for while browsing still play.
 */
data class MediaDownloads(
    val consent: MediaConsent = MediaConsent.ALLOWED,
    val gameArt: Boolean = true,
    val trailers: Boolean = true,
    val trailerCache: TrailerCacheSize = TrailerCacheSize.MB_300,
    val paused: Boolean = false,
    val installedOnly: Boolean = false,
) {
    val allowed: Boolean get() = consent == MediaConsent.ALLOWED
    val trailersAllowed: Boolean get() = allowed && trailers
}

interface UiSettingsRepository {
    val settings: Flow<UiSettings>
    suspend fun update(transform: (UiSettings) -> UiSettings)
}
