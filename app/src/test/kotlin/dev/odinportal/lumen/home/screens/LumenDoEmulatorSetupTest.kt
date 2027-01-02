package dev.odinportal.lumen.home.screens

import android.app.Application
import android.view.KeyEvent
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import dev.odinportal.lumen.core.emulators.BiosGift
import dev.odinportal.lumen.core.emulators.EmulatorPlan
import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.home.fakes.FakeShell
import dev.odinportal.lumen.home.input.InputRouter
import dev.odinportal.lumen.home.shell.Destination
import dev.odinportal.lumen.home.shell.LumenShell
import dev.odinportal.lumen.home.shell.ShellController
import dev.odinportal.lumen.home.ui.SettingsItem
import dev.odinportal.lumen.home.update.CatalogApp
import dev.odinportal.lumen.home.update.EmulatorCatalog
import dev.odinportal.lumen.home.update.EmulatorInstalls
import dev.odinportal.lumen.home.update.EmulatorSetup
import dev.odinportal.lumen.home.update.InstallEnd
import dev.odinportal.lumen.home.update.InstallStep
import dev.odinportal.lumen.home.update.SetupNext
import dev.odinportal.lumen.privileged.PrivilegedApi
import dev.odinportal.lumen.privileged.PrivilegedState
import dev.odinportal.lumen.privileged.ServiceInfo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** LumenDo (user, 2027-01-01): the recommended emulators on a new console, one step after the other. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w832dp-h468dp-land-xhdpi")
class LumenDoEmulatorSetupTest {
    @get:Rule
    val compose = createComposeRule()

    private val installed = mutableMapOf<String, String>()
    private val passed = mutableSetOf<String>()
    private val asked = mutableListOf<String>()
    private val cancelled = mutableSetOf("Artemis")
    private val installs = object : EmulatorInstalls {
        override val steps = MutableStateFlow<Map<String, InstallStep>>(emptyMap())
        override fun installedVersion(packageName: String): String? = installed[packageName]
        override fun isPassed(packageName: String): Boolean = packageName in passed
        override fun install(app: CatalogApp, onEnd: (InstallEnd) -> Unit) {
            asked += app.name
            val done = app.name !in cancelled
            if (done) installed[app.packageName] = "1" else passed += app.packageName
            onEnd(InstallEnd(app, done, if (done) "Installed" else "The install was cancelled.", cancelled = !done))
        }
    }

