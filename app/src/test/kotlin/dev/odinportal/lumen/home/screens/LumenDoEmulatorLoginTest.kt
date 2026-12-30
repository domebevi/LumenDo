package dev.odinportal.lumen.home.screens

import android.app.Application
import android.os.Looper
import dev.odinportal.lumen.core.library.GameSource
import dev.odinportal.lumen.core.retro.EmulatorLogin
import dev.odinportal.lumen.core.retro.EmulatorLogins
import dev.odinportal.lumen.core.retro.EmulatorLoginsState
import dev.odinportal.lumen.core.retro.RaAccountState
import dev.odinportal.lumen.core.retro.RaException
import dev.odinportal.lumen.home.fakes.FakeShell
import dev.odinportal.lumen.home.fakes.fakeGame
import dev.odinportal.lumen.home.shell.Destination
import dev.odinportal.lumen.home.shell.ShellController
import dev.odinportal.lumen.home.shell.signInEmulators
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** LumenDo: the RetroAchievements login for the emulators, in Connections and before a game (user, 2026-12-29). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class LumenDoEmulatorLoginTest {
    private val dolphin = "com.joeyos.dolphinemu"

    private fun panel(logins: EmulatorLoginsState, open: (Destination) -> Unit = {}, send: () -> Unit = {}) = connections(
        ConnectionsState(
            romm = dev.odinportal.lumen.core.romm.RomMState(), artServer = null, artServerDefault = null, steam = null,
            steamWebApiKey = null, steamAutoSync = true, retro = RaAccountState.SignedIn("dome"), steamGridDb = null,
            pc = dev.odinportal.lumen.core.pchost.PcHostState(), moonlight = false, emulatorLogins = logins,
        ),
        open, {}, {}, {}, {}, {}, {}, {}, sendLogins = send,
    ).single { it.item.key == ConnectionKeys.RETROACHIEVEMENTS }

    @Test
    fun thePanelAsksForThePasswordOnceThenSaysHowEachEmulatorIs() {
        var opened: Destination? = null
        var sent = 0
        val before = panel(EmulatorLoginsState(mapOf(dolphin to EmulatorLogin.WAITING)), open = { opened = it })
        assertTrue(before.facts.isEmpty())
        before.buttons.single { it.id == "emulators" }.run()
        assertEquals(Destination.EmulatorSignIn, opened)
        val after = panel(
            EmulatorLoginsState(mapOf(dolphin to EmulatorLogin.SIGNED_IN, "com.armsx2" to EmulatorLogin.OPEN), hasToken = true),
            send = { sent++ },
        )
        assertEquals(listOf("DolphinCS" to "Signed in", "ARMSX2" to "Open: close it first"), after.facts)
        after.buttons.single { it.id == "emulators" }.run()
        assertEquals(1, sent)
        assertEquals("Disconnect", after.buttons.last().label)
        // no root, or no emulator Lumen can sign in
        assertFalse(panel(EmulatorLoginsState()).buttons.any { it.id == "emulators" })
    }

    private class Logins : EmulatorLogins {
        override val state = MutableStateFlow(EmulatorLoginsState())
        val gate = CompletableDeferred<Unit>()
        var waiting = true
        var password: String? = null
        override fun refresh() = Unit
        override suspend fun signIn(password: String) {
            if (password == "wrong") throw RaException("No")
            this.password = password
        }
        override suspend fun sendAll() = Unit
        override fun waits(packageName: String) = waiting && packageName == "com.joeyos.dolphinemu"
        override suspend fun beforeLaunch(packageName: String) {
            gate.await()
            waiting = false
        }
    }

    @Test
    fun aGameWaitsForItsEmulatorsLogin() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        try {
            val game = fakeGame(1, GameSource.EMULATION).copy(packageName = dolphin)
            val logins = Logins()
            val shell = FakeShell(games = listOf(game), scope = scope, emulatorLogins = logins)
            val controller = ShellController(shell.deps, startWithOnboarding = false)
            controller.launch(game)
            controller.launch(game)
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(shell.launcher.launched.isEmpty())
            logins.gate.complete(Unit)
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(listOf(game), shell.launcher.launched)
            var error: String? = "none"
            controller.signInEmulators("wrong") { error = it }
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals("No", error)
            controller.signInEmulators("right") { error = it }
            shadowOf(Looper.getMainLooper()).idle()
            assertNull(error)
            assertEquals("right", logins.password)
        } finally {
            scope.cancel()
        }
    }
}
