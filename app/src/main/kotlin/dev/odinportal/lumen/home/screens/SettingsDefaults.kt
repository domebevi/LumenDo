package dev.odinportal.lumen.home.screens

import dev.odinportal.lumen.core.settings.MediaDownloads
import dev.odinportal.lumen.core.settings.UiSettings
import dev.odinportal.lumen.home.display.RefreshPolicy
import dev.odinportal.lumen.home.shell.BatterySaver
import dev.odinportal.lumen.home.shell.CollectionOrder
import dev.odinportal.lumen.home.shell.ShellController
import dev.odinportal.lumen.home.shell.ShellDialog
import dev.odinportal.lumen.home.shell.ShellPreferenceDefaults
import dev.odinportal.lumen.home.shell.clearSystemEmulators
import dev.odinportal.lumen.home.shell.updateDownloads
import dev.odinportal.lumen.home.sound.UiSound
import dev.odinportal.lumen.home.ui.LumenIcon

/** Selene's "Reset Selene settings?" (`SettingsScreen`, the reset row), the safe answer first. */
internal fun askResetSettings(controller: ShellController) {
    controller.openDialog(
        ShellDialog(
            icon = LumenIcon.RESTART,
            title = "Reset LumenDo settings?",
            body = "Profiles, sign-ins, theme and library stay.",
            yesLabel = "Reset",
            noLabel = "Keep them",
            warning = true,
            widthSu = ShellDialog.WIDTH,
            onYes = {
                resetLumenSettings(controller)
                controller.sounds.play(UiSound.SUCCESS)
            },
            onNo = { controller.sounds.play(UiSound.BACK) },
        ),
    )
}

/**
 * Every switch and choice back to how Lumen ships (what [changedSettings] compares with). Profiles, sign-ins and keys, the
 * library's folders and hidden games, each game's own emulator, the theme and background, the download consent and
 * Android's own settings stay.
 */
internal fun resetLumenSettings(controller: ShellController) {
    val ui = UiSettings()
    controller.updateSettings {
        it.copy(
            uiSize = ui.uiSize,
            textSize = ui.textSize,
            reducedMotion = ui.reducedMotion,
            oledBlack = ui.oledBlack,
            highContrast = ui.highContrast,
            batteryPercent = ui.batteryPercent,
            topBarClock = ui.topBarClock,
            topBarBattery = ui.topBarBattery,
            sourceLogos = ui.sourceLogos,
            stickLightFade = ui.stickLightFade,
            stickLightWakeDelayMs = ui.stickLightWakeDelayMs,
            clock24Hour = ui.clock24Hour,
            buttonGuide = ui.buttonGuide,
            shuffleWallpapers = ui.shuffleWallpapers,
            startUpSound = ui.startUpSound,
            library = ui.library,
            notifications = ui.notifications,
            steamAutoSync = ui.steamAutoSync,
            storeHideOwned = ui.storeHideOwned,
            hideNotInstalled = ui.hideNotInstalled,
            secondScreen = ui.secondScreen,
            storeArtBackground = ui.storeArtBackground,
        )
    }
    val media = MediaDownloads()
    controller.updateDownloads { it.copy(gameArt = media.gameArt, trailers = media.trailers, trailerCache = media.trailerCache, paused = media.paused, installedOnly = media.installedOnly) }
    val defaults = ShellPreferenceDefaults
    with(controller.deps.preferences) {
        setSwapConfirmBack(defaults.SWAP_CONFIRM_BACK)
        setInterfaceSounds(defaults.INTERFACE_SOUNDS)
        setSoundVolume(defaults.SOUND_VOLUME)
        setTrailerSound(defaults.TRAILER_SOUND)
        setStoreTrailers(defaults.STORE_TRAILERS)
        setStoreStartTab(defaults.STORE_START_TAB)
        setGameSongs(defaults.GAME_SONGS)
        setSongsWithoutTrailers(defaults.SONGS_WITHOUT_TRAILERS)
        setMusicVolume(defaults.MUSIC_VOLUME)
        setBackgroundMusic(defaults.BACKGROUND_MUSIC)
        setCollectionOrder(defaults.COLLECTION_ORDER)
        setTabOrder(emptyList())
        setBatterySaver(defaults.BATTERY_SAVER)
        setRefreshPolicy(defaults.REFRESH_POLICY)
        setLoadingScreen(defaults.LOADING_SCREEN)
    }
    if (!controller.profiles.book.askAtStart) controller.profiles.setAskAtStart(true)
    controller.clearSystemEmulators()
}

/**
 * The settings that differ from how Lumen ships (Selene's `IsChanged`): switches and choices only. Rows that open something
 * or mirror an Android setting (Use Lumen as home) never count; the loading screen counts when Lumen's own switch for it is off. [storeTrailers] is null
 * without the Store.
 */
