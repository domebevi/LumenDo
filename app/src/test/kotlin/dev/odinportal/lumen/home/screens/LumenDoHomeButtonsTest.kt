package dev.odinportal.lumen.home.screens

import android.app.Application
import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import dev.odinportal.lumen.home.fakes.FakeShell
import dev.odinportal.lumen.home.fakes.fakeGame
import dev.odinportal.lumen.home.input.InputAction
import dev.odinportal.lumen.home.input.InputRouter
import dev.odinportal.lumen.home.shell.Destination
import dev.odinportal.lumen.home.shell.HomeMode
import dev.odinportal.lumen.home.shell.LumenShell
import dev.odinportal.lumen.home.shell.ShellController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * LumenDo (user 2026-12-13): a game in "More like this" opens its own page; on the Shelf X opens the filters and R3 shows
 * or hides the games not installed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w832dp-h468dp-land-xhdpi")
class LumenDoHomeButtonsTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var scope: CoroutineScope
    private lateinit var router: InputRouter
    private lateinit var shell: FakeShell
    private lateinit var controller: ShellController

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        shell = FakeShell(games = (1..4).map { fakeGame(it) }, scope = scope)
        shell.preferences.setHomeMode(HomeMode.SHELF)
        controller = ShellController(shell.deps, startWithOnboarding = false)
        router = InputRouter(scope, swapConfirmBack = { shell.preferences.swapConfirmBack.value })
        router.sink = controller
        compose.setContent { LumenShell(controller, systemReducedMotion = false) }
        compose.waitForIdle()
    }

    @After
    fun tearDown() {
        router.reset()
        scope.cancel()
    }

    private fun press(code: Int) {
        compose.runOnUiThread {
            router.onKeyDown(code)
            router.onKeyUp(code)
        }
        compose.waitForIdle()
    }

    private fun strip(): Int = compose.onAllNodesWithTag(HOME_FILTER_STRIP_TAG).fetchSemanticsNodes().size

    @Test
    fun aGameInMoreLikeThisOpensItsOwnPage() {
        compose.runOnUiThread { controller.navigate(Destination.Details("g1")) }
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()

        compose.onNodeWithTag(DetailsKeys.more(0)).performSemanticsAction(SemanticsActions.OnClick)
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        assertEquals("the page of the game picked, not the home", Destination.Details("g2"), controller.navigator.current.destination)

        compose.runOnUiThread { controller.back() }
        compose.waitForIdle()
        assertEquals("B comes back to the first game's page", Destination.Details("g1"), controller.navigator.current.destination)
    }

    @Test
    fun xHoldsTheFiltersOpenUntilItIsClosed() {
        compose.onNodeWithTag("cover:g1").assertIsFocused()
        press(KeyEvent.KEYCODE_BUTTON_X)
        compose.mainClock.advanceTimeBy(5_000)
        compose.waitForIdle()
        assertEquals("X opens the filters and they stay", 1, strip())
        assertEquals("X no longer opens the game's page", Destination.Home, controller.navigator.current.destination)

        // All games -> Favourites: none, so the row empties
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        compose.onNodeWithTag("cover:g1").assertDoesNotExist()

        press(KeyEvent.KEYCODE_BUTTON_B)
        compose.mainClock.advanceTimeBy(5_000)
        compose.waitForIdle()
        assertEquals("B closes them", 0, strip())
        assertEquals(Destination.Home, controller.navigator.current.destination)
    }

    @Test
    fun r3ShowsOrHidesTheGamesNotInstalled() {
        compose.onNodeWithTag("cover:g1").assertIsFocused()
        assertFalse(shell.settings.state.value.hideNotInstalled)
        press(KeyEvent.KEYCODE_BUTTON_THUMBR)
        assertTrue(shell.settings.state.value.hideNotInstalled)
        press(KeyEvent.KEYCODE_BUTTON_THUMBR)
        assertFalse(shell.settings.state.value.hideNotInstalled)
    }

    @Test
    fun whileTheFiltersAreOpenOnlyPickingAndClosingCount() {
        assertEquals(FilterPick.PREVIOUS, homeFilterPick(InputAction.LEFT))
        assertEquals(FilterPick.NEXT, homeFilterPick(InputAction.NEXT_FILTER))
        assertEquals(FilterPick.CLOSE, homeFilterPick(InputAction.CONFIRM))
        assertEquals(FilterPick.CLOSE, homeFilterPick(InputAction.BACK))
        assertEquals(FilterPick.CLOSE, homeFilterPick(InputAction.INFO))
        assertEquals(FilterPick.NOTHING, homeFilterPick(InputAction.NEXT_TAB))
    }
}
