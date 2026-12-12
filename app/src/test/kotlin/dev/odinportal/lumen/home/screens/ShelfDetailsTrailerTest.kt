package dev.odinportal.lumen.home.screens

import android.app.Application
import android.view.KeyEvent
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import dev.odinportal.lumen.core.metadata.GameMetadata
import dev.odinportal.lumen.core.metadata.Trailer
import dev.odinportal.lumen.core.settings.LibrarySettings
import dev.odinportal.lumen.home.fakes.FakeMetadataRepository
import dev.odinportal.lumen.home.fakes.FakeShell
import dev.odinportal.lumen.home.fakes.FakeTrailerPlayers
import dev.odinportal.lumen.home.fakes.fakeGame
import dev.odinportal.lumen.home.input.InputRouter
import dev.odinportal.lumen.home.media.TrailerPolicy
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
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** LumenDo: the Shelf plays no trailer; A opens the game's page, where the trailer plays in the Shelf's frame. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w832dp-h468dp-land-xhdpi")
class ShelfDetailsTrailerTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var scope: CoroutineScope
    private lateinit var router: InputRouter
    private lateinit var shell: FakeShell
    private lateinit var controller: ShellController

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val trailers = mapOf("g1" to GameMetadata(gameId = "g1", trailers = listOf(Trailer("Trailer", null, "https://example.test/g1.mpd", null, null))))
        shell = FakeShell(
            games = (1..4).map { fakeGame(it) },
            scope = scope,
            metadata = FakeMetadataRepository(trailers),
            trailerPolicy = TrailerPolicy(delayMillis = 0L),
            trailerPlayers = FakeTrailerPlayers(autoFirstFrame = true),
        )
        shell.preferences.setHomeMode(HomeMode.SHELF)
        shell.settings.state.value = shell.settings.state.value.copy(reducedMotion = false)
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

    private fun boxes(): Int = compose.onAllNodesWithTag(SHELF_TRAILER_TAG).fetchSemanticsNodes().size

    private fun press(code: Int) {
        compose.runOnUiThread {
            router.onKeyDown(code)
            router.onKeyUp(code)
        }
        compose.waitForIdle()
    }

    @Test
    fun theShelfPlaysNoTrailerAndAOpensTheGamesPageWhereItPlays() {
        compose.onNodeWithTag("cover:g1").assertIsFocused()
        compose.mainClock.advanceTimeBy(3_000)
        compose.waitForIdle()
        assertEquals("no trailer on the home", 0, boxes())

        press(KeyEvent.KEYCODE_BUTTON_A)
        compose.mainClock.advanceTimeBy(3_000)
        compose.waitForIdle()
        assertEquals("A opens the game's page", Destination.Details("g1"), controller.navigator.current.destination)
        assertEquals("its trailer plays in the frame", 1, boxes())
    }

    /** No figures under the logo on the home: they are on the game's page (user, 2026-12-12). */
    @Test
    fun theShelfShowsNoFigures() {
        compose.onNodeWithTag("cover:g1").assertIsFocused()
        compose.onNodeWithTag(LIBRARY_STATS_TAG).assertDoesNotExist()
    }

    /** Settings > Shelf > Trailers off: the game's page plays none either. */
    @Test
    fun withShelfTrailersOffTheGamesPagePlaysNone() {
        compose.runOnUiThread { shell.settings.state.value = shell.settings.state.value.copy(library = LibrarySettings(trailers = false)) }
        compose.onNodeWithTag("cover:g1").assertIsFocused()
        press(KeyEvent.KEYCODE_BUTTON_A)
        compose.mainClock.advanceTimeBy(3_000)
        compose.waitForIdle()
        assertEquals(Destination.Details("g1"), controller.navigator.current.destination)
        assertEquals(0, boxes())
    }
}