internal fun changedSettings(
    settings: UiSettings,
    downloads: MediaDownloads?,
    swap: Boolean,
    interfaceSounds: Boolean,
    soundVolume: Int,
    trailerSound: Boolean,
    storeTrailers: Boolean?,
    gameSongs: Boolean,
    songsWithoutTrailers: Boolean,
    musicVolume: Int,
    batterySaver: BatterySaver,
    refreshPolicy: RefreshPolicy,
    askAtStart: Boolean = true,
    backgroundMusic: Boolean = ShellPreferenceDefaults.BACKGROUND_MUSIC,
    systemEmulators: Map<String, String> = emptyMap(),
    collectionOrder: CollectionOrder = ShellPreferenceDefaults.COLLECTION_ORDER,
    storeStartTab: Int? = null,
    loadingScreen: Boolean = ShellPreferenceDefaults.LOADING_SCREEN,
): Set<String> = buildSet {
    val ui = UiSettings()
    if (settings.textSize != ui.textSize) add("text_size")
    if (settings.reducedMotion != ui.reducedMotion) add("reduced_motion")
    if (settings.oledBlack != ui.oledBlack) add("oled_black")
    if (settings.highContrast != ui.highContrast) add(SettingsKeys.HIGH_CONTRAST)
    if (settings.batteryPercent != ui.batteryPercent) add(SettingsKeys.BATTERY)
    if (settings.topBarClock != ui.topBarClock) add(SettingsKeys.CLOCK)
    if (settings.topBarBattery != ui.topBarBattery) add(SettingsKeys.BATTERY)
    if (settings.stickLightFade != ui.stickLightFade) add(SettingsKeys.STICK_LIGHT_FADE)
    if (settings.stickLightWakeDelayMs != ui.stickLightWakeDelayMs) add(SettingsKeys.STICK_LIGHT_DELAY)
    if (settings.clock24Hour != ui.clock24Hour) add(SettingsKeys.CLOCK)
    if (settings.buttonGuide != ui.buttonGuide) add(SettingsKeys.HINTS_AUTO_HIDE)
    if (settings.shuffleWallpapers != ui.shuffleWallpapers) add("shuffle_wallpapers")
    addAll(changedShelfAndNotifications(settings))
    val defaults = ShellPreferenceDefaults
    if (swap != defaults.SWAP_CONFIRM_BACK) add("swap_ab")
    if (interfaceSounds != defaults.INTERFACE_SOUNDS || soundVolume != defaults.SOUND_VOLUME) add(SettingsKeys.EFFECTS)
    if (GamePagePlays.of(settings, gameSongs) != GamePagePlays.of(ui, defaults.GAME_SONGS)) add(SettingsKeys.PLAYS)
    if (trailerSound != defaults.TRAILER_SOUND) add("trailer_sound")
    if (storeTrailers != null && storeTrailers != defaults.STORE_TRAILERS) add("store_trailers")
    if (storeStartTab != null && storeStartTab != defaults.STORE_START_TAB) add(SettingsKeys.STORE_START_TAB)
    if (songsWithoutTrailers != defaults.SONGS_WITHOUT_TRAILERS) add("songs_without_trailers")
    if (musicVolume != defaults.MUSIC_VOLUME) add("music_volume")
    if (backgroundMusic != defaults.BACKGROUND_MUSIC) add(SettingsKeys.BACKGROUND_MUSIC)
    if (collectionOrder != defaults.COLLECTION_ORDER) add(SettingsKeys.COLLECTION_ORDER)
    if (batterySaver != defaults.BATTERY_SAVER) add("battery_saver")
    if (!askAtStart) add(SettingsKeys.WHO_AT_START)
    if (loadingScreen != defaults.LOADING_SCREEN) add("launch_cover")
    systemEmulators.keys.forEach { add(SettingsKeys.emulator(it)) }
    if (downloads != null) {
        val media = MediaDownloads()
        if (downloads.gameArt != media.gameArt) add(DownloadSettingsKeys.GAME_ART)
        if (downloads.trailers != media.trailers) add(DownloadSettingsKeys.TRAILERS)
        if (downloads.installedOnly != media.installedOnly) add(DownloadSettingsKeys.INSTALLED_ONLY)
        if (downloads.trailerCache != media.trailerCache) add(DownloadSettingsKeys.TRAILER_CACHE)
        if (downloads.paused != media.paused) add(DownloadSettingsKeys.PAUSE)
    }
}

/** [changedSettings] as they stand now, for a problem report. */
internal fun changedSettings(controller: ShellController): Set<String> {
    val deps = controller.deps
    return with(deps.preferences) {
        changedSettings(
            deps.uiSettings.value, deps.mediaStorage.downloads.value, swapConfirmBack.value, interfaceSounds.value, soundVolume.value,
            trailerSound.value, storeTrailers.value.takeIf { deps.store != null }, gameSongs.value, songsWithoutTrailers.value,
            musicVolume.value, batterySaver.value, refreshPolicy.value,
            askAtStart = controller.profiles.book.askAtStart,
            backgroundMusic = backgroundMusic.value,
            systemEmulators = deps.libraryActions.emulatorChoices.value.systems,
            collectionOrder = collectionOrder.value,
            storeStartTab = storeStartTab.value.takeIf { deps.store != null },
            loadingScreen = loadingScreen.value,
        )
    }
}
