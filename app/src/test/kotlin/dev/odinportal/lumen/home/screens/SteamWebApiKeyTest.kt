package dev.odinportal.lumen.home.screens

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.view.KeyEvent
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import dev.odinportal.lumen.core.metadata.CredentialState
import dev.odinportal.lumen.core.steam.SteamAccountState
import dev.odinportal.lumen.home.fakes.FakeShell
import dev.odinportal.lumen.home.fakes.FakeSteamAccount
import dev.odinportal.lumen.home.fakes.fakeGame
import dev.odinportal.lumen.home.input.InputRouter
import dev.odinportal.lumen.home.shell.Destination
import dev.odinportal.lumen.home.shell.LumenShell
import dev.odinportal.lumen.home.shell.ShellController
import dev.odinportal.lumen.home.shell.setSteamWebApiKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import dev.odinportal.lumen.home.shell.currentBackup

/** The Steam Web API key: its row under the Steam account in Settings > Games, and its entry page, by controller and touch. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w832dp-h468dp-land-xhdpi")
class SteamWebApiKeyTest {
    @get:Rule
    val compose = createComposeRule()

    private val key = "0123456789ABCDEF0123456789abcdef"
    private var scope: CoroutineScope? = null
    private lateinit var shell: FakeShell
    private lateinit var controller: ShellController
    private lateinit var router: InputRouter

    @After
    fun tearDown() {
        if (scope != null) router.reset()
        scope?.cancel()
    }

    private fun start(steam: FakeSteamAccount = FakeSteamAccount(SteamAccountState.SignedIn("gaben", "76561198000000001", gameCount = 3))) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { this.scope = it }
        shell = FakeShell(games = listOf(fakeGame(1)), scope = scope, steam = steam)
        controller = ShellController(shell.deps, startWithOnboarding = false)
        controller.navigate(Destination.Settings)
        router = InputRouter(scope, swapConfirmBack = { false })
        router.sink = controller
        compose.setContent { LumenShell(controller, systemReducedMotion = true) }
        compose.waitForIdle()
    }

    private fun press(keyCode: Int) {
        compose.runOnUiThread {
            router.onKeyDown(keyCode)
            router.onKeyUp(keyCode)
        }
        compose.waitForIdle()
    }

    @Test
    fun theEntryPageOpensSteamsKeyPageAndPasteSavesTheKey() {
        start()
        compose.runOnUiThread { controller.navigate(Destination.SteamWebApiKey) }
        compose.waitForIdle()
        compose.onNodeWithTag(SteamWebApiKeyKeys.QR).assertExists()
        compose.onNodeWithText("steamcommunity.com/dev/apikey").assertExists()
        compose.onNodeWithText(STEAM_WEB_API_KEY_ABOUT).assertExists()

        press(KeyEvent.KEYCODE_BUTTON_A)
        assertEquals(listOf(STEAM_WEB_API_KEY_URL), shell.systemActions.openedUrls)

        val context = ApplicationProvider.getApplicationContext<Application>()
        compose.runOnUiThread {
            context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("key", " $key\n"))
        }
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithTag(SteamWebApiKeyKeys.PASTE).assertIsFocused()
        // a whole key pasted saves at once, no Save press (user, 2026-12-07)
        press(KeyEvent.KEYCODE_BUTTON_A)

        assertEquals(key, shell.steam.storedWebApiKey)
        assertEquals(Destination.Settings, controller.navigator.current.destination)
    }

    @Test
    fun aMalformedKeyIsRefusedByTouch() {
        start()
        compose.runOnUiThread { controller.navigate(Destination.SteamWebApiKey) }
        compose.waitForIdle()
        assertEquals(Destination.SteamWebApiKey, controller.navigator.current.destination)

        compose.onNodeWithTag(SteamWebApiKeyKeys.FIELD).performTextInput("not-a-key")
        compose.onNodeWithTag(SteamWebApiKeyKeys.SAVE).performClick()
        compose.waitForIdle()

        assertNull(shell.steam.storedWebApiKey)
        assertEquals(Destination.SteamWebApiKey, controller.navigator.current.destination)
        compose.onNodeWithText("A Steam Web API key is 32 characters: digits 0-9 and letters A-F.").assertExists()
    }

    @Test
    fun anEmptyClipboardSaysWhereToCopyTheKey() {
        start()
        compose.runOnUiThread { controller.navigate(Destination.SteamWebApiKey) }
        compose.waitForIdle()
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        press(KeyEvent.KEYCODE_BUTTON_A)
        compose.onNodeWithText("The clipboard is empty. Copy the key on steamcommunity.com first.").assertExists()
    }

    @Test
    fun removeForgetsTheKey() {
        val steam = FakeSteamAccount(SteamAccountState.SignedIn("gaben", "76561198000000001", gameCount = 3))
        start(steam)
        compose.runOnUiThread { kotlinx.coroutines.runBlocking { steam.setWebApiKey(key) } }
        compose.runOnUiThread { controller.setSteamWebApiKey(null) }
        compose.waitForIdle()

        assertNull(steam.storedWebApiKey)
        assertEquals(CredentialState.ABSENT, steam.webApiKey.value)
    }

    @Test
    fun aBackupNeverHoldsTheKey() {
        val steam = FakeSteamAccount(SteamAccountState.SignedIn("gaben", "76561198000000001", gameCount = 3))
        start(steam)
        compose.runOnUiThread { kotlinx.coroutines.runBlocking { steam.setWebApiKey(key) } }

        val json = controller.currentBackup().toJson()

        assertFalse(json.contains(key, ignoreCase = true))
        assertFalse(json.contains("webapi", ignoreCase = true))
    }
}
