package dev.odinportal.lumen.home.launch

import android.content.SharedPreferences
import dev.odinportal.lumen.privileged.PrivilegedGateway
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.io.File

/** LumenDo: which external controller plays as which player (1 to [PLAYERS]), as the menu says it. */
data class SeatState(
    val players: Map<Int, String> = emptyMap(),
    /** Their buttons couldn't be placed: they stay controllers of their own. */
    val unsupported: List<String> = emptyList(),
    val error: String? = null,
    /** The controllers whose A and B are swapped in this emulator. */
    val abSwapped: Set<String> = emptySet(),
) {
    /** Two players change places; an empty place is one too. */
    fun swapped(from: Int, to: Int): SeatState {
        val moved = players.entries.associate { (player, name) ->
            when (player) {
                from -> to
                to -> from
                else -> player
            } to name
        }
        return copy(players = moved.toSortedMap())
    }

    companion object {
        const val PLAYERS = 4

        /** The program's `state` file: a line each, its words parted by tabs. */
        fun parse(text: String?): SeatState {
            val lines = text.orEmpty().lines().map { it.split('\t') }
            return SeatState(
                players = lines.filter { it[0] == "player" && it.size == 3 }
                    .mapNotNull { (_, player, name) -> player.toIntOrNull()?.takeIf { it in 1..PLAYERS }?.to(name) }
                    .toMap(),
                unsupported = lines.filter { it[0] == "unknown" && it.size == 2 }.map { it[1] },
                error = lines.firstOrNull { it[0] == "error" }?.getOrNull(1)?.takeIf { it.isNotEmpty() },
            )
        }
    }
}

/**
 * LumenDo: while a game is open, external controllers play as Players 1 to 4 in the order the player gives them, so no
 * emulator has to be set up again (user, 2026-12-27 and 2026-12-29). Player 1 is the built-in controls, which a controller
 * may share. The work is a small root program (`:privileged`, seat.c) that runs while the folder's `on` file is there and
 * Lumen lives. Off until the player turns it on. Main thread.
 */
class ControllerSeat(
    private val prefs: SharedPreferences,
    private val scope: CoroutineScope,
    private val gateway: PrivilegedGateway,
    private val folder: File,
    private val clock: () -> Long = android.os.SystemClock::uptimeMillis,
) {
    private val on = File(folder, "on")
    private val stateFile = File(folder, "state")
    private var gameOpen = false

    /** The app the open game runs in: A and B are swapped for a controller in it, and no other. */
    private var playedIn: String? = null
    private var startFailed = false

    /** What a move just asked for, shown until the program has done it. */
    private var expected: SeatState? = null
    private var expectedUntil = 0L

    val enabled: Boolean get() = prefs.getBoolean(KEY, false)

    val state: SeatState
        get() = when {
            !active -> SeatState()
            startFailed -> SeatState(error = "no root")
            else -> expected?.takeIf { clock() < expectedUntil } ?: read().copy(abSwapped = swaps())
        }

    /** The players are the seat's now: it is on and a game is open. */
    val active: Boolean get() = enabled && gameOpen

    private fun read() = SeatState.parse(runCatching { stateFile.readText() }.getOrNull())

    init {
        // left by a run of Lumen that was killed
        on.delete()
    }

    fun setEnabled(value: Boolean) {
        if (value == enabled) return
        prefs.edit().putBoolean(KEY, value).apply()
        update()
    }

    /** A game Lumen started is open (in front or paused) in the app [packageName], or no longer. */
    fun gameOpen(open: Boolean, packageName: String? = null) {
        val otherApp = open && packageName != playedIn
        playedIn = packageName
        if (open != gameOpen) {
            gameOpen = open
            update()
        } else if (otherApp && active) {
            expected = null
            runCatching { write(File(folder, "swap"), swaps().joinToString("\n")) }
        }
    }

    private fun swapsKey() = "$KEY_SWAPS$playedIn"

    private fun swaps(): Set<String> = prefs.getStringSet(swapsKey(), null).orEmpty().toSet()

    /**
     * A and B of [player]'s controller change places, or go back, in this game's app only: emulators disagree on which is
     * which (user, 2026-12-29: right in the others, swapped in PPSSPP). Kept for the next time.
     */
    fun swapAb(player: Int) {
        val controller = state.players[player] ?: return
        val now = swaps()
        val next = if (controller in now) now - controller else now + controller
        if (runCatching { write(File(folder, "swap"), next.joinToString("\n")) }.isFailure) return
        prefs.edit().putStringSet(swapsKey(), next).apply()
        expected = expected?.copy(abSwapped = next)
    }

    /** The controllers of two players change places (one of them may have none). */
    fun move(from: Int, to: Int) {
        val now = state
        if (from == to || from !in now.players || to !in 1..SeatState.PLAYERS) return
        val next = now.swapped(from, to)
        // the next game starts the same way: with the built-in controls to Player 1 alone, or shared
        prefs.edit().putBoolean(KEY_BUILT_IN_ALONE, 1 !in next.players).apply()
        val asked = runCatching {
            write(on, firstPlayer())
            write(File(folder, "move"), "$from $to")
        }.isSuccess
        if (!asked) return
        expected = next
        expectedUntil = clock() + MOVE_MS
    }

    private fun firstPlayer() = if (prefs.getBoolean(KEY_BUILT_IN_ALONE, false)) "2" else "1"

    /** Whole or not at all: the program may read it at any time. */
    private fun write(file: File, text: String) {
        val next = File(folder, "${file.name}.new")
        next.writeText(text)
        check(next.renameTo(file))
    }

    private fun update() {
        startFailed = false
        expected = null
        if (!enabled || !gameOpen) {
            on.delete()
            return
        }
        val ready = runCatching {
            folder.mkdirs()
            stateFile.delete()
            File(folder, "move").delete()
            write(File(folder, "swap"), swaps().joinToString("\n"))
            write(on, firstPlayer())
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
        internal const val KEY = "enabled"
        private const val KEY_BUILT_IN_ALONE = "built_in_alone"
        private const val KEY_SWAPS = "swap_ab:"

        /** The program looks for a move four times a second. */
        private const val MOVE_MS = 700L
    }
}

/** LumenDo: Settings' switch for [ControllerSeat]; the games opened from then on follow it. */
class ControllerPlayers(private val prefs: SharedPreferences) {
    private val state = MutableStateFlow(false)

    /** Read again each time Settings shows: the menu in a game has the same switch. */
    val enabled: StateFlow<Boolean> = state

    fun refresh() {
        state.value = prefs.getBoolean(ControllerSeat.KEY, false)
    }

    fun setEnabled(on: Boolean) {
        prefs.edit().putBoolean(ControllerSeat.KEY, on).apply()
        state.value = on
    }
}
