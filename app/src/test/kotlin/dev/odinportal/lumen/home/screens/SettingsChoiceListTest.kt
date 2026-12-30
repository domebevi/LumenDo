package dev.odinportal.lumen.home.screens

import android.app.Application
import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import dev.odinportal.lumen.home.fakes.FakeShell
import dev.odinportal.lumen.home.fakes.fakeGame
import dev.odinportal.lumen.home.input.InputAction
import dev.odinportal.lumen.home.input.InputRouter
import dev.odinportal.lumen.home.shell.Destination
import dev.odinportal.lumen.home.shell.LumenShell
import dev.odinportal.lumen.home.shell.ShellController
import dev.odinportal.lumen.home.ui.ChoiceListKeys
import dev.odinportal.lumen.home.ui.hintTag
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** QA 2026-12-05: a long list low on the page opened over the hint bar. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w832dp-h468dp-land-xhdpi")
class SettingsChoiceListTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var scope: CoroutineScope
    private lateinit var router: InputRouter

    @After
    fun tearDown() {
        if (!::router.isInitialized) return
        router.reset()
        scope.cancel()
    }

    private fun press(keyCode: Int) {
        compose.runOnUiThread {
            router.onKeyDown(keyCode)
            router.onKeyUp(keyCode)
        }
        compose.waitForIdle()
    }

    private fun focusedTag(): String? = compose.onAllNodes(isFocused()).fetchSemanticsNodes()
        .firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.TestTag) }

    @Test
    fun aLongListOnTheLastRowStaysAboveTheHintBar() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val shell = FakeShell(games = listOf(fakeGame(1)), scope = scope)
        val controller = ShellController(shell.deps, startWithOnboarding = false)
        controller.navigate(Destination.Settings)
        router = InputRouter(scope, swapConfirmBack = { false })
        router.sink = controller
        compose.setContent { LumenShell(controller, systemReducedMotion = true) }
        compose.waitForIdle()

        compose.showSettingsRow(LibrarySettingsKeys.TRAILER_DELAY)
        compose.focusSettingsRow(LibrarySettingsKeys.TRAILER_DELAY)
        assertEquals(LibrarySettingsKeys.TRAILER_DELAY, focusedTag())
        press(KeyEvent.KEYCODE_BUTTON_A)

        val list = compose.onNodeWithTag(ChoiceListKeys.LIST).fetchSemanticsNode()
        val bottom = list.positionInRoot.y + list.size.height
        val hints = compose.onNodeWithTag(hintTag(InputAction.BACK)).fetchSemanticsNode()
        assertTrue("the list (bottom $bottom) ends above the hints (${hints.positionInRoot.y})", bottom <= hints.positionInRoot.y)
    }
}
