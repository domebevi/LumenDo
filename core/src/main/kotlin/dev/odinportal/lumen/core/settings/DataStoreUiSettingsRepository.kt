package dev.odinportal.lumen.core.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dev.odinportal.lumen.core.library.EmulatorChoices
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Non-visual app state that lives next to [UiSettings] in the same preferences file. */
data class AppPreferences(
    val gameNativeTreeUri: String? = null,
    val droidDeckTreeUri: String? = null,
    /** Tree URI of the folder with the user's own wallpapers (Selene's "Your wallpapers"), or null when none is chosen. */
    val wallpapersTreeUri: String? = null,
    /** Tree URI of the ROMs folder (a folder per system, ES-DE's layout), or null when none is chosen. */
    val romsTreeUri: String? = null,
    /** More folders read for ROMs beside [romsTreeUri] (tree URIs, sorted). */
    val extraRomsTreeUris: List<String> = emptyList(),
    /** Tree URI of Lumen's library folder (its gamenative, droiddeck and roms folders), or null before it's set up. */
    val libraryTreeUri: String? = null,
    val onboardingDone: Boolean = false,
    /** Folder grants Android still held were matched to the folders once ([dev.odinportal.lumen.core.library.LibraryFolders.adopt]). */
    val heldGrantsAdopted: Boolean = false,
    /** LumenDo: each platform's games folder, found by name in [romsTreeUri] or chosen (user, 2026-12-20). */
    val platformFolders: dev.odinportal.lumen.core.library.PlatformFolders = dev.odinportal.lumen.core.library.PlatformFolders(),
    /** LumenDo: tree URI of the main folder, with the Roms, Systems and BIOS folders inside, or null (user, 2026-12-30). */
    val mainTreeUri: String? = null,
    /** LumenDo: the BIOS folder, or null. */
    val biosTreeUri: String? = null,
    /** LumenDo: the Systems folder (a folder per emulator; before 2026-12-30 Saves, a folder per system), or null. */
    val savesTreeUri: String? = null,
    /** LumenDo: each platform's saves folder, found by name in [savesTreeUri] or chosen (Dolphin's own, say). */
    val saveFolders: dev.odinportal.lumen.core.library.PlatformFolders = dev.odinportal.lumen.core.library.PlatformFolders(),
    /** LumenDo: the platforms whose saves sync with the RomM server (off until turned on). */
    val saveSyncSystems: Set<String> = emptySet(),
    /** LumenDo: where saves are kept ([dev.odinportal.lumen.core.saves.SaveServer]'s places; user, 2026-12-29). */
    val savesPlace: String = dev.odinportal.lumen.core.saves.SaveServer.ROMM,
    /** LumenDo: the Google account whose Drive is connected (empty when Google doesn't say); null with none. */
    val driveAccount: String? = null,
) {
    /** Every folder read for ROMs: the ROMs folder first, then the others. */
    // LumenDo: one ROMs folder (More ROM folders removed, user 2026-12-17); folders added before are no longer read
    val romsTreeUris: List<String> get() = listOfNotNull(romsTreeUri)
}

internal val Context.lumenPreferences: DataStore<Preferences> by preferencesDataStore(
    name = "lumen_settings",
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() },
)

class DataStoreUiSettingsRepository(private val context: Context) : UiSettingsRepository {
    private val store: DataStore<Preferences> get() = context.applicationContext.lumenPreferences

    override val settings: Flow<UiSettings> = store.data.map { it.toUiSettings() }.distinctUntilChanged()

    val appPreferences: Flow<AppPreferences> = store.data.map { it.toAppPreferences() }.distinctUntilChanged()

    val mediaDownloads: Flow<MediaDownloads> = store.data.map { it.toMediaDownloads() }.distinctUntilChanged()

    /** Which emulator plays each system and game the player chose one for. */
    val emulatorChoices: Flow<EmulatorChoices> = store.data.map { it.toEmulatorChoices() }.distinctUntilChanged()

    suspend fun currentEmulatorChoices(): EmulatorChoices = emulatorChoices.first()

