package dev.odinportal.lumen.home.screens

import dev.odinportal.lumen.home.ui.SettingsItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** LumenDo: Settings > Folders (user, 2026-12-13): every folder in one place, DroidDeck's as `steam` in the games folder. */
@RunWith(RobolectricTestRunner::class)
class LumenDoFoldersTest {
    private val games = "content://com.android.externalstorage.documents/tree/primary%3AROMs"
    private val steam = "content://com.android.externalstorage.documents/tree/primary%3AROMs/document/primary%3AROMs%2Fsteam"
    private val oldDroidDeck = "content://com.android.externalstorage.documents/tree/primary%3AROMs/document/primary%3AROMs%2Fdroiddeck"
    private val none = FolderActions({}, {}, {}, {}, {})

    private fun state(steam: String? = null, droidDeck: Boolean = true, gameNative: Boolean = false) =
        FolderState(games, steam, extraRoms = 0, gameNative = null, droidDeckInstalled = droidDeck, gameNativeInstalled = gameNative, mediaBytes = null)

    @Test
    fun theSteamFolderIsTheGamesFoldersOwn() {
        assertTrue(steamIsInGamesFolder(games, steam))
        assertFalse(steamIsInGamesFolder(games, oldDroidDeck))
        assertFalse(steamIsInGamesFolder(null, steam))
    }

    @Test
    fun theRowsComeInOrderAndOnlyForAppsThatAreThere() {
        val keys = folderItems(state(), none) { "" }.map { it.key }
        assertEquals(
            listOf(FolderSettingsKeys.GAMES, FolderSettingsKeys.STEAM, FolderSettingsKeys.MORE_ROMS, FolderSettingsKeys.RESCAN, FolderSettingsKeys.APP_DATA),
            keys,
        )
        val withoutDroidDeck = folderItems(state(droidDeck = false, gameNative = true), none) { "" }.map { it.key }
        assertFalse(FolderSettingsKeys.STEAM in withoutDroidDeck)
        assertTrue(FolderSettingsKeys.GAMENATIVE in withoutDroidDeck)
    }

    @Test
    fun theSteamRowSaysWhatToDoNext() {
        fun about(steam: String?) = (folderItems(state(steam), none) { "" }.first { it.key == FolderSettingsKeys.STEAM } as SettingsItem.Action).about
        assertEquals(STEAM_FOLDER_READY, about(steam))
        assertEquals(STEAM_FOLDER_USE, about(oldDroidDeck))
        assertEquals(STEAM_FOLDER_USE, about(null))
    }

    @Test
    fun theFolderRowsLiveInFolders() {
        for (key in listOf(FolderSettingsKeys.GAMES, FolderSettingsKeys.STEAM, FolderSettingsKeys.RESCAN, FolderSettingsKeys.APP_DATA)) {
            assertEquals(key, SettingsGroup.FOLDERS, settingsGroupOf(key))
        }
    }
}

/** LumenDo: Folders > Auto backup writes once a day, only when it's on. */
class LumenDoAutoBackupTest {
    @Test
    fun aBackupIsDueOncePerDayWhenTheSwitchIsOn() {
        val on = dev.odinportal.lumen.core.settings.UiSettings(autoBackup = true)
        assertTrue(dev.odinportal.lumen.home.shell.autoBackupDue(on, "2026-12-13"))
        assertFalse(dev.odinportal.lumen.home.shell.autoBackupDue(on.copy(autoBackupDay = "2026-12-13"), "2026-12-13"))
        assertTrue(dev.odinportal.lumen.home.shell.autoBackupDue(on.copy(autoBackupDay = "2026-12-12"), "2026-12-13"))
        assertFalse(dev.odinportal.lumen.home.shell.autoBackupDue(dev.odinportal.lumen.core.settings.UiSettings(), "2026-12-13"))
    }

    @Test
    fun theBackupsSectionHoldsTheSwitchAndTheManualBackup() {
        for (key in listOf(FolderSettingsKeys.AUTO_BACKUP, "back_up", "restore")) {
            assertEquals(key, SettingsGroup.FOLDERS, settingsGroupOf(key))
            assertEquals(key, "Backups", settingsSectionOf(key))
        }
    }
}
