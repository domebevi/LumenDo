package dev.odinportal.lumen.home.screens

import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.core.library.GameSource
import dev.odinportal.lumen.core.settings.Accent
import dev.odinportal.lumen.core.settings.BaseTone
import dev.odinportal.lumen.core.settings.ButtonGuide
import dev.odinportal.lumen.core.settings.HomeBackground
import dev.odinportal.lumen.core.settings.Look
import dev.odinportal.lumen.core.settings.TextSize
import dev.odinportal.lumen.core.settings.UiSettings
import dev.odinportal.lumen.home.shell.BatterySaver
import dev.odinportal.lumen.home.shell.CollectionOrder
import dev.odinportal.lumen.home.shell.Destination
import dev.odinportal.lumen.home.shell.ShellController
import dev.odinportal.lumen.home.shell.autoBackupIfDue
import dev.odinportal.lumen.home.shell.backUpSettings
import dev.odinportal.lumen.home.shell.checkForUpdates
import dev.odinportal.lumen.home.shell.chooseWallpaperPicture
import dev.odinportal.lumen.home.shell.clearWallpapersFolder
import dev.odinportal.lumen.home.shell.formatBytes
import dev.odinportal.lumen.home.shell.pickGameNativeFolder
import dev.odinportal.lumen.home.shell.pickRomsFolder
import dev.odinportal.lumen.home.shell.pickSavesFolder
import dev.odinportal.lumen.home.shell.pickWallpapersFolder
import dev.odinportal.lumen.home.shell.reportProblem
import dev.odinportal.lumen.home.shell.restoreSettings
import dev.odinportal.lumen.home.shell.setAutoPlatformFolders
import dev.odinportal.lumen.home.shell.setAutoSaveFolders
import dev.odinportal.lumen.home.theme.Lumen
import dev.odinportal.lumen.home.theme.SeleneWallpapers
import dev.odinportal.lumen.home.theme.baseColour
import dev.odinportal.lumen.home.ui.BACKDROP_STILL_MODEL
import dev.odinportal.lumen.home.ui.ChoiceTile
import dev.odinportal.lumen.home.ui.PICTURE_COLUMNS
import dev.odinportal.lumen.home.ui.PictureTile
import dev.odinportal.lumen.home.ui.SettingsItem
import dev.odinportal.lumen.privileged.PrivilegedState

/*
 * Every setting's row, a function per category. Where each one sits (category, page, section, order) is SETTINGS_LAYOUT's.
 */

/** Every setting there is on this device; [open] opens a page ([SettingsGroup.parent] set). */
@Composable
internal fun settingsItems(controller: ShellController, open: (SettingsGroup) -> Unit): List<SettingsItem> {
    val settings by controller.deps.uiSettings.collectAsStateWithLifecycle()
    return lookItems(controller, settings, open) +
        gamesItems(controller) +
        controllersItems(controller, settings) +
        savesPlaceItems(controller) +
        connectionRows(rememberConnections(controller)) { key -> controller.navigate(Destination.Connections(key)) } +
        soundItems(controller, settings) +
        youItems(controller, settings, open) +
        deviceItems(controller, settings, open)
}

/** The row in its category that opens [page], [summary] on its right. */
private fun pageRow(page: SettingsGroup, open: (SettingsGroup) -> Unit, summary: String? = null) = SettingsItem.Action(
    key = page.pageKey,
    label = page.label,
    onActivate = { open(page) },
    trailingText = summary,
)

/** One of [entries] by its name. */
private fun <T> choice(key: String, label: String, entries: List<T>, selected: T, name: (T) -> String, about: String? = null, set: (T) -> Unit) =
    SettingsItem.Choice(
        key = key,
        label = label,
        about = about,
        options = entries.map(name),
        selected = entries.indexOf(selected).coerceAtLeast(0),
        onSelect = { i -> set(entries[i]) },
    )

/** The top bar's clock, one choice over Lumen's two switches. */
internal enum class ClockChoice(val label: String) { OFF("Off"), H12("12-hour"), H24("24-hour") }

internal fun clockChoice(settings: UiSettings, androidIs24Hour: Boolean): ClockChoice = when {
    !settings.topBarClock -> ClockChoice.OFF
    settings.clock24Hour ?: androidIs24Hour -> ClockChoice.H24
    else -> ClockChoice.H12
}

