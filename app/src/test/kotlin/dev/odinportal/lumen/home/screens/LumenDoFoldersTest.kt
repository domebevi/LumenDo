package dev.odinportal.lumen.home.screens

import dev.odinportal.lumen.core.emulators.EmulatorFolders
import dev.odinportal.lumen.home.ui.SettingsItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** LumenDo: Settings > Games (user, 2026-12-29): the platforms, Steam among them, and the Roms and Saves folders. */
@RunWith(RobolectricTestRunner::class)
class LumenDoFoldersTest {
    private val games = "content://com.android.externalstorage.documents/tree/primary%3AROMs"
    private val steam = "content://com.android.externalstorage.documents/tree/primary%3AROMs/document/primary%3AROMs%2Fsteam"
    private val oldDroidDeck = "content://com.android.externalstorage.documents/tree/primary%3AROMs/document/primary%3AROMs%2Fdroiddeck"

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
    }

    @Test
    fun aPlatformsPageSaysWhenItsEmulatorMovedTheSaves() {
        // user, 2026-12-30: Saves/ARMSX2 became Systems/ARMSX2
        val chosen = "content://com.android.externalstorage.documents/tree/primary%3ASaves/document/primary%3ASaves%2FARMSX2%2Fmemcards"
        val folders = dev.odinportal.lumen.core.library.PlatformFolders(chosen = mapOf("ps2" to chosen))
        fun about(emulators: String?) =
            (platformSavesItems("ps2", "PlayStation 2", folders, null, emptyMap(), {}, {}, emulators).first() as SettingsItem.Action).about
        assertEquals("The emulator now uses Systems/ARMSX2/memcards. A picks another.", about("/storage/emulated/0/Systems/ARMSX2/memcards"))
        assertEquals("Chosen for PlayStation 2. A picks another.", about("/storage/emulated/0/Saves/ARMSX2/memcards"))
        assertEquals("Chosen for PlayStation 2. A picks another.", about(null))
    }

    @Test
    fun eachEmulatorsFolderIsInSystemsOrSaysWhere() {
        val systems = "content://com.android.externalstorage.documents/tree/1234-ABCD%3ASystems"
        val bios = "content://com.android.externalstorage.documents/tree/1234-ABCD%3ABIOS"
        val packages = foldersEmulators { system ->
            when (system) {
                "snes" -> listOf("com.retroarch.aarch64/snes9x", "com.retroarch.aarch64/bsnes")
                "ps2" -> listOf("com.armsx2")
                "psx" -> listOf("com.github.stenzek.duckstation", "com.retroarch.aarch64/swanstation")
                "switch" -> listOf("dev.eden.eden_emulator")
                else -> emptyList()
            }
        }
        assertEquals("once each, without Eden", setOf("com.retroarch.aarch64", "com.armsx2", "com.github.stenzek.duckstation"), packages.toSet())
        assertEquals(3, packages.size)
        val rows = emulatorFolderItems(
            packages,
            mapOf(
                "com.retroarch.aarch64" to EmulatorFolders("/storage/1234-ABCD/Systems/RetroArch/saves", "/storage/emulated/0/RetroArch/system"),
                "com.armsx2" to EmulatorFolders("/storage/1234-ABCD/SystemsOld/ARMSX2"),
            ),
            systems, bios,
        ).associate { it.key.substringAfter(':') to it as SettingsItem.Action }
        assertEquals("In Systems", rows.getValue("com.retroarch.aarch64").trailingText)
        assertEquals("BIOS files in RetroArch/system.", rows.getValue("com.retroarch.aarch64").about)
        assertEquals("SystemsOld/ARMSX2", rows.getValue("com.armsx2").trailingText)
        assertEquals("Unknown", rows.getValue("com.github.stenzek.duckstation").trailingText)
    }

    @Test
    fun theMainFolderSaysWhatItFound() {
        fun notice(roms: Boolean, systems: Boolean, bios: Boolean) =
            dev.odinportal.lumen.home.shell.mainFolderNotice(dev.odinportal.lumen.core.library.MainFolderSetup(roms, systems, bios))
        assertEquals("Found Roms, Systems, BIOS" to "", notice(roms = true, systems = true, bios = true))
        assertEquals("Found Roms, BIOS" to "Not there: Systems.", notice(roms = true, systems = false, bios = true))
        assertEquals("Nothing found there", notice(roms = false, systems = false, bios = false).first)
    }

    @Test
    fun aPlatformsSavesSyncWithRomMOnlyWithAServerAndAFolder() {
        // user, 2026-12-20
        fun keys(on: Boolean, ready: Boolean) = platformSaveSyncItems(dev.odinportal.lumen.core.saves.SaveServer.ROMM, on, ready, {}, {}, {}).map { it.key }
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
        val rows = platformRows(listed, library, emulatorOf = { "RetroArch".takeIf { _ -> it == "snes" } }) {}
        assertEquals(PlatformKeys.row("snes"), rows.first().key)
        assertEquals("RetroArch, 2 games", (rows.first() as SettingsItem.Action).trailingText)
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

    private fun folderRows(gameNative: Boolean = false, match: Boolean = true, set: (Boolean) -> Unit = {}) = folderItems(
        FolderState(games = games, saves = null, main = null, bios = null, gameNative = null, gameNativeInstalled = gameNative, matchByName = match),
        FolderActions(chooseMain = {}, chooseGames = {}, chooseSaves = {}, chooseBios = {}, openEmulators = {}, setMatchByName = set, chooseGameNative = {}, rescan = {}),
    )

    @Test
    fun theFoldersAreRomsSystemsAndBiosWithNoPcFolderOfTheirOwn() {
        // user, 2026-12-29: steam is inside Roms like the others
        assertEquals(
            listOf(
                FolderSettingsKeys.MAIN, FolderSettingsKeys.GAMES, PlatformKeys.SAVES_ROOT, FolderSettingsKeys.BIOS,
                FolderSettingsKeys.EMULATORS, PlatformKeys.AUTO, FolderSettingsKeys.RESCAN,
            ),
            folderRows().map { it.key },
        )
        assertTrue(FolderSettingsKeys.GAMENATIVE in folderRows(gameNative = true).map { it.key })
        var set: Boolean? = null
        val match = folderRows(match = false) { set = it }.single { it.key == PlatformKeys.AUTO } as SettingsItem.Toggle
        assertFalse(match.checked)
        match.onToggle(true)
        assertEquals(true, set)
        for (row in folderRows(gameNative = true)) assertEquals(row.key, "Folders", settingsSectionOf(row.key))
    }

    @Test
    fun steamIsAPlatformLikeTheOthersAndTheFirst() {
        val droidDeck = dev.odinportal.lumen.home.fakes.fakeGame(1, dev.odinportal.lumen.core.library.GameSource.DROIDDECK)
        var opened: String? = null
        val row = steamPlatformRow(listOf(droidDeck, dev.odinportal.lumen.home.fakes.fakeGame(2))) { opened = it } as SettingsItem.Action
        assertEquals("DroidDeck, 1 game", row.trailingText)
        row.onActivate!!()
        assertEquals(PlatformKeys.STEAM, opened)
        assertEquals(row.key, SETTINGS_LAYOUT.getValue(SettingsGroup.GAMES).first().keys.first())
    }

    /** A PC folder chosen before stays, and its page offers the Roms folder's. */
    @Test
    fun theSteamPageShowsItsFolderAndTheWayBackToTheRomsFolders() {
        var back = false
        fun page(folder: String?, roms: String? = games) =
            steamPlatformItems(roms, folder, PlatformGames(3, 0), pick = {}, useRomsFolder = { back = true }, rescan = {})
        assertEquals(listOf(PlatformKeys.FOLDER, PlatformKeys.GAMES), page(steam).map { it.key })
        assertEquals("ROMs/steam", (page(steam).first() as SettingsItem.Action).trailingText)
        val elsewhere = page(oldDroidDeck)
        assertEquals(listOf(PlatformKeys.FOLDER, PlatformKeys.FOLDER_RESET, PlatformKeys.GAMES), elsewhere.map { it.key })
        assertEquals("ROMs/droiddeck", (elsewhere.first() as SettingsItem.Action).trailingText)
        (elsewhere[1] as SettingsItem.Action).onActivate!!()
        assertTrue(back)
        assertEquals("nothing to go back to without a Roms folder", listOf(PlatformKeys.FOLDER, PlatformKeys.GAMES), page(null, roms = null).map { it.key })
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
    fun theBackupsPageHoldsTheSwitchAndTheManualBackup() {
        for (key in listOf(FolderSettingsKeys.AUTO_BACKUP, "back_up", "restore")) {
            assertEquals(key, SettingsGroup.BACKUPS, settingsGroupOf(key))
        }
    }
}
