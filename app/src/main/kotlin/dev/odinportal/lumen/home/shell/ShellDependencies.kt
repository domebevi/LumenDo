package dev.odinportal.lumen.home.shell

import dev.odinportal.lumen.core.capability.CapabilityProbe
import dev.odinportal.lumen.core.launch.GameLauncher
import dev.odinportal.lumen.core.library.LibraryRepository
import dev.odinportal.lumen.core.metadata.MetadataRepository
import dev.odinportal.lumen.core.settings.UiSettings
import dev.odinportal.lumen.core.settings.UiSettingsRepository
import dev.odinportal.lumen.core.steam.SteamAccount
import dev.odinportal.lumen.home.media.SongSource
import dev.odinportal.lumen.home.media.SongPlayer
import dev.odinportal.lumen.home.media.NoSongs
import dev.odinportal.lumen.home.media.AmbientPlayer
import dev.odinportal.lumen.home.media.NoAmbientPlayer
import dev.odinportal.lumen.home.media.TrailerPlayerFactory
import dev.odinportal.lumen.home.media.TrailerPolicy
import dev.odinportal.lumen.home.sound.SoundPlayer
import dev.odinportal.lumen.privileged.PrivilegedGateway
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first

/** Everything the shell works with: the real ones come from the app, tests pass fakes. */
class ShellDependencies(
    val library: LibraryRepository,
    val libraryActions: LibraryActions,
    val metadata: MetadataRepository,
    val artworkKeys: ArtworkKeys,
    /** The optional Steam account; signed out, Lumen works exactly as without it. */
    val steam: SteamAccount,
    val mediaStorage: MediaStorage,
    val folderPicker: FolderPicker,
    /** One picture from the system picker (Settings > Look > Choose a picture). */
    val picturePicker: PicturePicker = NoPicturePicker,
    val launcher: GameLauncher,
    val uiSettingsRepository: UiSettingsRepository,
    val uiSettings: StateFlow<UiSettings>,
    val capabilityProbe: CapabilityProbe,
    val privileged: PrivilegedGateway,
    val preferences: ShellPreferences,
    val homeAlias: HomeAliasControl,
    val systemActions: SystemActions,
    val sourceApps: SourceApps,
    val sounds: SoundPlayer,
    val trailerPlayers: TrailerPlayerFactory,
    val idle: IdleController,
    /** Main-thread scope that outlives a single screen (notices, settings writes, refreshes). */
    val scope: CoroutineScope,
    val versionName: String,
    /** Monotonic milliseconds, for the move-tick throttle. */
    val clock: () -> Long,
    val trailerPolicy: TrailerPolicy = TrailerPolicy(),
    val launchCover: LaunchCoverPort = NoLaunchCover,
    val processes: GameProcesses = NoGameProcesses,
    /** The play sessions of the games Lumen starts: one per launch, however often the player comes back to Lumen. */
    val sessionTracker: dev.odinportal.lumen.core.session.SessionTracker = NoSessionTracker,
    val closer: GameCloserPort = NoGameCloser,
    val gamePause: GamePausePort = NoGamePause,
    /** What Lumen's accessibility service saw of how the game left the front (a self-exit, or the player leaving). */
    val frontSignals: GameFrontSignals = NoFrontSignals,
    /** Selene's Activity figures from the play sessions, each counted for the game the given function names (none: left out). */
    val activity: suspend (gameIdFor: (String) -> String?) -> dev.odinportal.lumen.core.session.PlayActivity = { dev.odinportal.lumen.core.session.PlayActivity.EMPTY },
    val songs: SongSource = NoSongs,
    val songPlayers: () -> SongPlayer = { error("No song player in this build") },
    /** The background music's player (Selene OST, D-4). */
    val ambientPlayers: () -> AmbientPlayer = { NoAmbientPlayer },
    /** Every play session, the open ones until the given time. */
    val sessions: suspend (Long) -> List<dev.odinportal.lumen.core.session.PlaySession> = { emptyList() },
    /** The play history a settings backup carries and a restore merges in. */
    val playHistory: dev.odinportal.lumen.core.session.PlayHistoryStore = dev.odinportal.lumen.core.session.NoPlayHistory,
    val deviceControls: DeviceControls = NoDeviceControls,
    /** GameNative's compatibility verdicts (its public list), shown with a GameNative game's stats. */
    val gameNativeCompat: dev.odinportal.lumen.core.library.GameNativeCompatibility = dev.odinportal.lumen.core.library.NoGameNativeCompatibility,
    /** When each achievement was first seen unlocked (Steam doesn't say when): the game lists' and the hub's "latest". */
    val achievementsSeen: dev.odinportal.lumen.home.screens.AchievementSeenStore =
        dev.odinportal.lumen.home.screens.AchievementSeenStore(java.io.File(System.getProperty("java.io.tmpdir"), "lumen-achievements-seen-${System.nanoTime()}.json")),
    val backupFiles: BackupFiles = NoBackupFiles,
    /** LumenDo: the games' info, art and videos in a backup; null in tests. */
    val gameBackup: dev.odinportal.lumen.core.backup.GameBackup? = null,
    val profileStore: ProfileStore = MemoryProfileStore(),
    /** The signed-in player's own collections. */
    val collectionStore: CollectionStore = MemoryCollectionStore(),
    /** The player's own platforms ("PS4", "Switch ports"): tabs of their own on the home, a game in one at most. */
    val platformStore: CollectionStore = MemoryCollectionStore(),
    val romm: RomMPort = NoRomM,
    /** LumenDo: each platform's logo (Settings > Platforms). */
    val platformLogos: PlatformLogos = NoPlatformLogos,
    /** LumenDo: the platforms' saves with the RomM server or Google Drive. */
    val saveSync: SaveSyncPort = NoSaveSync,
    val drive: dev.odinportal.lumen.home.drive.DrivePort = dev.odinportal.lumen.home.drive.NoDrive,
    /** Selene's update check against the public repository's releases; null in tests. */
    val updates: dev.odinportal.lumen.home.update.UpdateCheck? = null,
    val updateInstaller: dev.odinportal.lumen.home.update.UpdateInstaller? = null,
    val ownWallpapers: OwnWallpapers = NoOwnWallpapers,
    val avatars: AvatarPictures = NoAvatarPictures,
    val gameDownloads: GameDownloads = NoGameDownloads,
    /** Which GameNative games are installed, worked out without Frontend Sync (downloads, launches, its screens). */
    val gameNativeDetection: GameNativeDetection = NoGameNativeDetection,
    /** The parent's PIN for kids' profiles, as its salted hash. */
    val parentalPin: PinStore = MemoryPinStore(),
    /** The optional RetroAchievements account: ROMs' achievements. */
    val retro: dev.odinportal.lumen.core.retro.RetroAchievements = dev.odinportal.lumen.core.retro.NoRetroAchievements,
    /** LumenDo: the RetroAchievements login carried to the emulators. */
    val emulatorLogins: dev.odinportal.lumen.core.retro.EmulatorLogins = dev.odinportal.lumen.core.retro.NoEmulatorLogins,
    /** LumenDo: the emulators' own settings (resolution, shape, saves folder); null in tests. */
    val emulatorSettings: dev.odinportal.lumen.core.emulators.EmulatorSettings? = null,
    /** LumenDo: what an emulator needs before its games start (Vulkan, controllers); null in tests. */
    val emulatorEssentials: dev.odinportal.lumen.core.emulators.EmulatorEssentials? = null,
    /** LumenDo: the recommended emulators downloaded and installed; null in tests. */
    val emulatorInstalls: dev.odinportal.lumen.home.update.EmulatorInstalls? = null,
    /** LumenDo: the RetroArch cores the library's games use, installed; null in tests. */
    val retroArchCores: dev.odinportal.lumen.home.update.RetroArchCores? = null,
    /** LumenDo: RetroArch's saves in a folder per platform; null in tests. */
    val retroArchSaves: dev.odinportal.lumen.core.emulators.RetroArchSaves? = null,
    /** LumenDo: what the SYSTEMS folder holds for each emulator; null in tests. */
    val systemsFolder: dev.odinportal.lumen.core.emulators.SystemsFolder? = null,
    /** LumenDo: what the BIOS folder holds for each system; null in tests. */
    val emulatorBios: dev.odinportal.lumen.core.emulators.EmulatorBios? = null,
    /** Settings > Report a problem's build, device and log details. */
    val problemReport: dev.odinportal.lumen.home.report.ProblemReportSource = dev.odinportal.lumen.home.report.NoProblemReportSource,
    /** PC streaming (Sunshine, Apollo): the host's games imported and launched through Moonlight. */
    val pcHosts: dev.odinportal.lumen.core.pchost.PcHosts = dev.odinportal.lumen.core.pchost.NoPcHosts,
    /** A second screen is there (the AYN Thor's lower panel, or one plugged in): Settings offers Second screen. */
    val secondDisplay: StateFlow<Boolean> = MutableStateFlow(false),
    /** LumenDo: whether external controllers play as Players 1 to 4 (Settings > Controllers); null in tests. */
    val controllerPlayers: dev.odinportal.lumen.home.launch.ControllerPlayers? = null,
)
