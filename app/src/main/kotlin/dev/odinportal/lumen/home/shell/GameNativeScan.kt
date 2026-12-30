package dev.odinportal.lumen.home.shell

import androidx.compose.runtime.Stable
import dev.odinportal.lumen.core.library.Integrations
import dev.odinportal.lumen.home.sound.UiSound
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Reading GameNative's own library through Lumen's service, to know which of its games are installed. */
@Stable
class GameNativeScan(private val shell: ShellController) {
    private val deps get() = shell.deps

    private var check: Job? = null

    private var scanning = false

    /**
     * Once Lumen can (GameNative installed, its service on), GameNative's library is read once, a moment after
     * Lumen comes to the front with nothing else going on: never with a game open (Lumen's or one GameNative runs on its
     * own), a dialog up or a launch on the way. It gives up quietly; the other signals still work.
     */
    fun scanWhenDue() {
        if (check?.isActive == true || scanning) return
        check = deps.scope.launch {
            delay(GAMENATIVE_SCAN_DELAY_MILLIS)
            if (!quiet() || !deps.gameNativeDetection.autoScanDue()) return@launch
            if (busy()) return@launch
            if (!quiet()) return@launch
            // set before: a scan that ends at once calls back before scan() returns
            scanning = true
            if (!deps.gameNativeDetection.scan { scanning = false }) scanning = false
        }
    }

    private fun quiet(): Boolean =
        shell.lumenInFront && shell.runningGameId == null && shell.dialog == null && shell.launchingGame == null && !deps.launchCover.covering() &&
            !deps.gamePause.paused.value

    /** GameNative runs a game of its own (its Wine processes), as far as a privileged look can tell. */
    private suspend fun busy(): Boolean {
        val pkg = dev.odinportal.lumen.core.library.Integrations.GAMENATIVE_PACKAGE
        val state = withTimeoutOrNull(PRIVILEGED_LOOK_MILLIS) { deps.processes.runState(pkg) } ?: return false
        return state.hasChildProcess
    }

    /** Settings > Game sources > GameNative: reads its library again now. */
    fun rescan() {
        shell.sounds.play(UiSound.CONFIRM)
        if (scanning) return
        if (!deps.gameNativeDetection.canScan()) {
            shell.showNotice("GameNative", "Needs accessibility service")
            return
        }
        deps.scope.launch {
            if (shell.runningGameId != null || busy()) {
                shell.showNotice("GameNative", "Close the game first")
                return@launch
            }
            scanning = true
            val started = deps.gameNativeDetection.scan { found ->
                scanning = false
                if (found == null) {
                    shell.showNotice("GameNative", "Library didn't open")
                } else {
                    shell.showNotice("GameNative", if (found == 1) "1 game installed" else "$found games installed", NoticeKind.DONE)
                }
            }
            if (!started) {
                scanning = false
                shell.showNotice("GameNative", "Didn't open")
            }
        }
    }
}

/** Lumen settles in front this long before GameNative's list is read for the first time. */
private const val GAMENATIVE_SCAN_DELAY_MILLIS = 2_500L
