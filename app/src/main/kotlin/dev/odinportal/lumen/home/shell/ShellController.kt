package dev.odinportal.lumen.home.shell

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.odinportal.lumen.core.library.GameEntry
import dev.odinportal.lumen.core.session.EndedSession
import dev.odinportal.lumen.core.library.Integrations
import dev.odinportal.lumen.core.metadata.IngestState
import dev.odinportal.lumen.core.settings.NotificationSettings
import dev.odinportal.lumen.core.settings.UiSettings
import dev.odinportal.lumen.home.input.InputAction
import dev.odinportal.lumen.home.input.InputSink
import dev.odinportal.lumen.home.media.TrailerController
import dev.odinportal.lumen.home.media.TrailerSlot
import dev.odinportal.lumen.home.media.TrailerState
import androidx.compose.runtime.snapshotFlow
import dev.odinportal.lumen.home.media.AmbientInputs
import dev.odinportal.lumen.home.media.AmbientMusic
import dev.odinportal.lumen.home.media.GameMusic
import dev.odinportal.lumen.home.media.TrailerFormat
import dev.odinportal.lumen.home.sound.UiSound
import dev.odinportal.lumen.home.sound.UiSounds
import dev.odinportal.lumen.home.ui.GameView
import dev.odinportal.lumen.home.ui.label
import dev.odinportal.lumen.privileged.PrivilegedState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import dev.odinportal.lumen.home.theme.SeleneWallpapers
import kotlinx.coroutines.flow.first
import kotlin.math.abs

/** A hint shown in the hint bar: a glyph for [action] and its label. [hold]: what holding the button does, small under the label (Selene's "Hold: Search"). */
data class Hint(val action: InputAction, val label: String, val hold: String? = null)

data class HintSet(val left: List<Hint>, val right: List<Hint>)

fun interface ScreenInputHandler {
    /** Returns true when the action was handled by the screen. */
    fun handle(action: InputAction, isRepeat: Boolean): Boolean
}

@Stable
class ShellController(val deps: ShellDependencies, startWithOnboarding: Boolean) : InputSink {
    val navigator = ShellNavigator(Destination.Home)

    private val handlers = HashMap<Long, ScreenInputHandler>()

    val hints = mutableStateMapOf<Long, HintSet>()

    /** The Settings row last focused; Settings opens on it again (Selene's `lastKey`), for as long as Lumen runs. */
    var lastSettingsKey: String? = null

    private var refreshJob: Job? = null

    /** The open Selene dialog; while one is open it takes every input. */
    var dialog by mutableStateOf<ShellDialog?>(null)
        private set

    /** Bytes the downloaded media uses on disk; null until measured. */
    var mediaBytes by mutableStateOf<Long?>(null)
        private set

    val sounds = UiSounds(
        player = deps.sounds,
        enabled = { deps.preferences.interfaceSounds.value },
        volumePercent = { deps.preferences.soundVolume.value },
        clock = deps.clock,
    )

    /** The selected game's song (Selene's UniPlaySong behaviour). */
    val music = GameMusic(deps.scope, deps.songs, deps.songPlayers)

    /** Selene's background music (UniPlaySong's default track) whenever no game song or trailer sound plays (D-4). */
    val ambient = AmbientMusic(deps.scope, deps.ambientPlayers)

    /** From Play until Lumen leaves the front: the background music fades out under the loading screen. */
    internal var holdMusicForLaunch by mutableStateOf(false)

    /** Every Steam game's achievements together (Selene's Achievements card and hub). */
    val achievementsHub = dev.odinportal.lumen.home.screens.AchievementsHubData(deps.scope, deps.steam, deps.achievementsSeen, games = {
        deps.library.games.value
            .mapNotNull { game ->
                dev.odinportal.lumen.home.screens.achievementAppIdOf(game.id, deps.metadata.all.value[game.id])
                    ?.let { Triple(game.id, it, game.title) to (game.lastPlayedAtMillis ?: 0L) }
            }
            .sortedByDescending { it.second }
            .map { it.first }
            .distinctBy { it.second }
    })

    /** The player's own collections (the home's filters after the built-in ones). */
    val collections = GameCollections(deps.collectionStore)

