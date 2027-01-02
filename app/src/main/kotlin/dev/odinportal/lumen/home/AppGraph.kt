package dev.odinportal.lumen.home

import android.app.Application
import android.os.Build
import android.os.SystemClock
import dev.odinportal.lumen.core.capability.AndroidCapabilityProbe
import dev.odinportal.lumen.core.db.LumenDatabase
import dev.odinportal.lumen.core.launch.AndroidGameLauncher
import dev.odinportal.lumen.core.library.AndroidLibraryRepository
import dev.odinportal.lumen.core.metadata.AndroidKeystoreCipher
import dev.odinportal.lumen.core.metadata.DataStoreSealedStorage
import dev.odinportal.lumen.core.metadata.SteamMetadataRepository
import dev.odinportal.lumen.core.recovery.CrashGuard
import dev.odinportal.lumen.core.steam.FileOwnedGamesCache
import dev.odinportal.lumen.core.steam.SteamAccountManager
import dev.odinportal.lumen.core.steam.SteamClient
import dev.odinportal.lumen.core.steam.SteamTokenStore
import dev.odinportal.lumen.core.steam.UrlConnectionSteamHttp
import java.io.File
import dev.odinportal.lumen.core.music.GameSongStore
import dev.odinportal.lumen.core.session.RoomSessionTracker
import dev.odinportal.lumen.home.launch.AndroidDeviceControls
import dev.odinportal.lumen.home.launch.AndroidPauseAudio
import dev.odinportal.lumen.home.launch.GamePause
import dev.odinportal.lumen.home.launch.PrefsFrozenPackages
import dev.odinportal.lumen.home.shell.SharedPrefsProfileStore
import dev.odinportal.lumen.home.update.AndroidUpdateInstaller
import dev.odinportal.lumen.home.update.GitHubReleaseSource
import dev.odinportal.lumen.home.update.UpdateCheck
import dev.odinportal.lumen.core.metadata.UrlConnectionHttp
import dev.odinportal.lumen.home.media.YouTubeSongPlayer
import dev.odinportal.lumen.home.media.YouTubeSongSource
import dev.odinportal.lumen.core.settings.DataStoreUiSettingsRepository
import dev.odinportal.lumen.core.settings.MediaDownloads
import dev.odinportal.lumen.core.settings.TrailerCacheSize
import dev.odinportal.lumen.core.settings.UiSettings
import dev.odinportal.lumen.home.launch.OverlayGameCloser
import dev.odinportal.lumen.home.launch.OverlayLaunchCover
import coil3.SingletonImageLoader
import dev.odinportal.lumen.home.media.ExoTrailerPlayer
import dev.odinportal.lumen.home.media.RoutingTrailerPlayer
import dev.odinportal.lumen.home.media.TrailerCache
import dev.odinportal.lumen.home.media.TrailerPlayerFactory
import dev.odinportal.lumen.home.media.YouTubeTrailerPlayer
import dev.odinportal.lumen.home.shell.IdleController
import dev.odinportal.lumen.home.sound.SoundPoolPlayer
import dev.odinportal.lumen.home.shell.ShellDependencies
import dev.odinportal.lumen.privileged.PrivilegedGateway
import dev.odinportal.lumen.privileged.PrivilegedGateways
import dev.odinportal.lumen.privileged.PrivilegedState
import dev.odinportal.lumen.core.library.PackageChangeMonitor
import dev.odinportal.lumen.core.session.UsageAccess
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import dev.odinportal.lumen.core.steam.SteamAccountState
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn

/**
 * Manual DI (ADR-0007): one graph per process, lazy singletons. Creating the graph opens nothing;
 * the database, Shizuku binding and DataStore are created on first use.
 */
class AppGraph(private val app: Application) {
    val backgroundScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val mainScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val crashGuard: CrashGuard by lazy { CrashGuard(app) }
    val database: LumenDatabase by lazy { LumenDatabase.create(app) }
    val libraryRepository: AndroidLibraryRepository by lazy {
        AndroidLibraryRepository(
            app, database, backgroundScope,
            ownedSteamGames = { steamAccount.ownedGames() },
            gameNativeInstalls = { gameNativeInstalls.evidence() },
            familySteamGames = { steamAccount.familyGamesNow() },
            serverGames = { local -> romm.discover(local) },
        ).also { repo ->
            repo.pcHostSync = { pcHosts.syncLocked() }
            // a game's verdict changed (a download finished, its page was seen): the GameNative tab shows it
            backgroundScope.launch { gameNativeInstalls.changes.drop(1).collect { repo.refreshGameNative() } }
        }
    }

