package dev.odinportal.lumen.home.screens

import android.app.Application
import android.view.KeyEvent
import androidx.compose.ui.test.junit4.createComposeRule
import dev.odinportal.lumen.core.steam.SteamAccountState
import dev.odinportal.lumen.home.fakes.FakeShell
import dev.odinportal.lumen.home.fakes.FakeSteamAccount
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
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import dev.odinportal.lumen.home.shell.reloadSteamGames

/** Settings > Users and Accounts' Steam update switch and profile rows (user, 2026-12-07). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w832dp-h468dp-land-xhdpi")
class AccountSettingsTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var scope: CoroutineScope
    private lateinit var shell: FakeShell
    private lateinit var controller: ShellController
    private lateinit var router: InputRouter
    private val steam = FakeSteamAccount(SteamAccountState.SignedIn("Player", "1", 3))

    private fun start(settings: Boolean = true) {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        shell = FakeShell(games = (1..3).map { fakeGame(it) }, scope = scope, steam = steam)
        controller = ShellController(shell.deps, startWithOnboarding = false)
        if (settings) controller.navigate(Destination.Settings)
        router = InputRouter(scope, swapConfirmBack = { false }).also { it.sink = controller }
        compose.setContent { LumenShell(controller, systemReducedMotion = true) }
        compose.waitForIdle()
    }

    @After
    fun tearDown() {
        if (::router.isInitialized) router.reset()
        if (::scope.isInitialized) scope.cancel()
    }

    private fun press(keyCode: Int) {
        compose.runOnUiThread {
            router.onKeyDown(keyCode)
            router.onKeyUp(keyCode)
        }
        compose.waitForIdle()
    }

    @Test
    fun withAutomaticUpdatesOffTheLibraryRefreshDoesNotFetchSteamGames() {
        start()
        compose.runOnUiThread { controller.refreshLibrary() }
        assertEquals(listOf(false), steam.syncs)

        compose.runOnUiThread { controller.updateSettings { it.copy(steamAutoSync = false) } }
        compose.runOnUiThread { controller.refreshLibrary() }
        assertEquals("no automatic fetch", listOf(false), steam.syncs)
        assertTrue(SettingsKeys.STEAM_AUTO_SYNC in changedShelfAndNotifications(shell.settings.state.value))

        // A on the account still reloads them
        compose.runOnUiThread { controller.reloadSteamGames() }
        assertEquals(listOf(false, true), steam.syncs)
    }

    @Test
    fun profilesOpenWhosPlayingAndYourProfileItsEditor() {
        start()
        compose.runOnUiThread { controller.profiles.ensureFirst() }
        compose.waitForIdle()
        compose.showSettingsRow(SettingsKeys.PROFILES)
        compose.focusSettingsRow(SettingsKeys.PROFILES)
        press(KeyEvent.KEYCODE_BUTTON_A)
        assertEquals(Destination.Who(), controller.navigator.current.destination)
        press(KeyEvent.KEYCODE_BUTTON_B)

        // back in the Profiles page
        compose.focusSettingsRow(SettingsKeys.PROFILE_EDIT)
        press(KeyEvent.KEYCODE_BUTTON_A)
        assertEquals(Destination.ProfileEdit(controller.profiles.active?.id), controller.navigator.current.destination)
    }
}
