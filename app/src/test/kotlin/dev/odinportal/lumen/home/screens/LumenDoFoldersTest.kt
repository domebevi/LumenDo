package dev.odinportal.lumen.home.screens

import dev.odinportal.lumen.core.emulators.EmulatorFolders
import dev.odinportal.lumen.core.emulators.EmulatorPlan
import dev.odinportal.lumen.home.ui.SettingsItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** LumenDo: Settings > Games (user, 2026-12-29): the platforms, Steam among them, and the folders. */
@RunWith(RobolectricTestRunner::class)
class LumenDoFoldersTest {
    private val games = "content://com.android.externalstorage.documents/tree/primary%3AROMs"
    private val steam = "content://com.android.externalstorage.documents/tree/primary%3AROMs/document/primary%3AROMs%2Fsteam"
    private val oldDroidDeck = "content://com.android.externalstorage.documents/tree/primary%3AROMs/document/primary%3AROMs%2Fdroiddeck"

    @Test
    fun aPlatformsGamesAreAlwaysInTheFolderNamedForItInRoms() {
        // user, 2026-12-30: a fixed structure, nothing to choose per platform
        val found = mapOf("gc" to "GC", "ps2" to "ps2")
        fun row(system: String, roms: String?) = platformFolderItem(system, roms, found) as SettingsItem.Action
        assertEquals("ROMs/GC", row("gc", games).trailingText)
        assertEquals("Not there", row("snes", games).trailingText)
        assertEquals("Make a snes folder in ROMS.", row("snes", games).about)
        assertEquals("Choose the ROMS folder first, in Games > Folders.", row("gc", null).about)
        assertEquals(null, row("gc", games).onActivate)
    }

