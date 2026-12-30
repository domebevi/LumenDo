package dev.odinportal.lumen.home.screens

import android.app.Application
import android.content.Context
import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import dev.odinportal.lumen.home.fakes.FakeShell
import dev.odinportal.lumen.home.fakes.fakeGame
import dev.odinportal.lumen.home.input.InputRouter
import dev.odinportal.lumen.home.launch.ControllerPlayers
import dev.odinportal.lumen.home.shell.Destination
import dev.odinportal.lumen.home.shell.LumenShell
import dev.odinportal.lumen.home.shell.ShellController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** LumenDo: Settings > Controllers > Controllers' order, as Steam's (user, 2026-12-30). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w832dp-h468dp-land-xhdpi")
class LumenDoControllerOrderScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val prefs = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("order-test", Context.MODE_PRIVATE)
    private lateinit var router: InputRouter

    @After
    fun tearDown() {
        router.reset()
        scope.cancel()
    }

    private fun show(connected: List<String>): ControllerPlayers {
        val players = ControllerPlayers(prefs) { connected }
        val shell = FakeShell(games = listOf(fakeGame(1)), scope = scope, controllerPlayers = players)
        val controller = ShellController(shell.deps, startWithOnboarding = false)
        router = InputRouter(scope, swapConfirmBack = { false })
        router.sink = controller
        compose.setContent { LumenShell(controller, systemReducedMotion = true) }
        compose.waitForIdle()
        compose.runOnUiThread { controller.navigate(Destination.ControllerOrder) }
        compose.waitForIdle()
        return players
    }

    private fun press(keyCode: Int) {
        compose.runOnUiThread {
            router.onKeyDown(keyCode)
            router.onKeyUp(keyCode)
        }
        compose.waitForIdle()
    }

    private fun focused(): String? = compose.onAllNodes(isFocused(), useUnmergedTree = true).fetchSemanticsNodes()
        .firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.TestTag) }

    @Test
    fun aPicksAControllerUpAndDownMovesItAndItsAAndBAreItsOwn() {
        val players = show(listOf("Pro Controller", "DualSense"))
        assertEquals(ControllerOrderKeys.row("Pro Controller"), focused())
        press(KeyEvent.KEYCODE_BUTTON_A)
        compose.onNodeWithText("Moving", useUnmergedTree = true).assertExists()
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals("it moves as it goes", listOf("DualSense", "Pro Controller"), players.order.sorted(players.connected()))
        assertEquals("the focus goes with it", ControllerOrderKeys.row("Pro Controller"), focused())
        press(KeyEvent.KEYCODE_BUTTON_B)
        compose.onNodeWithText("Moving", useUnmergedTree = true).assertDoesNotExist()

        press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals("B only put it down", ControllerOrderKeys.swap("Pro Controller"), focused())
        press(KeyEvent.KEYCODE_BUTTON_A)
        assertEquals(setOf("Pro Controller"), players.order.swapped("dev.eden.eden_emulator"))
    }

    @Test
    fun withNoneConnectedItSaysSo() {
        val players = show(emptyList())
        compose.onNodeWithText("No external controller connected", substring = true, useUnmergedTree = true).assertExists()
        assertEquals(ControllerOrderKeys.BUILT_IN, focused())
        press(KeyEvent.KEYCODE_BUTTON_A)
        assertEquals(true, players.order.builtInAlone)
    }
}