    suspend fun updateEmulatorChoices(transform: (EmulatorChoices) -> EmulatorChoices) {
        store.edit { prefs ->
            val next = transform(prefs.toEmulatorChoices())
            prefs[Keys.EMULATOR_SYSTEMS] = EmulatorChoices.encode(next.systems)
            prefs[Keys.EMULATOR_GAMES] = EmulatorChoices.encode(next.games)
            prefs[Keys.PC_RUNNER_GAMES] = EmulatorChoices.encode(next.runners)
        }
    }

    override suspend fun update(transform: (UiSettings) -> UiSettings) {
        store.edit { prefs -> prefs.write(transform(prefs.toUiSettings())) }
    }

    suspend fun currentAppPreferences(): AppPreferences = appPreferences.first()

    suspend fun setGameNativeTreeUri(uri: String?) {
        store.edit { prefs ->
            if (uri == null) prefs.remove(Keys.GAMENATIVE_TREE_URI) else prefs[Keys.GAMENATIVE_TREE_URI] = uri
        }
    }


    suspend fun setDroidDeckTreeUri(uri: String?) {
        store.edit { prefs ->
            if (uri == null) prefs.remove(Keys.DROIDDECK_TREE_URI) else prefs[Keys.DROIDDECK_TREE_URI] = uri
        }
    }

    suspend fun setRomsTreeUri(uri: String?) {
        store.edit { prefs ->
            if (uri == null) prefs.remove(Keys.ROMS_TREE_URI) else prefs[Keys.ROMS_TREE_URI] = uri
        }
    }

    /** LumenDo: the platforms' games folders (user, 2026-12-20). */
    suspend fun updatePlatformFolders(transform: (dev.odinportal.lumen.core.library.PlatformFolders) -> dev.odinportal.lumen.core.library.PlatformFolders) {
        store.edit { prefs ->
            val now = dev.odinportal.lumen.core.library.PlatformFolders(
                auto = prefs[Keys.AUTO_PLATFORM_FOLDERS] ?: true,
                chosen = dev.odinportal.lumen.core.library.PlatformFolders.decode(prefs[Keys.PLATFORM_ROMS_TREE_URIS]),
            )
            val next = transform(now)
            prefs[Keys.AUTO_PLATFORM_FOLDERS] = next.auto
            if (next.chosen.isEmpty()) prefs.remove(Keys.PLATFORM_ROMS_TREE_URIS) else prefs[Keys.PLATFORM_ROMS_TREE_URIS] = dev.odinportal.lumen.core.library.PlatformFolders.encode(next.chosen)
        }
    }

    /** LumenDo: the Saves folder (user, 2026-12-20). */
    suspend fun setSavesTreeUri(uri: String?) {
        store.edit { prefs ->
            if (uri == null) prefs.remove(Keys.SAVES_TREE_URI) else prefs[Keys.SAVES_TREE_URI] = uri
        }
    }

    /** LumenDo: the folder that holds Roms, Systems and BIOS (user, 2026-12-30). */
    suspend fun setMainTreeUri(uri: String?) {
        store.edit { prefs ->
            if (uri == null) prefs.remove(Keys.MAIN_TREE_URI) else prefs[Keys.MAIN_TREE_URI] = uri
        }
    }

    /** LumenDo: the BIOS folder (user, 2026-12-30). */
    suspend fun setBiosTreeUri(uri: String?) {
        store.edit { prefs ->
            if (uri == null) prefs.remove(Keys.BIOS_TREE_URI) else prefs[Keys.BIOS_TREE_URI] = uri
        }
    }

    /** LumenDo: where saves are kept from now on. */
    suspend fun setSavesPlace(place: String) {
        store.edit { it[Keys.SAVES_PLACE] = place }
    }

    /** LumenDo: the Google account whose Drive is connected; null takes it away. */
    suspend fun setDriveAccount(account: String?) {
        store.edit { prefs -> if (account == null) prefs.remove(Keys.DRIVE_ACCOUNT) else prefs[Keys.DRIVE_ACCOUNT] = account }
    }