    /** The player's RomM server (Game sources), its games in their consoles' tabs. */
    val romm: dev.odinportal.lumen.core.romm.RomMLibrary by lazy {
        dev.odinportal.lumen.core.romm.RomMLibrary(app, dev.odinportal.lumen.core.romm.RomMStore(AndroidKeystoreCipher(), DataStoreSealedStorage(app)))
    }

    /** Which owned Steam games GameNative has installed, as Lumen worked out itself (device state: no backup). */
    val gameNativeInstalls: dev.odinportal.lumen.core.library.GameNativeInstallStore by lazy {
        dev.odinportal.lumen.core.library.GameNativeInstallStore(java.io.File(app.noBackupFilesDir, "gamenative_installs.txt"))
    }

    val gameNativeDetector: dev.odinportal.lumen.home.launch.GameNativeDetector by lazy {
        dev.odinportal.lumen.home.launch.GameNativeDetector(
            app,
            gameNativeInstalls,
            games = { libraryRepository.games.value + libraryRepository.hiddenGames.value },
            scope = backgroundScope,
            familyGames = { steamAccount.familyGamesNow().map { dev.odinportal.lumen.home.launch.GnCandidate(it.appId, it.name) } },
        )
    }

    /** PC streaming: the Sunshine or Apollo host's games, its login encrypted with the other sign-ins. */
    val pcHosts: dev.odinportal.lumen.core.pchost.PcHostManager by lazy {
        dev.odinportal.lumen.core.pchost.PcHostManager(
            store = dev.odinportal.lumen.core.pchost.PcHostStore(AndroidKeystoreCipher(), DataStoreSealedStorage(app)),
            http = dev.odinportal.lumen.core.pchost.LanHostHttp(),
            library = libraryRepository,
            installedSteamGames = { steamAccount.installedGamesOn(it) },
            scope = backgroundScope,
            discovery = dev.odinportal.lumen.core.pchost.NsdHostDiscovery(app),
        ).also { hosts ->
            // signed in to Steam and its games in: an empty PC gets them without another press (user, 2026-12-06)
            backgroundScope.launch {
                steamAccount.state
                    .map { (it as? SteamAccountState.SignedIn)?.let { s -> s.steamId to (s.gameCount != null) } }
                    .distinctUntilChanged()
                    .collect { if (it?.second == true) hosts.onSteamGamesReady() }
            }
        }
    }
    /** The device's shared Steam account, and a profile's own one when it signed in for itself (#22). */
    val steamAccount: dev.odinportal.lumen.core.steam.ProfileSteamAccounts by lazy {
        val client = SteamClient(UrlConnectionSteamHttp(SteamMetadataRepository.userAgent(app)))
        fun account(storage: dev.odinportal.lumen.core.metadata.SealedStorage, gamesFile: String) = SteamAccountManager(
            client = client,
            tokens = SteamTokenStore(AndroidKeystoreCipher(SteamTokenStore.KEY_ALIAS), storage),
            cache = FileOwnedGamesCache(File(app.noBackupFilesDir, gamesFile)),
            scope = backgroundScope,
            deviceName = "LumenDo (${Build.MODEL})",
            onLibraryChanged = { libraryRepository.requestRefresh() },
            keys = dev.odinportal.lumen.core.metadata.CredentialStore(AndroidKeystoreCipher(), storage),
        )
        dev.odinportal.lumen.core.steam.ProfileSteamAccounts(
            shared = account(DataStoreSealedStorage(app), "steam_owned_games.json"),
            scope = backgroundScope,
            initialProfile = SharedPrefsProfileStore(app).read().activeId,
            onAccountChanged = { libraryRepository.requestRefresh() },
        ) { id ->
            account(dev.odinportal.lumen.core.metadata.PrefixedSealedStorage(DataStoreSealedStorage(app), "profile.$id."), "steam_owned_games_$id.json")
        }
    }
    /** RetroAchievements for ROMs: the key encrypted like the SteamGridDB key, ROM hashes and game lists cached on disk. */
    val retroAchievements: dev.odinportal.lumen.core.retro.RetroAchievementsManager by lazy {
        dev.odinportal.lumen.core.retro.RetroAchievementsManager(
            api = dev.odinportal.lumen.core.retro.RetroAchievementsApi(UrlConnectionHttp(SteamMetadataRepository.userAgent(app))),
            credentials = dev.odinportal.lumen.core.metadata.CredentialStore(AndroidKeystoreCipher(), DataStoreSealedStorage(app)),
            files = dev.odinportal.lumen.core.retro.SafRomFiles(app),
            hashes = dev.odinportal.lumen.core.retro.RaHashCache(File(app.noBackupFilesDir, "ra_hashes.json")),
            lists = dev.odinportal.lumen.core.retro.RaGameListCache(File(app.cacheDir, "retroachievements")),
            scope = backgroundScope,
        )
    }
    /** LumenDo: the emulators' files through PServer; one for all, as its calls share a folder. */
    private val emulatorFiles by lazy {
        dev.odinportal.lumen.core.retro.RootEmulatorFiles(File(app.filesDir, PrivilegedGateway.EMULATOR_FOLDER), privilegedGateway::copyEmulatorFiles)
    }

