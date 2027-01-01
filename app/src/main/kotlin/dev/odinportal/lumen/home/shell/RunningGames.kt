package dev.odinportal.lumen.home.shell

import android.util.Log
import dev.odinportal.lumen.home.screens.PC_OFFLINE
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.odinportal.lumen.core.launch.LaunchResult
import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.core.library.GameCopies
import dev.odinportal.lumen.core.library.GameEntry
import dev.odinportal.lumen.core.library.GameSource
import dev.odinportal.lumen.core.session.EndedSession
import dev.odinportal.lumen.core.library.InstallState
import dev.odinportal.lumen.core.library.Integrations
import androidx.compose.runtime.snapshotFlow
import dev.odinportal.lumen.home.sound.UiSound
import dev.odinportal.lumen.home.ui.GameView
import dev.odinportal.lumen.home.ui.LumenIcon
import dev.odinportal.lumen.home.ui.label
import dev.odinportal.lumen.privileged.AppExit
import dev.odinportal.lumen.privileged.PackageRunState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A game Lumen started and kept frozen in the background while another plays in front (multi-slot Quick Resume). The
 * switcher resumes it: its task is still alive, so unfreezing it and bringing it to front is instant, no reload.
 * [taskId] (when a privileged look had one) moves its task to front without a fresh LAUNCH_GAME intent.
 */
data class SuspendedSlot(
    val gameId: String,
    val packageName: String,
    val title: String,
    val source: GameSource,
    val taskId: Int?,
    val suspendedAt: Long,
)

/**
 * The games Lumen starts, from Play until they end: the launch and its loading screen, the one Now playing, those kept
 * suspended behind it (multi-slot Quick Resume), and closing them.
 */
@Stable
class RunningGames(private val shell: ShellController) {
    private val deps get() = shell.deps
    private val sounds get() = shell.sounds
    private val trailers get() = shell.trailers

    /**
     * The game Lumen started that is still open in the background (Selene's Now playing): A resumes it, X closes it.
     * Known only with usage access; without it Lumen doesn't claim a game is still running.
     */
    var runningGameId by mutableStateOf<String?>(null)
        private set

    private var runningPackage: String? = null

    private var runningSince = 0L

    /** The running game plays inside its runner's app (GameNative): see [GameExit.privileged]. */
    private var runningHosted = false

    /** A privileged look saw the running game's own processes (for a hosted game: it got past its runner's library). */
    private var seenPlaying = false

    /** What the last privileged look saw of the running game (null: none could look). */
    private var lastRunState: PackageRunState? = null

    /**
     * Games Lumen started and kept frozen in the background while another plays in front (multi-slot Quick Resume): the
     * switcher lists them, A on one brings it back. Newest last. Only games that can truly be suspended go here
     * ([dev.odinportal.lumen.home.launch.SuspendCapability]); at most [MAX_SUSPENDED].
     */
    var suspendedGames by mutableStateOf<List<SuspendedSlot>>(emptyList())
        private set

    /** Since when privileged looks have seen the hosted game's runner open with none of the game's processes. */
    private var hostedIdleSince: Long? = null

    /** Lumen left the front for the running game (a launch or Resume) and hasn't been back since. */
    private var awayInGame = false

    /**
     * When Lumen last came back by itself while the loading screen still hid the running game's launch: an end confirmed
     * soon after ([BEFORE_SHOWN_CONFIRM_MILLIS]) is a launch that closed before the game started, however long it took.
     */
    private var backBeforeShownAt: Long? = null

    /** An intent brought Lumen forward while it was away (Home with Lumen as the home app, its icon, the Guide fade). */
    private var broughtBack = false

    /**
     * The game Lumen last took for ended only because Lumen came to the front by itself (no privileged look could
     * confirm it): A starts it with the resume intent, which brings its task back as it was if it was still open.
     */
    private var inferredEnd: String? = null

    /** The looks at the running game while Lumen is in front (privileged; every few seconds). */
    private var runningWatch: Job? = null

    /** A look after a window change of a hosted game is waiting. */
    private var windowLook: Job? = null

    /** Sessions that ended while Lumen was away: their card shows once Lumen is in front. */
    private var endedWhileAway: List<EndedSession> = emptyList()

    /** Selene's closing screen while Close game ends the game. */
    var closingGame by mutableStateOf<GameView?>(null)
        private set

    /** The game whose loading screen Lumen shows in its own window (when the loading-screen service is off). */
    var launchingGame by mutableStateOf<GameView?>(null)
        private set

    /** False while the loading screen covers a launch: it plays the GameReady chime when the game shows. */
    private var chimeWhenStopped = true

    private var launchedSinceResume = false

    /** LumenDo: the PC being woken for a game ([startLaunch]). */
    private var waking: kotlinx.coroutines.Job? = null

    /** LumenDo: the game whose saves are being fetched before it starts; a second Play meanwhile does nothing. */
    private var fetchingSavesFor: String? = null

    /** A launch waiting for the loading-screen service ([LaunchCoverPort.awaitCover]); a second Play meanwhile does nothing. */
    private var waitingForCover = false

    /**
     * Lumen was killed (or its screen rebuilt) while a game it started ran: the game's session is still open, and if
     * Android says the game is still open it is Now playing again. Lumen's first resume waits for this.
     */
    private val restore: Job = deps.scope.launch { restoreRunningGame() }

    /** The game pause and the in-game quick panel talk to the running games. */
    fun listen() {
        deps.gamePause.onResumeRequested = ::resumeRunningGame
        // the in-game quick panel's Close game: the same Close game, once a restored session is known
        deps.gamePause.onCloseRequested = { deps.scope.launch { restore.join(); closeRunningGame() } }
        // the in-game quick panel's Switch to: the games kept suspended, and bringing one back
        deps.gamePause.openGames = {
            suspendedGames.map { slot ->
                val view = deps.library.game(slot.gameId)?.let { GameView(it, deps.metadata.all.value[it.id]) }
                SwitchTarget(slot.gameId, slot.title, view?.let { it.heroArt ?: it.tileArt })
            }
        }
        deps.gamePause.runningGameId = { runningGameId }
        deps.gamePause.runningArt = {
            runningGameId?.let { id -> deps.library.game(id)?.let { GameView(it, deps.metadata.all.value[it.id]) } }?.let { it.heroArt ?: it.tileArt }
        }
        deps.gamePause.onSwitchRequested = { id -> deps.scope.launch { restore.join(); switchFromPanel(id) } }
        deps.frontSignals.onGameWindowChanged = ::onGameWindowChanged
        // back in the game some other way than Lumen (recents, a notification): Lumen's next return may be its quitting
        deps.frontSignals.onGameShown = { if (!shell.lumenInFront && runningGameId != null) awayInGame = true }
    }