    /** LumenDo: whether [system]'s saves sync. */
    suspend fun setSaveSync(system: String, on: Boolean) {
        store.edit { prefs ->
            val now = prefs[Keys.SAVE_SYNC_SYSTEMS].orEmpty()
            prefs[Keys.SAVE_SYNC_SYSTEMS] = if (on) now + system else now - system
        }
    }

    /** LumenDo: the platforms' saves folders (user, 2026-12-20). */
    suspend fun updateSaveFolders(transform: (dev.odinportal.lumen.core.library.PlatformFolders) -> dev.odinportal.lumen.core.library.PlatformFolders) {
        store.edit { prefs ->
            val now = dev.odinportal.lumen.core.library.PlatformFolders(
                auto = prefs[Keys.AUTO_SAVE_FOLDERS] ?: true,
                chosen = dev.odinportal.lumen.core.library.PlatformFolders.decode(prefs[Keys.PLATFORM_SAVES_TREE_URIS]),
            )
            val next = transform(now)
            prefs[Keys.AUTO_SAVE_FOLDERS] = next.auto
            if (next.chosen.isEmpty()) prefs.remove(Keys.PLATFORM_SAVES_TREE_URIS) else prefs[Keys.PLATFORM_SAVES_TREE_URIS] = dev.odinportal.lumen.core.library.PlatformFolders.encode(next.chosen)
        }
    }

    suspend fun setLibraryTreeUri(uri: String?) {
        store.edit { prefs ->
            if (uri == null) prefs.remove(Keys.LIBRARY_TREE_URI) else prefs[Keys.LIBRARY_TREE_URI] = uri
        }
    }

    suspend fun setWallpapersTreeUri(uri: String?) {
        store.edit { prefs ->
            if (uri == null) prefs.remove(Keys.WALLPAPERS_TREE_URI) else prefs[Keys.WALLPAPERS_TREE_URI] = uri
        }
    }

    suspend fun setHeldGrantsAdopted(done: Boolean) {
        store.edit { prefs -> prefs[Keys.HELD_GRANTS_ADOPTED] = done }
    }

    suspend fun setOnboardingDone(done: Boolean) {
        store.edit { prefs -> prefs[Keys.ONBOARDING_DONE] = done }
    }

    suspend fun updateMediaDownloads(transform: (MediaDownloads) -> MediaDownloads) {
        store.edit { prefs ->
            val next = transform(prefs.toMediaDownloads())
            prefs[Keys.MEDIA_CONSENT] = next.consent.name
            prefs[Keys.MEDIA_GAME_ART] = next.gameArt
            prefs[Keys.MEDIA_TRAILERS] = next.trailers
            prefs[Keys.TRAILER_CACHE] = next.trailerCache.name
            prefs[Keys.MEDIA_PAUSED] = next.paused
            prefs[Keys.MEDIA_INSTALLED_ONLY] = next.installedOnly
        }
    }

