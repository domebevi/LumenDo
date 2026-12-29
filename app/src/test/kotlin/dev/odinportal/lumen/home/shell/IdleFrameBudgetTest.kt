package dev.odinportal.lumen.home.shell

import android.app.Application
import android.view.KeyEvent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.createComposeRule
import dev.odinportal.lumen.core.settings.UiSettings
import dev.odinportal.lumen.home.fakes.FakeShell
import dev.odinportal.lumen.home.fakes.fakeGame
import dev.odinportal.lumen.home.input.InputRouter
import dev.odinportal.lumen.home.theme.LumenTheme
import dev.odinportal.lumen.home.ui.ChromeState
import dev.odinportal.lumen.home.ui.LocalChrome
import dev.odinportal.lumen.home.ui.NowPlayingChip
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The home's frame budget at rest (device QA B7: an untouched home drew 605 frames in 10 s). Once the home is calm
 * (45 s without input) nothing may change state or wait for a frame: no recomposition, no redraw, no frame callbacks.
 * Any press brings the ambient motion back at once.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w832dp-h468dp-land-xhdpi")
class IdleFrameBudgetTest {
    @get:Rule
    val compose = createComposeRule()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val idleScheduler = TestCoroutineScheduler()
    private val idleScope = CoroutineScope(SupervisorJob() + StandardTestDispatcher(idleScheduler))
    private val idle = IdleController(idleScope, clock = { idleScheduler.currentTime })
    private lateinit var router: InputRouter

    @After
    fun tearDown() {
        if (::router.isInitialized) router.reset()
        idleScope.cancel()
        scope.cancel()
    }

    /** What the UI asked for over a stretch of time: state changes applied, frames waited for, compositions run. */
    private data class Budget(val stateChanges: Int, val framesAwaited: Int, val recompositions: Long)

    private fun recomposers() = Recomposer.runningRecomposers.value

    /** Advances the UI and the idle timer together, one 16 ms frame at a time, for [millis]. */
    private fun measure(millis: Long): Budget {
        var changes = 0
        val handle = Snapshot.registerApplyObserver { changed, _ -> if (changed.isNotEmpty()) changes++ }
        var awaited = 0
        val before = recomposers().sumOf { it.changeCount }
        repeat((millis / FRAME_MILLIS).toInt()) {
            compose.runOnUiThread {
                idleScheduler.advanceTimeBy(FRAME_MILLIS)
                idleScheduler.runCurrent()
            }
            compose.mainClock.advanceTimeBy(FRAME_MILLIS)
            if (recomposers().any { it.hasPendingWork }) awaited++
        }
        handle.dispose()
        return Budget(changes, awaited, recomposers().sumOf { it.changeCount } - before)
    }

    private fun press(keyCode: Int) = compose.runOnUiThread {
        router.onKeyDown(keyCode)
        router.onKeyUp(keyCode)
    }

    /** The real shell with motion on, the idle timer started; it opens on its first game. */
    private fun startShell() {
        val shell = FakeShell(games = (1..6).map { fakeGame(it) }, scope = scope, idle = idle)
        shell.settings.state.value = shell.settings.state.value.copy(reducedMotion = false)
        val controller = ShellController(shell.deps, startWithOnboarding = false)
        router = InputRouter(scope, swapConfirmBack = { false })
        router.sink = controller
        // infinite animations only run in tests on a manual clock
        compose.mainClock.autoAdvance = false
        compose.setContent { LumenShell(controller, systemReducedMotion = false) }
        compose.mainClock.advanceTimeBy(3_000)
        compose.runOnUiThread { idle.start() }
    }

    private fun assertCalmCostsNothing(where: String) {
        measure(IdlePolicy().calmMillis + 1_000)
        assertTrue("calm on $where", !idle.state.value.ambientActive)
        val calm = measure(30_000)
        assertEquals("30 s of a calm $where: $calm", Budget(0, 0, 0), calm)
    }

    private fun assertInputBringsTheMotionBack(where: String) {
        val awake = measure(1_000)
        assertTrue("ambient on again", idle.state.value.ambientActive)
        // the ring, glow and glint step at the ambient rate (40 fps here) from the press on
        assertTrue("motion after a press on $where: $awake", awake.stateChanges >= 30)
    }

    @Test
    fun aCalmHomeDrawsNothingAndAPressBringsTheMotionBack() {
        startShell()
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        // while the player is active the focused cover's ring, glow and glint move
        val active = measure(2_000)
        assertTrue("ambient motion while active: $active", active.stateChanges >= 60)
        assertCalmCostsNothing("home")
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertInputBringsTheMotionBack("home")
    }

    /** The now-playing dot's ring is an ambient loop too: it rests once calm (it used to pulse at the display rate forever). */
    @Test
    fun theNowPlayingPulseRestsOnceCalm() {
        val chrome = mutableStateOf(ChromeState())
        compose.mainClock.autoAdvance = false
        compose.setContent {
            LumenTheme(settings = UiSettings(), reducedMotion = false) {
                CompositionLocalProvider(LocalChrome provides chrome.value) { NowPlayingChip() }
            }
        }
        val active = measure(1_000)
        assertTrue("pulse while active: $active", active.stateChanges >= 30)
        compose.runOnUiThread { chrome.value = ChromeState(idle = IdleState(ambientActive = false)) }
        measure(100)
        assertEquals(Budget(0, 0, 0), measure(10_000))
    }

    private companion object {
        const val FRAME_MILLIS = 16L
    }
}