    /**
     * The player's own platforms (user, 2026-12-07, from a player who keeps recomps as shortcuts): each a tab on the home
     * after the sources, named as the player likes, holding the games put in it from their options; a game is in one at
     * most, and a platform left with no game goes.
     */
    val platforms = GameCollections(deps.platformStore)

    init {
        deps.scope.launch {
            platforms.all.collect { list ->
                dev.odinportal.lumen.home.screens.CustomPlatformNames.byGame = list.flatMap { p -> p.gameIds.map { it to p } }.toMap()
            }
        }
        deps.scope.launch {
            deps.platformLogos.logos.collect { dev.odinportal.lumen.home.screens.PlatformLogoFiles.bySystem = it }
        }
    }

    /** LumenDo: the backup being saved, or the one picked to restore (Settings > System > Backups). */
    val backups = BackupState()

    init {
        // the games a restored backup waits for, as soon as a rescan brings them
        if (deps.gameBackup != null) {
            deps.scope.launch {
                deps.library.games.map { games -> games.mapTo(HashSet()) { it.id } }.distinctUntilChanged().collect { placeWaitingGames() }
            }
        }
    }

    /** Selene's profiles: who's playing on this device. */
    val profiles = ProfileManager(deps, collections = { collections.all.value }) { profile ->
        val picture = shuffledWallpaper(profile.id, profile.look.picture) ?: profile.look.picture
        deps.uiSettingsRepository.update { it.copy(look = profile.look.copy(picture = picture)) }
        deps.library.games.value.forEach { game ->
            val wanted = game.id in profile.favourites
            if (game.isFavourite != wanted) deps.libraryActions.setFavourite(game.id, wanted)
        }
        collections.replaceAll(profile.collections)
    }

    val trailers = TrailerController(deps.scope, deps.trailerPlayers, deps.trailerPolicy) { request ->
        if (request.source.format == TrailerFormat.YOUTUBE) deps.metadata.markTrailerUnplayable(request.gameId, request.source.uri)
    }

    /** A move action is being handled: the focus change it causes plays the move tick. */
    private var moveInFlight = false

    /** Called when input only woke the screen from dim; the input is swallowed. */
    var onWake: () -> Unit = {}

    /** The system keyboard came up or went away; it may have taken a held key's release, so held directions are dropped. */
    var onKeyboardToggled: () -> Unit = {}

    /** Called when a game launch started, before Lumen leaves the foreground. */
    var onGameStarted: () -> Unit = {}

    /** Lumen is resumed (its songs may play); false while a game or another app is in front. */
    internal var lumenInFront by mutableStateOf(true)
        private set

    /** Battery saver on now: trailers, songs and ambient motion rest, 60 Hz, downloads wait for the charger. */
    var batterySaving by mutableStateOf(false)
        private set

    /** The selected game's own colour (ARGB), for the accent taken from the game; kept while other screens are up. */
    var gameColour by mutableStateOf<Int?>(null)

    private var batteryPercent: Int? = null

    private var batteryCharging = false

    /** The notices on screen and waiting. */
    val notices = ShellNotices(deps.scope, settings = { notifications }, playSound = ::playNoticeSound)
    val notice: Notice? get() = notices.current
    internal val queuedNotices: List<Notice> get() = notices.queued

    /** The media download's, GameNative's and the ended session's cards. */
    val cards = ShellCards(this)
    val downloadCard: DownloadCard? get() = cards.downloadCard
    val mediaIngest: IngestState get() = cards.mediaIngest
    val providerDownloadCard: DownloadCard? get() = cards.providerDownloadCard
    val sessionCard: SessionCard? get() = cards.sessionCard

    /** The parent's PIN and its pad; while the pad is up it takes every input. */
    val parental = ParentalLock(this)
    val pinPad: PinPad? get() = parental.pad
    val hasParentalPin: Boolean get() = parental.hasParentalPin

    /** Lumen's accessibility service, kept on by itself where Shizuku allows it. */
    val loadingScreen = LoadingScreenService(this)
    val loadingScreenChecks: StateFlow<Int> get() = loadingScreen.checks

    val gameNativeScan = GameNativeScan(this)

    /** The games Lumen started: the one Now playing and those kept suspended behind it. */
    val games = RunningGames(this)
    val runningGameId: String? get() = games.runningGameId
    val suspendedGames: List<SuspendedSlot> get() = games.suspendedGames
    val launchingGame: GameView? get() = games.launchingGame
    val closingGame: GameView? get() = games.closingGame

