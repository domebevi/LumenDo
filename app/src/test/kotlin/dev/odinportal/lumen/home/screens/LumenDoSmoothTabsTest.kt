package dev.odinportal.lumen.home.screens

import android.app.Application
import android.view.KeyEvent
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.junit4.createComposeRule
import coil3.request.transformations
import coil3.size.Dimension
import coil3.size.Size
import dev.odinportal.lumen.core.library.GameArtwork
import dev.odinportal.lumen.core.library.GameSource
import dev.odinportal.lumen.core.settings.UiSettings
import dev.odinportal.lumen.home.fakes.FakeShell
import dev.odinportal.lumen.home.fakes.fakeGame
import dev.odinportal.lumen.home.input.InputRouter
import dev.odinportal.lumen.home.shell.HomeMode
import dev.odinportal.lumen.home.shell.LumenShell
import dev.odinportal.lumen.home.shell.ShellController
import dev.odinportal.lumen.home.theme.Lumen
import dev.odinportal.lumen.home.theme.LumenScale
import dev.odinportal.lumen.home.theme.LumenTheme
import dev.odinportal.lumen.home.ui.ArtWarm
import dev.odinportal.lumen.home.ui.GameView
import dev.odinportal.lumen.home.ui.ROW_PREFETCH_COVERS
import dev.odinportal.lumen.home.ui.logoDecodePx
import dev.odinportal.lumen.home.ui.rowArtToWarm
import dev.odinportal.lumen.home.ui.warmRequest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * LumenDo (user 2026-12-13: changing source with L1 / R1 felt slow): the sources either side are warmed, a new row shows
 * its game without the settle, and quick presses move as many sources as were pressed.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w832dp-h468dp-land-xhdpi")
class LumenDoSmoothTabsTest {
    @get:Rule
    val compose = createComposeRule()

    private var scope: CoroutineScope? = null

    @After
    fun tearDown() {
        scope?.cancel()
    }

    @Test
    fun theNeighbourTabsAreNextThenPreviousEachOnce() {
        val tabs = listOf(SourceTab.GAMENATIVE, SourceTab.ALL, SourceTab.ANDROID, SourceTab.EMULATION)
        assertEquals(listOf(SourceTab.ANDROID, SourceTab.GAMENATIVE), neighbourTabs(tabs, SourceTab.ALL))
        assertEquals(listOf(SourceTab.ALL, SourceTab.EMULATION), neighbourTabs(tabs, SourceTab.GAMENATIVE))
        assertEquals(listOf(SourceTab.ANDROID), neighbourTabs(listOf(SourceTab.ALL, SourceTab.ANDROID), SourceTab.ALL))
        assertEquals(emptyList<HomeTab>(), neighbourTabs(listOf(SourceTab.ALL), SourceTab.ALL))
        assertEquals(emptyList<HomeTab>(), neighbourTabs(tabs, SourceTab.MOONLIGHT))
    }

    @Test
    fun aNewRowIsToldFromAStepAlongTheSameOne() {
        val change = RowChange()
        val first = listOf("a", "b")
        assertFalse("the first row shown", change.next(first))
        assertFalse("a step along it", change.next(first))
        assertFalse(change.lastWasNew)
        assertTrue("another source's row", change.next(listOf("c")))
        assertTrue(change.lastWasNew)
    }

    @Test
    fun aNeighbourRowWarmsItsFirstGamesBackgroundLogoAndTheCoversItOpensWith() {
        val row = (0 until 12).map { i ->
            GameView(fakeGame(i).copy(artwork = GameArtwork(coverUri = "/c$i", heroUri = "/h$i", logoUri = "/l$i")), null)
        }
        lateinit var scale: LumenScale
        compose.setContent {
            LumenTheme(UiSettings(reducedMotion = true), reducedMotion = true) { scale = Lumen.scale }
        }
        compose.waitForIdle()
        val warm = rowArtToWarm(row, HomeMode.SHELF, scale, 1920, 1080, logoPx = 900)
        assertEquals(ArtWarm("/h0", 1920, 1080), warm[0])
        assertEquals(ArtWarm("/l0", 900, 0, logo = true), warm[1])
        assertEquals((0 until ROW_PREFETCH_COVERS).map { "/c$it" }, warm.drop(2).map { it.model })
        assertTrue("no logo when logos are off", rowArtToWarm(row, HomeMode.SHELF, scale, 1920, 1080, logoPx = null).none { it.logo })
        assertTrue(rowArtToWarm(emptyList(), HomeMode.SHELF, scale, 1920, 1080, logoPx = 900).isEmpty())
    }