    private fun Preferences.toUiSettings(): UiSettings {
        val defaults = UiSettings()
        return UiSettings(
            uiSize = enumOrDefault(this[Keys.UI_SIZE], defaults.uiSize),
            textSize = enumOrDefault(this[Keys.TEXT_SIZE], defaults.textSize),
            reducedMotion = this[Keys.REDUCED_MOTION] ?: defaults.reducedMotion,
            highContrast = this[Keys.HIGH_CONTRAST] ?: defaults.highContrast,
            batteryPercent = this[Keys.BATTERY_PERCENT] ?: defaults.batteryPercent,
            autoBackup = this[Keys.AUTO_BACKUP] ?: defaults.autoBackup,
            autoBackupDay = this[Keys.AUTO_BACKUP_DAY] ?: defaults.autoBackupDay,
            topBarClock = this[Keys.TOP_BAR_CLOCK] ?: defaults.topBarClock,
            topBarBattery = this[Keys.TOP_BAR_BATTERY] ?: defaults.topBarBattery,
            stickLightFade = this[Keys.STICK_LIGHT_FADE] ?: defaults.stickLightFade,
            stickLightWakeDelayMs = this[Keys.STICK_LIGHT_DELAY] ?: defaults.stickLightWakeDelayMs,
            sourceLogos = this[Keys.SOURCE_LOGOS]?.let { runCatching { SourceLogos.valueOf(it) }.getOrNull() } ?: defaults.sourceLogos,
            clock24Hour = this[Keys.CLOCK_24_HOUR],
            // the 2026-12-07 test build stored an on/off switch: off kept the guide shown
            buttonGuide = this[Keys.BUTTON_GUIDE]?.let { runCatching { ButtonGuide.valueOf(it) }.getOrNull() }
                ?: if (this[Keys.HINTS_AUTO_HIDE] == false) ButtonGuide.ALWAYS else ButtonGuide.AUTO_HIDE,
            look = toLook(),
            shuffleWallpapers = this[Keys.SHUFFLE_WALLPAPERS] ?: defaults.shuffleWallpapers,
            startUpSound = this[Keys.START_UP_SOUND] ?: defaults.startUpSound,
            playTrailers = this[Keys.PLAY_TRAILERS] ?: defaults.playTrailers,
            library = toLibrarySettings(),
            notifications = toNotificationSettings(),
            steamAutoSync = this[Keys.STEAM_AUTO_SYNC] ?: defaults.steamAutoSync,
            hideNotInstalled = this[Keys.HIDE_NOT_INSTALLED] ?: defaults.hideNotInstalled,
            secondScreen = this[Keys.SECOND_SCREEN] ?: defaults.secondScreen,
            perfOverlay = (this[Keys.PERF_OVERLAY] ?: defaults.perfOverlay).coerceIn(0, 4),
        )
    }

    /** The look; from the theme chosen before 2026-12-29 while no accent is stored yet. */
    private fun Preferences.toLook(): Look {
        val defaults = Look()
        val background = HomeBackground.named(this[Keys.HOME_BACKGROUND]) ?: defaults.background
        val picture = this[Keys.WALLPAPER]?.takeIf { it.isNotEmpty() }
        val theme = this[Keys.THEME]
        if (this[Keys.ACCENT] == null && theme != null) return Look.fromTheme(theme, this[Keys.OLED_BLACK] ?: false, picture, background)
        return Look(enumOrDefault(this[Keys.ACCENT], defaults.accent), enumOrDefault(this[Keys.BASE], defaults.base), background, picture)
    }

    private fun Preferences.toLibrarySettings(): LibrarySettings {
        val d = LibrarySettings()
        return LibrarySettings(
            trailers = this[Keys.LIBRARY_TRAILERS] ?: d.trailers,
            trailerDelay = enumOrDefault(this[Keys.TRAILER_DELAY], d.trailerDelay),
            backgroundShade = (this[Keys.BACKGROUND_SHADE] ?: d.backgroundShade).coerceIn(0, 100),
            genres = this[Keys.LIBRARY_GENRES] ?: d.genres,
            achievements = this[Keys.LIBRARY_ACHIEVEMENTS] ?: d.achievements,
            logos = this[Keys.SHELF_LOGOS] ?: d.logos,
        )
    }

    private fun Preferences.toNotificationSettings(): NotificationSettings {
        val d = NotificationSettings()
        return NotificationSettings(
            sessionCard = this[Keys.SESSION_CARD] ?: d.sessionCard,
            progressCards = this[Keys.PROGRESS_CARDS] ?: d.progressCards,
            sound = this[Keys.NOTIFICATION_SOUND] ?: d.sound,
            time = enumOrDefault(this[Keys.NOTIFICATION_TIME], d.time),
            updateChecks = this[Keys.UPDATE_CHECKS] ?: d.updateChecks,
        )
    }