    init {
        if (startWithOnboarding) navigator.navigate(Destination.Onboarding)
        games.listen()
        // the Steam sign-in runs out in two weeks: said once, gently; the account row keeps saying it
        deps.scope.launch {
            kotlinx.coroutines.yield()
            val soon = deps.steam.state.first { (it as? dev.odinportal.lumen.core.steam.SteamAccountState.SignedIn)?.signInByMillis != null }
            val at = (soon as dev.odinportal.lumen.core.steam.SteamAccountState.SignedIn).signInByMillis ?: return@launch
            showNotice("Steam", steamSignInByNotice(at), NoticeKind.INFO)
        }
        // #22: the signed-in profile's own Steam account, if it has one; a removed profile's sign-in goes with it
        deps.scope.launch {
            var known: Set<String>? = null
            snapshotFlow { profiles.book }.collect { book ->
                deps.steam.useProfile(book.activeId)
                val ids = book.profiles.map { it.id }.toSet()
                known?.minus(ids)?.forEach { deps.steam.forgetProfile(it) }
                known = ids
            }
        }
        deps.scope.launch {
            val current = deps.uiSettingsRepository.settings.first().look.picture
            shuffledWallpaper(profiles.active?.id, current)?.let { next ->
                deps.uiSettingsRepository.update { if (it.look.picture == current) it.copy(look = it.look.copy(picture = next)) else it }
            }
        }
        // one of the user's own wallpapers that can't be read any more (another folder picked, the file gone, a backup
        // from another install): back to LumenDo's own, as Selene does for a missing file
        deps.scope.launch {
            combine(deps.uiSettingsRepository.settings.map { it.look.picture }.distinctUntilChanged(), deps.ownWallpapers.folder) { wallpaper, _ -> wallpaper }
                .collect { wallpaper ->
                    if (wallpaper != null && SeleneWallpapers.isOwn(wallpaper) && !deps.ownWallpapers.readable(wallpaper)) {
                        deps.uiSettingsRepository.update { if (it.look.picture == wallpaper) it.copy(look = it.look.copy(picture = null)) else it }
                    }
                }
        }
        // LumenDo: a closed game's saves, wherever the player is by then (user, 2027-01-01)
        deps.scope.launch { deps.saveSync.ended.collect { result -> savesNewsOf(result, deps.saveSync.place.value, starting = false)?.let(::tell) } }
        trailers.setPreviewSound(deps.preferences.trailerSound.value)
        deps.scope.launch { deps.preferences.trailerSound.collect { trailers.setPreviewSound(it) } }
        // Settings > Look > Trailer delay
        deps.scope.launch { deps.uiSettings.map { it.library.trailerDelay }.distinctUntilChanged().collect(trailers::setAutoplayDelay) }
        deps.scope.launch { deps.uiSettings.map { it.buttonGuide }.distinctUntilChanged().collect(deps.idle::setButtonGuide) }
        deps.scope.launch {
            // an app pinned to Home isn't a game: its own icon, no game art looked up for its name
            val ids = combine(deps.library.games, deps.preferences.pinnedApps) { games, pinned -> games.map { it.id }.filterNot { it in pinned } }.distinctUntilChanged()
            val allowed = deps.mediaStorage.downloads.map { it?.allowed == true }.distinctUntilChanged()
            combine(ids, allowed) { gameIds, downloadsAllowed -> if (downloadsAllowed) gameIds else emptyList() }
                .collect { gameIds -> if (gameIds.isNotEmpty()) deps.metadata.requestIngest(gameIds) }
        }
        deps.scope.launch {
            deps.metadata.ingestState.collect { state ->
                cards.showDownloadProgress(state)
                // asleep, downloads starting up again (after the screen went off between batches) keep the device awake too
                if (!lumenInFront && asleep && state is IngestState.Running && !keptAwake) applyMetadataPause()
            }
        }
        deps.scope.launch {
            var previous = emptyList<ProviderDownload>()
            deps.gameDownloads.active.collect { now ->
                cards.showProviderDownloads(previous, now)
                previous = now
            }
        }
        deps.scope.launch { deps.preferences.batterySaver.collect { onBattery(batteryPercent, batteryCharging) } }
        deps.scope.launch {
            combine(deps.preferences.gameSongs, deps.preferences.songsWithoutTrailers, deps.preferences.musicVolume) { songs, alone, volume ->
                Triple(songs, alone, volume)
            }.collect { (songs, alone, volume) -> music.setPreferences(songs, alone, volume) }
        }
        deps.scope.launch {
            snapshotFlow {
                val playing = trailers.state as? TrailerState.Playing
                val card = playing != null && playing.showingFrames && playing.request.slot != TrailerSlot.VIEWER
                // a card trailer on its way (its delay, or loading): the song starts silent now, to begin with its picture
                val request = (trailers.state as? TrailerState.Waiting)?.request ?: playing?.request
                val coming = request != null && request.slot != TrailerSlot.VIEWER
                // a trailer with sound gets no song from the moment it is on its way (the song would take its audio focus)
                Triple(card, request != null && trailers.withSound, coming)
            }.collect { (card, sound, coming) -> music.setTrailer(card, sound, coming) }
        }
        // the trailer's picture waits for the game's song to start, so the two begin together (user, 2026-12-07)
        deps.scope.launch { snapshotFlow { music.songStarting }.collect { trailers.holdFrames(it) } }
        deps.scope.launch {
            combine(deps.preferences.backgroundMusic, deps.preferences.musicVolume) { on, volume -> on to volume }
                .collect { (on, volume) -> ambient.update { it.copy(enabled = on, volume = volume) } }
        }
        deps.scope.launch { deps.gamePause.paused.collect { paused -> ambient.update { it.copy(gamePaused = paused) } } }
        deps.scope.launch { deps.idle.state.collect { idle -> ambient.update { it.copy(idle = idle.screenDimmed) } } }
        // Shizuku connected (started after the first frame, or just allowed in setup): the loading screen can go on now
        deps.scope.launch {
            deps.privileged.state.map { it is PrivilegedState.Connected }.distinctUntilChanged().collect { connected ->
                if (connected) loadingScreen.anotherChance()
            }
        }
        deps.scope.launch {
            snapshotFlow {
                // any trailer heard (a card, the viewer, a Store page): Selene's music pauses under a trailer's sound, from
                // its first sound on (its picture may still wait), so it never takes the trailer's audio focus
                val heard = trailers.state is TrailerState.Playing && trailers.soundOn
                AmbientInputs(
                    inFront = lumenInFront, launching = holdMusicForLaunch, gameSong = music.songPlaying, trailerSound = heard,
                    batterySaving = batterySaving,
                )
            }.collect { now ->
                ambient.update {
                    it.copy(
                        inFront = now.inFront, launching = now.launching, gameSong = now.gameSong, trailerSound = now.trailerSound,
                        batterySaving = now.batterySaving,
                    )
                }
            }
        }
        deps.scope.launch {
            combine(
                snapshotFlow { !batterySaving && lumenInFront && navigator.current.destination.let { it == Destination.Home || it is Destination.Details } },
                deps.idle.state,
            ) { browsing, idle ->
                browsing && !idle.screenDimmed
            }.collect(music::setActive)
        }
    }