internal fun withClock(settings: UiSettings, choice: ClockChoice): UiSettings =
    if (choice == ClockChoice.OFF) settings.copy(topBarClock = false) else settings.copy(topBarClock = true, clock24Hour = choice == ClockChoice.H24)

/** The top bar's battery, one choice over Lumen's two switches. */
internal enum class BatteryChoice(val label: String) { OFF("Off"), ICON("Icon"), PERCENTAGE("Percentage") }

internal fun batteryChoice(settings: UiSettings): BatteryChoice = when {
    !settings.topBarBattery -> BatteryChoice.OFF
    settings.batteryPercent -> BatteryChoice.PERCENTAGE
    else -> BatteryChoice.ICON
}

internal fun withBattery(settings: UiSettings, choice: BatteryChoice): UiSettings =
    if (choice == BatteryChoice.OFF) settings.copy(topBarBattery = false) else settings.copy(topBarBattery = true, batteryPercent = choice == BatteryChoice.PERCENTAGE)

@Composable
private fun lookItems(controller: ShellController, settings: UiSettings, open: (SettingsGroup) -> Unit): List<SettingsItem> {
    val deps = controller.deps
    val context = LocalContext.current
    val secondDisplay by deps.secondDisplay.collectAsStateWithLifecycle()
    val gameSongs by deps.preferences.gameSongs.collectAsStateWithLifecycle()
    val wallpapersFolder by deps.ownWallpapers.folder.collectAsStateWithLifecycle()
    val folderLabel = wallpapersFolder?.let(::treeFolderLabel)
    val look = settings.look
    fun change(transform: (Look) -> Look) = controller.updateSettings { it.copy(look = transform(it.look)) }
    val picture = look.background == HomeBackground.PICTURE
    val ownPictures by produceState(emptyList<String>(), wallpapersFolder, look.picture) { value = deps.ownWallpapers.pictures() }
    val ownColumn = remember { mutableIntStateOf(0) }
    val pictureColumn = remember { mutableIntStateOf(0) }
    val plays = GamePagePlays.of(settings, gameSongs)
    return listOfNotNull(
        choice(SettingsKeys.ACCENT, "Accent", Accent.entries, look.accent, Accent::label) { accent -> change { it.copy(accent = accent) } }
            .copy(tiles = Accent.entries.map { accent -> ChoiceTile.Swatch(accent.argb?.let(::Color)) }),
        choice(SettingsKeys.BASE, "Base", BaseTone.entries, look.base, BaseTone::label) { base -> change { it.copy(base = base) } }
            .copy(tiles = BaseTone.entries.map { ChoiceTile.Screen(brush = SolidColor(baseColour(it, Lumen.colors.accent)), low = true) }),
        choice(SettingsKeys.BACKGROUND, "Show", HomeBackground.entries, look.background, HomeBackground::label) { background -> change { it.copy(background = background) } }
            .copy(tiles = HomeBackground.entries.map { backgroundTile(it, look.picture) }),
        *shelfItems(settings.library, trailers = plays.trailers) { transform -> controller.updateSettings { it.copy(library = transform(it.library)) } }
            // a plain colour has nothing to shade
            .filterNot { it.key == LibrarySettingsKeys.BACKGROUND_SHADE && look.background == HomeBackground.COLOUR }.toTypedArray(),
        choice(SettingsKeys.CLOCK, "Clock", ClockChoice.entries, clockChoice(settings, DateFormat.is24HourFormat(context)), ClockChoice::label) { choice ->
            controller.updateSettings { withClock(it, choice) }
        },
        choice(SettingsKeys.BATTERY, "Battery", BatteryChoice.entries, batteryChoice(settings), BatteryChoice::label) { choice ->
            controller.updateSettings { withBattery(it, choice) }
        },
        choice(SettingsKeys.PLAYS, "Plays", GamePagePlays.entries, plays, GamePagePlays::label, about = "The music streams from YouTube.") { choice ->
            controller.updateSettings { withPlays(it, choice) }
            deps.preferences.setGameSongs(choice.music)
            deps.preferences.setTrailerSound(!choice.music)
            if (choice.music) deps.preferences.setSongsWithoutTrailers(true)
        },
        // only on a handheld with a second screen (the AYN Thor) or with one plugged in
        SettingsItem.Toggle(
            key = SettingsKeys.SECOND_SCREEN,
            label = "Second screen",
            about = "Shows the selected game's art on the other screen.",
            checked = settings.secondScreen,
            onToggle = { on -> controller.updateSettings { it.copy(secondScreen = on) } },
        ).takeIf { secondDisplay },
    ) + if (!picture) {
        emptyList()
    } else {
        listOfNotNull(
            pageRow(SettingsGroup.PICTURE, open, SeleneWallpapers.name(SeleneWallpapers.resolve(look.picture))),
            SettingsItem.Action(
                key = "wallpaper_picture",
                label = "Choose a picture",
                about = "Your own picture as the background.",
                onActivate = controller::chooseWallpaperPicture,
            ),
            SettingsItem.Action(
                key = SettingsKeys.WALLPAPERS_FOLDER,
                label = "Pictures folder",
                onActivate = controller::pickWallpapersFolder,
                trailingText = folderLabel ?: "Not set",
                trailingColor = if (folderLabel == null) Lumen.colors.ink60 else Lumen.colors.ink85,
            ),
            SettingsItem.Action(
                key = "wallpapers_clear",
                label = "Remove the folder",
                onActivate = controller::clearWallpapersFolder,
                chevron = false,
            ).takeIf { folderLabel != null },
            SettingsItem.Toggle(
                key = "shuffle_wallpapers",
                label = "Shuffle at start",
                about = "A different one of your own pictures each time.",
                checked = settings.shuffleWallpapers,
                onToggle = { on -> controller.updateSettings { it.copy(shuffleWallpapers = on) } },
            ),
        ) + pictureRows(SettingsKeys.OWN_PICTURES, ownPictures, look.picture, ownColumn) { path -> change { it.copy(picture = path) } } +
            pictureRows(SettingsKeys.PICTURES, BUNDLED_PICTURES, SeleneWallpapers.resolve(look.picture), pictureColumn) { path -> change { it.copy(picture = path) } }
    }
}