    private fun sdCard(): String? = app.getSystemService(android.os.storage.StorageManager::class.java)?.storageVolumes.orEmpty()
        .firstOrNull { it.isRemovable && it.state == android.os.Environment.MEDIA_MOUNTED }?.directory?.path

    /** LumenDo: the emulators' own settings, in their platform's page (user, 2026-12-30). */
    private val emulatorEditor by lazy { dev.odinportal.lumen.core.emulators.EmulatorFileEditor(emulatorFiles, privilegedGateway::endLeftover) }
    private val emulatorSettings by lazy { dev.odinportal.lumen.core.emulators.EmulatorSettings(emulatorEditor, ::sdCard) }

    private val artemisSettings by lazy {
        val prefs = app.getSharedPreferences("artemis_setup", android.content.Context.MODE_PRIVATE)
        dev.odinportal.lumen.core.emulators.ArtemisSettings(
            editor = emulatorEditor,
            installedAt = { runCatching { app.packageManager.getPackageInfo(dev.odinportal.lumen.core.emulators.ArtemisSettings.PACKAGE, 0).firstInstallTime }.getOrNull() },
            doneFor = { prefs.getLong("install", -1L).takeIf { it >= 0 } },
            setDone = { prefs.edit().putLong("install", it).apply() },
            chip = android.os.Build.SOC_MODEL,
        )
    }

    private val emulatorBios by lazy {
        dev.odinportal.lumen.core.emulators.EmulatorBios(
            bios = { uiSettingsRepository.currentAppPreferences().biosTreeUri },
            list = { libraryRepository.listFolder(it) },
            make = { location, name -> libraryRepository.makeFolder(location, name) },
            open = { libraryRepository.openFile(it) },
            files = emulatorFiles,
            firmware = { privilegedGateway.edenFirmware() },
            scratch = { File(app.filesDir, "bios_copy") },
        )
    }

    /** LumenDo: what each emulator needs for its games to just work, set before they start (user, 2027-01-01). */
    private val emulatorEssentials by lazy {
        val seat = app.getSharedPreferences(dev.odinportal.lumen.home.launch.ControllerSeat.PREFS, android.content.Context.MODE_PRIVATE)
        val overlays = dev.odinportal.lumen.core.emulators.RetroArchOverlays(emulatorEditor) {
            val screen = app.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(android.view.Display.DEFAULT_DISPLAY).mode
            maxOf(screen.physicalWidth, screen.physicalHeight) to minOf(screen.physicalWidth, screen.physicalHeight)
        }
        dev.odinportal.lumen.core.emulators.EmulatorEssentials(emulatorEditor, ::sdCard, overlays, emulatorBios, artemisSettings, retroArchSaves) {
            dev.odinportal.lumen.home.launch.ExternalControllers.pads(
                seat = dev.odinportal.lumen.home.launch.ControllerSeat.isOn(seat),
                order = dev.odinportal.lumen.home.launch.ControllerOrder(seat),
            )
        }
    }

    /** LumenDo: RetroArch's saves in a folder per platform, as its games are (user, 2027-01-01). */
    private val retroArchSaves by lazy {
        dev.odinportal.lumen.core.emulators.RetroArchSaves(
            editor = emulatorEditor,
            endLeftover = privilegedGateway::endLeftover,
            systems = { uiSettingsRepository.currentAppPreferences().savesTreeUri },
            folderAt = { dev.odinportal.lumen.core.saves.AndroidSavesFolder(app, it) },
            games = { (libraryRepository.games.value + libraryRepository.hiddenGames.value).mapNotNull { it.launchExtras[dev.odinportal.lumen.core.library.Emulation.EXTRA_DOCUMENT_ID] } },
        )
    }