    /** A tap on a progress card: the media one opens Settings > Downloads (GameNative's has nothing to open). */
    fun tapDownloadCard(card: DownloadCard) {
        if (card.title == DOWNLOAD_CARD_TITLE) openDownloadSettings()
    }

    fun openDialog(dialog: ShellDialog) {
        if (this.dialog != null) return
        dialog.opened(deps.clock())
        this.dialog = dialog
        sounds.play(UiSound.ALERT)
    }

    private fun handleDialog(open: ShellDialog, action: InputAction) {
        when (open.handle(action, deps.clock())) {
            DialogOutcome.NONE -> Unit
            DialogOutcome.MOVED -> sounds.play(UiSound.MOVE)
            DialogOutcome.TOGGLED -> sounds.play(UiSound.KEY)
            DialogOutcome.YES, DialogOutcome.NO -> closeDialog(open)
        }
    }

    /** Taps on the dialog (touch): the same outcomes as the buttons. */
    fun tapDialogSwitch(index: Int) {
        val open = dialog ?: return
        if (open.tapSwitch(index) == DialogOutcome.TOGGLED) sounds.play(UiSound.KEY)
    }

    fun tapDialogAnswer(yes: Boolean) {
        val open = dialog ?: return
        if (open.answer(yes) != DialogOutcome.NONE) closeDialog(open)
    }