    @Test
    fun aPlatformsSavesAreWhereItsEmulatorKeepsThemAndSyncOnlyFromSystems() {
        val inside = "content://com.android.externalstorage.documents/tree/primary%3ASYSTEMS/document/primary%3ASYSTEMS%2FmelonDS"
        fun row(emulators: String?, location: String?) = platformSavesItem(emulators, location) {} as SettingsItem.Action
        val synced = row("/storage/emulated/0/SYSTEMS/ARMSX2/memcards", inside)
        assertEquals("SYSTEMS/ARMSX2/memcards" to null, synced.trailingText to synced.about)
        val elsewhere = row("/storage/emulated/0/PSP/SAVEDATA", null)
        assertEquals("PSP/SAVEDATA" to "Not in SYSTEMS, so they don't sync.", elsewhere.trailingText to elsewhere.about)
        assertEquals("SYSTEMS/melonDS", row(null, inside).trailingText)
        assertEquals("Unknown", row(null, null).trailingText)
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
        var pressed: String? = null
        val rows = emulatorFolderItems(
            packages,
            mapOf(
                "com.retroarch.aarch64" to EmulatorPlace(EmulatorFolders("/storage/1234-ABCD/Systems/RetroArch/saves", "/storage/1234-ABCD/BIOS"), EmulatorPlan.InPlace),
                "com.armsx2" to EmulatorPlace(EmulatorFolders("/storage/1234-ABCD/Old/ARMSX2", there = false), EmulatorPlan.ChooseInApp("ARMSX2")),
                "com.github.stenzek.duckstation" to EmulatorPlace(null, EmulatorPlan.Stays),
            ),
            systems, bios,
        ) { name, _ -> pressed = name }.associate { it.key.substringAfter(':') to it as SettingsItem.Action }
        assertEquals("In SYSTEMS", rows.getValue("com.retroarch.aarch64").trailingText)
        assertEquals("BIOS files in BIOS.", rows.getValue("com.retroarch.aarch64").about)
        assertEquals("Not found", rows.getValue("com.armsx2").trailingText)
        assertEquals("A opens it: choose SYSTEMS/ARMSX2 in its settings.", rows.getValue("com.armsx2").about)
        rows.getValue("com.armsx2").onActivate!!()
        assertEquals("every row can be pressed", "com.armsx2", pressed)
        assertEquals("Its own folder", rows.getValue("com.github.stenzek.duckstation").trailingText)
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
    fun thePlatformsListedAreThoseWithGamesOrAnEmulatorEachWithItsCount() {
        fun rom(id: String, system: String) = dev.odinportal.lumen.home.fakes.fakeGame(1).copy(
            id = id, launchExtras = mapOf(dev.odinportal.lumen.core.library.Emulation.EXTRA_SYSTEM to system),
        )
        val library = listOf(rom("rom:snes:a", "snes"), rom("rom:snes:b", "snes"), rom("romm:s:1", "snes"), rom("romm:s:2", "n64"))
        val listed = listedPlatforms(library, mapOf("psx" to listOf("com.github.stenzek.duckstation"), "nes" to emptyList()))
        // in Lumen's order
        assertEquals(listOf("snes", "n64", "psx"), listed)
        assertEquals(PlatformGames(local = 2, server = 1), platformGames("snes", library))
        val rows = platformRows(listed, library, emulatorOf = { "RetroArch".takeIf { _ -> it == "snes" } }) {}
        assertEquals(PlatformKeys.row("snes"), rows.first().key)
        assertEquals("RetroArch, 2 games", (rows.first() as SettingsItem.Action).trailingText)
        assertEquals("No games", (rows[1] as SettingsItem.Action).trailingText)
        assertEquals(SettingsGroup.PLATFORMS, settingsGroupOf(PlatformKeys.row("psx")))
    }

    @Test
    fun theSteamFolderIsTheGamesFoldersOwn() {
        assertTrue(steamIsInGamesFolder(games, steam))
        assertFalse(steamIsInGamesFolder(games, oldDroidDeck))
        assertFalse(steamIsInGamesFolder(null, steam))
    }

    private fun folderRows(gameNative: Boolean = false, gone: Set<String> = emptySet()) = folderItems(
        FolderState(games = games, saves = null, bios = null, gameNative = null, gameNativeInstalled = gameNative, gone = gone),
        FolderActions(chooseGames = {}, chooseSaves = {}, chooseBios = {}, openEmulators = {}, chooseGameNative = {}, rescan = {}),
    )

    @Test
    fun theFoldersToChooseAreRomsSystemsAndBios() {
        // user, 2026-12-30
        assertEquals(
            listOf(FolderSettingsKeys.GAMES, PlatformKeys.SAVES_ROOT, FolderSettingsKeys.BIOS, FolderSettingsKeys.EMULATORS, FolderSettingsKeys.RESCAN),
            folderRows().map { it.key },
        )
        assertTrue(FolderSettingsKeys.GAMENATIVE in folderRows(gameNative = true).map { it.key })
        for (row in folderRows(gameNative = true)) assertEquals(row.key, SettingsGroup.FOLDERS, settingsGroupOf(row.key))
        assertEquals("ROMs", (folderRows().first() as SettingsItem.Action).trailingText)
        assertEquals("Not found", (folderRows(gone = setOf(games)).first() as SettingsItem.Action).trailingText)
    }

    @Test
    fun steamIsAPlatformLikeTheOthersAndTheFirst() {
        val droidDeck = dev.odinportal.lumen.home.fakes.fakeGame(1, dev.odinportal.lumen.core.library.GameSource.DROIDDECK)
        var opened: String? = null
        val row = steamPlatformRow(listOf(droidDeck, dev.odinportal.lumen.home.fakes.fakeGame(2))) { opened = it } as SettingsItem.Action
        assertEquals("DroidDeck, 1 game", row.trailingText)
        row.onActivate!!()
        assertEquals(PlatformKeys.STEAM, opened)
        assertEquals(row.key, SETTINGS_LAYOUT.getValue(SettingsGroup.PLATFORMS).first().keys.first())
    }

    /** A PC folder chosen before stays, and its page offers the Roms folder's. */
    @Test
    fun theSteamPageShowsItsFolderAndTheWayBackToTheRomsFolders() {
        var back = false
        fun page(folder: String?, roms: String? = games) =
            steamPlatformItems(roms, folder, PlatformGames(3, 0), useRomsFolder = { back = true }, rescan = {})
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

    @Test
    fun ofTheSwitchOnlyPeanutsNativesSavesSync() {
        // user, 2027-01-01: "Solo Peanuts Native"
        assertEquals(listOf(PEANUTS), foldersEmulators { if (it == "switch") listOf("dev.eden.eden_emulator", PEANUTS) else emptyList() })
        val rows = emulatorFolderItems(listOf(PEANUTS), mapOf(PEANUTS to EmulatorPlace(null, EmulatorPlan.ChooseInApp("peanuts/saves"))), null, null) { _, _ -> }
        assertEquals("A opens it. In Settings > Library, set the Saves folder to SYSTEMS/peanuts/saves, then the Builds folder to SYSTEMS/peanuts/builds.", (rows.single() as SettingsItem.Action).about)
        // on Automatic it plays the platform, and Eden's settings stay within reach
        val eden = "dev.eden.eden_emulator"
        assertEquals(eden, settingsEmulator(listOf(PEANUTS, eden), null))
        assertEquals(PEANUTS, settingsEmulator(listOf(PEANUTS, eden), PEANUTS))
        assertEquals(PEANUTS, settingsEmulator(listOf(PEANUTS), null))
        assertEquals(
            "Peanuts Native for the games it built, Eden for the others. A goes to the next one.",
            (emulatorRow("switch", listOf(PEANUTS, eden), null) {} as SettingsItem.Action).about,
        )
        assertEquals("Only Peanuts Native's sync, once its saves folder is in SYSTEMS.", (platformSavesItem(null, null, switch = true, openEmulators = null) as SettingsItem.Action).about)
    }
}