/** LumenDo's own background, Android's wallpaper, then every bundled picture. */
private val BUNDLED_PICTURES: List<String?> = listOf(null, SeleneWallpapers.SYSTEM) + SeleneWallpapers.all

/** A background picture's Coil model; null for Android's wallpaper, which only the home can show. */
private fun pictureModel(path: String?): String? = when {
    path == null -> BACKDROP_STILL_MODEL
    SeleneWallpapers.isSystem(path) -> null
    else -> SeleneWallpapers.model(path)
}

/** [paths] as a grid, a [SettingsItem.Pictures] for each of its rows. */
private fun pictureRows(prefix: String, paths: List<String?>, chosen: String?, column: MutableIntState, onSelect: (String?) -> Unit): List<SettingsItem> =
    paths.chunked(PICTURE_COLUMNS).mapIndexed { i, row ->
        SettingsItem.Pictures(prefix + i, row.map { PictureTile(it, SeleneWallpapers.name(it), pictureModel(it)) }, chosen, column, onSelect)
    }

@Composable
private fun backgroundTile(background: HomeBackground, picture: String?): ChoiceTile = when (background) {
    HomeBackground.GAME_ART -> ChoiceTile.Screen(image = GAME_ART_SAMPLE)
    HomeBackground.COLOUR -> ChoiceTile.Screen(brush = Lumen.brushes.colour)
    HomeBackground.PICTURE -> ChoiceTile.Screen(image = pictureModel(SeleneWallpapers.resolve(picture)) ?: BACKDROP_STILL_MODEL)
}

private const val GAME_ART_SAMPLE = "file:///android_asset/third_party/sample/expedition33-hero.jpg"