    /**
     * Selene's Play: the loading screen fades in, the game starts behind it, and it stays over the game until the game
     * is there ([LaunchCoverPort]). An owned Steam game GameNative hasn't installed opens the install prompt instead.
     */
    fun launch(game: GameEntry, askSource: Boolean = true) {
        if (askSource) {
            // Play with chose a PC runner for this game: its shortcut there starts without asking (issue 18)
            shell.runnerCopy(game)?.let { copy ->
                launch(copy, askSource = false)
                return
            }
        }
        if (game.id == runningGameId) {
            // back to a game already running: a limit only stops new launches
            resume(game)
            return
        }
        if (askSource && suspendedGames.none { it.gameId == game.id } && hasSeveralPlaces(game)) {
            // the game is in more than one source: the player picks where it starts (issue 4)
            shell.navigate(Destination.GameOptions(game.id, playOn = true))
            return
        }
        val kids = shell.profiles.activeKids
        if (kids != null) {
            if (!kids.allows(game.id)) return
            if (kids.limit != PlayLimit.OFF) {
                deps.scope.launch {
                    if (PlayTime.reached(kids.limit, shell.kidsPlayedToday())) {
                        shell.showNotice("Play time's up", "Daily limit ${kids.limit.label}", NoticeKind.INFO)
                    } else {
                        startLaunch(game)
                    }
                }
                return
            }
        }
        startLaunch(game)
    }

    /**
     * Whether [game] can start from more than one source now (a copy installed, a PC that is on): then Play asks where. Not
     * from a source's own tab: the player chose that source already.
     */
    private fun hasSeveralPlaces(game: GameEntry): Boolean {
        val tab = dev.odinportal.lumen.home.screens.SourceTab.entries.firstOrNull { it.name == deps.preferences.lastHomeTab.value }
        if (tab?.source != null && tab.source == game.source) return false
        return GameCopies.copiesOf(game, deps.library.games.value)
            .count { it.installState != InstallState.NOT_INSTALLED && !it.hostOffline && shell.profiles.activeKids?.allows(it.id) != false } > 1
    }

    private fun startLaunch(game: GameEntry) {
        if (game.hostOffline) {
            // Moonlight would only show a connection error: the player hears it from Lumen instead
            val host = game.launchExtras[dev.odinportal.lumen.core.library.Integrations.MOONLIGHT_EXTRA_NAME]?.takeIf { it.isNotBlank() } ?: "the PC"
            // LumenDo: Wake PC, then the game once the PC answers (user, 2026-12-17)
            val pc = deps.pcHosts.state.value.host
            if (pc != null && pc.wakeWhenOff && pc.wakeMac != null) {
                if (waking?.isActive == true) return
                shell.showNotice("Waking $host", "The game starts when the PC answers.", NoticeKind.INFO)
                waking = deps.scope.launch {
                    if (deps.pcHosts.wakeAndWait()) startLaunch(game.copy(hostOffline = false))
                    else shell.showNotice(PC_OFFLINE, "$host didn't wake up. Check Wake-on-LAN on the PC.")
                }
                return
            }
            shell.showNotice(PC_OFFLINE, "Turn on $host")
            return
        }
        if (game.installState == InstallState.NOT_INSTALLED) {
            // straight to the app that installs it, the title copied for its search (user, 2026-12-05: no prompt first)
            shell.openProviderToInstall(game)
            return
        }
        if (shell.loadingScreen.restoring) return
        if (shell.loadingScreen.keepServiceOn(thenLaunch = { launch(game, askSource = false) })) return
        otherGameInHostedRunner(game)?.let { open ->
            askToCloseForRunner(open, game)
            return
        }
        // taken for ended only on Lumen's return: if it was still open, its task comes back as it was (no reload)
        val resumeIntent = game.id == inferredEnd
        inferredEnd = null
        val pausedPackage = runningPackage?.takeIf { deps.gamePause.paused.value }
        val targetSlot = suspendedGames.firstOrNull { it.gameId == game.id }
        // a different game is running but not paused (the player went Home without a double-Home): keep it as a slot on the
        // switch instead of dropping it, so "leave a game, open another, come back" preserves the first (Xbox-style)
        val switchOutgoing = runningGameId
            ?.takeIf { it != game.id && pausedPackage == null }
            ?.let { deps.library.game(it) }
            ?.takeIf { it.packageName != game.packageName }
        if (pausedPackage == null && targetSlot == null && switchOutgoing == null) {
            if (game.source == GameSource.EMULATION && runningPackage != game.packageName) playOverOpenEmulator(game, resumeIntent) else playFromLibrary(game, resumeIntent)
            return
        }
        // another game is paused or running behind Lumen, and/or the one being launched is already suspended in the background
        deps.scope.launch {
            // the paused game is kept suspended as a slot if it can be, otherwise ended (a frozen app can't take a launch)
            if (pausedPackage != null) {
                if (!parkOrEndPaused(pausedPackage, game.packageName)) {
                    shell.showNotice(game.title, "Couldn't start", art = shell.tileArtOf(game))
                    return@launch
                }
            } else if (switchOutgoing != null) {
                suspendOutgoingForSwitch(switchOutgoing, game.packageName)
            }
            // the game being launched is itself a suspended slot: bring its live task back instead of a fresh launch
            if (targetSlot != null) resumeSlotNow(game, targetSlot) else playFromLibrary(game, resumeIntent)
        }
    }

    /**
     * On a straight switch from a running (un-paused) game to another: freeze the outgoing game and keep it as a background
     * slot if it can be ([suspendCapable]); otherwise stop tracking it as before. Call from a coroutine.
     */
    private suspend fun suspendOutgoingForSwitch(outgoing: GameEntry, launchingPackage: String) {
        if (outgoing.packageName == launchingPackage) return
        if (suspendCapable(outgoing)) {
            val detached = deps.gamePause.suspendForSwitch()
            if (detached != null) {
                val taskId = withTimeoutOrNull(PRIVILEGED_LOOK_MILLIS) { deps.processes.taskId(outgoing.packageName) }
                addSuspendedSlot(SuspendedSlot(outgoing.id, outgoing.packageName, outgoing.title, outgoing.source, taskId, deps.processes.now()))
                parkRunningGameState()
                return
            }
        }
        // not suspendable, or the freeze was refused: let it go as a launch over it does today
        deps.gamePause.end()
        if (runningPackage == outgoing.packageName) {
            runningGameId = null
            runningPackage = null
        }
    }

