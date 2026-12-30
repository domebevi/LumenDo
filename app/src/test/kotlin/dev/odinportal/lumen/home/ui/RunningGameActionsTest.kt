package dev.odinportal.lumen.home.ui

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.click
import dev.odinportal.lumen.core.settings.UiSettings
import dev.odinportal.lumen.home.shell.BackStackEntry
import dev.odinportal.lumen.home.shell.Destination
import dev.odinportal.lumen.home.shell.ScreenFocus
import dev.odinportal.lumen.home.theme.LumenTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The running game's place on the home (user, 2026-12-08): Now Playing with Resume and Close game, each calling back. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w832dp-h468dp-land-xhdpi")
class RunningGameActionsTest {
    @get:Rule
    val compose = createComposeRule()

    private fun start(onResume: () -> Unit = {}, onClose: () -> Unit = {}) {
        compose.setContent {
            LumenTheme(settings = UiSettings(reducedMotion = true), reducedMotion = true) {
                RunningGameActions(ScreenFocus(BackStackEntry(1L, Destination.Home)), "resume", "close", onResume = onResume, onClose = onClose)
            }
        }
        compose.waitForIdle()
    }

    @Test
    fun showsNowPlayingAndBothActions() {
        start()
        compose.onNodeWithText("NOW PLAYING").assertExists()
        compose.onNodeWithText("Resume").assertExists()
        compose.onNodeWithText("Close game").assertExists()
    }

    @Test
    fun resumeAndCloseCallBack() {
        var resumed = 0
        var closed = 0
        start(onResume = { resumed++ }, onClose = { closed++ })
        compose.onNodeWithText("Resume").performTouchInput { click() }
        compose.waitForIdle()
        compose.onNodeWithText("Close game").performTouchInput { click() }
        compose.waitForIdle()
        assertEquals(1, resumed)
        assertEquals(1, closed)
    }
}
