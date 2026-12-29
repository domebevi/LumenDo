package dev.odinportal.lumen.home.screens

import dev.odinportal.lumen.home.theme.SeleneWallpapers
import dev.odinportal.lumen.core.settings.UiSettings
import dev.odinportal.lumen.core.settings.Look
import dev.odinportal.lumen.core.settings.HomeBackground
import dev.odinportal.lumen.core.settings.BaseTone
import dev.odinportal.lumen.core.settings.Accent
import android.app.Application
import android.view.KeyEvent
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import dev.odinportal.lumen.home.fakes.FakeShell
import dev.odinportal.lumen.home.fakes.fakeGame
import dev.odinportal.lumen.home.input.InputRouter
import dev.odinportal.lumen.home.shell.Destination
import dev.odinportal.lumen.home.ui.ChoiceListKeys
import dev.odinportal.lumen.home.shell.LumenShell
import dev.odinportal.lumen.home.shell.ShellController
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

/** Settings (user, 2026-12-29): the categories always on the left; Right or A goes into the rows, Left / Right change a value, B goes back a step. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w832dp-h468dp-land-xhdpi")
class SettingsNavigationTest {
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

    /** Up / Down along the categories from the focused one to [target]. */
    private fun toGroup(target: SettingsGroup) {
        val from = SettingsGroup.fromKey(focusedTag()) ?: error("no category focused: ${focusedTag()}")
        val key = if (target.ordinal > from.ordinal) KeyEvent.KEYCODE_DPAD_DOWN else KeyEvent.KEYCODE_DPAD_UP
        repeat(SettingsGroup.CATEGORIES.size) { if (focusedTag() != target.key) press(key) }
        compose.onNodeWithTag(target.key).assertIsFocused()
    }

    @Test
    fun opensOnLookAndMovingAlongTheCategoriesShowsTheirRowsBesideThem() {
        compose.onNodeWithTag(SettingsGroup.LOOK.key).assertIsFocused()
        compose.onNodeWithTag(SettingsKeys.ACCENT).assertExists()
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithTag(SettingsGroup.GAMES.key).assertIsFocused()
        compose.onNodeWithTag(FolderSettingsKeys.GAMES).assertExists()
        compose.onNodeWithTag(SettingsKeys.ACCENT).assertDoesNotExist()
        // the categories stay in view with the focus in the rows
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        for (category in SettingsGroup.CATEGORIES) compose.onNodeWithTag(category.key).assertExists()
    }

    @Test
    fun theCategoriesStopAtTheirEnds() {
        press(KeyEvent.KEYCODE_DPAD_UP)
        compose.onNodeWithTag(SettingsGroup.LOOK.key).assertIsFocused()
        toGroup(SettingsGroup.SYSTEM)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithTag(SettingsGroup.SYSTEM.key).assertIsFocused()
    }

    @Test
    fun lbAndRbChangeCategoryRoundAndKeepTheSideTheFocusIsOn() {
        press(KeyEvent.KEYCODE_BUTTON_L1)
        compose.onNodeWithTag(SettingsGroup.SYSTEM.key).assertIsFocused()
        press(KeyEvent.KEYCODE_BUTTON_R1)
        compose.onNodeWithTag(SettingsGroup.LOOK.key).assertIsFocused()
        toGroup(SettingsGroup.CONNECTIONS)
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        press(KeyEvent.KEYCODE_BUTTON_R1)
        compose.onNodeWithTag("music_volume").assertIsFocused()
    }

    @Test
    fun aPageOpensFromItsRowAndBGoesBackAStepAtATime() {
        toGroup(SettingsGroup.SYSTEM)
        press(KeyEvent.KEYCODE_BUTTON_A)
        compose.onNodeWithTag(SettingsGroup.PROFILES.pageKey).assertIsFocused()
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithTag(SettingsGroup.ACCESSIBILITY.pageKey).assertIsFocused()
        press(KeyEvent.KEYCODE_BUTTON_A)
        compose.onNodeWithTag("text_size").assertIsFocused()
        compose.onNodeWithTag(SettingsGroup.PROFILES.pageKey).assertDoesNotExist()

        press(KeyEvent.KEYCODE_BUTTON_B)
        compose.onNodeWithTag(SettingsGroup.ACCESSIBILITY.pageKey).assertIsFocused()
        press(KeyEvent.KEYCODE_BUTTON_B)
        compose.onNodeWithTag(SettingsGroup.SYSTEM.key).assertIsFocused()
        assertEquals(Destination.Settings, controller.navigator.current.destination)
        press(KeyEvent.KEYCODE_BUTTON_B)
        assertEquals(Destination.Home, controller.navigator.current.destination)
    }

    @Test
    fun leftAndRightChangeAValueStopAtTheEndsAndNeverLeaveTheRows() {
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithTag(SettingsKeys.BASE).assertIsFocused()
        press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertEquals(BaseTone.BLACK, look.base)
        repeat(3) { press(KeyEvent.KEYCODE_DPAD_RIGHT) }
        assertEquals(BaseTone.TINTED, look.base)
        // A goes to the next one, round to the first: every option is in sight, so no list opens
        press(KeyEvent.KEYCODE_BUTTON_A)
        assertEquals(BaseTone.BLACK, look.base)
        compose.onNodeWithTag(ChoiceListKeys.LIST).assertDoesNotExist()
        compose.onNodeWithTag(SettingsKeys.BASE).assertIsFocused()

        // back on the row left
        press(KeyEvent.KEYCODE_BUTTON_B)
        compose.onNodeWithTag(SettingsGroup.LOOK.key).assertIsFocused()
        press(KeyEvent.KEYCODE_BUTTON_A)
        compose.onNodeWithTag(SettingsKeys.BASE).assertIsFocused()
    }

    private val look: Look get() = shell.settings.state.value.look

    /** Picture's page and the shade are there only when the background has a use for them. */
    @Test
    fun theBackgroundShowsOnlyTheRowsItNeeds() {
        compose.showSettingsRow(LibrarySettingsKeys.BACKGROUND_SHADE)
        compose.onNodeWithTag(SettingsGroup.PICTURE.pageKey).assertDoesNotExist()
        shell.settings.state.value = UiSettings(look = Look(background = HomeBackground.COLOUR))
        compose.waitForIdle()
        compose.onNodeWithTag(LibrarySettingsKeys.BACKGROUND_SHADE).assertDoesNotExist()
        shell.settings.state.value = UiSettings(look = Look(background = HomeBackground.PICTURE))
        compose.waitForIdle()
        compose.showSettingsRow(SettingsGroup.PICTURE.pageKey)
        compose.showSettingsRow(LibrarySettingsKeys.BACKGROUND_SHADE)
    }

    /** The pictures are a grid: Left / Right along a row, Up / Down keep the column, A uses the one focused. */
    @Test
    fun aPictureIsChosenFromTheGrid() {
        shell.settings.state.value = UiSettings(look = Look(background = HomeBackground.PICTURE))
        compose.waitForIdle()
        compose.showSettingsRow(SettingsKeys.PICTURES + "0")
        compose.onNodeWithTag("shuffle_wallpapers").performClick()
        compose.waitForIdle()
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithTag(SettingsKeys.PICTURES + "0").assertIsFocused()
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals("nothing changes until A", null, look.picture)
        press(KeyEvent.KEYCODE_BUTTON_A)
        assertEquals(SeleneWallpapers.all[3], look.picture)
    }

    @Test
    fun xShowsTheHomeAndSettingsReopensWhereItWas() {
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_BUTTON_X)
        assertEquals(Destination.Home, controller.navigator.current.destination)
        compose.runOnUiThread { controller.navigate(Destination.Settings) }
        compose.waitForIdle()
        compose.onNodeWithTag(SettingsKeys.BASE).assertIsFocused()
    }

    @Test
    fun ySearchesFromAnywhereAndClosingItGoesBackToTheRow() {
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_BUTTON_Y)
        compose.onNodeWithTag(SettingsSearchKeys.FIELD).performTextInput("qq")
        compose.mainClock.advanceTimeBy(200) // the search's settle
        compose.waitForIdle()
        compose.onNodeWithText("No setting matches that.").assertExists()
        // (B puts the keyboard away first when it is up)
        repeat(2) { if (SettingsSearchKeys.FIELD in tags()) press(KeyEvent.KEYCODE_BUTTON_B) }
        assertEquals(Destination.Settings, controller.navigator.current.destination)
        compose.onNodeWithTag(SettingsKeys.BASE).assertIsFocused()
    }

    private fun tags(): Set<String> = compose.onAllNodes(androidx.compose.ui.test.hasTestTag(SettingsSearchKeys.FIELD)).fetchSemanticsNodes()
        .map { SettingsSearchKeys.FIELD }.toSet()

    /** QA 2026-12-05: scrolling down a group left its top row half cut off under the group's name. */
    @Test
    fun scrollingDownNeverLeavesTheTopRowHalfCutOff() {
        compose.onNodeWithTag(SettingsGroup.LOOK.key).assertIsFocused()
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        repeat(14) { step ->
            press(KeyEvent.KEYCODE_DPAD_DOWN)
            compose.mainClock.advanceTimeBy(1_000)
            compose.waitForIdle()
            val list = compose.onNodeWithTag(dev.odinportal.lumen.home.ui.SETTINGS_ROWS_TAG, useUnmergedTree = true).fetchSemanticsNode()
            val top = list.positionInRoot.y
            // scrolled to its end, the last row rests on the list's foot (user, 2026-12-07: no gap under it), and the row
            // at the top is where the end puts it
            val range = list.config[androidx.compose.ui.semantics.SemanticsProperties.VerticalScrollAxisRange]
            if (range.value() >= range.maxValue() - 1f) return@repeat
            list.children.forEach { row ->
                val rowTop = row.positionInRoot.y
                val rowBottom = rowTop + row.size.height
                assertFalse("after Down ${step + 1} a row runs from $rowTop to $rowBottom across the list's top ($top)", rowTop < top - 1f && rowBottom > top + 1f)
            }
        }
    }

    @Test
    fun aGroupsRowsGoRoundOnAFreshPressButAHeldOneStopsAtTheEnd() {
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithTag(SettingsKeys.ACCENT).assertIsFocused()
        press(KeyEvent.KEYCODE_DPAD_UP)
        val last = focusedTag()
        assertTrue("Up on the first row goes to the last one: $last", last != null && last != SettingsKeys.ACCENT && SettingsGroup.fromKey(last) == null)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithTag(SettingsKeys.ACCENT).assertIsFocused()
        // held: the repeats stop on the first row
        compose.runOnUiThread { controller.onAction(dev.odinportal.lumen.home.input.InputAction.UP, isRepeat = true) }
        compose.waitForIdle()
        compose.onNodeWithTag(SettingsKeys.ACCENT).assertIsFocused()
        press(KeyEvent.KEYCODE_DPAD_UP)
        assertEquals(last, focusedTag())
        compose.runOnUiThread { controller.onAction(dev.odinportal.lumen.home.input.InputAction.DOWN, isRepeat = true) }
        compose.waitForIdle()
        assertEquals("a held Down stops on the last row", last, focusedTag())
    }

    @Test
    fun searchFindsASettingByNameAndOpensItsGroupOnIt() {
        press(KeyEvent.KEYCODE_BUTTON_Y)
        compose.onNodeWithText("Find a setting").assertExists()

        compose.onNodeWithTag(SettingsSearchKeys.FIELD).assertIsFocused()
        compose.onNodeWithTag(SettingsSearchKeys.FIELD).performTextInput("base")
        compose.mainClock.advanceTimeBy(200) // the search's settle
        compose.waitForIdle()
        compose.onNodeWithTag(SettingsSearchKeys.hit(SettingsKeys.BASE)).assertExists()

        // Down puts the keyboard away and goes into the matches, A opens the first
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_BUTTON_A)
        compose.onNodeWithText("Find a setting").assertDoesNotExist()
        compose.onNodeWithTag(SettingsKeys.BASE).assertIsFocused()
        compose.onNodeWithText("Colour").assertExists()
    }

    /** QA 2026-12-05: a setting opened from the search left its section's title half cut off under the group's name. */
    @Test
    fun aSettingOpenedFromTheSearchLeavesNoTitleHalfCutOff() {
        press(KeyEvent.KEYCODE_BUTTON_Y)
        compose.onNodeWithTag(SettingsSearchKeys.FIELD).performTextInput("trailer cache")
        compose.mainClock.advanceTimeBy(200) // the search's settle
        compose.waitForIdle()
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_BUTTON_A)
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        compose.onNodeWithTag(DownloadSettingsKeys.TRAILER_CACHE).assertIsFocused()
        val list = compose.onNodeWithTag(dev.odinportal.lumen.home.ui.SETTINGS_ROWS_TAG, useUnmergedTree = true).fetchSemanticsNode()
        val top = list.positionInRoot.y
        val rows = compose.onAllNodes(androidx.compose.ui.test.hasAnyAncestor(androidx.compose.ui.test.hasTestTag(dev.odinportal.lumen.home.ui.SETTINGS_ROWS_TAG)), useUnmergedTree = true)
            .fetchSemanticsNodes()
        rows.forEach { node ->
            val nodeTop = node.positionInRoot.y
            val nodeBottom = nodeTop + node.size.height
            assertFalse("something runs from $nodeTop to $nodeBottom across the list's top ($top)", nodeTop < top - 1f && nodeBottom > top + 1f)
        }
    }

    @Test
    fun aNumberMovesAlongItsSliderWithLeftAndRightAndStopsAtTheEnds() {
        toGroup(SettingsGroup.SOUND)
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        compose.onNodeWithTag("music_volume").assertIsFocused()
        assertEquals(50, shell.preferences.musicVolume.value)

        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals(75, shell.preferences.musicVolume.value)
        repeat(2) { press(KeyEvent.KEYCODE_DPAD_RIGHT) }
        assertEquals(100, shell.preferences.musicVolume.value)
        press(KeyEvent.KEYCODE_BUTTON_A)
        assertEquals(100, shell.preferences.musicVolume.value)
        compose.onNodeWithTag(ChoiceListKeys.LIST).assertDoesNotExist()

        repeat(5) { press(KeyEvent.KEYCODE_DPAD_LEFT) }
        assertEquals(0, shell.preferences.musicVolume.value)
        compose.onNodeWithText("Off").assertExists()
        compose.onNodeWithTag("music_volume").assertIsFocused()
    }

    @Test
    fun resetAsksFirstThenPutsLumensSettingsBackAndKeepsTheRest() {
        val folder = "content://com.android.externalstorage.documents/tree/primary%3AGameNative"
        shell.library.folder.value = folder
        shell.settings.state.value = UiSettings(look = Look(Accent.RED, BaseTone.DARK), reducedMotion = true)
        shell.preferences.setMusicVolume(0)
        shell.preferences.setGameSongs(false)
        compose.waitForIdle()

        compose.showSettingsRow(SettingsKeys.RESET)
        compose.onNodeWithTag(SettingsKeys.RESET).performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Reset LumenDo settings?").assertExists()
        // the safe answer first
        press(KeyEvent.KEYCODE_BUTTON_A)
        assertEquals(0, shell.preferences.musicVolume.value)

        compose.onNodeWithTag(SettingsKeys.RESET).performClick()
        compose.waitForIdle()
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        press(KeyEvent.KEYCODE_BUTTON_A)
        assertEquals(dev.odinportal.lumen.home.shell.ShellPreferenceDefaults.MUSIC_VOLUME, shell.preferences.musicVolume.value)
        assertEquals(dev.odinportal.lumen.home.shell.ShellPreferenceDefaults.GAME_SONGS, shell.preferences.gameSongs.value)
        val ui = shell.settings.state.value
        assertEquals(false, ui.reducedMotion)
        assertEquals(Look(Accent.RED, BaseTone.DARK), ui.look)
        assertEquals(folder, shell.library.folder.value)
    }

    @Test
    fun reopenedSettingsComeBackToTheGroupLeft() {
        toGroup(SettingsGroup.SOUND)
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.onNodeWithTag(SettingsKeys.EFFECTS).assertIsFocused()

        press(KeyEvent.KEYCODE_BUTTON_B)
        press(KeyEvent.KEYCODE_BUTTON_B)
        compose.runOnUiThread { controller.navigate(Destination.Settings) }
        compose.waitForIdle()
        compose.onNodeWithTag(SettingsGroup.SOUND.key).assertIsFocused()
        compose.onNodeWithTag("music_volume").assertExists()
    }

    @Test
    fun aRowLeftForAnotherScreenIsFocusedOnTheWayBack() {
        compose.showSettingsRow(SettingsKeys.HIDDEN_GAMES)
        compose.onNodeWithTag(SettingsKeys.HIDDEN_GAMES).performClick()
        compose.waitForIdle()
        assertEquals(Destination.HiddenGames, controller.navigator.current.destination)

        press(KeyEvent.KEYCODE_BUTTON_B)
        assertEquals(Destination.Settings, controller.navigator.current.destination)
        compose.onNodeWithTag(SettingsKeys.HIDDEN_GAMES).assertIsFocused()
    }

    /** QA 2026-12-05: a first row opened from the search had its section title scrolled away. */
    @Test
    fun aFirstRowOpenedFromTheSearchShowsItsSectionTitle() {
        press(KeyEvent.KEYCODE_BUTTON_Y)
        compose.onNodeWithTag(SettingsSearchKeys.FIELD).performTextInput("music")
        compose.mainClock.advanceTimeBy(200) // the search's settle
        compose.waitForIdle()
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        press(KeyEvent.KEYCODE_BUTTON_A)
        compose.mainClock.advanceTimeBy(1_000)
        compose.waitForIdle()
        compose.onNodeWithTag("music_volume").assertIsFocused()
        val list = compose.onNodeWithTag(dev.odinportal.lumen.home.ui.SETTINGS_ROWS_TAG, useUnmergedTree = true).fetchSemanticsNode()
        val title = compose.onNodeWithText("Volume").fetchSemanticsNode()
        assertTrue("the title (${title.positionInRoot.y}) shows below the list's top (${list.positionInRoot.y})", title.positionInRoot.y >= list.positionInRoot.y - 1f)
    }

    private fun focusedTag(): String? = compose.onAllNodes(androidx.compose.ui.test.isFocused(), useUnmergedTree = true).fetchSemanticsNodes()
        .firstNotNullOfOrNull { it.config.getOrElseNullable(androidx.compose.ui.semantics.SemanticsProperties.TestTag) { null } }

    private fun quick(keyCode: Int) {
        compose.runOnUiThread {
            router.onKeyDown(keyCode)
            router.onKeyUp(keyCode)
        }
    }

    @Test
    fun rightThenBFasterThanAFrameEndsOnTheCategories() {
        quick(KeyEvent.KEYCODE_DPAD_RIGHT)
        quick(KeyEvent.KEYCODE_BUTTON_B)
        compose.waitForIdle()
        assertEquals(SettingsGroup.LOOK.key, focusedTag())
    }

    @Test
    fun rightThenDownFasterThanAFrameEndsOnTheSecondRow() {
        quick(KeyEvent.KEYCODE_DPAD_RIGHT)
        quick(KeyEvent.KEYCODE_DPAD_DOWN)
        compose.waitForIdle()
        assertEquals(SettingsKeys.BASE, focusedTag())
    }
}
