package dev.odinportal.lumen.home.shell

import android.app.Application
import android.os.Looper
import dev.odinportal.lumen.core.romm.RomMState
import dev.odinportal.lumen.core.saves.SaveServer
import dev.odinportal.lumen.home.drive.DrivePort
import dev.odinportal.lumen.home.drive.DriveState
import dev.odinportal.lumen.home.fakes.FakeShell
import dev.odinportal.lumen.home.input.InputAction
import dev.odinportal.lumen.home.screens.savesAllRows
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** LumenDo (user, 2027-01-02): a first sign-in to Google Drive or RomM asks whether every platform's saves sync with it. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class LumenDoSyncAllTest {
    private class Drive(var problem: String? = null) : DrivePort {
        override val state = MutableStateFlow(DriveState())
        override suspend fun connect(): String? {
            if (problem == null) state.value = DriveState(connected = true, account = "")
            return problem
        }
    }

    private class RomM(address: String?) : RomMPort by NoRomM {
        override val state = MutableStateFlow(RomMState(address = address))
    }

    private class Sync(systems: Set<String>, place: String) : SaveSyncPort {
        override val systems = MutableStateFlow(systems)
        override val place = MutableStateFlow(place)
        override val all = MutableStateFlow(false)
        override suspend fun setPlace(place: String) {
            this.place.value = place
        }
        override suspend fun setAll(on: Boolean) {
            all.value = on
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val drive = Drive()

    @After
    fun tearDown() = scope.cancel()

    private fun idle() = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10))

    private fun shell(sync: Sync, romM: String? = null) =
        FakeShell(games = emptyList(), scope = scope, drive = drive, romm = RomM(romM), saveSync = sync)

    private fun FakeShell.answer(controller: ShellController, yes: Boolean) {
        now += 1_000
        if (yes) controller.onAction(InputAction.RIGHT, isRepeat = false)
        controller.onAction(InputAction.CONFIRM, isRepeat = false)
        idle()
    }

    @Test
    fun aFirstSignInAsksAndSyncAllTurnsItOnThereAndOnlyOnce() {
        val sync = Sync(emptySet(), SaveServer.ROMM)
        val shell = shell(sync)
        val controller = ShellController(shell.deps, startWithOnboarding = false)
        controller.connectDrive()
        idle()
        assertEquals("Sync your saves with Google Drive?", controller.dialog?.title)
        shell.answer(controller, yes = true)
        assertNull(controller.dialog)
        assertTrue(sync.all.value)
        assertEquals(SaveServer.DRIVE, sync.place.value)

        // signed in again after Google refused: nothing to ask
        controller.connectDrive()
        idle()
        assertNull(controller.dialog)
    }

    @Test
    fun withTheOtherPlaceInUseTheQuestionSaysSoAndNotNowChangesNothing() {
        val sync = Sync(setOf("gba"), SaveServer.ROMM)
        val shell = shell(sync, romM = "http://192.168.1.50:8080")
        val controller = ShellController(shell.deps, startWithOnboarding = false)
        controller.connectDrive()
        idle()
        assertTrue(controller.dialog!!.body.contains("instead of RomM"))
        shell.answer(controller, yes = false)
        assertNull(controller.dialog)
        assertFalse(sync.all.value)
        assertEquals(SaveServer.ROMM, sync.place.value)
    }

    @Test
    fun aSignInThatFailsAsksNothing() {
        drive.problem = "Not connected."
        val controller = ShellController(shell(Sync(emptySet(), SaveServer.ROMM)).deps, startWithOnboarding = false)
        controller.connectDrive()
        idle()
        assertNull(controller.dialog)
    }

    @Test
    fun theSettingIsThereOnlyWhileSavesHaveAConnectedPlace() {
        assertTrue(savesAllRows(listOf(SaveServer.DRIVE), SaveServer.NOWHERE, all = true) {}.isEmpty())
        assertEquals(1, savesAllRows(listOf(SaveServer.DRIVE), SaveServer.DRIVE, all = false) {}.size)
    }
}