    /**
     * A launch from a library tile. A hosted game (GameNative) keeps its process alive even after its pause is ended (its
     * foreground service and native children outlive an unfreeze), so a fresh LAUNCH_GAME intent collides with the live
     * game and hangs it on "Launching game...". If its task is still there, its task is moved instead (an instant return,
     * no reload); only a genuinely gone game is launched fresh. Everything else plays as before.
     */
    private fun playFromLibrary(game: GameEntry, resumeIntent: Boolean) {
        if (!GameExit.isHosted(game.source, game.packageName)) {
            play(game, resume = resumeIntent)
            return
        }
        deps.scope.launch {
            val taskId = withTimeoutOrNull(PRIVILEGED_LOOK_MILLIS) { deps.processes.taskId(game.packageName) }
            if (taskId != null) {
                // the task holds whichever game was started in it last: moving it for another game brought that one back
                // (Hades running, Play on Persona 5 resumed Hades; user, 2026-12-10)
                val holder = withTimeoutOrNull(PRIVILEGED_LOOK_MILLIS) { gameHoldingRunner(game.packageName) }
                if (holder != null && holder.id != game.id) {
                    askToCloseForRunner(holder, game) { closeGame(holder, holder.packageName) { play(game, resume = false) } }
                    return@launch
                }
                if (startGame(game, resume = true, taskId = taskId)) return@launch
            }
            play(game, resume = resumeIntent)
        }
    }

    /**
     * The game open in hosted runner [packageName]'s task: for GameNative the one its open container names (read as root),
     * else the one Lumen has running in it, or else (Lumen restarted and lost track) the last one played in it. Null when
     * none is known.
     */
    private suspend fun gameHoldingRunner(packageName: String): GameEntry? {
        if (packageName == Integrations.GAMENATIVE_PACKAGE) {
            deps.processes.gameNativeContainer()?.let { container ->
                deps.library.games.value.firstOrNull { it.packageName == packageName && gameNativeContainerOf(it) == container }?.let { return it }
            }
        }
        runningGameId?.let { deps.library.game(it) }?.takeIf { it.packageName == packageName }?.let { return it }
        return deps.library.games.value
            .filter { it.packageName == packageName && it.lastPlayedAtMillis != null }
            .maxByOrNull { it.lastPlayedAtMillis ?: 0L }
    }

    /** GameNative's name for [game]'s container (`STEAM_1145360`). */
    private fun gameNativeContainerOf(game: GameEntry): String? {
        val source = game.launchExtras[Integrations.GAMENATIVE_EXTRA_GAME_SOURCE] ?: return null
        val appId = game.launchExtras[Integrations.GAMENATIVE_EXTRA_APP_ID] ?: return null
        return "${source.uppercase()}_$appId"
    }