@Composable
private fun gamesItems(controller: ShellController): List<SettingsItem> {
    val deps = controller.deps
    val library = deps.libraryActions
    val games by deps.library.games.collectAsStateWithLifecycle()
    val hidden by library.hiddenGames.collectAsStateWithLifecycle()
    val removed by library.removedGames.collectAsStateWithLifecycle()
    val romsFolder by library.romsFolder.collectAsStateWithLifecycle()
    val savesFolder by library.savesFolder.collectAsStateWithLifecycle()
    val gameNativeFolder by library.gameNativeFolder.collectAsStateWithLifecycle()
    val steamFolder by library.droidDeckFolder.collectAsStateWithLifecycle()
    val platformFolders by library.platformFolders.collectAsStateWithLifecycle()
    val saveFolders by library.saveFolders.collectAsStateWithLifecycle()
    val emulatorChoices by library.emulatorChoices.collectAsStateWithLifecycle()
    val collections by controller.collections.all.collectAsStateWithLifecycle()
    val collectionOrder by deps.preferences.collectionOrder.collectAsStateWithLifecycle()
    val tabOrder by deps.preferences.tabOrder.collectAsStateWithLifecycle()
    val hiddenTabs by deps.preferences.hiddenTabs.collectAsStateWithLifecycle()
    val loadingScreen by deps.preferences.loadingScreen.collectAsStateWithLifecycle()
    // an app installed or removed, or the accessibility service turned on, while another screen was up
    fun emulators() = Emulation.systems.associate { it.id to library.installedEmulators(it.id) }
    var installedApps by remember { mutableStateOf(deps.sourceApps.installedSources()) }
    var installedEmulators by remember { mutableStateOf(emulators()) }
    var launchCoverOn by remember { mutableStateOf(deps.launchCover.isTurnedOn()) }
    OnResume {
        installedApps = deps.sourceApps.installedSources()
        installedEmulators = emulators()
        launchCoverOn = deps.launchCover.isTurnedOn()
    }
    val serviceChecks by controller.loadingScreenChecks.collectAsStateWithLifecycle()
    LaunchedEffect(serviceChecks) { launchCoverOn = deps.launchCover.isTurnedOn() }
    val dim = Lumen.colors.ink70
    val openPlatform = { system: String -> controller.navigate(Destination.Platform(system)) }
    return listOfNotNull(
        steamPlatformRow(games, openPlatform).takeIf { GameSource.DROIDDECK in installedApps || steamFolder != null },
        *platformRows(
            listedPlatforms(games, platformFolders, installedEmulators),
            games,
            emulatorOf = { system -> platformEmulatorName(installedEmulators[system].orEmpty(), emulatorChoices.systems[system]) },
            open = openPlatform,
        ).toTypedArray(),
        SettingsItem.Action(
            key = SettingsKeys.TAB_ORDER,
            // LumenDo: the tabs' order, and which to hide (user, 2026-12-12)
            label = "Tab order",
            about = "Order and hide.",
            onActivate = { controller.navigate(Destination.TabOrder) },
            trailingText = if (tabOrder.isEmpty() && hiddenTabs.isEmpty()) null else "Custom",
            trailingColor = dim,
        ),
        SettingsItem.Action(
            key = SettingsKeys.COLLECTIONS,
            label = "Collections",
            onActivate = { controller.navigate(Destination.Collections) },
            trailingText = if (collections.isEmpty()) "None" else collections.size.toString(),
            trailingColor = dim,
        ),
        choice(SettingsKeys.COLLECTION_ORDER, "Game order", CollectionOrder.entries, collectionOrder, CollectionOrder::label, set = deps.preferences::setCollectionOrder),
        SettingsItem.Action(
            key = SettingsKeys.HIDDEN_GAMES,
            label = "Hidden games",
            onActivate = { controller.navigate(Destination.HiddenGames) },
            // the removed games are put back from the same screen
            trailingText = (hidden.size + removed.size).let { if (it == 0) "None" else it.toString() },
            trailingColor = dim,
        ),
        *folderItems(
            FolderState(
                games = romsFolder,
                saves = savesFolder,
                gameNative = gameNativeFolder,
                gameNativeInstalled = GameSource.GAMENATIVE in installedApps,
                matchByName = platformFolders.auto && saveFolders.auto,
            ),
            FolderActions(
                chooseGames = controller::pickRomsFolder,
                chooseSaves = controller::pickSavesFolder,
                setMatchByName = { on ->
                    controller.setAutoPlatformFolders(on)
                    controller.setAutoSaveFolders(on)
                },
                chooseGameNative = controller::pickGameNativeFolder,
                rescan = controller::refreshLibrary,
            ),
        ).toTypedArray(),
        SettingsItem.Toggle(
            key = "launch_cover",
            label = "Loading screen",
            about = "Over games as they start: B cancels a launch. Turns on by itself with Shizuku, otherwise in Accessibility.",
            checked = loadingScreen && launchCoverOn,
            onToggle = { on -> if (on) controller.turnOnLoadingScreen() else deps.preferences.setLoadingScreen(false) },
        ),
    )
}