    /** LumenDo: SYSTEMS, a folder per emulator: where each platform's saves are, and what to set in the emulators (user, 2026-12-30). */
    private val systemsFolder by lazy {
        dev.odinportal.lumen.core.emulators.SystemsFolder(
            editor = emulatorEditor,
            settings = emulatorSettings,
            systems = { uiSettingsRepository.currentAppPreferences().savesTreeUri },
            bios = { uiSettingsRepository.currentAppPreferences().biosTreeUri },
            roms = { uiSettingsRepository.currentAppPreferences().romsTreeUri },
            list = { libraryRepository.listFolder(it) },
            exists = ::folderExists,
            emulatorOf = { system ->
                val installed = libraryRepository.installedEmulators(system)
                dev.odinportal.lumen.core.library.Emulation.choiceAmong(uiSettingsRepository.currentEmulatorChoices().systems[system], installed) ?: installed.firstOrNull()
            },
            make = { location, name -> libraryRepository.makeFolder(location, name) },
            holdsFiles = { privilegedGateway.holdsFiles(it) },
            allFiles = { name ->
                when (dev.odinportal.lumen.home.update.FilesPermission.of(app, name)) {
                    dev.odinportal.lumen.home.update.FilesPermission.ALL_FILES -> dev.odinportal.lumen.privileged.AllFilesApp.of(name)?.let { privilegedGateway.hasAllFiles(it) }
                    dev.odinportal.lumen.home.update.FilesPermission.STORAGE_MISSING -> false
                    else -> null
                }
            },
        )
    }

    /** Null for a folder Android hides (an app's own) or one on a card that isn't in. */
    private fun folderExists(path: String): Boolean? {
        val inside = path.removePrefix("/storage/")
        val volume = if (inside.startsWith("emulated/")) "/storage/emulated/0" else "/storage/${inside.substringBefore('/')}"
        if (inside == path || inside.contains("/Android/") || !File(volume).isDirectory) return null
        return File(path).isDirectory
    }

    /** LumenDo: the RetroAchievements login carried to the emulators, their files read and written through PServer. */
    val emulatorLogins: dev.odinportal.lumen.core.retro.EmulatorLogins by lazy {
        dev.odinportal.lumen.core.retro.EmulatorLoginsManager(
            // a connection of its own: Lumen's reads of game lists don't hold a sign-in back
            api = dev.odinportal.lumen.core.retro.RetroAchievementsApi(UrlConnectionHttp(SteamMetadataRepository.userAgent(app))),
            credentials = dev.odinportal.lumen.core.metadata.CredentialStore(AndroidKeystoreCipher(), DataStoreSealedStorage(app)),
            account = retroAchievements.state,
            root = privilegedGateway.state
                .map { (it as? PrivilegedState.Connected)?.info?.backend == dev.odinportal.lumen.privileged.PrivilegedApi.BACKEND_PSERVER }
                .stateIn(backgroundScope, SharingStarted.Eagerly, false),
            files = emulatorFiles,
            endLeftover = privilegedGateway::endLeftover,
            isInstalled = { name -> dev.odinportal.lumen.core.library.Integrations.isInstalled(app.packageManager, name) },
            sdCard = ::sdCard,
            record = File(app.noBackupFilesDir, "emulator-logins.json"),
            scope = backgroundScope,
        )
    }
    val sessionTracker: RoomSessionTracker by lazy { RoomSessionTracker(database, UsageAccess.create(app)) }
    /** Google's own screens, over whichever Lumen screen is open. */
    val googleScreen = dev.odinportal.lumen.home.drive.GoogleScreen()
    /** LumenDo: the player's Google Drive, for their saves (user, 2026-12-29). */
    val drive: dev.odinportal.lumen.home.drive.AndroidDrive by lazy {
        dev.odinportal.lumen.home.drive.AndroidDrive(app, googleScreen, uiSettingsRepository, mainScope)
    }
    /** LumenDo: each game's saves with the RomM server or Google Drive, for the platforms it is on for (user, 2026-12-20). */
    val saveSync: dev.odinportal.lumen.core.saves.SaveSync by lazy {
        dev.odinportal.lumen.core.saves.SaveSync(
            stateFile = File(app.noBackupFilesDir, "save-sync.json"),
            backups = File(app.filesDir, "save_backups"),
            enabled = { system ->
                uiSettingsRepository.currentAppPreferences().let { system in it.saveSyncSystems && it.savesPlace != dev.odinportal.lumen.core.saves.SaveServer.NOWHERE }
            },
            folderFor = { system ->
                systemsFolder.savesOf(system)?.let { android.net.Uri.parse(it) }?.let { location ->
                    if (system != "switch") return@let dev.odinportal.lumen.core.saves.AndroidSavesFolder(app, location)
                    val folder = dev.odinportal.lumen.core.saves.AndroidSavesFolder(app, location, dev.odinportal.lumen.core.saves.PeanutsSaves.MAX_DEPTH)
                    dev.odinportal.lumen.core.saves.PeanutsSaves(folder)
                }
            },
            server = {
                val prefs = uiSettingsRepository.currentAppPreferences()
                when (prefs.savesPlace) {
                    dev.odinportal.lumen.core.saves.SaveServer.DRIVE -> drive.saves.takeIf { prefs.driveAccount != null }
                    dev.odinportal.lumen.core.saves.SaveServer.ROMM -> romm.saveServer()
                    else -> null
                }
            },
            discOf = { game -> dev.odinportal.lumen.core.saves.DiscId.of(app, game) },
        )
    }
    /** The sessions, with the saves sent as a game ends. */
    val sessions: dev.odinportal.lumen.core.session.SessionTracker by lazy {
        dev.odinportal.lumen.core.saves.SaveSyncSessions(sessionTracker, saveSync, backgroundScope, gameOf = { id -> libraryRepository.game(id) }) { result ->
            savesEnded.emit(result)
            if (result == dev.odinportal.lumen.core.saves.SaveSyncResult.SENT) arrangeDrive()
        }
    }
    private val savesEnded = kotlinx.coroutines.flow.MutableSharedFlow<dev.odinportal.lumen.core.saves.SaveSyncResult>(extraBufferCapacity = 4)

