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
    fun theOrderIsKeptAndTheNextGameStartsTheSameWay() {
        val seat = seat()
        val place = File(files.root, "seat/place")
        seat.setEnabled(true)
        seat.gameOpen(true)
        assertEquals("1", on.readText())
        File(files.root, "seat/state").writeText("error\t\nplayer\t1\tPro Controller\nplayer\t2\tDualSense\n")
        assertEquals(listOf("Pro Controller", "DualSense"), seat.state.order)

        seat.arrange(listOf("DualSense", "Somebody else"))
        assertFalse("only the ones there are", place.exists())
        seat.arrange(listOf("DualSense", "Pro Controller"))
        assertEquals("DualSense\nPro Controller\n\n", place.readText())
        assertEquals("shown before the program has done it", listOf("DualSense", "Pro Controller"), seat.state.order)
        now += 1_000
        assertEquals("then what it says", listOf("Pro Controller", "DualSense"), seat.state.order)

        seat.gameOpen(false)
        seat.gameOpen(true)
        assertEquals("DualSense\nPro Controller", File(files.root, "seat/order").readText())
        assertFalse(place.exists())
    }

    @Test
    fun theBuiltInControlsCanKeepPlayerOne() {
        val seat = seat()
        seat.setEnabled(true)
        seat.gameOpen(true)
        File(files.root, "seat/state").writeText("error\t\nplayer\t1\tPro Controller\nplayer\t2\tDualSense\n")
        seat.setBuiltInAlone(true)
        assertEquals("2", on.readText())
        assertEquals("\nPro Controller\nDualSense\n", File(files.root, "seat/place").readText())
        assertEquals(mapOf(2 to "Pro Controller", 3 to "DualSense"), seat.state.players)
        assertEquals("the fourth shares it all the same", 1, ControllerOrder.playerAt(3, builtInAlone = true))
        assertEquals(null, ControllerOrder.playerAt(4, builtInAlone = false))
    }

    @Test
    fun whatSettingsChangesWhileTheGameWaitsIsFollowed() {
        val seat = seat()
        val order = ControllerOrder(prefs)
        seat.setEnabled(true)
        seat.gameOpen(true, "org.ppsspp.ppsspp")
        File(files.root, "seat/state").writeText("error\t\nplayer\t1\tPro Controller\nplayer\t2\tDualSense\n")
        order.arrange(listOf("DualSense", "Pro Controller"))
        order.setSwapped("DualSense", null, true)
        seat.gameOpen(true, "org.ppsspp.ppsspp")
        assertEquals("DualSense\nPro Controller\n\n", File(files.root, "seat/place").readText())
        assertEquals("DualSense", File(files.root, "seat/swap").readText())
    }

    @Test
    fun aSwapInEveryGameCanBeUndoneInOneEmulator() {
        val order = ControllerOrder(prefs)
        order.setSwapped("Pad", null, true)
        order.setSwapped("Pad", "org.ppsspp.ppsspp", false)
        assertEquals(setOf("Pad"), order.swapped("dev.eden.eden_emulator"))
        assertEquals(emptySet<String>(), order.swapped("org.ppsspp.ppsspp"))
        order.setSwapped("Pad", "org.ppsspp.ppsspp", true)
        assertEquals(setOf("Pad"), order.swapped("org.ppsspp.ppsspp"))
    }

    @Test
    fun controllersOfOneNameAreToldApartAndNewOnesComeLast() {
        val order = ControllerOrder(prefs)
        order.arrange(listOf("Pad (2)", "Pad"))
        assertEquals(listOf("Pad (2)", "Pad", "New"), order.sorted(listOf("New", "Pad", "Pad")))
        order.arrange(listOf("New"))
        assertEquals("the absent ones keep theirs", "New\nPad (2)\nPad", order.lines)
    }

    @Test
    fun theBuiltInControlsAreNoExternalController() {
        val own = ExternalControllers.Pad("Xbox Wireless Controller", 0x2020, 0x0112)
        val pro = ExternalControllers.Pad("Pro Controller", 0x2020, 0x0111)
        val seat = ExternalControllers.Pad("LumenDo Player 2", 0x2020, 0x0112)
        assertEquals(listOf("Pro Controller"), ExternalControllers.external(listOf(seat, pro, own)))
        assertEquals(emptyList<String>(), ExternalControllers.external(listOf(own)))
        val odin = ExternalControllers.Pad("Odin Controller", 0x2020, 0x0111)
        assertEquals("Odin mode", listOf("Pro Controller"), ExternalControllers.external(listOf(pro, odin)))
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

    /** With the seat already on the menu read it while it was still being made, and Lumen closed (user, 2026-12-31). */
    @Test
    fun theMenuOpensWithTheSeatAlreadyOn() {
        val lumen = object : QuickLumen {
            override fun controllerSeat() = true
            override fun controllerSeatState() = SeatState().arranged(listOf("Pro Controller"))
        }
        val actions = FakeQuickActions().apply { menu = GameMenu(emulator = true, first = true) }
        val state = QuickPanelState(FakeQuickControls(root = true), actions, "Wind Waker", lumen = lumen, clock = { now })
        assertEquals(QuickTab.GAME, state.tab)
        assertEquals("Pro Controller", rowLook(state, QuickItem.PLAYER_1).value)
        assertEquals(null, state.movingController)
    }

    /** The menu: each controller picked up with A and moved, its A and B under it. */
    @Test
    fun theGamePageShowsWhoPlaysAndMovesThem() {
        val lumen = object : QuickLumen {
            var on = false
            var now = SeatState().arranged(listOf("Pro Controller", "DualSense"))
            override fun controllerSeat() = on
            override fun setControllerSeat(on: Boolean) {
                this.on = on
            }
            override fun controllerSeatState() = now.takeIf { on }
            override fun arrangeControllers(names: List<String>) {
                now = now.arranged(names)
            }
            override fun setBuiltInAlone(on: Boolean) {
                now = now.arranged(now.order, on)
            }
            override fun swapAb(player: Int) {
                now = now.copy(abSwapped = now.abSwapped + now.players.getValue(player))
            }
        }
        val actions = FakeQuickActions().apply { menu = GameMenu(emulator = true, first = true) }
        val state = QuickPanelState(FakeQuickControls(root = true), actions, "Wind Waker", lumen = lumen, clock = { now })
        fun players() = state.rows.flatten().filter { it in PLAYER_ROWS }.map { rowLook(state, it).value }
        fun press(action: InputAction) = state.onAction(action, isRepeat = false)

        assertEquals(emptyList<String>(), players())
        state.tap(QuickItem.CONTROLLER_SEAT)
        assertEquals(listOf("Pro Controller", "DualSense"), players())
        assertEquals("2 external controllers connected.", rowLook(state, QuickItem.CONTROLLER_SEAT).why)

        state.tap(QuickItem.SWAP_AB_2)
        assertEquals(true, rowLook(state, QuickItem.SWAP_AB_2).switchOn)
        assertEquals("one controller's alone", false, rowLook(state, QuickItem.SWAP_AB_1).switchOn)

        state.tap(QuickItem.PLAYER_2)
        assertEquals(listOf("Pro Controller", "DualSense · Moving"), players())
        press(InputAction.UP)
        assertEquals(listOf("DualSense · Moving", "Pro Controller"), players())
        assertEquals(QuickItem.PLAYER_1, state.focused)
        press(InputAction.UP)
        press(InputAction.CONFIRM)
        assertEquals(listOf("DualSense", "Pro Controller"), players())
        assertEquals("its A and B go with it", true, rowLook(state, QuickItem.SWAP_AB_1).switchOn)
        press(InputAction.DOWN)
        assertEquals("put down, the focus moves alone", QuickItem.SWAP_AB_1, state.focused)

        press(InputAction.UP)
        press(InputAction.CONFIRM)
        press(InputAction.BACK)
        assertEquals("B puts it down and stays", null, state.movingController)
        assertEquals(emptyList<String>(), actions.calls)

        state.tap(QuickItem.BUILT_IN_ALONE)
        assertEquals(listOf("Built-in controls", "DualSense", "Pro Controller"), players())
        state.tap(QuickItem.PLAYER_1)
        assertEquals("they stay there", null, state.movingController)

        lumen.now = SeatState()
        state.refreshSeat()
        assertEquals("both gone: the built-in controls still play", listOf("Built-in controls"), players())
        assertEquals("No external controller connected.", rowLook(state, QuickItem.CONTROLLER_SEAT).why)
    }
}