    private fun Preferences.toAppPreferences() = AppPreferences(
        gameNativeTreeUri = this[Keys.GAMENATIVE_TREE_URI],
        droidDeckTreeUri = this[Keys.DROIDDECK_TREE_URI],
        wallpapersTreeUri = this[Keys.WALLPAPERS_TREE_URI],
        romsTreeUri = this[Keys.ROMS_TREE_URI],
        extraRomsTreeUris = this[Keys.EXTRA_ROMS_TREE_URIS].orEmpty().sorted(),
        libraryTreeUri = this[Keys.LIBRARY_TREE_URI],
        onboardingDone = this[Keys.ONBOARDING_DONE] ?: false,
        heldGrantsAdopted = this[Keys.HELD_GRANTS_ADOPTED] ?: false,
        platformFolders = dev.odinportal.lumen.core.library.PlatformFolders(
            auto = this[Keys.AUTO_PLATFORM_FOLDERS] ?: true,
            chosen = dev.odinportal.lumen.core.library.PlatformFolders.decode(this[Keys.PLATFORM_ROMS_TREE_URIS]),
        ),
        mainTreeUri = this[Keys.MAIN_TREE_URI],
        biosTreeUri = this[Keys.BIOS_TREE_URI],
        savesTreeUri = this[Keys.SAVES_TREE_URI],
        saveSyncSystems = this[Keys.SAVE_SYNC_SYSTEMS].orEmpty(),
        savesPlace = this[Keys.SAVES_PLACE] ?: dev.odinportal.lumen.core.saves.SaveServer.ROMM,
        driveAccount = this[Keys.DRIVE_ACCOUNT],
        saveFolders = dev.odinportal.lumen.core.library.PlatformFolders(
            auto = this[Keys.AUTO_SAVE_FOLDERS] ?: true,
            chosen = dev.odinportal.lumen.core.library.PlatformFolders.decode(this[Keys.PLATFORM_SAVES_TREE_URIS]),
        ),
    )

    private fun Preferences.toEmulatorChoices() = EmulatorChoices(
        systems = EmulatorChoices.decode(this[Keys.EMULATOR_SYSTEMS]),
        games = EmulatorChoices.decode(this[Keys.EMULATOR_GAMES]),
        runners = EmulatorChoices.decode(this[Keys.PC_RUNNER_GAMES]),
    )

    private fun Preferences.toMediaDownloads(): MediaDownloads {
        val defaults = MediaDownloads()
        return MediaDownloads(
            consent = enumOrDefault(this[Keys.MEDIA_CONSENT], defaults.consent),
            gameArt = this[Keys.MEDIA_GAME_ART] ?: defaults.gameArt,
            trailers = this[Keys.MEDIA_TRAILERS] ?: defaults.trailers,
            trailerCache = enumOrDefault(this[Keys.TRAILER_CACHE], defaults.trailerCache),
            paused = this[Keys.MEDIA_PAUSED] ?: defaults.paused,
            installedOnly = this[Keys.MEDIA_INSTALLED_ONLY] ?: defaults.installedOnly,
        )
    }