    /** LumenDo: the zips from before Drive had a folder per platform go to theirs, after a sync so that it never waits for it. */
    private suspend fun arrangeDrive() {
        if (uiSettingsRepository.currentAppPreferences().savesPlace != dev.odinportal.lumen.core.saves.SaveServer.DRIVE) return
        try {
            drive.saves.arrange()
        } catch (e: java.io.IOException) {
            // the next sync goes on with it
            dev.odinportal.lumen.core.diagnostics.LumenLog.w("LumenDrive", "Couldn't arrange the saves", e.message)
        }
    }
    /** The display Lumen is on (the Thor has two): where games open and whether the launch cover can show. */
    val lumenDisplay = dev.odinportal.lumen.home.display.LumenDisplay()
    val gameLauncher: AndroidGameLauncher by lazy { AndroidGameLauncher(app, sessions, launchDisplayId = lumenDisplay::gameDisplayId) }
    val uiSettingsRepository: DataStoreUiSettingsRepository by lazy { DataStoreUiSettingsRepository(app) }
    val uiSettings: StateFlow<UiSettings> by lazy {
        uiSettingsRepository.settings.stateIn(mainScope, SharingStarted.Eagerly, UiSettings())
    }
    val privilegedGateway: PrivilegedGateway by lazy { PrivilegedGateways.select(app) }
    /** The game's art on a second screen (the AYN Thor's lower panel). */
    val secondScreen: dev.odinportal.lumen.home.display.SecondScreen by lazy {
        dev.odinportal.lumen.home.display.SecondScreen(app, lumenDisplay, uiSettings, mainScope)
    }

    /** Double-Home pause (D-1). Each time the privileged backend connects, games an earlier run left frozen are unfrozen. */
    /** Lumen does the device's accidental-Home protection while its game is in front, so Home held opens Quick settings in one press. */
    val homeGuard: dev.odinportal.lumen.home.launch.HomeButtonGuard by lazy {
        dev.odinportal.lumen.home.launch.HomeButtonGuard(mainScope, privilegedGateway, dev.odinportal.lumen.home.launch.HomeButtonGuard.Prefs(app)).also { guard ->
            // a protection an earlier run left off goes back on, once root is there to do it
            mainScope.launch {
                privilegedGateway.state.first { it is PrivilegedState.Connected }
                guard.restore()
            }
        }
    }

