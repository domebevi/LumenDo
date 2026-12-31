package dev.odinportal.lumen.home.shell

import androidx.compose.runtime.Stable
import dev.odinportal.lumen.home.sound.UiSound
import dev.odinportal.lumen.home.ui.LumenIcon
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first

/** Keeps Lumen's accessibility service on (the loading screen, double-Home, the Guide button, Close game). */
@Stable
class LoadingScreenService(private val shell: ShellController) {
    private val deps get() = shell.deps

    /** The loading-screen service being turned on (D-4); a launch waits for it. */
    private var serviceRestore: Job? = null

    /** Lumen has drawn its first frame (the privileged backend is started then): until then nothing is tried. */
    private var firstFrameDrawn = false

    /**
     * Each chance Lumen gets to turn the service on itself: a resume, the first frame, Shizuku connecting. [keepServiceOn]
     * tries once per chance, so a backend that can't write it isn't asked in a loop.
     */
    private var serviceChance = 0

    private var serviceTriedAt = -1

    /** Whether this start already asked the player to allow Lumen in Shizuku. */
    private var shizukuAskedThisRun = false

    private val serviceChecksFlow = MutableStateFlow(0)

    /** Bumped whenever Lumen has turned the service on itself: the setup check and Settings read it again. */
    val checks: StateFlow<Int> = serviceChecksFlow

    /** Lumen's first frame is drawn and the privileged backend started: the loading-screen service may be turned on. */
    fun onFirstFrame() {
        if (firstFrameDrawn) return
        firstFrameDrawn = true
        serviceChance++
        keepServiceOn()
        freeStuckService()
    }

    /** The service is being turned on: a launch waits for it. */
    val restoring: Boolean get() = serviceRestore?.isActive == true

    /** Another chance to turn the service on (Lumen in front again, Shizuku connecting), once the first frame is drawn. */
    fun anotherChance() {
        serviceChance++
        if (firstFrameDrawn) {
            keepServiceOn()
            freeStuckService()
        }
    }

    /** LumenDo: looking whether the service is stuck, and starting it again. */
    private var rescue: Job? = null
    private var rescues = 0

    /**
     * LumenDo: the service listed as on but not running (Android leaves it so after Lumen crashed) opened no menu in any
     * game and said nothing (user, 2026-12-31). It is switched off and on again; when that can't be, the player is told how.
     */
    private fun freeStuckService() {
        if (rescue?.isActive == true || rescues >= MAX_RESCUES || !deps.preferences.loadingScreen.value) return
        rescue = deps.scope.launch {
            val cover = deps.launchCover
            if (restoring || !cover.serviceStuck()) return@launch
            rescues++
            if (cover.restartService()) {
                serviceChecksFlow.value++
            } else if (rescues == MAX_RESCUES) {
                shell.showNotice("In-game menu isn't running", "Turn LumenDo off and on in Android's Accessibility settings")
            }
        }
    }

    /**
     * D-4: Lumen keeps its accessibility service (the loading screen, double-Home, the Guide button, Close game) on by
     * itself through Shizuku whenever it finds it off: after a reinstall, a force-stop, or the player turning it off in
     * Android's settings. Not when the player turned the loading screen off in Lumen's Settings. Once per chance (see
     * [serviceChance]). Only when no backend could and the service was on before is the player asked, once per start
     * (D-3's question). True while it is handled: [thenLaunch] (a launch waiting on it) runs once it is settled.
     */
    fun keepServiceOn(thenLaunch: (() -> Unit)? = null): Boolean {
        val cover = deps.launchCover
        if (shell.dialog != null || serviceRestore?.isActive == true) return false
        if (!deps.preferences.loadingScreen.value || cover.isTurnedOn()) return false
        val tryItself = cover.mayTurnOnItself() && serviceTriedAt != serviceChance
        val mayAsk = cover.serviceLost()
        if (!tryItself && !mayAsk) return false
        if (tryItself) serviceTriedAt = serviceChance
        if (mayAsk) cover.serviceLostAsked()
        serviceRestore = deps.scope.launch {
            val result = if (tryItself) cover.turnOn() else ServiceTurnOn.NO_BACKEND
            serviceRestore = null
            if (result == ServiceTurnOn.ON) serviceChecksFlow.value++
            // Shizuku is there but Lumen isn't allowed: asked once per start even when Lumen never saw the service on
            // (a reinstall forgets that), or it would stay off without a word
            val askShizuku = result == ServiceTurnOn.NEEDS_SHIZUKU_PERMISSION && !shizukuAskedThisRun
            when {
                // on now, nothing to ask, or something else asked meanwhile: the launch isn't held up by a question
                result == ServiceTurnOn.ON || (!mayAsk && !askShizuku) || shell.dialog != null -> thenLaunch?.invoke()
                else -> {
                    if (askShizuku) shizukuAskedThisRun = true
                    askToTurnServiceBackOn(needsShizuku = result == ServiceTurnOn.NEEDS_SHIZUKU_PERMISSION, onNotNow = thenLaunch ?: {})
                }
            }
        }
        return true
    }

