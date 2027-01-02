package dev.odinportal.lumen.home.screens

import android.app.Application
import android.view.KeyEvent
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onAllNodesWithText
import dev.odinportal.lumen.core.library.GameEntry
import dev.odinportal.lumen.core.library.GameSource
import dev.odinportal.lumen.home.fakes.FakeShell
import dev.odinportal.lumen.home.fakes.FakeSourceApps
import dev.odinportal.lumen.home.fakes.fakeGame
import dev.odinportal.lumen.home.input.InputRouter
import dev.odinportal.lumen.home.shell.Destination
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

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w832dp-h468dp-land-xhdpi")
class SourceTabsTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var scope: CoroutineScope
    private lateinit var shell: FakeShell
    private var router: InputRouter? = null
    private lateinit var controller: ShellController

    private val games = listOf(
        fakeGame(1, GameSource.ANDROID_NATIVE),
        fakeGame(2, GameSource.GAMENATIVE),
        fakeGame(3, GameSource.MOONLIGHT),
        fakeGame(4, GameSource.ANDROID_NATIVE),
    )

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    }

    @After
    fun tearDown() {
        router?.reset()
        scope.cancel()
    }

    private fun start(installed: Set<GameSource> = emptySet(), games: List<GameEntry> = this.games) {
        shell = FakeShell(games = games, scope = scope, sourceApps = FakeSourceApps(installed))
        controller = ShellController(shell.deps, startWithOnboarding = false)
        router = InputRouter(scope, swapConfirmBack = { false }).also { it.sink = controller }
        compose.setContent { LumenShell(controller, systemReducedMotion = true) }
        compose.waitForIdle()
    }

    private fun press(keyCode: Int) {
        compose.runOnUiThread {
            val active = checkNotNull(router) { "start() first" }
            active.onKeyDown(keyCode)
            active.onKeyUp(keyCode)
        }
        compose.waitForIdle()
    }

    private fun assertShown(vararg ids: String, prefix: String = "cover:") {
        games.forEach { game ->
            val node = compose.onNodeWithTag("$prefix${game.id}")
            if (game.id in ids) node.assertExists() else node.assertDoesNotExist()
        }
    }

    @Test
    fun tabsPutAllInTheMiddleOfSourcesThatAreInstalledOrHaveGames() {
        assertEquals(
            listOf(SourceTab.GAMENATIVE, SourceTab.ALL, SourceTab.ANDROID, SourceTab.MOONLIGHT),
            visibleSourceTabs(games, setOf(GameSource.ANDROID_NATIVE)),
        )
        assertEquals(
            listOf(SourceTab.DROIDDECK, SourceTab.ALL, SourceTab.ANDROID),
            visibleSourceTabs(emptyList(), setOf(GameSource.ANDROID_NATIVE, GameSource.DROIDDECK)),
        )
    }

    /** user, 2027-01-02: a tab per console, and none with all of them together. */
    @Test
    fun theEmulatorsGamesAreOnlyInTheirConsolesTabs() {
        val rom = fakeGame(5, GameSource.EMULATION).copy(launchExtras = mapOf("system" to "snes"))
        val tabs = homeTabs(listOf(rom), setOf(GameSource.EMULATION), emptyList(), autoPlatforms = true, pinnedApps = emptyList())
        assertEquals(2, tabs.size)
        assertEquals(SourceTab.ALL, tabs.first())
        assertEquals(true, tabs.last() is PlatformTab && tabs.last().matches(rom))
        // one that was first in the saved order is passed over
        assertEquals(tabs, orderedTabs(tabs, listOf("EMULATION", "ALL")))
    }

    @Test
    fun shoulderButtonsFilterTheRowBySource() {
        start()
        // tabs: GameNative, All, Android, Moonlight, then the platforms; the home opens on the first
        assertShown("g2")
        press(KeyEvent.KEYCODE_BUTTON_R1)
        assertShown("g1", "g2", "g3", "g4")
        press(KeyEvent.KEYCODE_BUTTON_R1)
        assertShown("g1", "g4")
        compose.onNodeWithTag("cover:g1").assertIsFocused()
        press(KeyEvent.KEYCODE_BUTTON_R1)
        assertShown("g3")
        press(KeyEvent.KEYCODE_BUTTON_L1)
        assertShown("g1", "g4")
    }

    @Test
    fun shouldersMoveTheCarouselSelection() {
        start(installed = setOf(GameSource.DROIDDECK))
        compose.onNodeWithContentDescription("GameNative").assertIsSelected()
        // tabs: GameNative, DroidDeck, All, Android, Moonlight
        repeat(3) { press(KeyEvent.KEYCODE_BUTTON_R1) }
        // (the Android platform has the same name)
        compose.onNodeWithTag(HomeKeys.tab(SourceTab.ANDROID)).assertIsSelected()
        compose.onNodeWithContentDescription("All").assertIsNotSelected()
        assertShown("g1", "g4")
        press(KeyEvent.KEYCODE_BUTTON_L1)
        press(KeyEvent.KEYCODE_BUTTON_L1)
        press(KeyEvent.KEYCODE_BUTTON_L1)
        compose.onNodeWithContentDescription("GameNative").assertIsSelected()
        assertShown("g2")
    }

    @Test
    fun carouselWrapsTheShortWayRound() {
        assertEquals(1, shortestStep(4, 0, 5))
        assertEquals(-1, shortestStep(0, 4, 5))
        assertEquals(2, shortestStep(-3, 4, 5))
        assertEquals(-2f, carouselOffset(3, 0f, 5, wraps = true), 0.0001f)
        assertEquals(1.5f, carouselOffset(0, 3.5f, 5, wraps = true), 0.0001f)
        assertEquals(3f, carouselOffset(3, 0f, 4, wraps = false), 0.0001f)
    }

    /** User, 2026-12-05: six sources wrap like five, so the selected logo stays centred with the rest evenly either side. */
    @Test
    fun sixSourcesWrapSoTheSelectedOneStaysCentred() {
        assertEquals(1f, carouselOffset(0, 5f, 6, wraps = true), 0.0001f)
        assertEquals(-1f, carouselOffset(5, 0f, 6, wraps = true), 0.0001f)
        assertEquals(1, shortestStep(5, 0, 6))
    }

    /** User, 2026-12-05: the caption is in capitals ("GAMENATIVE", "ALL · FAVOURITES"). */
    @Test
    fun theCaptionIsInCapitals() {
        assertEquals("GAMENATIVE", sourceCaption(SourceTab.GAMENATIVE, null))
        assertEquals("ALL · FAVOURITES", sourceCaption(SourceTab.ALL, "Favourites"))
    }

    @Test
    fun upInLibraryModeStaysOnTheCovers() {
        start()
        compose.onNodeWithTag("cover:g2").assertIsFocused()
        press(KeyEvent.KEYCODE_DPAD_UP)
        compose.onNodeWithTag("cover:g2").assertIsFocused()
    }

    /** Focus is never stranded on the sources (user, 2026-12-05: Left / Right did nothing in Collection). */
    @Test
    fun leftOrRightOnTheSourcesGoesBackToTheRow() {
        start()
        compose.onNodeWithContentDescription("GameNative").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.RequestFocus)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("GameNative").assertIsFocused()
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithTag("cover:g2").assertIsFocused()
    }

    @Test
    fun emptyDroidDeckTabShowsTheSteamCodeAndSetsUpTheLibraryFolder() {
        // DroidDeck, then All and the others
        start(installed = setOf(GameSource.DROIDDECK), games = games.filter { it.source != GameSource.GAMENATIVE })
        shell.folderPicker.result = "content://tree/lumen"
        compose.onNodeWithText("Add your Steam games").assertExists()
        compose.onAllNodesWithText("Set up").onFirst().assertExists()
        compose.onNodeWithTag(HomeKeys.EMPTY_ACTION).assertIsFocused()
        // Set up opens Game sources, on folder access (the first card that needs something)
        press(KeyEvent.KEYCODE_BUTTON_A)
        assertEquals(Destination.GameSources, controller.navigator.current.destination)
        press(KeyEvent.KEYCODE_BUTTON_A)
        compose.waitForIdle()
        assertEquals(1, shell.folderPicker.opened)
        assertEquals("the picker opens on the folder Lumen made ready", listOf(shell.library.suggestedLibrary), shell.folderPicker.initialUris)
        assertEquals("content://tree/lumen", shell.library.library.value)
        assertEquals("content://tree/lumen/document/droiddeck", shell.library.droidDeck.value)
    }

    @Test
    fun emptyTabInLibraryModeShowsTheSameHeroAndKeepsItsActionFocused() {
        // DroidDeck, then All and the others
        start(installed = setOf(GameSource.DROIDDECK), games = games.filter { it.source != GameSource.GAMENATIVE })
        shell.folderPicker.result = "content://tree/droiddeck"
        compose.onNodeWithText("Add your Steam games").assertExists()
        compose.onNodeWithTag(HomeKeys.EMPTY_ACTION).assertIsFocused()
        press(KeyEvent.KEYCODE_DPAD_UP)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithTag(HomeKeys.EMPTY_ACTION).assertIsFocused()
        press(KeyEvent.KEYCODE_BUTTON_A)
        compose.waitForIdle()
        assertEquals(Destination.GameSources, controller.navigator.current.destination)
    }

}