    @Test
    fun aWarmedLogoIsAskedForAsTheShelfAsksForIt() {
        val context = androidx.test.core.app.ApplicationProvider.getApplicationContext<Application>()
        val request = warmRequest(context, ArtWarm("/l0", 900, 0, logo = true))
        assertEquals(Size(Dimension(900), Dimension.Undefined), runBlocking { request.sizeResolver.size() })
        assertEquals(listOf("trimTransparent"), request.transformations.map { it.cacheKey })
        assertEquals(1080, logoDecodePx(720))
    }

    @Test
    fun aNewRowSettlesAtOnceAndAStepWaits() {
        val source = mutableStateOf("a")
        val immediate = booleanArrayOf(false)
        lateinit var settled: State<String>
        compose.mainClock.autoAdvance = false
        compose.setContent {
            settled = rememberSettledState(source, settleMillis = 150L, immediate = { immediate[0] }) { it }
        }
        compose.mainClock.advanceTimeByFrame()

        source.value = "b"
        Snapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeBy(50)
        assertEquals("a step waits for the focus to rest", "a", settled.value)
        compose.mainClock.advanceTimeBy(200)
        assertEquals("b", settled.value)

        immediate[0] = true
        source.value = "c"
        Snapshot.sendApplyNotifications()
        compose.mainClock.advanceTimeByFrame()
        assertEquals("a new row shows its game at once", "c", settled.value)
    }

    @Test
    fun twoQuickR1PressesMoveTwoSources() {
        val testScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate).also { scope = it }
        val shell = FakeShell(
            games = listOf(
                fakeGame(1),
                fakeGame(2, GameSource.GAMENATIVE),
                fakeGame(3, GameSource.DROIDDECK),
                fakeGame(4, GameSource.EMULATION),
            ),
            scope = testScope,
        )
        shell.preferences.setHomeMode(HomeMode.SHELF)
        val controller = ShellController(shell.deps, startWithOnboarding = false)
        val router = InputRouter(testScope, swapConfirmBack = { shell.preferences.swapConfirmBack.value })
        router.sink = controller
        compose.setContent { LumenShell(controller, systemReducedMotion = false) }
        compose.waitForIdle()
        fun r1() {
            router.onKeyDown(KeyEvent.KEYCODE_BUTTON_R1)
            router.onKeyUp(KeyEvent.KEYCODE_BUTTON_R1)
        }
        fun l1() {
            router.onKeyDown(KeyEvent.KEYCODE_BUTTON_L1)
            router.onKeyUp(KeyEvent.KEYCODE_BUTTON_L1)
        }
        fun settle() {
            compose.mainClock.advanceTimeBy(1_000)
            compose.waitForIdle()
        }
        // two presses, each after the home has caught up: where two sources on is
        compose.runOnUiThread { r1() }
        settle()
        val one = shell.preferences.lastHomeTab.value
        compose.runOnUiThread { r1() }
        settle()
        val two = shell.preferences.lastHomeTab.value
        assertNotEquals("R1 moves to another source", one, two)
        compose.runOnUiThread { l1() }
        settle()
        compose.runOnUiThread { l1() }
        settle()

        // the same two presses before the home recomposes
        compose.runOnUiThread {
            r1()
            r1()
        }
        settle()
        assertEquals("both presses count", two, shell.preferences.lastHomeTab.value)
        router.reset()
    }
}