    private fun MutablePreferences.write(settings: UiSettings) {
        this[Keys.UI_SIZE] = settings.uiSize.name
        this[Keys.TEXT_SIZE] = settings.textSize.name
        this[Keys.REDUCED_MOTION] = settings.reducedMotion
        this[Keys.HIGH_CONTRAST] = settings.highContrast
        this[Keys.BATTERY_PERCENT] = settings.batteryPercent
        this[Keys.AUTO_BACKUP] = settings.autoBackup
        settings.autoBackupDay?.let { this[Keys.AUTO_BACKUP_DAY] = it } ?: remove(Keys.AUTO_BACKUP_DAY)
        this[Keys.TOP_BAR_CLOCK] = settings.topBarClock
        this[Keys.TOP_BAR_BATTERY] = settings.topBarBattery
        this[Keys.SOURCE_LOGOS] = settings.sourceLogos.name
        this[Keys.STICK_LIGHT_FADE] = settings.stickLightFade
        this[Keys.STICK_LIGHT_DELAY] = settings.stickLightWakeDelayMs
        settings.clock24Hour.let { if (it == null) remove(Keys.CLOCK_24_HOUR) else this[Keys.CLOCK_24_HOUR] = it }
        this[Keys.BUTTON_GUIDE] = settings.buttonGuide.name
        remove(Keys.HINTS_AUTO_HIDE)
        this[Keys.ACCENT] = settings.look.accent.name
        this[Keys.BASE] = settings.look.base.name
        this[Keys.WALLPAPER] = settings.look.picture.orEmpty()
        this[Keys.HOME_BACKGROUND] = settings.look.background.name
        remove(Keys.THEME)
        remove(Keys.OLED_BLACK)
        this[Keys.SHUFFLE_WALLPAPERS] = settings.shuffleWallpapers
        this[Keys.START_UP_SOUND] = settings.startUpSound
        this[Keys.PLAY_TRAILERS] = settings.playTrailers
        this[Keys.LIBRARY_TRAILERS] = settings.library.trailers
        this[Keys.TRAILER_DELAY] = settings.library.trailerDelay.name
        this[Keys.BACKGROUND_SHADE] = settings.library.backgroundShade.coerceIn(0, 100)
        this[Keys.LIBRARY_GENRES] = settings.library.genres
        this[Keys.LIBRARY_ACHIEVEMENTS] = settings.library.achievements
        this[Keys.SHELF_LOGOS] = settings.library.logos
        this[Keys.STEAM_AUTO_SYNC] = settings.steamAutoSync
        this[Keys.HIDE_NOT_INSTALLED] = settings.hideNotInstalled
        this[Keys.SECOND_SCREEN] = settings.secondScreen
        this[Keys.PERF_OVERLAY] = settings.perfOverlay
        val notifications = settings.notifications
        this[Keys.SESSION_CARD] = notifications.sessionCard
        this[Keys.PROGRESS_CARDS] = notifications.progressCards
        this[Keys.NOTIFICATION_SOUND] = notifications.sound
        this[Keys.NOTIFICATION_TIME] = notifications.time.name
        this[Keys.UPDATE_CHECKS] = notifications.updateChecks
    }

    private inline fun <reified E : Enum<E>> enumOrDefault(name: String?, default: E): E =
        enumValues<E>().firstOrNull { it.name == name } ?: default

