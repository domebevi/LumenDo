package dev.odinportal.lumen.home.launch

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.odinportal.lumen.home.input.InputAction
import dev.odinportal.lumen.privileged.DeviceSnapshot
import dev.odinportal.lumen.privileged.PrivilegedGateway
import dev.odinportal.lumen.privileged.PrivilegedState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** LumenDo: the seat runs only while the player wants it and a game is open. */
@RunWith(RobolectricTestRunner::class)
class LumenDoControllerSeatTest {
    @get:Rule
    val files = TemporaryFolder()

    private class Root(var answers: Boolean = true) : PrivilegedGateway {
        var starts = 0
        override val state = MutableStateFlow<PrivilegedState>(PrivilegedState.NotRunning)
        override fun start() = Unit
        override fun requestPermission() = Unit
        override suspend fun readSnapshot(): DeviceSnapshot? = null
        override fun stop() = Unit
        override suspend fun startControllerSeat(): Boolean {
            starts++
            return answers
        }
    }

    private val root = Root()
    private var now = 1_000L
    private val prefs = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("seat-test", Context.MODE_PRIVATE)
    private val on get() = File(files.root, "seat/on")

    private fun seat() = ControllerSeat(prefs, CoroutineScope(Dispatchers.Unconfined), root, File(files.root, "seat")) { now }

    @Test
    fun offUntilThePlayerTurnsItOnAndOnlyWithAGameOpen() {
        val seat = seat()
        seat.gameOpen(true)
        assertFalse(seat.enabled)
        assertEquals(0, root.starts)

        seat.setEnabled(true)
        assertTrue(on.exists())
        assertEquals(1, root.starts)
        seat.gameOpen(true)
        assertEquals("the same game starts it once", 1, root.starts)

        seat.gameOpen(false)
        assertFalse(on.exists())
        seat.gameOpen(true)
        assertTrue(on.exists())
        seat.setEnabled(false)
        assertFalse(on.exists())
    }

    @Test
    fun aKilledRunsFileIsClearedAndNoRootIsSaid() {
        on.parentFile!!.mkdirs()
        on.createNewFile()
        val seat = seat()
        assertFalse(on.exists())
        root.answers = false
        seat.setEnabled(true)
        seat.gameOpen(true)
        assertEquals("no root", seat.state.error)
    }

    @Test
    fun theProgramsWordsAreRead() {
        val state = SeatState.parse("error\t\nplayer\t1\tPro Controller\nplayer\t3\tXbox Wireless Controller\nunknown\tPad\n")
        assertEquals(mapOf(1 to "Pro Controller", 3 to "Xbox Wireless Controller"), state.players)
        assertEquals(listOf("Pad"), state.unsupported)
        assertEquals(null, state.error)
        assertEquals("Permission denied", SeatState.parse("error\tPermission denied\n").error)
        assertEquals(SeatState(), SeatState.parse(null))
        assertEquals(SeatState(), SeatState.parse("player\t9\tPad\nplayer\tx\n"))
    }

    @Test
    fun playersChangePlacesAndTheNextGameStartsTheSameWay() {
        val seat = seat()
        seat.setEnabled(true)
        seat.gameOpen(true)
        assertEquals("1", on.readText())
        File(files.root, "seat/state").writeText("error\t\nplayer\t1\tPro Controller\n")

        seat.move(2, 1)
        assertFalse("Player 2 has no controller to move", File(files.root, "seat/move").exists())
        seat.move(1, 2)
        assertEquals("1 2", File(files.root, "seat/move").readText())
        assertEquals("shown before the program has done it", mapOf(2 to "Pro Controller"), seat.state.players)
        now += 1_000
        assertEquals("then what it says", mapOf(1 to "Pro Controller"), seat.state.players)

        seat.gameOpen(false)
        seat.gameOpen(true)
        assertEquals("the built-in controls stay Player 1 alone", "2", on.readText())
        assertFalse(File(files.root, "seat/move").exists())
    }

    @Test
    fun aAndBAreSwappedForOneControllerInOneEmulator() {
        val seat = seat()
        val swap = File(files.root, "seat/swap")
        seat.setEnabled(true)
        seat.gameOpen(true, "org.ppsspp.ppsspp")
        File(files.root, "seat/state").writeText("error\t\nplayer\t1\tPro Controller\n")
        assertEquals("", swap.readText())

        seat.swapAb(1)
        assertEquals("Pro Controller", swap.readText())
        assertEquals(setOf("Pro Controller"), seat.state.abSwapped)

        seat.gameOpen(true, "dev.eden.eden_emulator")
        assertEquals("another emulator, straight from the first", "", swap.readText())
        assertEquals(emptySet<String>(), seat.state.abSwapped)
        seat.gameOpen(false)
        seat.gameOpen(true, "org.ppsspp.ppsspp")
        assertEquals("kept for the next time", "Pro Controller", swap.readText())
        File(files.root, "seat/state").writeText("error\t\nplayer\t1\tPro Controller\n")
        seat.swapAb(1)
        assertEquals("", swap.readText())
    }

    /** The menu: a row for each player there is, moved with Left and Right. */
    @Test
    fun theGamePageShowsWhoPlaysAndMovesThem() {
        val lumen = object : QuickLumen {
            var on = false
            var now = SeatState(players = mapOf(1 to "Pro Controller", 2 to "DualSense"))
            override fun controllerSeat() = on
            override fun setControllerSeat(on: Boolean) {
                this.on = on
            }
            override fun controllerSeatState() = now.takeIf { on }
            override fun moveController(from: Int, to: Int) {
                now = now.swapped(from, to)
            }
            override fun swapAb(player: Int) {
                now = now.copy(abSwapped = now.abSwapped + now.players.getValue(player))
            }
        }
        val actions = FakeQuickActions().apply { menu = GameMenu(emulator = true, first = true) }
        val state = QuickPanelState(FakeQuickControls(root = true), actions, "Wind Waker", lumen = lumen, clock = { now })
        fun players() = state.rows.flatten().filter { it in PLAYER_ROWS }.map { rowLook(state, it).value }

        assertEquals(emptyList<String>(), players())
        state.tap(QuickItem.CONTROLLER_SEAT)
        assertEquals(listOf("Pro Controller", "DualSense"), players())
        assertEquals("2 external controllers connected.", rowLook(state, QuickItem.CONTROLLER_SEAT).why)

        state.tap(QuickItem.PLAYER_2)
        assertEquals("A swaps its A and B", setOf("DualSense"), lumen.now.abSwapped)
        assertTrue(rowLook(state, QuickItem.PLAYER_2).why!!.startsWith("A and B swapped in this emulator."))
        assertFalse(rowLook(state, QuickItem.PLAYER_1).why!!.startsWith("A and B swapped"))
        state.onAction(InputAction.LEFT, isRepeat = false)
        assertEquals(listOf("DualSense", "Pro Controller"), players())
        assertEquals(QuickItem.PLAYER_1, state.focused)
        state.onAction(InputAction.RIGHT, isRepeat = false)
        state.onAction(InputAction.RIGHT, isRepeat = false)
        assertEquals("a free place", mapOf(1 to "Pro Controller", 3 to "DualSense"), lumen.now.players)
        assertEquals(QuickItem.PLAYER_3, state.focused)

        lumen.now = SeatState()
        state.refreshSeat()
        assertEquals("both gone: the built-in controls still play", listOf("Built-in controls"), players())
        assertEquals(QuickItem.CONTROLLER_SEAT, state.focused)
        assertEquals("No external controller connected.", rowLook(state, QuickItem.CONTROLLER_SEAT).why)
    }
}
