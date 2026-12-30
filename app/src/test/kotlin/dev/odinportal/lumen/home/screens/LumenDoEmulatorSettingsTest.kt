package dev.odinportal.lumen.home.screens

import android.app.Application
import android.view.KeyEvent
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import dev.odinportal.lumen.core.emulators.EmulatorEdit
import dev.odinportal.lumen.core.emulators.EmulatorFileEditor
import dev.odinportal.lumen.core.emulators.EmulatorSettings
import dev.odinportal.lumen.core.retro.EmulatorFiles
import dev.odinportal.lumen.home.fakes.FakeShell
import dev.odinportal.lumen.home.input.InputRouter
import dev.odinportal.lumen.home.shell.Destination
import dev.odinportal.lumen.home.shell.LumenShell
import dev.odinportal.lumen.home.shell.ShellController
import dev.odinportal.lumen.privileged.LeftoverEnd
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** LumenDo: an emulator's own settings, from its platform's page (user, 2026-12-30). */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, qualifiers = "w832dp-h468dp-land-xhdpi")
class LumenDoEmulatorSettingsTest {
    @get:Rule
    val compose = createComposeRule()

    private val dolphin = "com.joeyos.dolphinemu"
    private val user = "/storage/emulated/0/Android/data/$dolphin/files"
    private val graphics = "$user/Config/GFX.ini"
    private val disk = mutableMapOf("$user/Config/Dolphin.ini" to "[Core]\n", graphics to "[Settings]\nInternalResolution = 5\n")
    private var leftover = LeftoverEnd.ENDED

    private val files = object : EmulatorFiles {
        override suspend fun read(paths: List<String>) = paths.map { disk[it]?.toByteArray() }
        override suspend fun copy(files: List<Pair<String, String>>) = true.also { files.forEach { (from, to) -> disk[from]?.let { disk[to] = it } } }
        override suspend fun write(files: List<Pair<String, ByteArray>>) = true.also { files.forEach { (path, bytes) -> disk[path] = String(bytes) } }
    }

    private lateinit var scope: CoroutineScope
    private lateinit var shell: FakeShell
    private lateinit var controller: ShellController
    private lateinit var router: InputRouter

    @Before
    fun setUp() {
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        shell = FakeShell(games = emptyList(), scope = scope, emulatorSettings = EmulatorSettings(EmulatorFileEditor(files) { leftover }) { null })
        shell.library.installedEmulatorsBySystem["gc"] = listOf(dolphin)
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

    private fun value(row: String, text: String) = compose.onNode(hasText(text) and hasAnyAncestor(hasTestTag(row)))

    @Test
    fun leftAndRightChangeTheEmulatorsOwnFile() {
        show(Destination.EmulatorSettings("gc"))
        value(EmulatorSettingsKeys.RESOLUTION, "Custom").assertExists()
        press(KeyEvent.KEYCODE_DPAD_LEFT)
        assertTrue("nothing before it", "InternalResolution = 5" in disk.getValue(graphics))
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        value(EmulatorSettingsKeys.RESOLUTION, "Original").assertExists()
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        value(EmulatorSettingsKeys.RESOLUTION, "1080p").assertExists()
        assertEquals("[Settings]\nInternalResolution = 3\n", disk[graphics])
        press(KeyEvent.KEYCODE_BUTTON_A)
        value(EmulatorSettingsKeys.RESOLUTION, "Original").assertExists()
    }

    @Test
    fun anOpenEmulatorKeepsItsSettingsAndTheRowGoesBack() {
        leftover = LeftoverEnd.OPEN
        show(Destination.EmulatorSettings("gc"))
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        value(EmulatorSettingsKeys.RESOLUTION, "Custom").assertExists()
        assertEquals("[Settings]\nInternalResolution = 5\n", disk[graphics])
        assertEquals("DolphinCS is open" to "Close it, then try again.", emulatorEditNotice(EmulatorEdit.OPEN, "DolphinCS"))
        assertNull(emulatorEditNotice(EmulatorEdit.DONE, "DolphinCS"))
    }

    @Test
    fun thePlatformOffersThemOnlyWhenTheEmulatorHasSome() {
        show(Destination.Platform("gc"))
        compose.onNodeWithText("Emulator settings").assertExists()
        disk.clear()
        compose.runOnUiThread { controller.navigate(Destination.Platform("wii")) }
        compose.waitForIdle()
        compose.onNodeWithText("Emulator settings").assertDoesNotExist()
    }

    @Test
    fun aPlatformsSavesFolderIsItsEmulatorsWhenLumenCanReadIt() {
        val roms = "content://com.android.externalstorage.documents/tree/primary%3AAndroid"
        compose.runOnUiThread { shell.library.roms.value = roms }
        show(Destination.Platform("gc"))
        val folder = shell.library.saveFolders.value.chosen["gc"]
        assertEquals("$roms/document/primary%3AAndroid%2Fdata%2F$dolphin%2Ffiles%2FGC", folder)
    }

    @Test
    fun aSavesFolderAlreadyChosenStays() {
        shell.library.roms.value = "content://com.android.externalstorage.documents/tree/primary%3AAndroid"
        shell.library.saveFolders.value = dev.odinportal.lumen.core.library.PlatformFolders(chosen = mapOf("gc" to "content://mine"))
        show(Destination.Platform("gc"))
        assertEquals("content://mine", shell.library.saveFolders.value.chosen["gc"])
    }
}