    private object Keys {
        val UI_SIZE = stringPreferencesKey("ui_size")
        val ACCENT = stringPreferencesKey("accent")
        val BASE = stringPreferencesKey("base_tone")
        val THEME = stringPreferencesKey("theme")
        val WALLPAPER = stringPreferencesKey("wallpaper")
        val HOME_BACKGROUND = stringPreferencesKey("home_background")
        val SHUFFLE_WALLPAPERS = booleanPreferencesKey("shuffle_wallpapers")
        val WALLPAPERS_TREE_URI = stringPreferencesKey("wallpapers_tree_uri")
        val ROMS_TREE_URI = stringPreferencesKey("roms_tree_uri")
        val EXTRA_ROMS_TREE_URIS = stringSetPreferencesKey("extra_roms_tree_uris")
        val AUTO_PLATFORM_FOLDERS = booleanPreferencesKey("auto_platform_folders")
        val PLATFORM_ROMS_TREE_URIS = stringSetPreferencesKey("platform_roms_tree_uris")
        val MAIN_TREE_URI = stringPreferencesKey("main_tree_uri")
        val BIOS_TREE_URI = stringPreferencesKey("bios_tree_uri")
        val SAVES_TREE_URI = stringPreferencesKey("saves_tree_uri")
        val SAVES_PLACE = stringPreferencesKey("saves_place")
        val DRIVE_ACCOUNT = stringPreferencesKey("drive_account")
        val SAVE_SYNC_SYSTEMS = stringSetPreferencesKey("save_sync_systems")
        val AUTO_SAVE_FOLDERS = booleanPreferencesKey("auto_save_folders")
        val PLATFORM_SAVES_TREE_URIS = stringSetPreferencesKey("platform_saves_tree_uris")
        val LIBRARY_TREE_URI = stringPreferencesKey("library_tree_uri")
        val HELD_GRANTS_ADOPTED = booleanPreferencesKey("held_grants_adopted")
        val TEXT_SIZE = stringPreferencesKey("text_size")
        val REDUCED_MOTION = booleanPreferencesKey("reduced_motion")
        val OLED_BLACK = booleanPreferencesKey("oled_black")
        val HIGH_CONTRAST = booleanPreferencesKey("high_contrast")
        val BATTERY_PERCENT = booleanPreferencesKey("battery_percent")
        val AUTO_BACKUP = booleanPreferencesKey("lumendo_auto_backup")
        val AUTO_BACKUP_DAY = stringPreferencesKey("lumendo_auto_backup_day")
        val TOP_BAR_CLOCK = booleanPreferencesKey("top_bar_clock")
        val TOP_BAR_BATTERY = booleanPreferencesKey("top_bar_battery")
        val SOURCE_LOGOS = stringPreferencesKey("source_logos")
        val STICK_LIGHT_FADE = booleanPreferencesKey("stick_light_fade")
        val STICK_LIGHT_DELAY = intPreferencesKey("stick_light_delay_ms")
        val CLOCK_24_HOUR = booleanPreferencesKey("clock_24_hour")
        val HINTS_AUTO_HIDE = booleanPreferencesKey("hints_auto_hide")
        val BUTTON_GUIDE = stringPreferencesKey("button_guide")
        val GAMENATIVE_TREE_URI = stringPreferencesKey("gamenative_tree_uri")
        val ONBOARDING_DONE = booleanPreferencesKey("onboarding_done")
        val DROIDDECK_TREE_URI = stringPreferencesKey("droiddeck_tree_uri")
        // a new key for 1.0 (user, 2026-12-06): downloads are on by default, and an answer to the old pre-release
        // question ("Not now") is not carried over; a choice made from 1.0 on is kept
        val MEDIA_CONSENT = stringPreferencesKey("media_consent_1_0")
        val MEDIA_GAME_ART = booleanPreferencesKey("media_game_art")
        val MEDIA_TRAILERS = booleanPreferencesKey("media_trailers")
        val TRAILER_CACHE = stringPreferencesKey("trailer_cache")
        val MEDIA_PAUSED = booleanPreferencesKey("media_paused")
        val MEDIA_INSTALLED_ONLY = booleanPreferencesKey("media_installed_only")
        val START_UP_SOUND = booleanPreferencesKey("start_up_sound")
        val PLAY_TRAILERS = booleanPreferencesKey("play_trailers")
        // the keys keep the names of the layout they were first made for
        val TRAILER_DELAY = stringPreferencesKey("spotlight_trailer_delay")
        val BACKGROUND_SHADE = intPreferencesKey("spotlight_background_shade")
        val LIBRARY_TRAILERS = booleanPreferencesKey("library_trailers")
        val LIBRARY_GENRES = booleanPreferencesKey("library_genres")
        val LIBRARY_ACHIEVEMENTS = booleanPreferencesKey("library_achievements")
        val SHELF_LOGOS = booleanPreferencesKey("shelf_logos")
        val STEAM_AUTO_SYNC = booleanPreferencesKey("steam_auto_sync")
        val HIDE_NOT_INSTALLED = booleanPreferencesKey("hide_not_installed")
        val SECOND_SCREEN = booleanPreferencesKey("second_screen")
        val PERF_OVERLAY = intPreferencesKey("perf_overlay")
        val SESSION_CARD = booleanPreferencesKey("notify_session_card")
        val PROGRESS_CARDS = booleanPreferencesKey("notify_progress_cards")
        val NOTIFICATION_SOUND = booleanPreferencesKey("notify_sound")
        val NOTIFICATION_TIME = stringPreferencesKey("notify_time")
        val UPDATE_CHECKS = booleanPreferencesKey("notify_update_checks")
        val EMULATOR_SYSTEMS = stringSetPreferencesKey("emulator_systems")
        val EMULATOR_GAMES = stringSetPreferencesKey("emulator_games")
        val PC_RUNNER_GAMES = stringSetPreferencesKey("pc_runner_games")
    }
}
