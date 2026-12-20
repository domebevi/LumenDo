package dev.odinportal.lumen.home.ui

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import dev.odinportal.lumen.core.library.GameArtwork
import dev.odinportal.lumen.core.library.InstallState
import dev.odinportal.lumen.home.fakes.FakeShell
import dev.odinportal.lumen.home.fakes.fakeGame
import dev.odinportal.lumen.home.shell.IdleController
import dev.odinportal.lumen.home.shell.IdlePolicy
import dev.odinportal.lumen.home.shell.LumenShell
import dev.odinportal.lumen.home.shell.ShellController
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
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/** Selene's idle screen (`IdleScreen.cs`), with Lumen's OLED rules. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w832dp-h468dp-land-xhdpi")
class IdleScreenTest {
    @get:Rule
    val compose = createComposeRule()

    private var scope: CoroutineScope? = null

    @After
    fun tearDown() {
        scope?.cancel()
    }

    private fun withArt(index: Int) = fakeGame(index).copy(artwork = GameArtwork(heroUri = "file:///hero$index.jpg"))

    @Test
    fun eachGameSaysWhetherItIsInstalledAndWhatItsFiguresAre() {
        val now = TimeUnit.DAYS.toMillis(100)
        val played = withArt(1).copy(totalPlayMillis = TimeUnit.MINUTES.toMillis(90), lastPlayedAtMillis = now - TimeUnit.DAYS.toMillis(1))
        val fresh = withArt(2).copy(installState = InstallState.NOT_INSTALLED)
        val slides = idleSlides(listOf(played, fresh), Random(1), now).associateBy { it.key }
        assertEquals("Installed", slides.getValue("g1").status)
        assertEquals(listOf("PLAYTIME" to "1h 30m", "LAST PLAYED" to "Yesterday"), slides.getValue("g1").figures)
        assertEquals("Not installed", slides.getValue("g2").status)
        assertEquals(listOf("PLAYTIME" to "Not played yet"), slides.getValue("g2").figures)
    }

    @Test
    fun gamesWithoutArtAreLeftOutAndAtMostFortyGo() {
        val bare = fakeGame(99)
        val slides = idleSlides((1..50).map(::withArt) + bare, Random(2))
        assertEquals(40, slides.size)
        assertTrue(slides.none { it.key == bare.id })
    }

    @Test
    fun theIdleScreenShowsTheGamesNameStatusAndFiguresWithoutAClock() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { this.scope = it }
        val idle = IdleController(scope, clock = { 0L }, policy = IdlePolicy(0, 0, 0, 0, TimeUnit.HOURS.toMillis(1), TimeUnit.HOURS.toMillis(1)))
        val shell = FakeShell(games = listOf(withArt(1)), scope = scope, idle = idle)
        // the idle screen is off by default; this test turns it on, as the setting would
        shell.settings.state.value = shell.settings.state.value.let { it.copy(spotlight = it.spotlight.copy(idleScreen = dev.odinportal.lumen.core.settings.IdleScreenAfter.MIN_10)) }
        val controller = ShellController(shell.deps, startWithOnboarding = false)
        idle.start()
        compose.setContent { LumenShell(controller, systemReducedMotion = true) }
        compose.waitForIdle()
        compose.onNodeWithTag(IDLE_SCREEN_TAG).assertExists()
        compose.onNodeWithText("Game 1").assertExists()
        compose.onNodeWithText("Installed").assertExists()
        compose.onNodeWithText("Not played yet").assertExists()
    }
}
