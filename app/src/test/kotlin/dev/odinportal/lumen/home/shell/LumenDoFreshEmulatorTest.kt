package dev.odinportal.lumen.home.shell

import android.app.Application
import android.os.Looper
import dev.odinportal.lumen.core.library.GameSource
import dev.odinportal.lumen.home.fakes.FakeShell
import dev.odinportal.lumen.home.fakes.fakeGame
import dev.odinportal.lumen.privileged.AppExit
import dev.odinportal.lumen.privileged.LeftoverEnd
import dev.odinportal.lumen.privileged.PackageRunState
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

    private fun crash(afterMillis: Long, reason: Int = AppExit.CRASH_NATIVE) {
        shell.processes.leftover = LeftoverEnd.ENDED
        shell.processes.shaderCacheRepaired = true
        shell.frontSignals.seen = GameDeparture(homeSent = false, leftTo = LeftTo.LUMEN)
        shell.processes.runStates[mario.packageName] = PackageRunState(hasTask = false, hasAppProcess = false, hasChildProcess = false)
        controller.launch(mario)
        idle()
        controller.onLumenPaused()
        controller.onLumenStopped()
        shell.processes.clock += afterMillis
        shell.processes.lastExits[mario.packageName] = AppExit(reason, shell.processes.clock)
        controller.onLumenResumed()
        idle()
    }

    /** A shader cache Eden left half written crashed Zelda and Mario Kart at every start (user, 2026-12-30). */
    @Test
    fun aCrashLoadingTheShadersClearsThem() {
        crash(afterMillis = 5_000)
        assertEquals(listOf(mario.packageName), shell.processes.shaderCacheRepairs)
        assertEquals("Its shader cache crashed Eden. LumenDo cleared it: play it again", controller.notice?.body)
    }

    @Test
    fun alsoWhenLoadingThemTookAWhile() {
        crash(afterMillis = 60_000)
        assertEquals(listOf(mario.packageName), shell.processes.shaderCacheRepairs)
    }

    @Test
    fun aCrashFarIntoTheGameOrNoCrashLeavesThem() {
        crash(afterMillis = 3_600_000)
        assertTrue(shell.processes.shaderCacheRepairs.isEmpty())
        // closed by the player
        crash(afterMillis = 5_000, reason = 10)
        assertTrue(shell.processes.shaderCacheRepairs.isEmpty())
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
