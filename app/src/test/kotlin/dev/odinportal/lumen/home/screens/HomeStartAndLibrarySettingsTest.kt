package dev.odinportal.lumen.home.screens

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import dev.odinportal.lumen.core.library.GameSource
import dev.odinportal.lumen.core.metadata.GameMetadata
import dev.odinportal.lumen.core.settings.LibrarySettings
import dev.odinportal.lumen.core.steam.GameAchievement
import dev.odinportal.lumen.core.steam.GameAchievements
import dev.odinportal.lumen.core.steam.SteamAccountState
import dev.odinportal.lumen.core.steam.SteamAchievementInfo
import dev.odinportal.lumen.home.fakes.FakeMetadataRepository
import dev.odinportal.lumen.home.fakes.FakeShell
import dev.odinportal.lumen.home.fakes.FakeSourceApps
import dev.odinportal.lumen.home.fakes.FakeSteamAccount
import dev.odinportal.lumen.home.fakes.fakeGame
import dev.odinportal.lumen.home.input.InputRouter
import dev.odinportal.lumen.home.shell.LumenShell
import dev.odinportal.lumen.home.shell.ShellController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Settings > Start-up's Opens on and Starting filter, and Settings > Library's switches, as the home shows them. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w832dp-h468dp-land-xhdpi")
class HomeStartAndLibrarySettingsTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var scope: CoroutineScope
    private lateinit var shell: FakeShell
    private var router: InputRouter? = null

    private val steamGame = fakeGame(1, GameSource.GAMENATIVE).copy(id = "gamenative:STEAM:620", title = "A Steam game", isFavourite = true)
    private val games = listOf(steamGame, fakeGame(2, GameSource.ANDROID_NATIVE), fakeGame(3, GameSource.MOONLIGHT))

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    }

    @After
    fun tearDown() {
        router?.reset()
        scope.cancel()
    }

    private fun start(
        steam: FakeSteamAccount = FakeSteamAccount(),
        metadata: FakeMetadataRepository = FakeMetadataRepository(),
        before: (FakeShell) -> Unit = {},
    ) {
        shell = FakeShell(games = games, scope = scope, sourceApps = FakeSourceApps(emptySet()), steam = steam, metadata = metadata)
        before(shell)
        val controller = ShellController(shell.deps, startWithOnboarding = false)
        router = InputRouter(scope, swapConfirmBack = { false }).also { it.sink = controller }
        compose.setContent { LumenShell(controller, systemReducedMotion = true) }
        compose.waitForIdle()
    }

    private fun press(keyCode: Int) {
        compose.runOnUiThread {
            val active = checkNotNull(router)
            active.onKeyDown(keyCode)
            active.onKeyUp(keyCode)
        }
        compose.waitForIdle()
    }

    private fun assertShown(vararg ids: String) {
        games.forEach { game ->
            val node = compose.onNodeWithTag("cover:${game.id}")
            if (game.id in ids) node.assertExists() else node.assertDoesNotExist()
        }
    }

    @Test
    fun asShippedTheHomeOpensOnTheFirstTab() {
        start()
        // GameNative, All, Android, Moonlight
        assertShown(steamGame.id)
    }

    @Test
    fun genresShowUnlessLibraryTurnsThemOff() {
        val metadata = FakeMetadataRepository(mapOf(steamGame.id to GameMetadata(gameId = steamGame.id, genres = listOf("Roguelike"))))
        start(metadata = metadata)
        compose.onNodeWithText("Roguelike").assertExists()
        compose.runOnUiThread { shell.settings.state.value = shell.settings.state.value.copy(library = LibrarySettings(genres = false)) }
        compose.waitForIdle()
        compose.onNodeWithText("Roguelike").assertDoesNotExist()
    }

    @Test
    fun achievementsShowUnlessLibraryTurnsThemOff() {
        val steam = FakeSteamAccount(SteamAccountState.SignedIn("p", "1", 1))
        val info = SteamAchievementInfo("a", "a", "", null, null, false, 50.0)
        steam.achievementsFor = { GameAchievements(listOf(GameAchievement(info, true, 0L)), playerKnown = true, playerError = null) }
        start(steam = steam)
        // the achievements load in the background
        compose.waitUntil(5_000) { compose.onAllNodesWithTag(LIBRARY_ACHIEVEMENTS_TAG).fetchSemanticsNodes().isNotEmpty() }
        compose.runOnUiThread { shell.settings.state.value = shell.settings.state.value.copy(library = LibrarySettings(achievements = false)) }
        compose.waitForIdle()
        compose.onNodeWithTag(LIBRARY_ACHIEVEMENTS_TAG).assertDoesNotExist()
    }
}