    /** Starts [game] behind the loading screen; [resume] uses the intent that brings back the game's task if it has one. */
    private fun play(game: GameEntry, resume: Boolean) {
        // LumenDo: before its game starts, an emulator gets the RetroAchievements login it waits for (user, 2026-12-29) and
        // what its games need to just work (user, 2027-01-01)
        val login = deps.emulatorLogins.waits(game.packageName)
        val essentials = deps.emulatorEssentials?.takeIf { it.supports(game.packageName) }
        if (!resume && (login || essentials != null)) {
            if (preparing?.isActive == true) return
            preparing = deps.scope.launch {
                if (login) deps.emulatorLogins.beforeLaunch(game.packageName)
                if (essentials != null) {
                    try {
                        essentials.beforeLaunch(game)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (e: Exception) {
                        // the game starts all the same, with the emulator as it was
                        dev.odinportal.lumen.core.diagnostics.LumenLog.w("LumenEmulators", "Couldn't set ${game.packageName}", e.message)
                    }
                }
                playFresh(game, resume = false)
            }
            return
        }
        playFresh(game, resume)
    }

    /** LumenDo: an emulator being set before its game; a second Play meanwhile does nothing. */
    private var preparing: Job? = null

    private fun playFresh(game: GameEntry, resume: Boolean) {
        if (!dev.odinportal.lumen.core.library.Emulation.needsFreshProcess(game.packageName)) {
            playWithSaves(game, resume)
            return
        }
        // LumenDo: a second Play meanwhile does nothing
        if (endingLeftover?.isActive == true) return
        endingLeftover = deps.scope.launch {
            val found = withTimeoutOrNull(LEFTOVER_MILLIS) { deps.processes.endLeftover(game.packageName) }
            when {
                found == dev.odinportal.lumen.privileged.LeftoverEnd.ENDED -> playWithSaves(game, resume = false)
                found == dev.odinportal.lumen.privileged.LeftoverEnd.OPEN && !resume -> playOverUnknownGame(game)
                else -> playWithSaves(game, resume)
            }
        }
    }

    /** LumenDo: an emulator's leftover process being ended before a game starts in it ([play]). */
    private var endingLeftover: Job? = null

    /**
     * LumenDo: [game]'s emulator is open, though Lumen knows of no game in it (Lumen restarted, or the player opened it).
     * The last game played in it comes back as it is; for another one the player is asked, as unsaved progress would go.
     */
    private fun playOverUnknownGame(game: GameEntry) {
        val last = deps.library.games.value
            .filter { it.packageName == game.packageName && it.lastPlayedAtMillis != null }
            .maxByOrNull { it.lastPlayedAtMillis ?: 0L }
        if (last == null || last.id == game.id) {
            playWithSaves(game, resume = true)
            return
        }
        askToCloseForRunner(last, game) { closeGame(last, last.packageName) { play(game, resume = false) } }
    }

    private fun playWithSaves(game: GameEntry, resume: Boolean) {
        savesNews = null
        // LumenDo: a fresh start of a game whose saves sync first takes the server's when newer (user, 2026-12-20)
        val system = game.launchExtras[dev.odinportal.lumen.core.library.Emulation.EXTRA_SYSTEM]
        if (!resume && game.id.startsWith("rom:") && system != null && system in deps.saveSync.systems.value) {
            if (fetchingSavesFor != null) return
            fetchingSavesFor = game.id
            deps.scope.launch {
                try {
                    if (deps.saveSync.syncs(game)) {
                        // told once the game is on screen: the loading screen would cover it
                        val result = withTimeoutOrNull(SAVE_FETCH_MILLIS) { deps.saveSync.beforeLaunch(game) }
                            ?: dev.odinportal.lumen.core.saves.SaveSyncResult.FAILED
                        savesNews = savesNewsOf(result, deps.saveSync.place.value, starting = true)
                    }
                } finally {
                    fetchingSavesFor = null
                }
                playNow(game, resume)
            }
            return
        }
        playNow(game, resume)
    }

    /** LumenDo: how the saves of the game being started went, until it is on screen. */
    private var savesNews: SavesNews? = null

    private fun tellSavesNews() {
        savesNews?.let(shell::tell)
        savesNews = null
    }

    private fun playNow(game: GameEntry, resume: Boolean) {
        sounds.play(UiSound.GAME_STARTING)
        shell.holdMusicForLaunch = true
        trailers.setResumed(false)
        val view = GameView(game, deps.metadata.all.value[game.id])
        // the service on but not bound yet (Lumen just started): the cover waits a moment for it
        if (deps.preferences.loadingScreen.value && !deps.launchCover.canCoverGames() && deps.launchCover.isTurnedOn()) {
            if (waitingForCover) return
            waitingForCover = true
            deps.scope.launch {
                val covers = try {
                    deps.launchCover.awaitCover()
                } finally {
                    waitingForCover = false
                }
                launchBehindCover(game, view, resume, covers)
            }
            return
        }
        launchBehindCover(game, view, resume, deps.launchCover.canCoverGames())
    }

    private fun launchBehindCover(game: GameEntry, view: GameView, resume: Boolean, covers: Boolean) {
        // the player turned the loading screen off in Settings: no cover even with the service on
        if (deps.preferences.loadingScreen.value && covers) {
            deps.launchCover.show(view, launch = { startGame(game, resume).also { started -> chimeWhenStopped = !started } }) {
                sounds.play(UiSound.GAME_READY)
                tellSavesNews()
                deps.gameNativeDetection.launched(game)
                // the game is on screen: a look now tells a hosted game's processes from its runner's library later
                deps.scope.launch { if (runningGameId == game.id) privilegedLook(game.packageName) }
            }
            return
        }
        chimeWhenStopped = true
        launchingGame = view
        if (!startGame(game, resume)) launchingGame = null
        if (savesNews != null) {
            deps.scope.launch {
                delay(SAVES_NEWS_MILLIS)
                tellSavesNews()
            }
        }
    }

    /**
     * Selene's ReturnToGame: the running game comes back to the front, no loading screen. A game paused by double-Home is
     * unfrozen first; one that stays frozen isn't brought back (it couldn't draw or take input). A game found gone since
     * Lumen last looked is played again instead.
     */
    private fun resume(game: GameEntry) {
        val pkg = runningPackage ?: game.packageName
        deps.scope.launch {
            val seen = privilegedLook(pkg)
            if (runningGameId != game.id) return@launch
            if (seen == false || (seen == null && deps.processes.isRunning(pkg, runningSince) == false)) {
                playAgain(game)
                return@launch
            }
            bringBack(game)
        }
    }

    private fun bringBack(game: GameEntry) {
        sounds.play(UiSound.CONFIRM)
        trailers.setResumed(false)
        chimeWhenStopped = false
        val hosted = GameExit.isHosted(game.source, runningPackage ?: game.packageName)
        if (!deps.gamePause.paused.value && !hosted) {
            dissolveBack(game, taskId = null)
            return
        }
        deps.scope.launch {
            if (deps.gamePause.paused.value) {
                when (deps.gamePause.resume()) {
                    PauseResume.STILL_FROZEN -> {
                        trailers.setResumed(shell.lumenInFront)
                        shell.showNotice(game.title, "Couldn't resume", art = shell.tileArtOf(game))
                        return@launch
                    }
                    PauseResume.GONE -> {
                        playAgain(game)
                        return@launch
                    }
                    PauseResume.RESUMED -> Unit
                }
            }
            if (runningGameId != game.id) return@launch
            // GameNative restarts its launch ("Launching game...") on a new LAUNCH_GAME intent: its task is moved instead
            val taskId = if (hosted) withTimeoutOrNull(PRIVILEGED_LOOK_MILLIS) { deps.processes.taskId(runningPackage ?: game.packageName) } else null
            if (runningGameId == game.id) dissolveBack(game, taskId)
        }
    }

    /** The game back to the front through the soft dissolve leaving it has (user, 2026-12-10: "the same animation"). */
    private fun dissolveBack(game: GameEntry, taskId: Int?) {
        deps.gamePause.dissolveIntoGame(runningPackage ?: game.packageName) { quiet ->
            if (runningGameId == game.id && !startGame(game, resume = true, taskId = taskId, quiet = quiet)) endRunningGame()
        }
    }

    /**
     * Resume found the game gone (crashed, force-stopped, killed while paused): its session ends and it starts again behind
     * the loading screen. The resume intent is used, so a wrong guess only brings the game's task back, never reloads it.
     */
    private fun playAgain(game: GameEntry) {
        val id = runningGameId
        runningGameId = null
        runningPackage = null
        deps.scope.launch {
            deps.gamePause.end()
            // ended before the launch opens the next session
            if (id != null) deps.sessionTracker.onGameEnded(id, deps.processes.now())
            play(game, resume = true)
        }
    }

    /** Home (or Guide) again while the game is paused behind Lumen: Selene's next press goes back to the game. */
    private fun resumeRunningGame() {
        val game = runningGameId?.let { deps.library.game(it) }
        if (game != null) resume(game) else deps.scope.launch { deps.gamePause.resume() }
    }

    // --- Multi-slot Quick Resume (keep more than one game open at once) ---

    /** Whether [game] can be kept suspended in the background now: its source rule, and what the last look saw of it. */
    private fun suspendCapable(game: GameEntry): Boolean {
        val runState = lastRunState.takeIf { game.id == runningGameId }
        return dev.odinportal.lumen.home.launch.SuspendCapability.canSuspend(
            game.source,
            runState,
            nativeChildFreeze = deps.gamePause.freezesNativeChildren,
        )
    }

    /** Clears the active running-game state without ending its session or unfreezing it: it has become a background slot. */
    private fun parkRunningGameState() {
        backBeforeShownAt = null
        runningGameId = null
        runningPackage = null
        awayInGame = false
        windowLook?.cancel()
        // deliberately not gamePause.end(): the game stays frozen as a slot, now owned by suspendedGames
    }

    /** Adds [slot] (newest last); any beyond the cap are the oldest, released (unfrozen, not force-closed). */
    private fun addSuspendedSlot(slot: SuspendedSlot) {
        val kept = suspendedGames.filterNot { it.gameId == slot.gameId } + slot
        val overflow = kept.size - MAX_SUSPENDED
        if (overflow > 0) {
            suspendedGames = kept.drop(overflow)
            kept.take(overflow).forEach { evicted ->
                deps.scope.launch { deps.gamePause.releaseSlot(evicted.packageName) }
            }
        } else {
            suspendedGames = kept
        }
    }

    /**
     * The paused outgoing game is kept suspended as a background slot if it can be ([suspendCapable]); otherwise it ends
     * as a launch over it does today. Returns false only when a non-suspendable game couldn't be ended and it is the one
     * being launched (the caller then shows "Couldn't start"). Call from a coroutine.
     */
    private suspend fun parkOrEndPaused(pausedPackage: String, launchingPackage: String): Boolean {
        val outgoing = runningGameId?.let { deps.library.game(it) }
        // not when the new game is the same app: a frozen package can't take a launch, so that one is ended (unfrozen) first
        if (outgoing != null && outgoing.packageName == pausedPackage && pausedPackage != launchingPackage && suspendCapable(outgoing)) {
            // not frozen yet (Lumen came forward a moment ago): frozen now, as it is behind Lumen
            val detached = deps.gamePause.detach() ?: deps.gamePause.suspendForSwitch()
            if (detached != null) {
                val taskId = withTimeoutOrNull(PRIVILEGED_LOOK_MILLIS) { deps.processes.taskId(pausedPackage) }
                addSuspendedSlot(SuspendedSlot(outgoing.id, pausedPackage, outgoing.title, outgoing.source, taskId, deps.processes.now()))
                parkRunningGameState()
                return true
            }
        }
        val ended = deps.gamePause.end()
        if (!ended && pausedPackage == launchingPackage) return false
        if (runningPackage == pausedPackage) {
            runningGameId = null
            runningPackage = null
        }
        return true
    }

    /** Brings a suspended slot's still-alive frozen task back to the front: unfreeze, then move its task up (no reload). */
    private suspend fun resumeSlotNow(game: GameEntry, slot: SuspendedSlot) {
        suspendedGames = suspendedGames.filterNot { it.gameId == slot.gameId }
        deps.gamePause.releaseSlot(slot.packageName)
        runningGameId = null
        runningPackage = null
        if (!startGame(game, resume = true, taskId = slot.taskId)) endRunningGame()
    }

    /**
     * The in-game quick panel's Switch to: the panel has already taken the player to Lumen (as its Home does), so the game
     * left behind is frozen only once it is behind Lumen; then the normal launch parks it and brings [gameId] back.
     */
    private suspend fun switchFromPanel(gameId: String) {
        val slot = suspendedGames.firstOrNull { it.gameId == gameId } ?: return
        withTimeoutOrNull(PANEL_SWITCH_FRONT_WAIT_MILLIS) { snapshotFlow { shell.lumenInFront }.first { it } }
        switchToSuspended(slot)
    }

    /** The switcher's A on a suspended game: route through the normal launch, which parks the paused game and resumes this one. */
    fun switchToSuspended(slot: SuspendedSlot) {
        val game = deps.library.game(slot.gameId)
        if (game == null) {
            suspendedGames = suspendedGames.filterNot { it.gameId == slot.gameId }
            deps.scope.launch { deps.gamePause.releaseSlot(slot.packageName) }
            return
        }
        launch(game, askSource = false)
    }

    /** Stops keeping a suspended game frozen (the switcher's X / Close): unfreezes it, drops the slot, ends its session. */
    fun closeSuspended(slot: SuspendedSlot, then: (() -> Unit)? = null) {
        suspendedGames = suspendedGames.filterNot { it.gameId == slot.gameId }
        deps.scope.launch {
            deps.gamePause.releaseSlot(slot.packageName)
            val entry = deps.library.game(slot.gameId)
            if (entry != null) closeGame(entry, slot.packageName, then)
            deps.sessionTracker.onGameEnded(slot.gameId, deps.processes.now())
        }
    }

    /** Selene's Close game: the closing screen over the home while the game's process is ended. */
    fun closeRunningGame(then: (() -> Unit)? = null) {
        val id = runningGameId ?: return
        val entry = deps.library.game(id)
        val pkg = runningPackage
        if (entry == null || pkg == null) return
        sounds.play(UiSound.CONFIRM)
        trailers.setResumed(false)
        // a frozen game can't be closed: it is unfrozen (and no longer watched) first
        deps.scope.launch {
            // already gone (it quit while Lumen was in front): nothing to close
            if (privilegedLook(pkg) == false) {
                if (runningGameId == id) endRunningGame()
                trailers.setResumed(shell.lumenInFront)
                return@launch
            }
            deps.gamePause.end()
            closeGame(entry, pkg, then)
        }
    }

        /** The game is open: in front/paused ([runningGameId]) or kept suspended in the background ([suspendedGames]). */
    fun isRunning(game: GameEntry): Boolean = game.id == runningGameId || suspendedGames.any { it.gameId == game.id }

    /** Close game on [game]'s tile: a suspended background game is closed as a slot, otherwise the running game. */
    fun closeGame(game: GameEntry, then: (() -> Unit)? = null) {
        val slot = suspendedGames.firstOrNull { it.gameId == game.id }
        if (slot != null && game.id != runningGameId) closeSuspended(slot, then) else closeRunningGame(then)
    }

    private fun closeGame(entry: GameEntry, pkg: String, then: (() -> Unit)? = null) {
        val view = GameView(entry, deps.metadata.all.value[entry.id])
        val closed = { ok: Boolean ->
            if (ok) {
                if (runningGameId == entry.id) endRunningGame()
                then?.invoke()
            } else {
                shell.showNotice(entry.title, "Close it from Recents", art = view.tileArt)
            }
            trailers.setResumed(shell.lumenInFront)
        }
        if (deps.closer.canClose()) {
            deps.closer.close(view, pkg, closed)
            return
        }
        closingGame = view
        deps.scope.launch {
            delay(CLOSING_MIN_MILLIS)
            deps.processes.close(pkg)
            delay(CLOSING_SETTLE_MILLIS)
            val stillOpen = deps.processes.isRunning(pkg, runningSince) == true
            closingGame = null
            closed(!stillOpen)
        }
    }

    /**
     * Another game open in the same hosted runner as [game] (GameNative, and Eden, run one game at a time): the game in front or a
     * suspended one. Starting [game] would either bring that other game back (its live task) or hang the runner on a second
     * launch, so the player is asked to close it first.
     */
    private fun otherGameInHostedRunner(game: GameEntry): GameEntry? {
        val oneAtATime = GameExit.isHosted(game.source, game.packageName) ||
            dev.odinportal.lumen.core.library.Emulation.needsFreshProcess(game.packageName)
        if (!oneAtATime) return null
        val open = listOfNotNull(runningGameId) + suspendedGames.map { it.gameId }
        return open.asSequence()
            .filter { it != game.id }
            .mapNotNull { deps.library.game(it) }
            .firstOrNull { it.packageName == game.packageName }
    }

    /**
     * An emulator still open from before Lumen lost track of it (Lumen restarted, say) ignores a fresh launch, so Play did
     * nothing until the player closed it from Recents (user, 2026-12-10). The last game played in it comes back as it was
     * left; another game asks to close the open one first. Without a privileged look it plays as before.
     */
    private fun playOverOpenEmulator(game: GameEntry, resumeIntent: Boolean) {
        deps.scope.launch {
            val open = withTimeoutOrNull(PRIVILEGED_LOOK_MILLIS) { deps.processes.runState(game.packageName) }
            if (open == null || !open.hasTask || !open.hasAppProcess) return@launch playFromLibrary(game, resumeIntent)
            val last = deps.library.games.value
                .filter { it.packageName == game.packageName && it.lastPlayedAtMillis != null }
                .maxByOrNull { it.lastPlayedAtMillis ?: 0L }
            if (last == null || last.id == game.id) {
                playFromLibrary(game, resumeIntent = true)
                return@launch
            }
            shell.openDialog(
                ShellDialog(
                    icon = LumenIcon.CLOSE,
                    title = "Close ${last.title}?",
                    body = "It may still be open in the same emulator. Unsaved progress is lost.",
                    yesLabel = "Close and play",
                    noLabel = "Cancel",
                    warning = true,
                    widthSu = ShellDialog.WIDTH,
                    onYes = { closeGame(last, last.packageName) { playFromLibrary(game, resumeIntent) } },
                    onNo = { sounds.play(UiSound.BACK) },
                ),
            )
        }
    }

    private fun askToCloseForRunner(
        open: GameEntry,
        game: GameEntry,
        closeAndPlay: () -> Unit = { closeGame(open) { launch(game, askSource = false) } },
    ) {
        shell.openDialog(
            ShellDialog(
                icon = LumenIcon.CLOSE,
                title = "Close ${open.title}?",
                body = "${if (GameExit.isHosted(game.source, game.packageName)) "GameNative" else dev.odinportal.lumen.core.library.Emulation.emulatorName(game.packageName)} runs one game at a time. Unsaved progress in ${open.title} is lost.",
                yesLabel = "Close and play",
                noLabel = "Cancel",
                warning = true,
                widthSu = ShellDialog.WIDTH,
                onYes = { closeAndPlay() },
                onNo = { sounds.play(UiSound.BACK) },
            ),
        )
    }

    /** [resume] brings the running game's task forward as it was left instead of starting it (no reload, no cover). */
    private fun startGame(game: GameEntry, resume: Boolean = false, taskId: Int? = null, quiet: Boolean = false): Boolean =
        when (
            val result = when {
                resume && quiet -> deps.launcher.resume(game, taskId, quiet = true)
                resume && taskId != null -> deps.launcher.resumeTask(game, taskId)
                resume -> deps.launcher.resume(game)
                else -> deps.launcher.launch(game)
            }
        ) {
            LaunchResult.Started -> {
                if (runningGameId != game.id) {
                    runningSince = deps.processes.now()
                    runningPackage = game.packageName
                    runningHosted = GameExit.isHosted(game.source, game.packageName)
                    seenPlaying = false
                    lastRunState = null
                    hostedIdleSince = null
                }
                runningGameId = game.id
                awayInGame = true
                broughtBack = false
                backBeforeShownAt = null
                deps.gamePause.watch(game.packageName, game.source, game.title)
                launchedSinceResume = true
                shell.onGameStarted()
                trailers.setResumed(false)
                deps.metadata.setPaused(true, "A game is running")
                true
            }
            is LaunchResult.Failed -> {
                trailers.setResumed(true)
                shell.holdMusicForLaunch = false
                showLaunchFailure(game, result)
                false
            }
        }

    /** "Couldn't start": with a way out when there is one (Play with, or the missing app's store page), else a notice. */
    private fun showLaunchFailure(game: GameEntry, result: LaunchResult.Failed) {
        val recovery = LaunchRecovery.of(
            game,
            result.romUnreadable,
            installedEmulators = { system, file -> deps.libraryActions.installedEmulators(system, file) },
            hasApp = deps.systemActions::hasApp,
        )
        if (recovery == null || shell.dialog != null) {
            shell.showNotice(game.title, "Couldn't start", art = shell.tileArtOf(game))
            return
        }
        shell.openDialog(
            ShellDialog(
                icon = if (recovery == LaunchRecovery.PlayWith) LumenIcon.EMULATION else LumenIcon.INSTALL,
                title = "Couldn't start ${game.title}",
                body = result.reason,
                yesLabel = when (recovery) {
                    LaunchRecovery.PlayWith -> "Play with…"
                    is LaunchRecovery.GetApp -> "Get ${recovery.name}"
                },
                noLabel = "Close",
                warning = false,
                widthSu = ShellDialog.WIDTH,
                startOnYes = true,
                unasked = true,
                onYes = {
                    when (recovery) {
                        LaunchRecovery.PlayWith -> shell.navigate(Destination.GameOptions(game.id, playWith = true))
                        // LumenDo installs its own ones itself, and some have no store page
                        is LaunchRecovery.GetApp -> if (deps.emulatorInstalls != null && Emulation.isRecommended(recovery.packageName)) {
                            shell.navigate(Destination.Emulators)
                        } else if (!deps.systemActions.openUrl(recovery.storeUrl)) {
                            shell.showNotice("Store", "Not available")
                        }
                    }
                },
                onNo = { sounds.play(UiSound.BACK) },
            ),
        )
    }

    /** The game Lumen started is over (closed, or found gone): not Now playing, unfrozen, its session ended. */
    private fun endRunningGame() {
        val gone = forgetRunningGame(quickExitNotice = false) ?: return
        deps.scope.launch {
            val ended = deps.sessionTracker.onGameEnded(gone.id, deps.processes.now())
            shell.showSessionEnded(listOfNotNull(ended))
        }
    }

    /**
     * A game Lumen stopped showing as Now playing; [quickExit] when it ended before it really started (launched at
     * [launchedAt]).
     */
    private class GoneGame(val id: String, val quickExit: Boolean, val launchedAt: Long = 0L)

    private fun forgetRunningGame(quickExitNotice: Boolean): GoneGame? {
        val id = runningGameId ?: return null
        val now = deps.processes.now()
        val beforeShown = backBeforeShownAt?.let { now - it in 0..BEFORE_SHOWN_CONFIRM_MILLIS } == true
        val quick = quickExitNotice && GameExit.endedBeforeStart(now - runningSince, beforeShown)
        backBeforeShownAt = null
        runningGameId = null
        runningPackage = null
        awayInGame = false
        // a PC game: the host closes its app too, so the PC isn't left streaming
        deps.library.game(id)?.takeIf { it.source == GameSource.MOONLIGHT }?.let { game ->
            val app = game.launchExtras[dev.odinportal.lumen.core.library.Integrations.MOONLIGHT_EXTRA_APP_NAME]?.takeIf { it.isNotBlank() } ?: game.title
            deps.pcHosts.closeApp(app)
        }
        windowLook?.cancel()
        deps.scope.launch { deps.gamePause.end() }
        return GoneGame(id, quick, runningSince)
    }

    /**
     * Back in Lumen: the game launched last is still Now playing only if it is still open ([GameExit.stillOpen]): what a
     * privileged backend sees, else whether it closed itself ([selfExit]), else what Android says
     * ([GameProcesses.isRunning]). A game paused by double-Home is known to be open unless something says it closed.
     * Returns the game it found gone, now forgotten.
     */
    private suspend fun lookAtRunningGame(selfExit: Boolean = false): GoneGame? {
        val id = runningGameId ?: return null
        val pkg = runningPackage ?: return null
        val seen = privilegedLook(pkg)
        if (runningGameId != id) return null
        val evidence = if (seen == null) deps.processes.isRunning(pkg, runningSince) else null
        if (GameExit.stillOpen(seen, selfExit, evidence, deps.gamePause.paused.value)) return null
        // only Lumen's return said so: A brings its task back rather than starting it afresh
        if (seen == null && evidence != false && selfExit) inferredEnd = id
        val state = lastRunState?.takeIf { seen != null }
        Log.i(TAG, "$pkg ended: privileged=$seen state=$state selfExit=$selfExit evidence=$evidence after ${deps.processes.now() - runningSince} ms")
        // "Couldn't start" only when the app itself was seen to go, not when Lumen just can't tell or the runner stays
        return forgetRunningGame(quickExitNotice = GameExit.failedToStart(state, evidence))
    }

    /**
     * What a privileged backend sees of the running game ([GameExit.privileged]); null when none can look in time. A
     * look that sees the game's own processes remembers it (a hosted game is then past its runner's library).
     */
    private suspend fun privilegedLook(pkg: String): Boolean? {
        val state = withTimeoutOrNull(PRIVILEGED_LOOK_MILLIS) { deps.processes.runState(pkg) } ?: return null
        if (pkg != runningPackage) return null
        lastRunState = state
        val open = GameExit.privileged(state, runningHosted, seenPlaying)
        if (open && (!runningHosted || state.hasChildProcess)) seenPlaying = true
        // GameNative's processes can all be gone for a moment between its steps (setup, then the game): back on its
        // library counts once it has lasted
        if (runningHosted && !open && state.hasTask) {
            val now = deps.processes.now()
            val since = hostedIdleSince ?: now.also { hostedIdleSince = it }
            return if (now - since >= HOSTED_IDLE_CONFIRM_MILLIS) false else null
        }
        hostedIdleSince = null
        return open
    }

    /** A privileged look only: the game is forgotten when a backend sees it ended, never on a guess. */
    private suspend fun lookAgain(): GoneGame? {
        val id = runningGameId ?: return null
        val pkg = runningPackage ?: return null
        val seen = privilegedLook(pkg)
        if (runningGameId != id || seen != false) return null
        Log.i(TAG, "$pkg ended: privileged look $lastRunState after ${deps.processes.now() - runningSince} ms")
        return forgetRunningGame(quickExitNotice = GameExit.failedToStart(lastRunState, null))
    }

    /** Lumen's earlier run left an open session: see [restore]. */
    private suspend fun restoreRunningGame() {
        val open = deps.sessionTracker.openSession() ?: return
        if (runningGameId != null) return
        val source = GameSource.entries.firstOrNull { it.name == open.source } ?: return
        if (deps.processes.isRunning(open.packageName, open.startedAt) != true) return
        runningGameId = open.gameId
        runningPackage = open.packageName
        runningSince = open.startedAt
        runningHosted = GameExit.isHosted(source, open.packageName)
        seenPlaying = false
        lastRunState = null
        hostedIdleSince = null
        deps.gamePause.watch(open.packageName, source, deps.library.game(open.gameId)?.title)
    }

    /**
     * Another app brought Lumen forward with an intent (Home with Lumen as the home app, Lumen's icon, the Guide fade):
     * Lumen's next return is the player's doing, not the game closing.
     */
    fun onLumenIntent() {
        if (!shell.lumenInFront) broughtBack = true
    }

    /**
     * A window of the running game changed while it is in front. For a hosted game (GameNative) that may be its library
     * coming back after the game ended: looked at once things settle, at most once per [WINDOW_LOOK_MILLIS].
     */
    private fun onGameWindowChanged() {
        if (!runningHosted || !seenPlaying || runningGameId == null || windowLook?.isActive == true) return
        windowLook = deps.scope.launch {
            delay(WINDOW_LOOK_MILLIS)
            var gone = lookAgain()
            if (gone == null && hostedIdleSince != null) {
                // the runner looked back on its library: once more when that would count
                delay(HOSTED_IDLE_CONFIRM_MILLIS)
                gone = lookAgain()
            }
            if (gone == null) return@launch
            reportEnded(listOfNotNull(deps.sessionTracker.onGameEnded(gone.id, deps.processes.now())), gone)
        }
    }

    /**
     * While Lumen is in front with a game marked running: looked at again a moment after Lumen came back (with Android's
     * evidence: its last event can come late), then every [RUNNING_LOOK_EVERY_MILLIS] by the privileged backend alone.
     * Stops when Lumen leaves the front or no game is running.
     */
    private fun watchRunningGame() {
        runningWatch?.cancel()
        if (runningGameId == null || !shell.lumenInFront) return
        runningWatch = deps.scope.launch {
            var first = true
            while (shell.lumenInFront) {
                val id = runningGameId ?: return@launch
                delay(if (first) RUNNING_RECHECK_MILLIS else RUNNING_LOOK_EVERY_MILLIS)
                if (runningGameId != id || !shell.lumenInFront) continue
                val gone = if (first) lookAtRunningGame() else lookAgain()
                first = false
                if (gone != null) reportEnded(listOfNotNull(deps.sessionTracker.onGameEnded(gone.id, deps.processes.now())), gone)
            }
        }
    }

    /**
     * A game that ended before it really started gets one plain notice instead of the session card, and the try isn't
     * counted as play.
     */
    private fun reportEnded(ended: List<EndedSession>, gone: GoneGame?) {
        if (!shell.lumenInFront) {
            // ended while the player is elsewhere (GameNative's library): the card waits for Lumen
            endedWhileAway = endedWhileAway + ended
            return
        }
        val failed = gone?.takeIf { it.quickExit }?.let { deps.library.game(it.id) }
        if (failed != null && gone != null) {
            deps.scope.launch {
                // LumenDo: why, for an emulator (a crash, no memory, a file that is no game)
                val exit = if (failed.source == GameSource.EMULATION) {
                    withTimeoutOrNull(LEFTOVER_MILLIS) { deps.processes.lastExit(failed.packageName) }
                } else {
                    null
                }
                val cleared = repairShaderCache(failed, exit, gone.launchedAt)
                Log.i(TAG, "${failed.packageName} closed early: launched ${gone.launchedAt}, last exit $exit, shader cache cleared $cleared")
                shell.showNotice(
                    failed.title, GameExit.closedEarlyHint(failed.source, failed.packageName, exit, gone.launchedAt, cleared),
                    art = shell.tileArtOf(failed),
                )
            }
            deps.scope.launch { deps.sessionTracker.onLaunchFailed(failed.id, gone.launchedAt - LAUNCH_CLOCK_SLACK_MILLIS) }
            return
        }
        shell.showSessionEnded(ended)
        // LumenDo: shaders can take a while to load, so a crash there may come after it counted as started
        val game = gone?.let { deps.library.game(it.id) } ?: return
        if (!Emulation.needsFreshProcess(game.packageName)) return
        deps.scope.launch {
            val exit = withTimeoutOrNull(LEFTOVER_MILLIS) { deps.processes.lastExit(game.packageName) }
            if (repairShaderCache(game, exit, gone.launchedAt)) {
                shell.showNotice(game.title, GameExit.shaderCacheCleared(game.packageName), art = shell.tileArtOf(game))
            }
        }
    }

    /** LumenDo: Eden's shader cache of [game] deleted if it crashed loading it ([exit]); true when it was. */
    private suspend fun repairShaderCache(game: GameEntry, exit: AppExit?, launchedAt: Long): Boolean {
        if (exit?.crashed != true || exit.atMillis - launchedAt !in 0..SHADER_LOAD_MILLIS) return false
        if (!Emulation.needsFreshProcess(game.packageName)) return false
        return withTimeoutOrNull(LEFTOVER_MILLIS) { deps.processes.repairShaderCache(game.packageName, launchedAt) } == true
    }

    /** Lumen is in front again: the launch is over. Returns whether the loading screen was still up (the player saw nothing of the game). */
    fun onFront(): Boolean {
        launchedSinceResume = false
        launchingGame = null
        val coverUp = deps.launchCover.covering()
        deps.launchCover.dismissNow()
        return coverUp
    }

    /** Lumen is in front again ([coverUp]: see [onFront]): is the game launched last still open? */
    fun lookOnReturn(coverUp: Boolean) {
        val resumedAt = deps.processes.now()
        // decided now: the flags describe this return only
        val selfExit = runningGameId != null &&
            GameExit.selfExit(deps.gamePause.paused.value, awayInGame, broughtBack, deps.frontSignals.departure())
        backBeforeShownAt = if (selfExit && coverUp) resumedAt else null
        awayInGame = false
        broughtBack = false
        deps.scope.launch {
            restore.join()
            val gone = lookAtRunningGame(selfExit)
            val ended = endedWhileAway + deps.sessionTracker.onLumenResumed(resumedAt, runningGameId)
            endedWhileAway = emptyList()
            reportEnded(ended, gone)
            watchRunningGame()
        }
    }

    /** Lumen left the front: nothing to look at until it is back. */
    fun stopWatching() {
        runningWatch?.cancel()
    }

    /** Lumen is out of sight: after a launch without the loading screen the game is in front now (Selene's GameReady). */
    fun chimeWhenOutOfSight() {
        if (!launchedSinceResume) return
        launchedSinceResume = false
        if (chimeWhenStopped) sounds.play(UiSound.GAME_READY)
    }
}

/** Games kept suspended in the background at once (Xbox-style Quick Resume); the oldest beyond this is released. */
const val MAX_SUSPENDED = 2

/** Selene's closing screen: up at least this long, then it fades once the game is gone. */
private const val CLOSING_MIN_MILLIS = 900L

private const val CLOSING_SETTLE_MILLIS = 650L

/** The game's last activity event can land a moment after Lumen is back: looked at again after this. */
private const val RUNNING_RECHECK_MILLIS = 1_500L

/** While Lumen is in front with a game marked running, a privileged backend looks at it this often. */
private const val RUNNING_LOOK_EVERY_MILLIS = 5_000L

/** LumenDo: how long a start waits for the server's saves before the game starts anyway. */
private const val SAVE_FETCH_MILLIS = 15_000L
/** Without the loading screen nobody says when the game is up. */
private const val SAVES_NEWS_MILLIS = 2_000L

/** How long Switch to waits for Lumen to come forward before it goes ahead anyway. */
private const val PANEL_SWITCH_FRONT_WAIT_MILLIS = 3_000L

/** A hosted game's window changed: looked at once the runner has settled. */
private const val WINDOW_LOOK_MILLIS = 1_500L

/** A hosted game's runner seen without the game's processes this long is back on its library. */
private const val HOSTED_IDLE_CONFIRM_MILLIS = 3_000L

private const val TAG = "LumenExit"

/**
 * Lumen back by itself over a launch the loading screen still hid: an end confirmed within this (GameNative's
 * task can outlive its finish by a moment, and the next look is 1.5 s on) is a launch that closed before it started.
 */
private const val BEFORE_SHOWN_CONFIRM_MILLIS = 10_000L

/** The launcher stamps a session a moment before Lumen notes the launch: a failed try's session starts this early. */
private const val LAUNCH_CLOCK_SLACK_MILLIS = 2_000L

/** A privileged look slower than this tells nothing (Shizuku still connecting, a busy system). */
internal const val PRIVILEGED_LOOK_MILLIS = 1_500L

/** LumenDo: an emulator's leftover process not ended by then: the game starts as it is. */
private const val LEFTOVER_MILLIS = 6_000L

/** LumenDo: a crash later than this after a launch isn't its shader cache loading. */
private const val SHADER_LOAD_MILLIS = 300_000L