    /**
     * The setup check's and Settings' Turn on: the player wants the loading screen. Lumen turns the service on itself when
     * it can, asks Shizuku for permission when that is what's missing, and otherwise opens Android's accessibility settings.
     */
    fun turnOnLoadingScreen() {
        deps.preferences.setLoadingScreen(true)
        val cover = deps.launchCover
        if (cover.isTurnedOn()) return
        if (!cover.mayTurnOnItself()) {
            shell.openSystemScreen(cover::openWatchSettings)
            return
        }
        shell.sounds.play(UiSound.CONFIRM)
        deps.scope.launch {
            when (cover.turnOn()) {
                ServiceTurnOn.ON -> serviceChecksFlow.value++
                ServiceTurnOn.NEEDS_SHIZUKU_PERMISSION -> turnOnOnceShizukuAllows()
                ServiceTurnOn.NO_BACKEND -> if (!cover.openWatchSettings()) {
                    shell.showNotice("Android settings", "Not available")
                }
            }
        }
    }

    /** Shizuku asks the player to allow Lumen; once it does, Lumen turns the service on itself (looked at for a while). */
    private fun turnOnOnceShizukuAllows() {
        val cover = deps.launchCover
        cover.askShizukuPermission()
        deps.scope.launch {
            repeat(SHIZUKU_ALLOW_LOOKS) {
                delay(SHIZUKU_ALLOW_LOOK_MILLIS)
                if (!deps.preferences.loadingScreen.value) return@launch
                if (cover.isTurnedOn() || cover.turnOn() == ServiceTurnOn.ON) {
                    serviceChecksFlow.value++
                    return@launch
                }
            }
        }
    }

    /** D-3's question, when Lumen couldn't turn the service back on itself; with Shizuku there, it asks for its permission. */
    private fun askToTurnServiceBackOn(needsShizuku: Boolean, onNotNow: () -> Unit) {
        shell.openDialog(
            ShellDialog(
                icon = LumenIcon.ACCESSIBILITY,
                title = "LumenDo loading screen is off",
                body = if (needsShizuku) "Allow LumenDo in Shizuku and it turns on by itself. Double Home needs it too." else "Double Home needs it too.",
                yesLabel = if (needsShizuku) "Allow" else "Turn on",
                noLabel = "Not now",
                warning = false,
                widthSu = ShellDialog.WIDTH,
                scrimAlpha = ShellDialog.DEEP_SCRIM,
                startOnYes = true,
                unasked = true,
                onYes = {
                    if (needsShizuku) {
                        shell.sounds.play(UiSound.CONFIRM)
                        turnOnOnceShizukuAllows()
                        onNotNow()
                    } else {
                        shell.openSystemScreen(deps.launchCover::openWatchSettings)
                    }
                },
                onNo = {
                    shell.sounds.play(UiSound.BACK)
                    onNotNow()
                },
            ),
        )
    }
}

/** After asking Shizuku to allow Lumen, Lumen looks this often, this many times, to turn its service on. */
private const val SHIZUKU_ALLOW_LOOK_MILLIS = 1_500L

private const val SHIZUKU_ALLOW_LOOKS = 20

/** LumenDo: a service that won't start again is tried this often per start, then left to the player. */
private const val MAX_RESCUES = 2