@Composable
private fun controllersItems(controller: ShellController, settings: UiSettings): List<SettingsItem> {
    val deps = controller.deps
    val swap by deps.preferences.swapConfirmBack.collectAsStateWithLifecycle()
    return listOfNotNull(
        playersItem(controller),
        SettingsItem.Toggle(
            key = "swap_ab",
            label = "Swap A and B",
            about = "Leave off if Android already swaps them.",
            checked = swap,
            onToggle = { on -> deps.preferences.setSwapConfirmBack(on) },
        ),
        choice(SettingsKeys.HINTS_AUTO_HIDE, "Button guide", ButtonGuide.entries, settings.buttonGuide, ButtonGuide::label) { guide ->
            controller.updateSettings { it.copy(buttonGuide = guide) }
        },
        SettingsItem.Toggle(
            key = SettingsKeys.STICK_LIGHT_FADE,
            label = "Fade with the screen",
            about = "Out when the screen turns off, in when it wakes. Needs root.",
            checked = settings.stickLightFade,
            onToggle = { on -> controller.updateSettings { it.copy(stickLightFade = on) } },
        ),
        choice(SettingsKeys.STICK_LIGHT_DELAY, "Back on after", STICK_LIGHT_DELAYS, settings.stickLightWakeDelayMs, ::stickLightDelayLabel) { delay ->
            controller.updateSettings { it.copy(stickLightWakeDelayMs = delay) }
        },
    )
}

private fun ButtonGuide.label(): String = when (this) {
    ButtonGuide.ALWAYS -> "Always"
    ButtonGuide.AUTO_HIDE -> "2.5 seconds"
    ButtonGuide.OFF -> "Hidden"
}

/** Controllers as players: the in-game menu's switch, only where root can place them. */
@Composable
private fun playersItem(controller: ShellController): SettingsItem? {
    val players = controller.deps.controllerPlayers ?: return null
    val root by produceState(false) { value = controller.deps.privileged.deviceTuning() != null }
    val on by players.enabled.collectAsStateWithLifecycle()
    OnResume(players::refresh)
    if (!root) return null
    return SettingsItem.Toggle(
        key = SettingsKeys.PLAYERS,
        label = "Controllers as players",
        about = "In games, external controllers play as Players 1 to 4. Their order is in the game's menu (Back).",
        checked = on,
        onToggle = players::setEnabled,
    )
}

@Composable
private fun soundItems(controller: ShellController, settings: UiSettings): List<SettingsItem> {
    val preferences = controller.deps.preferences
    val music by preferences.musicVolume.collectAsStateWithLifecycle()
    val effectsOn by preferences.interfaceSounds.collectAsStateWithLifecycle()
    val effects by preferences.soundVolume.collectAsStateWithLifecycle()
    val backgroundMusic by preferences.backgroundMusic.collectAsStateWithLifecycle()
    return listOf(
        SettingsItem.Choice(
            key = "music_volume",
            label = "Music",
            options = volumeOptions(MUSIC_VOLUME_STEP),
            selected = volumeIndex(music, MUSIC_VOLUME_STEP),
            onSelect = { i -> preferences.setMusicVolume(i * MUSIC_VOLUME_STEP) },
            slider = true,
        ),
        // one line over Lumen's switch and its volume: Off turns them off, and the volume stays for the switch elsewhere
        SettingsItem.Choice(
            key = SettingsKeys.EFFECTS,
            label = "Effects",
            options = volumeOptions(SOUND_VOLUME_STEP),
            selected = if (effectsOn) volumeIndex(effects, SOUND_VOLUME_STEP) else 0,
            onSelect = { i ->
                if (i > 0) preferences.setSoundVolume(i * SOUND_VOLUME_STEP)
                preferences.setInterfaceSounds(i > 0)
            },
            slider = true,
        ),
        SettingsItem.Toggle(
            key = SettingsKeys.BACKGROUND_MUSIC,
            label = "Background music",
            checked = backgroundMusic,
            onToggle = { on -> preferences.setBackgroundMusic(on) },
        ),
        SettingsItem.Toggle(
            key = SettingsKeys.START_UP_SOUND,
            label = "Start-up sound",
            checked = settings.startUpSound,
            onToggle = { on -> controller.updateSettings { it.copy(startUpSound = on) } },
        ),
    )
}