    private lateinit var scope: CoroutineScope
    private lateinit var shell: FakeShell
    private lateinit var controller: ShellController
    private lateinit var router: InputRouter

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        shell = FakeShell(games = emptyList(), scope = scope, emulatorInstalls = installs)
        controller = ShellController(shell.deps, startWithOnboarding = false)
        router = InputRouter(scope, swapConfirmBack = { false })
        router.sink = controller
    }

    @After
    fun tearDown() {
        router.reset()
        scope.cancel()
    }

    private fun show(destination: Destination) {
        compose.setContent { LumenShell(controller, systemReducedMotion = true) }
        compose.runOnUiThread { controller.navigate(destination) }
        compose.waitForIdle()
    }

    private fun press(keyCode: Int) {
        compose.runOnUiThread {
            router.onKeyDown(keyCode)
            router.onKeyUp(keyCode)
        }
        compose.waitForIdle()
    }

    private fun setupSays(text: String) = compose.onNode(hasText(text) and hasAnyAncestor(hasTestTag(EmulatorsKeys.SETUP))).assertExists()

    private fun app(name: String) = EmulatorCatalog.apps.first { it.name == name }

    @Test
    fun onePressInstallsThemAllAndACancelledOneIsSkipped() {
        show(Destination.Emulators)
        val all = EmulatorCatalog.apps.filter { it.inSetup }.map { it.name }
        setupSays("Install ${all.size}")
        compose.onNodeWithText("This console gives LumenDo no root access", substring = true).assertExists()
        press(KeyEvent.KEYCODE_BUTTON_A)
        assertEquals("one after the other, each once", all, asked)
        setupSays("Installed")
    }

    @Test
    fun withRootTheNextStepIsTheSystemsFolder() {
        shell.privileged.mutableState.value = PrivilegedState.Connected(ServiceInfo(0, 1, PrivilegedApi.BACKEND_PSERVER, 1))
        for (app in EmulatorCatalog.apps) installed[app.packageName] = "1"
        show(Destination.Emulators)
        setupSays("Choose SYSTEMS")
        compose.onNodeWithText("This console gives LumenDo no root access", substring = true).assertDoesNotExist()
    }

    @Test
    fun theFirstSetupOffersThem() {
        show(Destination.SetupCheck)
        compose.onNodeWithTag(SetupKeys.card("emulators")).assertExists()
    }

    @Test
    fun whatLumenDoCanDoByItselfComesBeforeWhatNeedsThePlayer() {
        val (retro, dolphin, psp) = listOf(app("RetroArch"), app("DolphinCS"), app("PPSSPP"))
        fun next(vararg plans: Pair<CatalogApp, EmulatorPlan>, root: Boolean = true, cores: List<String>? = null) =
            EmulatorSetup.next(emptyList(), root, systems = true, plans = mapOf(*plans), cores = cores)
        val choose = psp to EmulatorPlan.ChooseInApp("ppsspp")
        assertEquals(SetupNext.SetFolders(listOf(dolphin, psp)), next(retro to EmulatorPlan.Unknown, dolphin to EmulatorPlan.Set(), psp to EmulatorPlan.MakeFolder("ppsspp")))
        assertEquals(SetupNext.Open(retro), next(dolphin to EmulatorPlan.AllowFiles, retro to EmulatorPlan.Unknown, choose))
        assertEquals(SetupNext.Allow(dolphin), next(dolphin to EmulatorPlan.AllowFiles, choose, cores = listOf("mgba")))
        assertEquals(SetupNext.Cores(listOf("mgba")), next(choose, cores = listOf("mgba")))
        assertEquals(SetupNext.ChooseIn(psp, "ppsspp"), next(choose, retro to EmulatorPlan.InPlace, cores = emptyList()))
        assertEquals(SetupNext.Ready, next(retro to EmulatorPlan.InPlace))
        // one that waits for the player can be left for later
        assertEquals("Skip PPSSPP for now", (skipItem(SetupNext.Allow(psp)) {} as SettingsItem.Action).label)
        assertEquals(null, skipItem(SetupNext.Cores(listOf("mgba"))) {})
        assertEquals("Some skipped", (setupItem(SetupNext.Ready, busy = false, skipped = true) {} as SettingsItem.Action).trailingText)
        fun eden(gifts: List<BiosGift>, open: Boolean) = EmulatorSetup.next(emptyList(), root = true, systems = true, plans = emptyMap(), cores = listOf("mgba"), gifts = gifts, openEden = open)
        assertEquals(SetupNext.Open(app("Eden")), eden(emptyList(), open = true))
        assertEquals(SetupNext.GiveBios(listOf(BiosGift.KEYS)), eden(listOf(BiosGift.KEYS), open = false))
        assertEquals(SetupNext.NoRoot, next(choose, root = false))
    }

    @Test
    fun theOnesInstalledForGamesAreTheRecommendedOnes() {
        val games = EmulatorCatalog.apps.filter { it.packageName in Emulation.emulatorPackages }
        assertEquals(6, games.size)
        for (app in games) assertTrue(app.name, Emulation.isRecommended(app.packageName))
        assertEquals("LumenDo only starts it.", emulatorCare("com.github.stenzek.duckstation"))
        assertEquals("Recommended, set up by LumenDo.", emulatorCare("com.retroarch.aarch64/mgba"))
    }
}