    /** The sticks' lights fade at screen off and wait, then fade in, on wake (user, 2026-12-09). */
    val stickLightFade: dev.odinportal.lumen.home.launch.StickLightFade by lazy {
        val power = app.getSystemService(android.content.Context.POWER_SERVICE) as android.os.PowerManager
        dev.odinportal.lumen.home.launch.StickLightFade(
            mainScope, privilegedGateway, uiSettings, dev.odinportal.lumen.home.launch.PrefsLightsParked(app),
            dev.odinportal.lumen.home.launch.SysfsLedWriter,
            readLights = dev.odinportal.lumen.home.launch.StickLightFade.androidLights(app),
            wakeLock = { ms -> power.newWakeLock(android.os.PowerManager.PARTIAL_WAKE_LOCK, "lumen:stick-lights").acquire(ms) },
        )
    }

    val gamePause: GamePause by lazy {
        GamePause(mainScope, privilegedGateway, PrefsFrozenPackages(app), AndroidPauseAudio(app)).also { pause ->
            mainScope.launch {
                privilegedGateway.state.collect { if (it is PrivilegedState.Connected) pause.sweep() }
            }
            pause.onGameInFront = { packageName ->
                val at = System.currentTimeMillis()
                backgroundScope.launch {
                    if (packageName != null) sessionTracker.onGameInFront(packageName, at) else sessionTracker.onGameHidden(at)
                }
            }
        }
    }
    val packageChangeMonitor: PackageChangeMonitor by lazy { libraryRepository.createPackageChangeMonitor() }
    val capabilityProbe: AndroidCapabilityProbe by lazy { AndroidCapabilityProbe(app, privilegedGateway) }
    val shellPreferences: SharedPrefsShellPreferences by lazy { SharedPrefsShellPreferences(app) }
    val homeAlias: HomeAliasController by lazy { HomeAliasController(app) }
    val idleController: IdleController by lazy { IdleController(mainScope, SystemClock::uptimeMillis) }
    val folderPicker: ActivityFolderPicker = ActivityFolderPicker()
    val picturePicker: dev.odinportal.lumen.home.ActivityPicturePicker = dev.odinportal.lumen.home.ActivityPicturePicker()
    /** LumenDo: each platform's logo, a picture or the RomM server's (user, 2026-12-20). */
    val platformLogos: dev.odinportal.lumen.home.images.PlatformLogoStore by lazy {
        dev.odinportal.lumen.home.images.PlatformLogoStore(
            app,
            java.io.File(app.filesDir, "platform_logos"),
            UrlConnectionHttp(SteamMetadataRepository.userAgent(app)),
            romm::platformLogoUrl,
        )
    }
    val backupFiles: ActivityBackupFiles by lazy { ActivityBackupFiles(app, mainScope) }
    /** GameNative's public compatibility list, on its own client: GitHub's raw host is allowed for this file only. */
    val gameNativeCompat: dev.odinportal.lumen.core.library.GameNativeCompatCatalog by lazy {
        dev.odinportal.lumen.core.library.GameNativeCompatCatalog(
            scope = mainScope,
            http = UrlConnectionHttp(SteamMetadataRepository.userAgent(app), extraHosts = { setOf(dev.odinportal.lumen.core.library.GameNativeCompatList.HOST) }),
            folder = java.io.File(app.filesDir, "gamenative-compat"),
        )
    }
    val libraryActions: AndroidLibraryActions by lazy {
        AndroidLibraryActions(libraryRepository, uiSettingsRepository, mainScope)
    }
    val avatarPictures: AndroidAvatarPictures by lazy { AndroidAvatarPictures(app, SteamMetadataRepository.userAgent(app)) }
    val ownWallpapers: AndroidOwnWallpapers by lazy { AndroidOwnWallpapers(app, uiSettingsRepository, mainScope) }
    val mediaDownloads: StateFlow<MediaDownloads?> by lazy {
        uiSettingsRepository.mediaDownloads.stateIn(mainScope, SharingStarted.Eagerly, null)
    }
    val metadataRepository: SteamMetadataRepository by lazy {
        SteamMetadataRepository(app, database, libraryRepository, backgroundScope, mediaDownloads, artServerDefault = BuildConfig.ART_SERVER_URL, gameInfoServer = BuildConfig.GAME_INFO_SERVER_URL, serverArt = romm)
    }
    /** LumenDo: the games' info, art and videos in a backup. */
    val gameBackup by lazy { dev.odinportal.lumen.core.backup.StoredGameBackup(database, metadataRepository, File(app.filesDir, "restored")) }
    val artworkKeys: SteamGridDbArtworkKeys by lazy { SteamGridDbArtworkKeys(metadataRepository, backgroundScope, BuildConfig.ART_SERVER_URL) }
    val soundPlayer: SoundPoolPlayer by lazy { SoundPoolPlayer(app) }
    private val trailerCache: TrailerCache by lazy { TrailerCache(app, TrailerCacheSize.MB_300.bytes) }
    val mediaStorage: AndroidMediaStorage by lazy {
        AndroidMediaStorage(mediaDownloads, uiSettingsRepository, metadataRepository, { SingletonImageLoader.get(app) }, trailerCache, backgroundScope)
    }
    private val trailerPlayers = TrailerPlayerFactory {
        RoutingTrailerPlayer(exoPlayer = { ExoTrailerPlayer(app, trailerCache) }, webView = { YouTubeTrailerPlayer(app) })
    }

