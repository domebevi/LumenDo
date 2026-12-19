package dev.odinportal.lumen.home.screens

import android.app.Application
import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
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
 * LumenDo (user 2026-12-13): a game in "More like this" opens its own page; on the Shelf R3 shows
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
    fun theFiltersAreGoneXAndL2R2LeaveTheRowAsItIs() {
        // LumenDo (user 2026-12-17): no filters any more; X and L2 / R2 open nothing and change nothing
        compose.onNodeWithTag("cover:g1").assertIsFocused()
        for (code in listOf(KeyEvent.KEYCODE_BUTTON_X, KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.KEYCODE_BUTTON_R2)) {
            press(code)
            compose.mainClock.advanceTimeBy(1_000)
            compose.waitForIdle()
            compose.onNodeWithTag("cover:g1").assertExists()
            assertEquals(Destination.Home, controller.navigator.current.destination)
        }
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
    fun r3HeldFetchesTheFocusedGamesMetadataAgain() {
        // LumenDo (user 2026-12-19): held, R3 is Refresh metadata; a short press stays the not-installed switch
        assertEquals(InputAction.REFRESH_METADATA, dev.odinportal.lumen.home.input.ControllerMap.heldAction(InputAction.STICK_PRESS))
        compose.onNodeWithTag("cover:g1").assertIsFocused()
        shell.metadata.ingestRequests.clear()
        compose.runOnUiThread { controller.onAction(InputAction.REFRESH_METADATA, false) }
        compose.waitForIdle()
        assertEquals(listOf("g1"), shell.metadata.ingestRequests.last().toList())
        assertFalse("holding R3 doesn't hide the games not installed", shell.settings.state.value.hideNotInstalled)
        assertEquals(Destination.Home, controller.navigator.current.destination)
    }

    @Test
    fun aGameDownloadedFromRomMKeepsItsPageUnderItsNewId() {
        // LumenDo (user 2026-12-19): once downloaded the RomM entry goes and the ROMs folder's takes its place; its page
        // follows it instead of saying the game is no longer in the library
        val system = dev.odinportal.lumen.core.library.Emulation.EXTRA_SYSTEM
        val romm = fakeGame(9, dev.odinportal.lumen.core.library.GameSource.EMULATION).copy(
            id = "romm:s:9",
            installState = dev.odinportal.lumen.core.library.InstallState.NOT_INSTALLED,
            launchExtras = mapOf(
                system to "ps2",
                dev.odinportal.lumen.core.romm.RomMApi.EXTRA_ROM_ID to "9",
                dev.odinportal.lumen.core.romm.RomMApi.EXTRA_FILE to "Game 9 (USA).chd",
            ),
        )
        val others = shell.library.all()
        compose.runOnUiThread { shell.library.replaceAll(others + romm) }
        compose.waitForIdle()
        compose.runOnUiThread { controller.navigate(Destination.Details(romm.id)) }
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()

        val local = fakeGame(9, dev.odinportal.lumen.core.library.GameSource.EMULATION).copy(
            id = "rom:ps2:primary:Roms/ps2/Game 9 (USA).chd",
            launchExtras = mapOf(system to "ps2", dev.odinportal.lumen.core.library.Emulation.EXTRA_DOCUMENT_ID to "primary:Roms/ps2/Game 9 (USA).chd"),
        )
        // the scan may drop the server's entry before the folder's shows up: the page stays on the game meanwhile
        compose.runOnUiThread { shell.library.replaceAll(others) }
        compose.mainClock.advanceTimeBy(500)
        compose.waitForIdle()
        assertEquals(Destination.Details(romm.id), controller.navigator.current.destination)
        compose.onAllNodesWithText("This game is no longer in your library").assertCountEquals(0)

        compose.runOnUiThread { shell.library.replaceAll(others + local) }
        compose.mainClock.advanceTimeBy(2_000)
        compose.waitForIdle()
        assertEquals(Destination.Details(local.id), controller.navigator.current.destination)
        compose.runOnUiThread { controller.back() }
        compose.waitForIdle()
        assertEquals("B still goes home", Destination.Home, controller.navigator.current.destination)
    }

    @Test
    fun aLibraryRefreshLooksForGamesChangedOnRomM() {
        // LumenDo (user 2026-12-19): RomM's updated_at is compared on every refresh, not only at start
        val before = shell.metadata.serverChecks
        compose.runOnUiThread { controller.refreshLibrary() }
        compose.waitForIdle()
        assertTrue(shell.metadata.serverChecks > before)
    }
}