    private fun closeDialog(open: ShellDialog) {
        if (dialog === open) dialog = null
    }

    fun refreshMediaBytes() {
        deps.scope.launch {
            mediaBytes = try {
                deps.mediaStorage.usedBytes()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                showNotice("Couldn't measure media", "")
                null
            }
        }
    }

    fun registerHandler(entry: BackStackEntry, handler: ScreenInputHandler) {
        handlers[entry.id] = handler
    }

    fun unregisterHandler(entry: BackStackEntry, handler: ScreenInputHandler) {
        if (handlers[entry.id] === handler) handlers.remove(entry.id)
    }

    fun setHints(entry: BackStackEntry, hintSet: HintSet) {
        if (hints[entry.id] != hintSet) hints[entry.id] = hintSet
    }

    fun clearHints(entry: BackStackEntry) {
        hints.remove(entry.id)
    }

    override fun onAction(action: InputAction, isRepeat: Boolean) {
        val wasAsleep = deps.idle.onInput()
        if (wasAsleep) {
            onWake()
            return
        }
        dialog?.let { open ->
            handleDialog(open, action)
            return
        }
        pinPad?.let { pad ->
            parental.handlePin(pad, pad.handle(action, deps.processes.now()))
            return
        }
        // a notice that opens something takes the View button while it is up (user, 2026-12-07: like the PS5's)
        val opens = notice?.open
        if (action == InputAction.OPTIONS && opens != null) {
            if (!isRepeat) {
                dismissNotice()
                sounds.play(UiSound.CONFIRM)
                navigate(opens)
            }
            return
        }
        val entry = navigator.current
        moveInFlight = action.isMove
        val handled = try {
            handlers[entry.id]?.handle(action, isRepeat) ?: false
        } finally {
            moveInFlight = false
        }
        if (handled) return
        when (action) {
            InputAction.BACK -> if (!isRepeat) back()
            InputAction.STICK_PRESS -> if (!isRepeat && trailers.toggleSound()) sounds.play(UiSound.MOVE)
            else -> Unit
        }
    }

    /** The right stick's vertical push past its dead zone (-1 up to 1 down), 0 at rest. Screens scroll with it. */
    var rightStickY by mutableFloatStateOf(0f)
        private set

    fun onRightStick(x: Float, y: Float) {
        val push = if (abs(y) < RIGHT_STICK_DEAD_ZONE || abs(y) < abs(x)) 0f else y
        if (push != 0f && deps.idle.onInput()) {
            onWake()
            rightStickY = 0f
            return
        }
        rightStickY = push
    }

    /** Focus moved to another element of the current screen. Ticks only when a move press caused it. */
    fun onFocusMoved() {
        if (moveInFlight) sounds.play(UiSound.MOVE)
    }

    fun back(): Boolean {
        val moved = navigator.back()
        if (moved) sounds.play(UiSound.BACK)
        return moved
    }

    fun navigate(destination: Destination) {
        if (navigator.current.destination == destination) return
        // a kids' profile doesn't reach the setup screens or games it isn't allowed
        if (!KidsRules.allows(destination, profiles.activeKids)) return
        sounds.play(
            when (destination) {
                // the game page and its options open with the panel sound; everything else with Confirm, the sound of
                // opening a game in Achievements (user 2026-12-07: "use in the achievements more")
                is Destination.Details, is Destination.GameOptions -> UiSound.OPEN_PANEL
                else -> UiSound.CONFIRM
            },
        )
        navigator.navigate(destination)
    }

    /** The game the home has selected, shown on a second screen ([dev.odinportal.lumen.home.display.SecondScreen]). */
    var homeGame by mutableStateOf<GameView?>(null)

    /** [percent] and [charging] from the battery; the saver setting decides whether Lumen saves now. */
    fun onBattery(percent: Int?, charging: Boolean) {
        batteryPercent = percent
        batteryCharging = charging
        batterySaving = deps.preferences.batterySaver.value.active(percent, charging)
        applyMetadataPause()
    }