/** System > You: the profiles, what helps to read and hear, and the store. */
@Composable
private fun youItems(controller: ShellController, settings: UiSettings, open: (SettingsGroup) -> Unit): List<SettingsItem> {
    val deps = controller.deps
    val profiles = controller.profiles
    val several = profiles.book.profiles.size > 1
    var downloadAlertsOn by remember { mutableStateOf(deps.gameDownloads.hasAccess()) }
    OnResume { downloadAlertsOn = deps.gameDownloads.hasAccess() }
    return listOfNotNull(
        pageRow(SettingsGroup.PROFILES, open, profiles.active?.name),
        SettingsItem.Action(
            key = SettingsKeys.PROFILES,
            label = "Profiles",
            onActivate = { controller.navigate(Destination.Who()) },
            trailingText = profiles.book.profiles.size.let { if (it == 1) "1 player" else "$it players" },
            trailingColor = Lumen.colors.ink70,
        ),
        profiles.active?.let { active ->
            SettingsItem.Action(
                key = SettingsKeys.PROFILE_EDIT,
                label = "Your profile",
                onActivate = { controller.navigate(Destination.ProfileEdit(active.id)) },
                trailingText = active.name,
                trailingColor = Lumen.colors.ink85,
            )
        },
        // only where more than one person has a profile
        SettingsItem.Toggle(
            key = SettingsKeys.WHO_AT_START,
            label = "Who's playing?",
            about = "Each time LumenDo starts. Off: the last player signs in.",
            checked = profiles.book.askAtStart,
            onToggle = { on -> profiles.setAskAtStart(on) },
        ).takeIf { several },
        pageRow(SettingsGroup.ACCESSIBILITY, open),
        SettingsItem.Choice(
            key = "text_size",
            label = "Text size",
            options = TextSize.entries.map { "${(it.multiplier * 100).toInt()}%" },
            selected = settings.textSize.ordinal,
            onSelect = { i -> controller.updateSettings { it.copy(textSize = TextSize.entries[i]) } },
            slider = true,
        ),
        SettingsItem.Toggle(
            key = SettingsKeys.HIGH_CONTRAST,
            label = "High contrast",
            checked = settings.highContrast,
            onToggle = { on -> controller.updateSettings { it.copy(highContrast = on) } },
        ),
        SettingsItem.Toggle(
            key = "reduced_motion",
            label = "Reduce motion",
            about = "Also on when Android's Remove animations is on.",
            checked = settings.reducedMotion,
            onToggle = { on -> controller.updateSettings { it.copy(reducedMotion = on) } },
        ),
        pageRow(SettingsGroup.NOTIFICATIONS, open),
        *notificationItems(
            settings.notifications,
            updates = deps.updates != null,
            change = { transform -> controller.updateSettings { it.copy(notifications = transform(it.notifications)) } },
        ).toTypedArray(),
        SettingsItem.Action(
            key = "gamenative_downloads",
            label = "GameNative downloads",
            about = "LumenDo reads only GameNative's notifications.",
            onActivate = { controller.openSystemScreen(deps.gameDownloads::openAccessSettings) },
            trailingText = if (downloadAlertsOn) "On" else "Off",
            trailingColor = if (downloadAlertsOn) Lumen.colors.ink85 else Lumen.colors.ink60,
        ),
    ) + if (deps.store == null) emptyList() else listOf(pageRow(SettingsGroup.STORE, open)) + storeItems(controller, settings)
}

@Composable
private fun storeItems(controller: ShellController, settings: UiSettings): List<SettingsItem> {
    val preferences = controller.deps.preferences
    val trailers by preferences.storeTrailers.collectAsStateWithLifecycle()
    val startTab by preferences.storeStartTab.collectAsStateWithLifecycle()
    return listOf(
        SettingsItem.Choice(
            key = SettingsKeys.STORE_START_TAB,
            label = "Opens on",
            options = STORE_TABS,
            selected = startTab.coerceIn(0, STORE_TABS.lastIndex),
            onSelect = { i -> preferences.setStoreStartTab(i) },
        ),
        SettingsItem.Toggle(
            key = "store_trailers",
            label = "Trailers",
            checked = trailers,
            onToggle = { on -> preferences.setStoreTrailers(on) },
        ),
        SettingsItem.Toggle(
            key = SettingsKeys.STORE_HIDE_OWNED,
            label = "Hide games you own",
            about = "Leaves out games already in your library.",
            checked = settings.storeHideOwned,
            onToggle = { on -> controller.updateSettings { it.copy(storeHideOwned = on) } },
        ),
        SettingsItem.Toggle(
            key = SettingsKeys.STORE_ART_BACKGROUND,
            label = "Game art background",
            checked = settings.storeArtBackground,
            onToggle = { on -> controller.updateSettings { it.copy(storeArtBackground = on) } },
        ),
        SettingsItem.Action(
            key = "store_currency",
            label = "Currency",
            onActivate = { controller.navigate(Destination.StoreCurrency) },
        ),
    )
}

