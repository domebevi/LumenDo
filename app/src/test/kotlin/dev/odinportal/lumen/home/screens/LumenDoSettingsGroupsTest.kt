package dev.odinportal.lumen.home.screens

import dev.odinportal.lumen.core.settings.UiSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** LumenDo: the settings' categories the user agreed (2026-12-13), each of one or two words, and where rows moved. */
class LumenDoSettingsGroupsTest {
    @Test
    fun theCategoriesComeInTheAgreedOrder() {
        val labels = SettingsGroup.entries.filter { it.holdsSettings }.map { it.label }
        assertEquals(
            listOf("Home", "Look", "Folders", "Emulators", "Media", "Accounts", "Sound", "Notifications", "Accessibility", "System", "Store"),
            labels,
        )
        for (label in labels) assertTrue(label, label.split(' ').size <= 2)
    }

    @Test
    fun theGamePageRowsLiveInLook() {
        for (key in listOf("play_trailers", SpotlightSettingsKeys.TRAILER_DELAY, SettingsKeys.TRAILER_SOUND, "songs_without_trailers")) {
            assertEquals(key, SettingsGroup.LOOK, settingsGroupOf(key))
            assertEquals(key, "Game page", settingsSectionOf(key))
        }
        for (key in listOf(LibrarySettingsKeys.LOGOS, LibrarySettingsKeys.GENRES, LibrarySettingsKeys.ACHIEVEMENTS, SpotlightSettingsKeys.BACKGROUND_SHADE)) {
            assertEquals(key, SettingsGroup.LOOK, settingsGroupOf(key))
            assertEquals(key, "Shelf", settingsSectionOf(key))
        }
    }

    @Test
    fun foldersEmulatorsAndMediaHoldTheirRows() {
        assertEquals(SettingsGroup.FOLDERS, settingsGroupOf(SettingsKeys.GAME_SOURCES))
        assertEquals(SettingsGroup.FOLDERS, settingsGroupOf(SettingsKeys.IMPORT_ES_DE))
        assertEquals(SettingsGroup.GAMES, settingsGroupOf(SettingsKeys.CUSTOM_EMULATORS))
        assertEquals(SettingsGroup.GAMES, settingsGroupOf("launch_cover"))
        assertEquals(SettingsGroup.DOWNLOADS, settingsGroupOf(SettingsKeys.ART_SERVER))
        assertEquals("Sources", settingsSectionOf(SettingsKeys.ART_SERVER))
        assertEquals(SettingsGroup.SOUND, settingsGroupOf(SettingsKeys.BACKGROUND_MUSIC))
    }

    @Test
    fun oneTrailersRowSwitchesBothOfLumensSwitches() {
        val off = withTrailers(UiSettings(), false)
        assertFalse(off.playTrailers)
        assertFalse(off.library.trailers)
        assertFalse(trailersOn(off))
        val on = withTrailers(off, true)
        assertTrue(on.playTrailers && on.library.trailers)
        assertTrue(trailersOn(on))
        // either switch off (an older setting) shows the row off, as the trailer doesn't play then
        assertFalse(trailersOn(on.copy(playTrailers = false)))
    }
}