    /** Lumen left the screen because the screen went off (the device is asleep), not for a game or another app. */
    private var asleep = false

    private var keptAwake = false

    /**
     * Downloads wait while a game runs, and on battery saver away from the charger. Asleep they carry on (user,
     * 2026-12-07), with the device kept awake for them while they run.
     */
    private fun applyMetadataPause() {
        val battery = batterySaving && !batteryCharging
        when {
            !lumenInFront && !asleep -> deps.metadata.setPaused(true, "A game is running")
            battery -> deps.metadata.setPaused(true, "Battery saver")
            else -> deps.metadata.setPaused(false)
        }
        val keepAwake = !lumenInFront && asleep && !battery && deps.metadata.ingestState.value is IngestState.Running
        if (keepAwake != keptAwake) {
            keptAwake = keepAwake
            deps.systemActions.keepDownloadingAsleep(keepAwake)
        }
    }

    /** The signed-in kids' profile's play time today (0 for anyone else). */
    suspend fun kidsPlayedToday(): Long {
        val kids = profiles.activeKids ?: return 0L
        val now = deps.processes.now()
        return PlayTime.playedToday(deps.sessions(now), kids.signedIn, now, java.time.ZoneId.systemDefault())
    }

    /** A game the home should show and focus (search picked it); the home clears it once shown. */
    var gameToShow by mutableStateOf<String?>(null)
        private set

    /** Back to the home with [gameId] selected (Selene's search: A shows the game where the search was opened). */
    fun showGameOnHome(gameId: String) {
        gameToShow = gameId
        navigator.popToRoot()
    }

    fun gameShown() {
        gameToShow = null
    }

    /** Home presses (Lumen as HOME); the home closes its menu on each. */
    var homePresses by mutableIntStateOf(0)
        private set

    /**
     * The Home button: back to the home with nothing left over it. An open question is answered as B would (left up, A
     * on the home would answer it), and the home's menu closes.
     */
    fun goHome() {
        dialog?.let { open ->
            open.answer(false)
            closeDialog(open)
        }
        homePresses++
        navigator.popToRoot()
    }

    /**
     * Lumen is in front again: trailers may play and metadata ingest resumes. The game launched last stops counting play
     * time, and its session ends if Android says it is gone (looked at again a moment later: its last event can come late).
     */
    fun onLumenResumed() {
        lumenInFront = true
        asleep = false
        holdMusicForLaunch = false
        val coverUp = games.onFront()
        trailers.setResumed(true)
        applyMetadataPause()
        loadingScreen.anotherChance()
        gameNativeScan.scanWhenDue()
        games.lookOnReturn(coverUp)
    }

    /** Lumen lost the foreground: the trailer stops (the player is freed once Lumen is hidden) and media downloads wait. */
    fun onLumenPaused() {
        lumenInFront = false
        asleep = !deps.systemActions.screenOn()
        games.stopWatching()
        trailers.setResumed(false)
        // media downloads wait while Lumen is away (a game, another app) and look again on its return; asleep they go on
        applyMetadataPause()
    }

    /**
     * Lumen is no longer visible. After a launch without the loading screen that means the game is in front (Selene's
     * GameReady); with the loading screen the chime waits until the game itself is on screen. The trailer and song
     * players are freed.
     */
    fun onLumenStopped() {
        games.chimeWhenOutOfSight()
        releaseMediaPlayers()
    }

    /** The system's memory pressure: from TRIM_MEMORY_UI_HIDDEN up, the trailer and song players are freed. */
    fun onTrimMemory(level: Int) {
        if (level >= android.content.ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN) releaseMediaPlayers()
    }

    /** Lumen is out of sight: ExoPlayer, the trailer WebView and the song WebView go; the next trailer or song makes new ones. */
    private fun releaseMediaPlayers() {
        trailers.releasePlayer()
        // out of sight at once: the browsing flow that turns the music off arrives a moment later, and in between the
        // release would start the song again in a new player
        if (!lumenInFront) music.setActive(false)
        music.release()
    }

    /** Selene's start-up chime, unless Settings > Sound & music turned it off (read from the stored settings: at start they may still be loading). */
    fun playBoot() {
        deps.scope.launch { if (deps.uiSettingsRepository.settings.first().startUpSound) sounds.play(UiSound.BOOT) }
    }

