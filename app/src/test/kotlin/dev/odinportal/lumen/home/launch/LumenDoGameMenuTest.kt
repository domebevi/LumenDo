package dev.odinportal.lumen.home.launch

import android.view.KeyEvent
import dev.odinportal.lumen.home.input.InputAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** LumenDo: Back in an emulator opens the quick panel's Game page instead of the emulator's menu. */
class LumenDoGameMenuTest {
    private var now = 10_000L
    private val actions = FakeQuickActions()
    private val calls = mutableListOf<String>()

    private var emulator = true
    private var paused = false
    private var canShow = true
    private var stream = false
    private val panel = object : GameKeys.Panel {
        override fun onKey(keyCode: Int, action: Int, repeatCount: Int) = Unit
        override fun systemKeyPassed() = Unit
        override fun close(immediately: Boolean) = keys.panelClosed(this)
    }
    private val keys: GameKeys = GameKeys({ now }, object : GameKeys.Host {
        override fun hasGame() = true
        override fun isPaused() = paused
        override fun front() = GameKeys.Front.GAME
        override fun enterLumen() = Unit
        override fun requestResume() = Unit
        override fun sendSystemHome() = Unit
        override fun openPanel() = false
        override fun menuOnBack() = emulator
        override fun isStream() = stream
        override fun canOpenGameMenu() = canShow
        override fun openGameMenu() {
            calls += "menu"
            openPanel(panel)
        }
        override fun schedule(delayMillis: Long) = Unit
        override fun cancelSchedule() = Unit
    })

    private fun openPanel(open: GameKeys.Panel) = keys.panelOpened(open)

    private fun back(): Boolean {
        val down = keys.onKey(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_DOWN, 0)
        val up = keys.onKey(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_UP, 0)
        assertEquals("the game gets a whole press or none", down, up)
        return down
    }

    private companion object {
        const val START = KeyEvent.KEYCODE_BUTTON_START
        const val SELECT = KeyEvent.KEYCODE_BUTTON_SELECT
    }

    private fun page(menu: GameMenu?) = actions.let {
        it.menu = menu
        QuickPanelState(FakeQuickControls(), it, "Wind Waker", clock = { now })
    }

    private fun QuickPanelState.press(action: InputAction) = onAction(action, isRepeat = false)

    @Test
    fun backInAnEmulatorOpensTheMenuAndNeverReachesIt() {
        assertTrue(back())
        assertEquals(listOf("menu"), calls)
    }

    /** Eden goes back on an up alone: the panel is built only once the up is taken, so Android never gives up on it. */
    @Test
    fun theMenuWaitsForBackToBeLetGo() {
        assertTrue(keys.onKey(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_DOWN, 0))
        assertTrue("held", keys.onKey(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_DOWN, 1))
        assertTrue(calls.isEmpty())
        assertTrue(keys.onKey(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_UP, 0))
        assertEquals(listOf("menu"), calls)
    }

    @Test
    fun aPanelOpenedWhileBackIsHeldTakesItsUp() {
        assertTrue(keys.onKey(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_DOWN, 0))
        openPanel(panel)
        assertTrue(keys.onKey(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_UP, 0))
        // Back closes that panel on its down: its up opens no menu
        assertTrue(keys.onKey(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_DOWN, 0))
        panel.close()
        assertTrue(keys.onKey(KeyEvent.KEYCODE_BACK, KeyEvent.ACTION_UP, 0))
        assertTrue(calls.isEmpty())
    }

    private fun down(key: Int) = keys.onKey(key, KeyEvent.ACTION_DOWN, 0)
    private fun up(key: Int) = keys.onKey(key, KeyEvent.ACTION_UP, 0)

    /** Not every controller has a Back button (user, 2026-12-29). */
    @Test
    fun startAndSelectTogetherOpenTheMenuInEitherOrder() {
        for ((first, second) in listOf(START to SELECT, SELECT to START)) {
            assertFalse("alone it is the game's", down(first))
            assertTrue(down(second))
            assertTrue(up(second))
            assertFalse("the game gets the whole press it began", up(first))
            panel.close()
        }
        assertEquals(listOf("menu", "menu"), calls)
    }

    @Test
    fun startAndSelectStayTheGamesWithAnotherButtonOneByOneOrInAStream() {
        down(KeyEvent.KEYCODE_BUTTON_L1)
        down(START)
        assertFalse("a game's own reset", down(SELECT))
        listOf(SELECT, START, KeyEvent.KEYCODE_BUTTON_L1).forEach(::up)

        down(START)
        up(START)
        assertFalse(down(SELECT))
        up(SELECT)

        stream = true
        down(START)
        assertFalse(down(SELECT))
        assertTrue(calls.isEmpty())
    }

    @Test
    fun backIsTheGamesWhenItIsNoEmulatorOrThePanelCantShow() {
        emulator = false
        assertFalse(back())
        emulator = true
        paused = true
        assertFalse(back())
        paused = false
        canShow = false
        assertFalse(back())
        assertTrue(calls.isEmpty())
    }

    @Test
    fun theEmulatorsMenuGetsItsBackAndTheOneThatClosesIt() {
        keys.letBackThrough()
        assertFalse("the one Lumen sends", back())
        now += 5_000
        assertFalse("the player's, closing that menu", back())
        assertTrue(back())
        assertEquals(listOf("menu"), calls)
    }

    @Test
    fun anotherScreenOfTheEmulatorKeepsItsBack() {
        val play = "emu/.Play"
        assertTrue(EmulatorScreens.isPlaying("emu", null, play))
        assertTrue(EmulatorScreens.isPlaying("emu", play, play))
        assertFalse(EmulatorScreens.isPlaying("emu", play, "emu/.Settings"))
        assertTrue("the last game's emulator says nothing about this one", EmulatorScreens.isPlaying("emu", "old/.Play", play))
    }

    @Test
    fun openedByBackThePageIsReadyAndBReturnsToTheGame() {
        val state = page(GameMenu(emulator = true, first = true))
        assertEquals(QuickTab.GAME, state.tab)
        assertFalse(state.railFocused)
        assertEquals(QuickItem.RESUME_GAME, state.focused)
        assertEquals(
            listOf(QuickItem.RESUME_GAME, QuickItem.GO_TO_LUMEN, QuickItem.EMULATOR_MENU, QuickItem.CLOSE_GAME),
            state.rows.flatten(),
        )
        state.press(InputAction.BACK)
        assertEquals(listOf("close"), actions.calls)
    }

    @Test
    fun closeGameAsksForASecondA() {
        val state = page(GameMenu(emulator = true, first = true))
        repeat(3) { state.press(InputAction.DOWN) }
        state.press(InputAction.CONFIRM)
        assertTrue(actions.calls.isEmpty())
        assertEquals("Press A again to close", rowLook(state, QuickItem.CLOSE_GAME).label)
        state.press(InputAction.CONFIRM)
        assertEquals(listOf("close game"), actions.calls)
    }

    @Test
    fun homeHeldStillOpensQuickSettingsAndOverLumenThereIsNoGamePage() {
        val held = page(GameMenu(emulator = false))
        assertEquals(QuickTab.SETTINGS, held.tab)
        assertTrue(QuickTab.GAME in held.tabs)
        held.tapTab(QuickTab.GAME)
        assertFalse(QuickItem.EMULATOR_MENU in held.rows.flatten())
        assertFalse(QuickTab.GAME in page(null).tabs)
    }
}
