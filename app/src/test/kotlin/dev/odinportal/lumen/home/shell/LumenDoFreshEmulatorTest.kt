package dev.odinportal.lumen.home.shell

import android.app.Application
import android.os.Looper
import dev.odinportal.lumen.core.library.GameSource
import dev.odinportal.lumen.home.fakes.FakeShell
import dev.odinportal.lumen.home.fakes.fakeGame
import dev.odinportal.lumen.privileged.LeftoverEnd
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** LumenDo: Eden starts each game in a process of its own; the one before it left closed the next at once (user, 2026-12-29). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class LumenDoFreshEmulatorTest {
    private lateinit var scope: CoroutineScope
    private lateinit var shell: FakeShell
    private lateinit var controller: ShellController
    private val zelda = fakeGame(1, GameSource.EMULATION).copy(packageName = "dev.eden.eden_emulator", lastPlayedAtMillis = 200L)
    private val mario = fakeGame(2, GameSource.EMULATION).copy(packageName = "dev.eden.eden_emulator", lastPlayedAtMillis = 100L)

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        shell = FakeShell(games = listOf(zelda, mario), scope = scope)
        controller = ShellController(shell.deps, startWithOnboarding = false)
    }

    @After
    fun tearDown() = scope.cancel()

    private fun idle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(0))

    @Test
    fun whatTheGameBeforeLeftIsEndedFirst() {
        shell.processes.leftover = LeftoverEnd.ENDED
        controller.launch(mario)
        idle()
        assertEquals(listOf("dev.eden.eden_emulator"), shell.processes.leftoversEnded)
        assertEquals(listOf(mario), shell.launcher.launched)
        assertNull(controller.dialog)
    }

    @Test
    fun aGameOpenInItIsAskedAboutNeverLost() {
        controller.launch(zelda)
        idle()
        controller.launch(mario)
        idle()
        assertEquals("Close ${zelda.title}?", controller.dialog?.title)
        assertTrue(controller.dialog!!.body!!.startsWith("Eden runs one game at a time."))
        assertEquals(listOf(zelda), shell.launcher.launched)
    }

    @Test
    fun oneLumenLostTrackOfIsAskedAboutOrBroughtBack() {
        shell.processes.leftover = LeftoverEnd.OPEN
        controller.launch(mario)
        idle()
        assertEquals("Close ${zelda.title}?", controller.dialog?.title)
        assertTrue(shell.launcher.launched.isEmpty())
    }

    @Test
    fun theLastGamePlayedInAnOpenOneComesBack() {
        shell.processes.leftover = LeftoverEnd.OPEN
        controller.launch(zelda)
        idle()
        assertNull(controller.dialog)
        assertEquals(listOf(zelda), shell.launcher.resumed)
    }

    @Test
    fun withoutRootItPlaysAsBefore() {
        controller.launch(mario)
        idle()
        assertEquals(listOf(mario), shell.launcher.launched)
    }

    @Test
    fun otherEmulatorsAreLeftAlone() {
        shell.processes.leftover = LeftoverEnd.ENDED
        controller.launch(zelda.copy(packageName = "com.joeyos.dolphinemu"))
        idle()
        assertTrue(shell.processes.leftoversEnded.isEmpty())
    }
}
