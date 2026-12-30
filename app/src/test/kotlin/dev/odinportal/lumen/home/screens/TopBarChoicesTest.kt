package dev.odinportal.lumen.home.screens

import android.app.Application
import dev.odinportal.lumen.core.settings.LibrarySettings
import dev.odinportal.lumen.core.settings.MediaDownloads
import dev.odinportal.lumen.core.settings.SourceLogos
import dev.odinportal.lumen.core.settings.TrailerDelay
import dev.odinportal.lumen.core.settings.UiSettings
import dev.odinportal.lumen.home.display.RefreshPolicy
import dev.odinportal.lumen.home.fakes.FakeShell
import dev.odinportal.lumen.home.fakes.fakeGame
import dev.odinportal.lumen.home.shell.BatterySaver
import dev.odinportal.lumen.home.shell.SettingsBackup
import dev.odinportal.lumen.home.shell.ShellController
import dev.odinportal.lumen.home.shell.ShellPreferenceDefaults
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Two choices from the Reddit feedback (2026-12): Sound > Music > Trailer audio (game music, trailer sound or muted, one
 * choice instead of two switches that overrode each other) and Theme and Display > Top bar > Source logos.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class TopBarChoicesTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    @After
    fun tearDown() = scope.cancel()

    private val d = ShellPreferenceDefaults

    private fun changed(ui: UiSettings = UiSettings(), trailerSound: Boolean = d.TRAILER_SOUND, gameSongs: Boolean = d.GAME_SONGS): Set<String> =
        changedSettings(
            ui, null, d.SWAP_CONFIRM_BACK, d.INTERFACE_SOUNDS, d.SOUND_VOLUME, trailerSound, null, gameSongs,
            d.SONGS_WITHOUT_TRAILERS, d.MUSIC_VOLUME, d.BATTERY_SAVER, d.REFRESH_POLICY,
        )

    @Test
    fun whatTheGamePagePlaysIsOneChoiceOverLumensSwitches() {
        assertEquals(GamePagePlays.TRAILER_WITH_MUSIC, GamePagePlays.of(UiSettings(), d.GAME_SONGS))
        for (plays in GamePagePlays.entries) {
            val set = withPlays(UiSettings(), plays)
            assertEquals(plays, GamePagePlays.of(set, gameSongs = plays.music))
        }
        assertEquals(listOf("Trailer", "Trailer with music", "Music only", "Nothing"), GamePagePlays.entries.map { it.label })
        // the old "Never" delay reads as no trailer, and choosing one gives it a delay to start after
        val never = UiSettings(library = LibrarySettings(trailerDelay = TrailerDelay.NEVER))
        assertEquals(GamePagePlays.MUSIC, GamePagePlays.of(never, gameSongs = true))
        assertTrue(withPlays(never, GamePagePlays.TRAILER).library.trailerDelay != TrailerDelay.NEVER)
        assertEquals("Game page", settingsSectionOf(SettingsKeys.PLAYS))
        assertTrue(changed().isEmpty())
        assertEquals(setOf(SettingsKeys.PLAYS), changed(gameSongs = false))
    }

    @Test
    fun theClockIsOffTwelveOrTwentyFourHours() {
        assertEquals(ClockChoice.H24, clockChoice(UiSettings(), androidIs24Hour = true))
        assertEquals("as Android has it until chosen", ClockChoice.H12, clockChoice(UiSettings(), androidIs24Hour = false))
        for (choice in ClockChoice.entries) for (android in listOf(true, false)) {
            assertEquals(choice, clockChoice(withClock(UiSettings(), choice), android))
        }
    }

    @Test
    fun theBatteryIsOffAnIconOrAPercentage() {
        for (choice in BatteryChoice.entries) assertEquals(choice, batteryChoice(withBattery(UiSettings(), choice)))
    }

    @Test
    fun sourceLogosShowAlwaysWithTheNameOrNever() {
        assertEquals(1f, sourceLogosAlpha(SourceLogos.ALWAYS, nameShown = 0f))
        assertEquals(0f, sourceLogosAlpha(SourceLogos.WITH_NAME, nameShown = 0f))
        assertEquals(0.5f, sourceLogosAlpha(SourceLogos.WITH_NAME, nameShown = 0.5f))
        assertEquals(1f, sourceLogosAlpha(SourceLogos.WITH_NAME, nameShown = 1f))
        assertEquals(0f, sourceLogosAlpha(SourceLogos.HIDDEN, nameShown = 1f))
    }

    @Test
    fun sourceLogosRoundTripThroughABackupAndReset() {
        val backup = SettingsBackup(
            swapConfirmBack = false, interfaceSounds = true, soundVolume = 80, trailerSound = false,
            gameSongs = true, songsWithoutTrailers = false, musicVolume = 50,
            batterySaver = BatterySaver.WHEN_LOW, refreshPolicy = RefreshPolicy.DYNAMIC, ui = UiSettings(), downloads = MediaDownloads(),
            favourites = emptySet(), hidden = emptySet(),
        )
        val hidden = backup.copy(ui = UiSettings(sourceLogos = SourceLogos.WITH_NAME))
        assertEquals(SourceLogos.WITH_NAME, SettingsBackup.fromJson(hidden.toJson(), backup).ui.sourceLogos)
        // a backup from before the setting keeps what is set now
        assertEquals(SourceLogos.WITH_NAME, SettingsBackup.fromJson("""{"lumenBackup":1,"ui":{"oledBlack":true}}""", hidden).ui.sourceLogos)

        val shell = FakeShell(games = listOf(fakeGame(1)), scope = scope)
        val controller = ShellController(shell.deps, startWithOnboarding = false)
        shell.settings.state.value = UiSettings(sourceLogos = SourceLogos.HIDDEN)
        resetLumenSettings(controller)
        shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(SourceLogos.ALWAYS, shell.settings.state.value.sourceLogos)
    }
}
