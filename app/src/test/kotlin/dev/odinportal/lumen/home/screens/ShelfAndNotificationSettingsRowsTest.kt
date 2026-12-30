package dev.odinportal.lumen.home.screens

import android.app.Application
import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import dev.odinportal.lumen.core.settings.NoticeTime
import dev.odinportal.lumen.core.settings.NotificationSettings
import dev.odinportal.lumen.core.settings.TrailerDelay
import dev.odinportal.lumen.core.settings.UiSettings
import dev.odinportal.lumen.home.fakes.FakeShell
import dev.odinportal.lumen.home.fakes.fakeGame
import dev.odinportal.lumen.home.input.InputRouter
import dev.odinportal.lumen.home.shell.Destination
import dev.odinportal.lumen.home.shell.LumenShell
import dev.odinportal.lumen.home.shell.ShellController
import dev.odinportal.lumen.home.ui.ChoiceListKeys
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

/** Settings > Spotlight and Notifications with the controller: every new row is reached, set and saved at once. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w832dp-h468dp-land-xhdpi")
class ShelfAndNotificationSettingsRowsTest {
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

    private fun focused(): String? = compose.onAllNodes(isFocused(), useUnmergedTree = true).fetchSemanticsNodes()
        .firstNotNullOfOrNull { it.config.getOrNull(SemanticsProperties.TestTag) }

    private val ui: UiSettings get() = shell.settings.state.value

    private fun openGroup(group: SettingsGroup) {
        // the groups stop at their ends: up to the top, then down to it
        repeat(SettingsGroup.entries.size) { if (focused() != group.key) press(KeyEvent.KEYCODE_DPAD_UP) }
        repeat(SettingsGroup.entries.size) { if (focused() != group.key) press(KeyEvent.KEYCODE_DPAD_DOWN) }
        assertEquals(group.key, focused())
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
    }

    private fun down(expected: String) {
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals(expected, focused())
    }

    /** A on a choice opens its list; [steps] down (or up) and A picks. */
    private fun pick(steps: Int) {
        press(KeyEvent.KEYCODE_BUTTON_A)
        compose.onNodeWithTag(ChoiceListKeys.LIST).assertExists()
        repeat(kotlin.math.abs(steps)) { press(if (steps > 0) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP) }
        press(KeyEvent.KEYCODE_BUTTON_A)
        compose.onNodeWithTag(ChoiceListKeys.LIST).assertDoesNotExist()
    }

    @Test
    fun everyKeyLivesInExactlyOneSection() {
        val keys = SETTINGS_LAYOUT.values.flatMap { sections -> sections.flatMap { it.keys } }
        assertEquals(keys.groupBy { it }.filterValues { it.size > 1 }.keys, emptySet<String>())
        assertFalse("default_home" in keys)
    }

    @Test
    fun everyNotificationRowIsReachedAndSetWithTheController() {
        openGroup(SettingsGroup.NOTIFICATIONS)
        assertEquals(NotificationSettingsKeys.SESSION_CARD, focused())
        press(KeyEvent.KEYCODE_BUTTON_A)
        assertFalse(ui.notifications.sessionCard)

        down(NotificationSettingsKeys.PROGRESS_CARDS)
        press(KeyEvent.KEYCODE_BUTTON_A)
        assertFalse(ui.notifications.progressCards)

        down("gamenative_downloads")
        // no update check in the tests: its row isn't offered
        compose.onNodeWithTag(NotificationSettingsKeys.UPDATE_CHECKS).assertDoesNotExist()

        down(NotificationSettingsKeys.SOUND)
        press(KeyEvent.KEYCODE_BUTTON_A)
        assertFalse(ui.notifications.sound)

        down(NotificationSettingsKeys.TIME)
        pick(1)
        assertEquals(NoticeTime.LONG, ui.notifications.time)
    }

    @Test
    fun theStartUpSoundSitsInStartUp() {
        assertEquals(SettingsGroup.START_UP, settingsGroupOf(SettingsKeys.START_UP_SOUND))
        openGroup(SettingsGroup.START_UP)
        repeat(30) { if (focused() != SettingsKeys.START_UP_SOUND) press(KeyEvent.KEYCODE_DPAD_DOWN) }
        assertEquals(SettingsKeys.START_UP_SOUND, focused())
        press(KeyEvent.KEYCODE_BUTTON_A)
        assertFalse(ui.startUpSound)
    }

    @Test
    fun changedListsTheNewRowsAndResetPutsThemBack() {
        compose.runOnUiThread {
            shell.settings.state.value = ui.copy(
                startUpSound = false,
                library = dev.odinportal.lumen.core.settings.LibrarySettings(genres = false, trailerDelay = TrailerDelay.S5),
                notifications = NotificationSettings(sessionCard = false, time = NoticeTime.SHORT),
            )
        }
        compose.waitForIdle()
        assertEquals(
            setOf(
                SettingsKeys.START_UP_SOUND, LibrarySettingsKeys.TRAILER_DELAY,
                LibrarySettingsKeys.GENRES, NotificationSettingsKeys.SESSION_CARD, NotificationSettingsKeys.TIME,
            ),
            changedShelfAndNotifications(ui),
        )
        // Settings opens on Home Screen; Changed is at the foot, above Search (user, 2026-12-07)
        repeat(SettingsGroup.entries.size) { if (focused() != SettingsGroup.CHANGED.key) press(KeyEvent.KEYCODE_DPAD_DOWN) }
        assertEquals(SettingsGroup.CHANGED.key, focused())
        compose.onNodeWithTag(LibrarySettingsKeys.TRAILER_DELAY).assertExists()

        compose.runOnUiThread { resetLumenSettings(controller) }
        compose.waitForIdle()
        assertEquals(dev.odinportal.lumen.core.settings.LibrarySettings(), ui.library)
        assertEquals(NotificationSettings(), ui.notifications)
        assertTrue(ui.startUpSound)
        compose.onNodeWithText("Nothing changed yet.").assertExists()
    }

    @Test
    fun whoIsPlayingShowsOnceTwoPeoplePlayAndTurnsTheQuestionOff() {
        // with the profiles in Users and Accounts (user, 2026-12-07)
        assertEquals(SettingsGroup.ACCOUNTS, settingsGroupOf(SettingsKeys.WHO_AT_START))
        openGroup(SettingsGroup.ACCOUNTS)
        compose.onNodeWithTag(SettingsKeys.WHO_AT_START).assertDoesNotExist()

        compose.runOnUiThread { kotlinx.coroutines.runBlocking { controller.profiles.add("Player 2", "selene") } }
        compose.waitForIdle()
        assertTrue(controller.profiles.askAtStart)
        repeat(6) { if (focused() != SettingsKeys.WHO_AT_START) press(KeyEvent.KEYCODE_DPAD_DOWN) }
        assertEquals(SettingsKeys.WHO_AT_START, focused())
        press(KeyEvent.KEYCODE_BUTTON_A)
        assertFalse(controller.profiles.askAtStart)
        assertEquals(setOf(SettingsKeys.WHO_AT_START), changedSettingsNow())

        compose.runOnUiThread { resetLumenSettings(controller) }
        compose.waitForIdle()
        assertTrue(controller.profiles.askAtStart)
    }

    /** What Changed holds with everything else as Lumen ships. */
    private fun changedSettingsNow(): Set<String> {
        val d = dev.odinportal.lumen.home.shell.ShellPreferenceDefaults
        return changedSettings(
            UiSettings(), null, d.SWAP_CONFIRM_BACK, d.INTERFACE_SOUNDS, d.SOUND_VOLUME, d.TRAILER_SOUND, null, d.GAME_SONGS,
            d.SONGS_WITHOUT_TRAILERS, d.MUSIC_VOLUME, d.BATTERY_SAVER, d.REFRESH_POLICY,
            askAtStart = controller.profiles.book.askAtStart,
        )
    }

    @Test
    fun searchFindsTheNewRows() {
        val items = listOf(
            SettingsItem.Toggle(LibrarySettingsKeys.GENRES, "Genres", checked = true, onToggle = {}),
            SettingsItem.Toggle(NotificationSettingsKeys.SOUND, "Notification sound", checked = true, onToggle = {}),
        )
        assertEquals(listOf(LibrarySettingsKeys.GENRES), findSettings(items, "genres").map { it.key })
        assertEquals("Look · Info", findSettings(items, "genres").single().where)
        assertEquals("Notifications", findSettings(items, "notification sound").single().where)
    }
}
