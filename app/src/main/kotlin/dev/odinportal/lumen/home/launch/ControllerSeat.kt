package dev.odinportal.lumen.home.launch

import android.content.SharedPreferences
import dev.odinportal.lumen.privileged.PrivilegedGateway
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.File

/** LumenDo: what the seat is doing, as its row says it. */
sealed interface SeatState {
    data object Idle : SeatState
    data class Seated(val controller: String) : SeatState

    /** Its buttons couldn't be placed: it stays a controller of its own. */
    data class Unknown(val controller: String) : SeatState
    data class Failed(val reason: String) : SeatState

    companion object {
        /** The seat's `state` file: a word, a tab and its detail. */
        fun parse(text: String?): SeatState {
            val parts = text?.trim('\n')?.split('\t', limit = 2) ?: return Idle
            val detail = parts.getOrElse(1) { "" }
            return when (parts[0]) {
                "seated" -> Seated(detail)
                "unknown" -> Unknown(detail)
                "error" -> Failed(detail)
                else -> Idle
            }
        }
    }
}

/**
 * LumenDo: while a game is open, an external controller plays as the built-in controls, so no emulator has to be set up
 * again (user, 2026-12-27). The work is a small root program (`:privileged`, seat.c) that runs while the folder's `on`
 * file is there and Lumen lives. Off until the player turns it on. Main thread.
 */
class ControllerSeat(
    private val prefs: SharedPreferences,
    private val scope: CoroutineScope,
    private val gateway: PrivilegedGateway,
    private val folder: File,
) {
    private val on = File(folder, "on")
    private val stateFile = File(folder, "state")
    private var gameOpen = false
    private var startFailed = false

    val enabled: Boolean get() = prefs.getBoolean(KEY, false)

    val state: SeatState
        get() = when {
            !enabled || !gameOpen -> SeatState.Idle
            startFailed -> SeatState.Failed("no root")
            else -> SeatState.parse(runCatching { stateFile.readText() }.getOrNull())
        }

    init {
        // left by a run of Lumen that was killed
        on.delete()
    }

    fun setEnabled(value: Boolean) {
        if (value == enabled) return
        prefs.edit().putBoolean(KEY, value).apply()
        update()
    }

    /** A game Lumen started is open (in front or paused), or no longer. */
    fun gameOpen(open: Boolean) {
        if (open == gameOpen) return
        gameOpen = open
        update()
    }

    private fun update() {
        startFailed = false
        if (!enabled || !gameOpen) {
            on.delete()
            return
        }
        val ready = runCatching {
            folder.mkdirs()
            stateFile.delete()
            on.createNewFile()
        }.isSuccess
        if (!ready) {
            startFailed = true
            return
        }
        scope.launch {
            val started = gateway.startControllerSeat()
            // still wanted by the time root answered
            if (enabled && gameOpen) startFailed = !started
        }
    }

    companion object {
        const val PREFS = "controller_seat"
        private const val KEY = "enabled"
    }
}
