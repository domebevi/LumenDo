package dev.odinportal.lumen.home.screens

import android.app.Application
import android.view.KeyEvent
import androidx.compose.ui.test.junit4.createComposeRule
import dev.odinportal.lumen.core.settings.UiSettings
import dev.odinportal.lumen.home.fakes.FakeShell
import dev.odinportal.lumen.home.fakes.fakeGame
import dev.odinportal.lumen.home.input.InputRouter
import dev.odinportal.lumen.home.shell.Destination
import dev.odinportal.lumen.home.shell.LumenShell
import dev.odinportal.lumen.home.shell.ShellController
import dev.odinportal.lumen.home.shell.ShellPreferenceDefaults
import dev.odinportal.lumen.home.ui.SettingsItem
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** D-4: Settings > Sound & music > Background music, on as Lumen ships, reached and set with the controller. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w832dp-h468dp-land-xhdpi")
class BackgroundMusicSettingsRowTest {
    @get:Rule
    val compose = createComposeRule()

    private lateinit var scope: CoroutineScope
    private lateinit var shell: FakeShell
    private lateinit var controller: ShellController
    private lateinit var router: InputRouter

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        shell = FakeShell(games = (1..3).map { fakeGame(it) }, scope = scope)
        controller = ShellController(shell.deps, startWithOnboarding = false)
        controller.navigate(Destination.Settings)
        router = InputRouter(scope, swapConfirmBack = { false })
        router.sink = controller
        compose.setContent { LumenShell(controller, systemReducedMotion = true) }
        compose.waitForIdle()
    }

    @After
    fun tearDown() {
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

    @Test
    fun theSwitchSitsUnderSoundAndTurnsTheMusicOff() {
        assertTrue(ShellPreferenceDefaults.BACKGROUND_MUSIC)
        compose.showSettingsRow(SettingsKeys.BACKGROUND_MUSIC)
        compose.focusSettingsRow(SettingsKeys.BACKGROUND_MUSIC)
        press(KeyEvent.KEYCODE_BUTTON_A)
        assertFalse(shell.preferences.backgroundMusic.value)
        assertFalse(controller.ambient.inputs.enabled)
        assertEquals(setOf(SettingsKeys.BACKGROUND_MUSIC), changedNow())

        // Reset turns it back on
        compose.runOnUiThread { resetLumenSettings(controller) }
        compose.waitForIdle()
        assertTrue(shell.preferences.backgroundMusic.value)
        assertTrue(changedNow().isEmpty())
    }

    @Test
    fun searchFindsItUnderSound() {
        val items = listOf(SettingsItem.Toggle(SettingsKeys.BACKGROUND_MUSIC, "Background music", checked = true, onToggle = {}))
        assertEquals("Sound · Menus", findSettings(items, "background music").single().where)
        assertEquals(listOf(SettingsKeys.BACKGROUND_MUSIC), findSettings(items, "music").map { it.key })
    }

    private fun changedNow(): Set<String> {
        val d = ShellPreferenceDefaults
        return changedSettings(
            UiSettings(), null, d.SWAP_CONFIRM_BACK, d.INTERFACE_SOUNDS, d.SOUND_VOLUME, d.TRAILER_SOUND, null, d.GAME_SONGS,
            d.SONGS_WITHOUT_TRAILERS, d.MUSIC_VOLUME, d.BATTERY_SAVER, d.REFRESH_POLICY,
            askAtStart = controller.profiles.book.askAtStart,
            backgroundMusic = shell.preferences.backgroundMusic.value,
        )
    }
}