    /** Settings > Notifications as they are now. */
    internal val notifications: NotificationSettings get() = deps.uiSettings.value.notifications

    /** A notice's or the session card's sound (Selene's `NotifySound`), unless Settings > Notifications turned it off. */
    internal fun playNoticeSound(sound: UiSound) {
        if (notifications.sound) sounds.play(sound)
    }

    fun finishOnboarding() {
        deps.preferences.setOnboardingDone()
        sounds.play(UiSound.LOGIN_SELECT)
        navigator.back()
    }

    /** [game]'s tile picture for a notice about it (null: none downloaded). */
    internal fun tileArtOf(game: GameEntry): String? = GameView(game, deps.metadata.all.value[game.id]).tileArt

    /** The game being downloaded from RomM: one at a time. */
    internal var rommDownload: Job? = null

    /** PULSE, which owns per-game CPU, GPU and fan profiles on the device. */
    fun openPulse() {
        sounds.play(UiSound.CONFIRM)
        if (!deps.systemActions.openApp(dev.odinportal.lumen.core.library.Integrations.PULSE_PACKAGE)) {
            showNotice("PULSE", "Couldn't open")
        }
    }

    /**
     * Rescans every source and recovers art whose files are gone; a signed-in Steam account also fetches its owned games
     * when the list is old (unless Settings > Users and Accounts > Update games automatically is off).
     */
    fun refreshLibrary() {
        if (deps.uiSettings.value.steamAutoSync) deps.steam.syncOwnedGames(force = false)
        autoBackupIfDue()
        if (refreshJob?.isActive == true) return
        refreshJob = deps.scope.launch {
            try {
                deps.library.refresh()
                // LumenDo: a ROM changed on RomM gets its art again now, not at the next start
                deps.metadata.checkServerChanges()
                deps.metadata.recoverMissingArt()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                showNotice("Library refresh failed", "")
            }
        }
    }

    fun updateSettings(transform: (UiSettings) -> UiSettings) {
        deps.scope.launch { deps.uiSettingsRepository.update(transform) }
    }

    fun openSystemScreen(open: () -> Boolean) {
        sounds.play(UiSound.CONFIRM)
        if (!open()) showNotice("Android settings", "Not available")
    }

    fun openApp(packageName: String, label: String) {
        sounds.play(UiSound.CONFIRM)
        if (!deps.systemActions.openApp(packageName)) showNotice(label, "Couldn't open", packageName = packageName)
    }

    fun showNotice(
        title: String,
        body: String,
        kind: NoticeKind = NoticeKind.ALERT,
        art: String? = null,
        packageName: String? = null,
        key: String? = null,
        open: Destination? = null,
    ) = notices.show(title, body, kind, art, packageName, key, open)

    fun dismissNotice() = notices.dismiss()

    fun showSessionEnded(ended: List<EndedSession>) = cards.showSessionEnded(ended)

    fun withParentalPin(title: String, then: () -> Unit) = parental.withParentalPin(title, then)

    fun chooseParentalPin(then: () -> Unit = {}) = parental.chooseParentalPin(then)

    fun removeParentalPin() = parental.removeParentalPin()

    fun tapPinKey(index: Int) = parental.tapPinKey(index)

    fun onFirstFrame() = loadingScreen.onFirstFrame()

    fun turnOnLoadingScreen() = loadingScreen.turnOnLoadingScreen()

    fun rescanGameNative() = gameNativeScan.rescan()

    fun launch(game: GameEntry, askSource: Boolean = true) = games.launch(game, askSource)

    fun isRunning(game: GameEntry): Boolean = games.isRunning(game)

    fun switchToSuspended(slot: SuspendedSlot) = games.switchToSuspended(slot)

    fun closeSuspended(slot: SuspendedSlot, then: (() -> Unit)? = null) = games.closeSuspended(slot, then)

    fun closeRunningGame(then: (() -> Unit)? = null) = games.closeRunningGame(then)

    fun closeGame(game: GameEntry, then: (() -> Unit)? = null) = games.closeGame(game, then)

    fun onLumenIntent() = games.onLumenIntent()

    companion object {
        private const val RIGHT_STICK_DEAD_ZONE = 0.2f
    }
}