    val shellDependencies: ShellDependencies by lazy {
        ShellDependencies(
            library = libraryRepository,
            libraryActions = libraryActions,
            metadata = metadataRepository,
            artworkKeys = artworkKeys,
            steam = steamAccount,
            mediaStorage = mediaStorage,
            folderPicker = folderPicker,
            picturePicker = picturePicker,
            launcher = gameLauncher,
            uiSettingsRepository = uiSettingsRepository,
            uiSettings = uiSettings,
            capabilityProbe = capabilityProbe,
            privileged = privilegedGateway,
            preferences = shellPreferences,
            homeAlias = homeAlias,
            systemActions = AndroidSystemActions(app),
            sourceApps = AndroidSourceApps(app),
            sounds = soundPlayer,
            trailerPlayers = trailerPlayers,
            idle = idleController,
            scope = mainScope,
            versionName = BuildConfig.VERSION_NAME,
            clock = SystemClock::uptimeMillis,
            launchCover = OverlayLaunchCover(app, uiSettings, privilegedGateway, gameOnMainDisplay = lumenDisplay::gameOnMainDisplay) { shellPreferences.swapConfirmBack.value },
            processes = AndroidGameProcesses(
                app, privilegedGateway, dev.odinportal.lumen.core.emulators.EdenShaderCache(emulatorFiles, privilegedGateway::clearShaderCache),
            ),
            sessionTracker = sessions,
            saveSync = object : dev.odinportal.lumen.home.shell.SaveSyncPort {
                override val systems = uiSettingsRepository.appPreferences.map { it.saveSyncSystems }.stateIn(mainScope, SharingStarted.Eagerly, emptySet())
                override val all = uiSettingsRepository.appPreferences.map { it.saveSyncAll }.stateIn(mainScope, SharingStarted.Eagerly, false)
                override suspend fun setAll(on: Boolean) = uiSettingsRepository.setSaveSyncAll(on)
                override suspend fun setOn(system: String, on: Boolean) = uiSettingsRepository.setSaveSync(system, on)
                override val place = uiSettingsRepository.appPreferences.map { it.savesPlace }
                    .stateIn(mainScope, SharingStarted.Eagerly, dev.odinportal.lumen.core.saves.SaveServer.ROMM)
                override suspend fun setPlace(place: String) = uiSettingsRepository.setSavesPlace(place)
                override suspend fun syncs(game: dev.odinportal.lumen.core.library.GameEntry) = saveSync.syncs(game)
                override suspend fun beforeLaunch(game: dev.odinportal.lumen.core.library.GameEntry) = saveSync.beforeLaunch(game)
                override suspend fun sendAll(system: String) =
                    saveSync.sendAll(system, libraryRepository.games.value).also { if (it.games > 0) backgroundScope.launch { arrangeDrive() } }
                override val ended = savesEnded
                override fun sayOverGame(message: String, ok: Boolean) = dev.odinportal.lumen.home.launch.GameScreenService.say(message, ok)
                override suspend fun getAll(system: String) = saveSync.getAll(system, libraryRepository.games.value)
            },
            drive = drive,
            activity = { gameIdFor -> sessionTracker.activity(java.time.LocalDate.now(), java.time.ZoneId.systemDefault(), gameIdFor) },
            closer = OverlayGameCloser(app, uiSettings, mainScope) { name ->
                dev.odinportal.lumen.core.library.Emulation.needsFreshProcess(name) && privilegedGateway.endKeepingCaches(name)
            },
            gamePause = gamePause,
            frontSignals = gamePause,
            songs = YouTubeSongSource(GameSongStore(java.io.File(app.filesDir, "game_songs.json"))),
            songPlayers = { YouTubeSongPlayer(app) },
            ambientPlayers = { dev.odinportal.lumen.home.media.MediaPlayerAmbientPlayer(app) },
            sessions = { now -> sessionTracker.sessions(now) },
            playHistory = sessionTracker,
            deviceControls = AndroidDeviceControls(app),
            gameNativeCompat = gameNativeCompat,
            achievementsSeen = dev.odinportal.lumen.home.screens.AchievementSeenStore(java.io.File(app.filesDir, "achievements_seen.json")),
            backupFiles = backupFiles,
            gameBackup = gameBackup,
            profileStore = SharedPrefsProfileStore(app),
            collectionStore = dev.odinportal.lumen.home.shell.SharedPrefsCollectionStore(app),
            platformStore = dev.odinportal.lumen.home.shell.SharedPrefsCollectionStore(app, "lumen_platforms"),
            platformLogos = platformLogos,
            romm = object : dev.odinportal.lumen.home.shell.RomMPort {
                override val state = romm.state
                override suspend fun connect(address: String, username: String, secret: String): String? =
                    romm.connect(address, username, secret).also { if (it == null) libraryRepository.refresh() }
                override suspend fun disconnect() {
                    romm.disconnect()
                    libraryRepository.refresh()
                }
                override fun setSendCovers(on: Boolean) = romm.setSendCovers(on)
                override suspend fun download(game: dev.odinportal.lumen.core.library.GameEntry): String? {
                    val extras = game.launchExtras
                    val id = extras[dev.odinportal.lumen.core.romm.RomMApi.EXTRA_ROM_ID]?.toIntOrNull() ?: return "This game isn't on your RomM server."
                    return romm.download(
                        id,
                        extras[dev.odinportal.lumen.core.romm.RomMApi.EXTRA_FILE].orEmpty(),
                        extras[dev.odinportal.lumen.core.romm.RomMApi.EXTRA_SIZE]?.toLongOrNull() ?: 0L,
                        extras[dev.odinportal.lumen.core.library.Emulation.EXTRA_SYSTEM].orEmpty(),
                        game.title,
                        uiSettingsRepository.currentAppPreferences().romsTreeUri,
                    )
                }
            },
            parentalPin = dev.odinportal.lumen.home.shell.SharedPrefsPinStore(app),
            updates = run {
                // developer switch (debug builds): files/lumen-dev-update-repo naming another repository shows its latest
                // release as an update, to see the Update screen and the download (Android then refuses the foreign app)
                val devRepo = if (BuildConfig.DEBUG) runCatching { java.io.File(app.filesDir, "lumen-dev-update-repo").readText().trim() }.getOrNull() else null
                UpdateCheck(
                    mainScope,
                    GitHubReleaseSource(SteamMetadataRepository.userAgent(app), devRepo ?: GitHubReleaseSource.PUBLIC_REPO),
                    if (devRepo != null) "0.0.0" else BuildConfig.VERSION_NAME,
                    java.io.File(app.filesDir, "update-check.txt"),
                )
            },
            updateInstaller = AndroidUpdateInstaller(app, SteamMetadataRepository.userAgent(app)),
            ownWallpapers = ownWallpapers,
            avatars = avatarPictures,
            gameDownloads = dev.odinportal.lumen.home.launch.ProviderDownloadListener.ports(app),
            gameNativeDetection = gameNativeDetector,
            retro = retroAchievements,
            emulatorLogins = emulatorLogins,
            emulatorSettings = emulatorSettings,
            emulatorEssentials = emulatorEssentials,
            emulatorInstalls = dev.odinportal.lumen.home.update.AndroidEmulatorInstalls(app, SteamMetadataRepository.userAgent(app), mainScope),
            retroArchCores = dev.odinportal.lumen.home.update.RetroArchCores.onDevice(
                app, SteamMetadataRepository.userAgent(app), installed = { name -> dev.odinportal.lumen.privileged.RetroArchApp.of(name)?.let { privilegedGateway.retroArchCores(it) } },
                files = emulatorFiles,
                inUse = { libraryRepository.games.value.mapNotNull { it.launchExtras[dev.odinportal.lumen.core.library.Emulation.EXTRA_EMULATOR] } },
            ),
            retroArchSaves = retroArchSaves,
            systemsFolder = systemsFolder,
            emulatorBios = emulatorBios,
            problemReport = dev.odinportal.lumen.home.report.AndroidProblemReportSource(app, crashGuard),
            pcHosts = pcHosts,
            secondDisplay = secondScreen.available,
            controllerPlayers = dev.odinportal.lumen.home.launch.ControllerPlayers(
                app.getSharedPreferences(dev.odinportal.lumen.home.launch.ControllerSeat.PREFS, android.content.Context.MODE_PRIVATE),
            ),
        )
    }
}
