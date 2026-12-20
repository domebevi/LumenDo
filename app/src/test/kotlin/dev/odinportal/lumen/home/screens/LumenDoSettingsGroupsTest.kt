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
        // user, 2026-12-17
        val labels = SettingsGroup.entries.filter { it.holdsSettings }.map { it.label }
        assertEquals(
            listOf("Home", "Look", "Sound", "Platforms", "Paths", "Connections", "Media", "Notifications", "Accessibility", "Store", "System"),
            labels,
        )
        for (label in labels) assertTrue(label, label.split(' ').size <= 2)
    }

    @Test
    fun theBackgroundRowsAreTogetherWithTheShadeAndTrailersLast() {
        val background = SETTINGS_LAYOUT.getValue(SettingsGroup.LOOK).single { it.title == "Background" }.keys
        assertEquals(listOf(SpotlightSettingsKeys.BACKGROUND_SHADE, "play_trailers", SpotlightSettingsKeys.TRAILER_DELAY), background.takeLast(3))
        for (key in listOf(LibrarySettingsKeys.LOGOS, LibrarySettingsKeys.GENRES, LibrarySettingsKeys.ACHIEVEMENTS)) {
            assertEquals(key, "Info", settingsSectionOf(key))
        }
        // user, 2026-12-20: Theme, then Info, then Background
        assertEquals(listOf("Theme", "Info", "Background"), SETTINGS_LAYOUT.getValue(SettingsGroup.LOOK).map { it.title })
        assertEquals(SettingsGroup.SOUND, settingsGroupOf(SettingsKeys.TRAILER_SOUND))
    }

    @Test
    fun theBackgroundChoiceComesFirstAndTheWallpaperRowsOnlyWithTheWallpaper() {
        val background = SETTINGS_LAYOUT.getValue(SettingsGroup.LOOK).single { it.title == "Background" }.keys
        assertEquals(SettingsKeys.BACKGROUND, background.first())
        val gameArt = UiSettings().copy(homeBackground = dev.odinportal.lumen.core.settings.HomeBackground.GAME_ART)
        assertFalse(showsWallpaperRows(gameArt))
        assertTrue(showsWallpaperRows(gameArt.copy(homeBackground = dev.odinportal.lumen.core.settings.HomeBackground.BACKGROUND_ONLY)))
    }

    @Test
    fun eachConnectionOffersDisconnectWhenConnectedAndConnectOtherwise() {
        fun list(state: ConnectionsState) = connections(state, {}, {}, {}, {}, {}, {}, {}, {})
        val off = ConnectionsState(
            romm = dev.odinportal.lumen.core.romm.RomMState(), artServer = null, artServerDefault = null, steam = null,
            steamWebApiKey = null, steamAutoSync = true, retro = null, steamGridDb = null,
            pc = dev.odinportal.lumen.core.pchost.PcHostState(), moonlight = false,
        )
        val none = list(off)
        assertEquals(ConnectionKeys.ORDER, none.map { it.item.key })
        for (c in none) assertEquals(c.item.key, "Connect", c.buttons.first().label)
        for (c in none) assertFalse(c.item.key, c.buttons.any { it.label == "Disconnect" })
        val on = list(
            off.copy(
                romm = dev.odinportal.lumen.core.romm.RomMState(address = "http://nas", games = 3),
                retro = dev.odinportal.lumen.core.retro.RaAccountState.SignedIn("dome"),
                steamGridDb = dev.odinportal.lumen.core.metadata.CredentialState.PRESENT,
            ),
        ).associateBy { it.item.key }
        for (key in listOf(ConnectionKeys.ROMM, ConnectionKeys.RETROACHIEVEMENTS, ConnectionKeys.STEAMGRIDDB)) {
            assertEquals(key, "Disconnect", on.getValue(key).buttons.last().label)
            assertTrue(key, on.getValue(key).item.ready)
        }
        assertEquals("dome", on.getValue(ConnectionKeys.RETROACHIEVEMENTS).item.readyWord)
        val rows = connectionRows(on.values.toList()) {}
        assertTrue(rows.all { it.key.startsWith("connections:") })
    }

    @Test
    fun thePcPanelOffersWakePcAndAsksForTheMacFirst() {
        var woke: Boolean? = null
        fun pc(mac: String?, on: Boolean) = connections(
            ConnectionsState(
                romm = dev.odinportal.lumen.core.romm.RomMState(), artServer = null, artServerDefault = null, steam = null,
                steamWebApiKey = null, steamAutoSync = true, retro = null, steamGridDb = null,
                pc = dev.odinportal.lumen.core.pchost.PcHostState(
                    host = dev.odinportal.lumen.core.pchost.PcHostSummary("Gaming PC", "192.168.1.20", "u", true, mac, on),
                    reachable = false,
                ),
                moonlight = true,
            ),
            {}, {}, {}, {}, {}, {}, {}, {}, setPcWake = { woke = it },
        ).single { it.item.key == ConnectionKeys.PC }
        val noMac = pc(null, false)
        assertEquals("No MAC address", noMac.facts.toMap()["Wake PC"])
        noMac.buttons.single { it.id == "wake" }.run()
        assertEquals(null, woke)
        val off = pc("AA:BB:CC:DD:EE:FF", false)
        assertEquals("Wake PC when off: Off", off.buttons.single { it.id == "wake" }.label)
        off.buttons.single { it.id == "wake" }.run()
        assertEquals(true, woke)
        assertEquals("On", pc("AA:BB:CC:DD:EE:FF", true).facts.toMap()["Wake PC"])
    }

    @Test
    fun theRomMPanelSwitchesSendingCoversAndSaysWhereTheyAre() {
        var sent: Boolean? = null
        fun romm(state: dev.odinportal.lumen.core.romm.RomMState) = connections(
            ConnectionsState(
                romm = state, artServer = null, artServerDefault = null, steam = null,
                steamWebApiKey = null, steamAutoSync = true, retro = null, steamGridDb = null,
                pc = dev.odinportal.lumen.core.pchost.PcHostState(), moonlight = false,
            ),
            {}, {}, {}, {}, {}, {}, {}, {}, setSendCovers = { sent = it },
        ).single { it.item.key == ConnectionKeys.ROMM }
        val on = romm(dev.odinportal.lumen.core.romm.RomMState(address = "http://nas", games = 3))
        assertEquals("Send covers to RomM: On", on.buttons.single { it.id == "covers" }.label)
        assertEquals("Sent to RomM", on.facts.toMap()["Covers"])
        assertEquals("Disconnect", on.buttons.last().label)
        on.buttons.single { it.id == "covers" }.run()
        assertEquals(false, sent)
        val off = romm(dev.odinportal.lumen.core.romm.RomMState(address = "http://nas", sendCovers = false))
        assertEquals("Send covers to RomM: Off", off.buttons.single { it.id == "covers" }.label)
        assertEquals("Kept on this device", off.facts.toMap()["Covers"])
        val refused = romm(dev.odinportal.lumen.core.romm.RomMState(address = "http://nas", coverProblem = "No"))
        assertEquals("No", refused.facts.toMap()["Covers"])
        // not connected: no covers row or button
        val none = romm(dev.odinportal.lumen.core.romm.RomMState())
        assertFalse(none.buttons.any { it.id == "covers" })
        assertFalse(none.facts.toMap().containsKey("Covers"))
    }

    @Test
    fun eachRowIsWhereItIsLookedFor() {
        assertEquals(SettingsGroup.ACCOUNTS, settingsGroupOf(ConnectionKeys.row(ConnectionKeys.PC)))
        assertEquals(SettingsGroup.GAMES, settingsGroupOf(SettingsKeys.emulator("gc")))
        assertEquals(SettingsGroup.GAMES, settingsGroupOf("launch_cover"))
        assertEquals(SettingsGroup.FOLDERS, settingsGroupOf("wallpapers_folder"))
        assertEquals(SettingsGroup.ACCOUNTS, settingsGroupOf(ConnectionSettingsKeys.ROMM))
        assertEquals(SettingsGroup.ACCOUNTS, settingsGroupOf(ConnectionKeys.row(ConnectionKeys.STEAMGRIDDB)))
        assertEquals(SettingsGroup.ACCOUNTS, settingsGroupOf(ConnectionKeys.row(ConnectionKeys.ART_SERVER)))
        assertEquals(ConnectionSettingsKeys.ROMM, ConnectionKeys.row(ConnectionKeys.ROMM))
        assertEquals(SettingsGroup.START_UP, settingsGroupOf(SettingsKeys.PROFILES))
        // user, 2026-12-20
        assertEquals(SettingsGroup.ADVANCED, settingsGroupOf("use_as_home"))
        assertEquals(SettingsGroup.GAMES, settingsGroupOf(SettingsKeys.COLLECTIONS))
        assertEquals("Collections", settingsSectionOf(SettingsKeys.COLLECTIONS))
        val listed = SETTINGS_LAYOUT.values.flatten().flatMap { it.keys }
        for (gone in listOf(SettingsKeys.SOURCE_LOGOS, "ui_size", "refresh_rate")) assertFalse(gone, gone in listed)
        assertEquals(SettingsGroup.ADVANCED, settingsGroupOf("back_up"))
    }

    @Test
    fun hideGamesNotInstalledIsInsideHiddenGames() {
        // user, 2026-12-20
        val listed = SETTINGS_LAYOUT.values.flatten().flatMap { it.keys }
        assertFalse(SettingsKeys.HIDE_NOT_INSTALLED in listed)
        assertEquals(listOf(SettingsKeys.HIDDEN_GAMES), SETTINGS_LAYOUT.getValue(SettingsGroup.START_UP).single { it.title == "Games shown" }.keys)
        var set: Boolean? = null
        val row = hideNotInstalledItem(false) { set = it } as dev.odinportal.lumen.home.ui.SettingsItem.Toggle
        assertEquals(SettingsKeys.HIDE_NOT_INSTALLED, row.key)
        row.onToggle(true)
        assertEquals(true, set)
    }

    @Test
    fun playMusicIsOneSwitchBesidePlayTrailers() {
        var set: Boolean? = null
        val row = playMusicItem(true) { set = it } as dev.odinportal.lumen.home.ui.SettingsItem.Toggle
        assertEquals("Play music", row.label)
        assertTrue(row.checked)
        row.onToggle(false)
        assertEquals(false, set)
        assertEquals(listOf(SettingsKeys.TRAILER_SOUND, "music_volume", SettingsKeys.BACKGROUND_MUSIC), SETTINGS_LAYOUT.getValue(SettingsGroup.SOUND).first().keys)
    }

    @Test
    fun theServerRowsSayWhereTheyStand() {
        assertEquals("Not set", rommStatus(dev.odinportal.lumen.core.romm.RomMState()))
        assertEquals("Not answering", rommStatus(dev.odinportal.lumen.core.romm.RomMState(address = "http://nas", error = "x")))
        assertEquals("3 games", rommStatus(dev.odinportal.lumen.core.romm.RomMState(address = "http://nas", games = 3)))
        assertEquals("Not set", streamingStatus(dev.odinportal.lumen.core.pchost.PcHostState()))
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

/** LumenDo (user, 2026-12-17): the collections, once filters, are tabs after the platforms. */
class LumenDoCollectionTabsTest {
    @Test
    fun aCollectionWithGamesIsATabWithItsOwnName() {
        val games = listOf(
            dev.odinportal.lumen.home.fakes.fakeGame(1, dev.odinportal.lumen.core.library.GameSource.ANDROID_NATIVE),
            dev.odinportal.lumen.home.fakes.fakeGame(2, dev.odinportal.lumen.core.library.GameSource.ANDROID_NATIVE),
        )
        val couch = dev.odinportal.lumen.home.shell.GameCollection("a", "Couch co-op", listOf(games[0].id))
        val empty = dev.odinportal.lumen.home.shell.GameCollection("b", "Empty")
        val tabs = collectionTabs(listOf(couch, empty), games)
        assertEquals(listOf("Couch co-op"), tabs.map { it.label })
        assertEquals(PlatformTab.PREFIX + COLLECTION_TAB + "a", tabs.single().name)
        assertTrue(tabs.single().matches(games[0]))
        assertTrue(!tabs.single().matches(games[1]))
        val all = homeTabs(games, emptySet(), emptyList(), autoPlatforms = true, pinnedApps = emptyList(), collections = listOf(couch))
        assertEquals("after the sources and platforms", "Couch co-op", all.last().label)
    }
}
