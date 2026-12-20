package dev.odinportal.lumen.home.shell

import dev.odinportal.lumen.core.library.EmulatorChoices
import dev.odinportal.lumen.core.settings.UiSettings
import dev.odinportal.lumen.home.fakes.FakeShell
import dev.odinportal.lumen.home.fakes.fakeGame
import dev.odinportal.lumen.home.screens.EMULATOR_AUTOMATIC
import dev.odinportal.lumen.home.screens.SettingsGroup
import dev.odinportal.lumen.home.screens.SettingsKeys
import dev.odinportal.lumen.home.screens.changedSettings
import dev.odinportal.lumen.home.screens.emulatorRow
import dev.odinportal.lumen.home.screens.PlatformKeys
import dev.odinportal.lumen.home.ui.SettingsItem
import dev.odinportal.lumen.home.screens.resetLumenSettings
import dev.odinportal.lumen.home.screens.settingsGroupOf
import dev.odinportal.lumen.home.screens.settingsSectionOf
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Settings > Games > Emulators, emulator choices through backup and reset, and Import from ES-DE. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class EmulatorAndEsDeTest {
    private val duck = "com.github.stenzek.duckstation"
    private val retro = "com.retroarch.aarch64"

    private fun TestScope.shell(): Pair<FakeShell, ShellController> {
        val shell = FakeShell(games = (1..3).map { fakeGame(it) }, scope = backgroundScope)
        return shell to ShellController(shell.deps, startWithOnboarding = false)
    }

    @Test
    fun aPlatformsEmulatorRowStartsOnAutomaticAndAGoesToTheNext() {
        // LumenDo (user, 2026-12-20): the emulator is on the platform's own page
        val picked = mutableListOf<String?>()
        val swan = "$retro/swanstation"
        val psx = emulatorRow("psx", listOf(duck, swan), null) { picked += it } as SettingsItem.Action
        assertEquals(PlatformKeys.EMULATOR, psx.key)
        assertEquals(EMULATOR_AUTOMATIC, psx.trailingText)
        psx.onActivate!!()
        assertEquals(listOf<String?>(duck), picked)
        assertEquals("RetroArch · SwanStation", (emulatorRow("psx", listOf(duck, swan), swan) {} as SettingsItem.Action).trailingText)
        // the last one goes back to Automatic
        emulatorRow("psx", listOf(duck, swan), swan) { picked += it }!!.let { (it as SettingsItem.Action).onActivate!!() }
        assertEquals(null, picked.last())
        // a choice saved as RetroArch's package alone names its first core
        assertEquals("RetroArch · SwanStation", (emulatorRow("psx", listOf(duck, swan), retro) {} as SettingsItem.Action).trailingText)
        // a choice no longer installed shows as Automatic; no emulator, no row
        assertEquals(EMULATOR_AUTOMATIC, (emulatorRow("psx", listOf(duck, swan), "com.retroarch.ra32") {} as SettingsItem.Action).trailingText)
        assertEquals(null, emulatorRow("nes", emptyList(), null) {})
    }

    @Test
    fun choosingAnEmulatorSavesItAndRescansTheLibrary() = runTest {
        val (shell, controller) = shell()
        val before = shell.library.refreshCount
        controller.setSystemEmulator("psx", retro)
        controller.setGameEmulator(fakeGame(1), duck)
        runCurrent()
        assertEquals(EmulatorChoices(mapOf("psx" to retro), mapOf("g1" to duck)), shell.library.emulators.value)
        assertTrue(shell.library.refreshCount >= before + 2)
        controller.setGameEmulator(fakeGame(1), null)
        runCurrent()
        assertEquals(EmulatorChoices(mapOf("psx" to retro)), shell.library.emulators.value)
    }

    @Test
    fun backupCarriesTheChoicesAndRestoreAppliesThem() = runTest {
        val (shell, controller) = shell()
        val choices = EmulatorChoices(mapOf("psx" to retro), mapOf("g2" to duck))
        shell.library.emulators.value = choices
        val text = controller.currentBackup().toJson()
        shell.library.emulators.value = EmulatorChoices()

        controller.applyBackup(SettingsBackup.fromJson(text, controller.currentBackup()))
        runCurrent()
        assertEquals(choices, shell.library.emulators.value)
    }

    @Test
    fun resetPutsSystemsBackOnAutomaticButKeepsEachGamesOwn() = runTest {
        val (shell, controller) = shell()
        shell.library.emulators.value = EmulatorChoices(mapOf("psx" to retro), mapOf("g2" to duck))
        resetLumenSettings(controller)
        runCurrent()
        assertEquals(EmulatorChoices(games = mapOf("g2" to duck)), shell.library.emulators.value)
    }
}
