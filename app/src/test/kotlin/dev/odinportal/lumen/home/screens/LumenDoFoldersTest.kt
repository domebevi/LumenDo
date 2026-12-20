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
    private val none = FolderActions({}, {}, {}, {})

    private fun state(steam: String? = null, droidDeck: Boolean = true, gameNative: Boolean = false) =
        FolderState(games, steam, gameNative = null, droidDeckInstalled = droidDeck, gameNativeInstalled = gameNative, mediaBytes = null)

    @Test
    fun aPlatformsFolderIsTheChosenOneElseTheOneNamedForItInTheRomsFolder() {
        // user, 2026-12-20
        val found = mapOf("gc" to "GC", "ps2" to "ps2")
        val auto = dev.odinportal.lumen.core.library.PlatformFolders()
        assertEquals("ROMs/GC", platformFolderLabel("gc", auto, games, found))
        assertEquals(null, platformFolderLabel("snes", auto, games, found))
        assertEquals(null, platformFolderLabel("gc", auto.copy(auto = false), games, found))
        assertEquals(null, platformFolderLabel("gc", auto, null, found))
        val dolphin = "content://com.android.externalstorage.documents/tree/primary%3ASAVE%2FDolphin%2FGC"
        assertEquals("SAVE/Dolphin/GC", platformFolderLabel("gc", auto.copy(auto = false, chosen = mapOf("gc" to dolphin)), games, found))
    }

    @Test
    fun aPlatformsSavesFolderIsFoundInTheSavesFolderOrChosenAndCanGoBack() {
        // user, 2026-12-20: SAVES/ps2, SAVES/gc...; GameCube's chosen inside Dolphin's folder
        val saves = "content://com.android.externalstorage.documents/tree/primary%3ASAVES"
        val found = mapOf("ps2" to "ps2")
        val auto = dev.odinportal.lumen.core.library.PlatformFolders()
        val ps2 = platformSavesItems("ps2", "PlayStation 2", auto, saves, found, {}, {})
        assertEquals(listOf(PlatformKeys.SAVES), ps2.map { it.key })
        assertEquals("SAVES/ps2", (ps2.single() as SettingsItem.Action).trailingText)
        assertEquals("Not set", (platformSavesItems("snes", "SNES", auto, saves, found, {}, {}).single() as SettingsItem.Action).trailingText)

        val dolphin = "content://com.android.externalstorage.documents/tree/primary%3ASAVE%2FDolphin%2FGC"
        var reset = false
        val gc = platformSavesItems("gc", "GameCube", auto.copy(chosen = mapOf("gc" to dolphin)), saves, found, {}, { reset = true })
        assertEquals(listOf(PlatformKeys.SAVES, PlatformKeys.SAVES_RESET), gc.map { it.key })
        assertEquals("SAVE/Dolphin/GC", (gc.first() as SettingsItem.Action).trailingText)
        (gc.last() as SettingsItem.Action).onActivate?.invoke()
        assertTrue(reset)

        val root = savesFolderItems(null, auto, {}, {})
        assertEquals(listOf(PlatformKeys.SAVES_ROOT, PlatformKeys.SAVES_AUTO), root.map { it.key })
        assertTrue((root.last() as SettingsItem.Toggle).checked)
        assertEquals("Folders", settingsSectionOf(PlatformKeys.SAVES_ROOT))
        assertEquals(SettingsGroup.GAMES, settingsGroupOf(PlatformKeys.SAVES_AUTO))
    }

    @Test
    fun aPlatformsSavesSyncWithRomMOnlyWithAServerAndAFolder() {
        // user, 2026-12-20
        fun keys(on: Boolean, ready: Boolean) = platformSaveSyncItems(on, ready, {}, {}, {}).map { it.key }
        assertEquals(emptyList<String>(), keys(on = true, ready = false))
        assertEquals(listOf(PlatformKeys.SAVE_SYNC), keys(on = false, ready = true))
        assertEquals(listOf(PlatformKeys.SAVE_SYNC, PlatformKeys.SAVES_SEND, PlatformKeys.SAVES_GET), keys(on = true, ready = true))
    }

    @Test
    fun aPlatformsLogoIsAPictureOrRomMsAndCanGoBackToLumenDosIcon() {
        // user, 2026-12-20
        fun keys(hasLogo: Boolean, romM: Boolean) = platformLogoItems(hasLogo, romM, {}, {}, {}).map { it.key }
        assertEquals(listOf(PlatformKeys.LOGO), keys(hasLogo = false, romM = false))
        assertEquals(listOf(PlatformKeys.LOGO, PlatformKeys.LOGO_ROMM, PlatformKeys.LOGO_REMOVE), keys(hasLogo = true, romM = true))
        assertEquals("Yours", (platformLogoItems(true, false, {}, {}, {}).first() as SettingsItem.Action).trailingText)
        assertEquals("LumenDo's", (platformLogoItems(false, false, {}, {}, {}).first() as SettingsItem.Action).trailingText)
        assertTrue(dev.odinportal.lumen.home.images.platformLogoNameOk("ps2"))
        assertFalse(dev.odinportal.lumen.home.images.platformLogoNameOk("../x"))
    }

    @Test
    fun thePlatformsListedAreThoseWithGamesAFolderOrAnEmulatorEachWithItsCount() {
        fun rom(id: String, system: String) = dev.odinportal.lumen.home.fakes.fakeGame(1).copy(
            id = id, launchExtras = mapOf(dev.odinportal.lumen.core.library.Emulation.EXTRA_SYSTEM to system),
        )
        val library = listOf(rom("rom:snes:a", "snes"), rom("rom:snes:b", "snes"), rom("romm:s:1", "snes"), rom("romm:s:2", "n64"))
        val folders = dev.odinportal.lumen.core.library.PlatformFolders(chosen = mapOf("gc" to "content://x"))
        val listed = listedPlatforms(library, folders, mapOf("psx" to listOf("com.github.stenzek.duckstation"), "nes" to emptyList()))
        // in Lumen's order
        assertEquals(listOf("snes", "n64", "gc", "psx"), listed)
        assertEquals(PlatformGames(local = 2, server = 1), platformGames("snes", library))
        val rows = platformRows(listed, library) {}
        assertEquals(PlatformKeys.row("snes"), rows.first().key)
        assertEquals("2 games", (rows.first() as SettingsItem.Action).trailingText)
        assertEquals("No games", (rows[1] as SettingsItem.Action).trailingText)
        assertEquals(SettingsGroup.GAMES, settingsGroupOf(PlatformKeys.row("psx")))
        assertEquals("Platforms", settingsSectionOf(PlatformKeys.row("psx")))
    }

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
            listOf(FolderSettingsKeys.GAMES, FolderSettingsKeys.STEAM, FolderSettingsKeys.RESCAN, FolderSettingsKeys.APP_DATA),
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
    fun theFolderRowsLiveInPlatforms() {
        // LumenDo (user, 2026-12-20): Paths went into Platforms
        for (key in listOf(FolderSettingsKeys.GAMES, FolderSettingsKeys.STEAM, FolderSettingsKeys.RESCAN, FolderSettingsKeys.APP_DATA, PlatformKeys.AUTO)) {
            assertEquals(key, SettingsGroup.GAMES, settingsGroupOf(key))
        }
        assertEquals("Folders", settingsSectionOf(FolderSettingsKeys.GAMES))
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
            assertEquals(key, SettingsGroup.ADVANCED, settingsGroupOf(key))
            assertEquals(key, "Backups", settingsSectionOf(key))
        }
    }
}