/** System > Device and LumenDo: the battery, the media kept, the setup, the backups and the app itself. */
@Composable
private fun deviceItems(controller: ShellController, settings: UiSettings, open: (SettingsGroup) -> Unit): List<SettingsItem> {
    val deps = controller.deps
    val batterySaver by deps.preferences.batterySaver.collectAsStateWithLifecycle()
    val downloads by deps.mediaStorage.downloads.collectAsStateWithLifecycle()
    val shizuku by deps.privileged.state.collectAsStateWithLifecycle()
    var isHome by remember { mutableStateOf(deps.homeAlias.isHome()) }
    OnResume {
        isHome = deps.homeAlias.isHome()
        controller.refreshMediaBytes()
    }
    val shizukuOn = shizuku is PrivilegedState.Connected
    return listOf(
        choice(
            "battery_saver", "Battery saver", BatterySaver.entries, batterySaver, BatterySaver::label,
            about = "Pauses trailers, songs, effects and downloads, and keeps 60 Hz. When low: ${BatterySaver.LOW_PERCENT}% or less, unplugged.",
            set = deps.preferences::setBatterySaver,
        ),
        pageRow(SettingsGroup.MEDIA, open, controller.mediaBytes?.let(::formatBytes)),
        *downloadItems(controller, downloads, controller.mediaBytes).toTypedArray(),
        SettingsItem.Toggle(
            key = "use_as_home",
            label = "Use LumenDo as home",
            about = "Off: Home opens the system launcher.",
            checked = isHome,
            onToggle = { on ->
                deps.homeAlias.setEnabled(on)
                isHome = deps.homeAlias.isHome()
                if (on) controller.openSystemScreen(deps.systemActions::openHomeSettings)
            },
        ),
        pageRow(SettingsGroup.SETUP, open),
        SettingsItem.Action(
            key = "setup_check",
            label = "Setup check",
            onActivate = { controller.navigate(Destination.SetupCheck) },
        ),
        SettingsItem.Action(
            key = "usage_access",
            label = "Usage access",
            about = "Counts playtime for games started outside LumenDo.",
            onActivate = { controller.openSystemScreen(deps.systemActions::openUsageAccessSettings) },
        ),
        SettingsItem.Action(
            key = SettingsKeys.SYSTEM_STATUS,
            label = "System status",
            about = "Device features and Shizuku.",
            onActivate = { controller.navigate(Destination.Capabilities) },
            trailingText = if (shizukuOn) "Shizuku on" else "Shizuku off",
            trailingColor = if (shizukuOn) Lumen.colors.success else Lumen.colors.ink60,
        ),
        pageRow(SettingsGroup.BACKUPS, open, if (settings.autoBackup) "Every day" else null),
        autoBackupItem(settings.autoBackup, settings.autoBackupDay) { on ->
            controller.updateSettings { it.copy(autoBackup = on) }
            if (on) controller.autoBackupIfDue(now = true)
        },
        SettingsItem.Action(
            key = "back_up",
            label = "Back up now",
            about = "Settings, favourites, hidden games and collections. Sign-ins aren't saved.",
            onActivate = { controller.backUpSettings() },
        ),
        SettingsItem.Action(
            key = "restore",
            label = "Restore",
            onActivate = { controller.restoreSettings() },
        ),
        SettingsItem.Action(
            key = "check_updates",
            label = "Check for updates",
            onActivate = { controller.checkForUpdates() },
        ),
        SettingsItem.Action(
            key = SettingsKeys.REPORT_PROBLEM,
            label = "Report a problem",
            onActivate = { controller.reportProblem(changedSettings(controller)) },
            chevron = false,
        ),
        SettingsItem.Action(
            key = "about",
            label = "About & credits",
            onActivate = { controller.navigate(Destination.About) },
        ),
        SettingsItem.Action(
            key = SettingsKeys.RESET,
            label = "Reset LumenDo settings",
            onActivate = { askResetSettings(controller) },
            chevron = false,
        ),
    )
}
