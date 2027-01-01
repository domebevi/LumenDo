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
    /** Player 1 is the built-in controls and nobody else. */
    val builtInAlone: Boolean = false,
) {
    /** The controllers in the player's order: from Player 2 when Player 1 is the built-in controls alone. */
    val order: List<String>
        get() = (0 until PLAYERS).mapNotNull { players[ControllerOrder.playerAt(it, builtInAlone)] }

    /** [names] as the players, in that order. */
    fun arranged(names: List<String>, alone: Boolean = builtInAlone): SeatState = copy(
        players = names.mapIndexedNotNull { i, name -> ControllerOrder.playerAt(i, alone)?.let { it to name } }.toMap().toSortedMap(),
        builtInAlone = alone,
    )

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
    private val order = ControllerOrder(prefs)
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
            else -> expected?.takeIf { clock() < expectedUntil } ?: read().copy(abSwapped = order.swapped(playedIn), builtInAlone = order.builtInAlone)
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
        playedIn = packageName
        if (open != gameOpen) {
            gameOpen = open
            update()
        } else if (active) {
            // another app, or Settings changed something while the game waited
            if (choices() == told) return
            expected = null
            runCatching {
                val now = state
                val next = now.arranged(order.sorted(now.players.values.toList()))
                writeOrder()
                writeSwaps()
                if (next.players != now.players) writePlaces(next)
            }
        }
    }

    /** A and B of [player]'s controller change places, or go back, in this game's app only. Kept for the next time. */
    fun swapAb(player: Int) {
        val controller = state.players[player] ?: return
        order.setSwapped(controller, playedIn, controller !in order.swapped(playedIn))
        runCatching { writeSwaps() }
        expected = expected?.copy(abSwapped = order.swapped(playedIn))
    }

    /** The controllers play in the order of [names] (as [SeatState.order]), now and in the next games. */
    fun arrange(names: List<String>) = place(names, order.builtInAlone)

    /** Player 1 is the built-in controls alone, and every controller moves on by one; or it is shared with the first. */
    fun setBuiltInAlone(alone: Boolean) = place(state.order, alone)

    private fun place(names: List<String>, alone: Boolean) {
        val now = state
        if (!active || names.toSet() != now.players.values.toSet()) return
        order.arrange(names)
        order.builtInAlone = alone
        val next = now.arranged(names, alone)
        val asked = runCatching {
            writeOrder()
            writePlaces(next)
        }.isSuccess
        if (!asked) return
        expected = next
        expectedUntil = clock() + MOVE_MS
    }

    /** What the program was last told, and what the player wants now. */
    private var told: Any? = null
    private fun choices(): Any = Triple(order.lines, order.builtInAlone, order.swapped(playedIn))

    private fun writePlaces(seats: SeatState) =
        write(File(folder, "place"), (1..SeatState.PLAYERS).joinToString("\n") { seats.players[it].orEmpty() })

    private fun writeOrder() {
        told = choices()
        write(File(folder, "order"), order.lines)
        write(on, if (order.builtInAlone) "2" else "1")
    }

    private fun writeSwaps() {
        told = choices()
        write(File(folder, "swap"), order.swapped(playedIn).joinToString("\n"))
    }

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
            File(folder, "place").delete()
            writeSwaps()
            writeOrder()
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

        fun isOn(prefs: SharedPreferences): Boolean = prefs.getBoolean(KEY, false)

        /** The program looks for a move four times a second. */
        private const val MOVE_MS = 700L
    }
}

/** LumenDo: Settings' side of [ControllerSeat]: its switch, and the controllers' [order]; the games opened from then on follow. */
class ControllerPlayers(
    private val prefs: SharedPreferences,
    /** The external controllers connected now, by name. */
    val connected: () -> List<String> = ExternalControllers::names,
) {
    val order = ControllerOrder(prefs)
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
