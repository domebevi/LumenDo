package dev.odinportal.lumen.home.screens

import android.app.Application
import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.onNodeWithTag
import dev.odinportal.lumen.core.library.GameSource
import dev.odinportal.lumen.core.library.InstallState
import dev.odinportal.lumen.home.fakes.FakeShell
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The home's row and its focus: after L1 / R1, Back from a game's page or a pick in Search, however far the row was scrolled,
 * focus lands on the right game, on screen, and the D-pad goes on from there.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w832dp-h468dp-land-xhdpi")
class HomeRowFocusTest(private val motion: Boolean) {
    companion object {
        @JvmStatic
        @ParameterizedRobolectricTestRunner.Parameters(name = "motion={0}")
        fun cases() = listOf(arrayOf<Any>(true), arrayOf<Any>(false))
    }

    @get:Rule
    val compose = createComposeRule()

    private lateinit var scope: CoroutineScope
    private lateinit var shell: FakeShell
    private lateinit var controller: ShellController
    private lateinit var router: InputRouter

    private val unplayed = setOf(15, 16, 29, 30)
    private val favourites = setOf(10, 12)

    /** g01..g20 Android, g21..g30 GameNative (tabs: All, Android, GameNative). */
    private val games = (1..30).map { i ->
        fakeGame(i, if (i <= 20) GameSource.ANDROID_NATIVE else GameSource.GAMENATIVE).copy(
            title = "Game %02d".format(i),
            lastPlayedAtMillis = if (i in unplayed) null else 1_000L * i,
            totalPlayMillis = if (i in unplayed) 0L else 60_000L,
            isFavourite = i in favourites,
            installState = if (i in setOf(5, 15, 27)) InstallState.NOT_INSTALLED else InstallState.INSTALLED,
        )
    }

    private fun key(id: Int) = HomeKeys.cover("g$id")

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        shell = FakeShell(games = games, scope = scope)
        // All first, as the player can order them: Android on its right, GameNative on its left (the tabs go round)
        shell.preferences.setTabOrder(listOf("ALL", "ANDROID", "GAMENATIVE"))
        // the row in the games' order here (by name: the fake library keeps the order given, unlike the real one)
        shell.settings.state.value = shell.settings.state.value.copy(reducedMotion = !motion)
        controller = ShellController(shell.deps, startWithOnboarding = false)
        router = InputRouter(scope, swapConfirmBack = { false })
        router.sink = controller
        compose.setContent { LumenShell(controller, systemReducedMotion = !motion) }
        compose.waitForIdle()
    }

    @After
    fun tearDown() {
        router.reset()
        scope.cancel()
    }

    private fun press(keyCode: Int, idle: Boolean = true) {
        compose.runOnUiThread {
            router.onKeyDown(keyCode)
            router.onKeyUp(keyCode)
        }
        if (idle) compose.waitForIdle()
    }

    private fun focused(): String? = compose.onAllNodes(isFocused(), useUnmergedTree = true).fetchSemanticsNodes()
        .firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.TestTag) }

    private fun assertFocused(expected: String, what: String) {
        assertEquals(what, expected, focused())
        // on screen, not kept composed off the row's edge
        val bounds = compose.onNodeWithTag(expected, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val root = compose.onRoot().fetchSemanticsNode().boundsInRoot
        assertTrue("$expected is on screen: $bounds in $root", bounds.left >= root.left - 1f && bounds.right <= root.right + 1f && bounds.width > 0f)
    }

    /** Walks Right along the row until [id] has focus. */
    private fun walkTo(id: Int) {
        repeat(40) {
            if (focused() == key(id)) return
            press(KeyEvent.KEYCODE_DPAD_RIGHT)
        }
        assertEquals("walked to g$id", key(id), focused())
    }

    @Test
    fun theShouldersChangeTheSourceAndTheDpadGoesOnInTheNewRow() {
        walkTo(18)
        press(KeyEvent.KEYCODE_BUTTON_R1) // All -> Android (g01..g20)
        assertFocused(key(1), "Android starts at its first game")
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertFocused(key(2), "Right")
        press(KeyEvent.KEYCODE_BUTTON_L1) // back to All
        assertFocused(key(1), "All starts at its first game")
        walkTo(25)
        press(KeyEvent.KEYCODE_BUTTON_L1) // All -> GameNative (g21..g30)
        assertFocused(key(21), "GameNative starts at its first game")
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertFocused(key(22), "Right")
    }

    @Test
    fun quickShoulderPressesThenTheDpad() {
        walkTo(18)
        press(KeyEvent.KEYCODE_BUTTON_L1, idle = false) // -> GameNative
        press(KeyEvent.KEYCODE_DPAD_RIGHT, idle = false)
        compose.waitForIdle()
        assertFocused(key(22), "the second GameNative game")
    }

    @Test
    fun backFromDetailsRestoresAGameFarAlongTheRow() {
        walkTo(25)
        press(KeyEvent.KEYCODE_BUTTON_A)
        compose.onNodeWithTag(key(25)).assertDoesNotExist()
        press(KeyEvent.KEYCODE_BUTTON_B)
        assertFocused(key(25), "back on the game Details opened from")
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertFocused(key(26), "Right")
    }

    private fun showOnHome(id: Int) {
        compose.runOnUiThread { controller.showGameOnHome("g$id") }
        compose.waitForIdle()
    }

    @Test
    fun aGamePickedInSearchIsFocusedOnTheHomeHoweverFarAlong() {
        compose.runOnUiThread { controller.navigate(dev.odinportal.lumen.home.shell.Destination.Search) }
        compose.waitForIdle()
        showOnHome(25)
        assertFocused(key(25), "the picked game")
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertFocused(key(26), "Right")
    }

    @Test
    fun aGamePickedOnTheHomeItselfIsFocused() {
        showOnHome(25)
        assertFocused(key(25), "the picked game")
        showOnHome(2)
        assertFocused(key(2), "back near the start")
    }
}
