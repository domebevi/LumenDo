package dev.odinportal.lumen.home.screens

import dev.odinportal.lumen.core.settings.UiSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** LumenDo: the settings' categories, pages and rows as the user approved them (2026-12-29). */
class LumenDoSettingsGroupsTest {
    @Test
    fun theCategoriesAndTheirPagesComeInTheAgreedOrder() {
        // user, 2026-12-29
        assertEquals(listOf("Look", "Games", "Controllers", "Connections", "Sound", "System"), SettingsGroup.CATEGORIES.map { it.label })
        assertEquals(listOf("Picture"), pagesOf(SettingsGroup.LOOK))
        assertEquals("user, 2026-12-30: Games was too full", listOf("Platforms", "Folders"), pagesOf(SettingsGroup.GAMES))
        assertEquals(listOf("Profiles", "Accessibility", "Notifications", "Game media", "Setup", "Backups"), pagesOf(SettingsGroup.SYSTEM))
        assertEquals("every group has its rows", SettingsGroup.entries.toSet(), SETTINGS_LAYOUT.keys)
        for (page in SettingsGroup.entries.filter { it.parent != null }) {
            assertEquals("${page.label}'s row is in its category", page.parent, settingsGroupOf(page.pageKey))
        }
    }

    /** The pages of [category], in the order of their rows. */
    private fun pagesOf(category: SettingsGroup): List<String> {
        val keys = SETTINGS_LAYOUT.getValue(category).flatMap { it.keys }
        return SettingsGroup.entries.filter { it.pageKey in keys }.sortedBy { keys.indexOf(it.pageKey) }.map { it.label }
    }

    @Test
    fun eachCategorysSectionsComeInTheAgreedOrder() {
        fun sections(group: SettingsGroup) = SETTINGS_LAYOUT.getValue(group).map { it.title }
        assertEquals(listOf("Colour", "Background", "Home", "Game page", "Second screen"), sections(SettingsGroup.LOOK))
        assertEquals(listOf("Library", "Home", "Launching"), sections(SettingsGroup.GAMES))
        assertEquals(listOf("Players", "Buttons", "Stick lights"), sections(SettingsGroup.CONTROLLERS))
        assertEquals(listOf("Saves", "Servers", "Accounts", "Artwork"), sections(SettingsGroup.CONNECTIONS))
        assertEquals(listOf("Volume", "Menus"), sections(SettingsGroup.SOUND))
        assertEquals(listOf("You", "Device", "LumenDo"), sections(SettingsGroup.SYSTEM))
    }

    @Test
    fun eachRowIsWhereItIsLookedFor() {
        assertEquals("Look · Background", settingsPlaceOf(SettingsKeys.BACKGROUND))
        assertEquals("Look · Picture", settingsPlaceOf("wallpaper_picture"))
        assertEquals("Look · Game page", settingsPlaceOf(SettingsKeys.PLAYS))
        assertEquals("Games · Platforms", settingsPlaceOf(PlatformKeys.row("gc")))
        assertEquals("Games · Folders", settingsPlaceOf(FolderSettingsKeys.BIOS))
        assertEquals("Games · Launching", settingsPlaceOf("launch_cover"))
        assertEquals("Games · Home", settingsPlaceOf(SettingsKeys.COLLECTIONS))
        assertEquals("Controllers · Buttons", settingsPlaceOf("swap_ab"))
        assertEquals("Connections · Servers", settingsPlaceOf(ConnectionKeys.row(ConnectionKeys.ROMM)))
        assertEquals("Connections · Artwork", settingsPlaceOf(ConnectionKeys.row(ConnectionKeys.STEAMGRIDDB)))
        assertEquals("Controllers · Players", settingsPlaceOf(SettingsKeys.PLAYERS_ORDER))
        assertEquals("System · Device", settingsPlaceOf("use_as_home"))
        assertEquals("System · Backups", settingsPlaceOf("back_up"))
        assertEquals("System · Profiles", settingsPlaceOf(SettingsKeys.PROFILES))
        for (key in ConnectionKeys.ORDER) assertEquals(key, SettingsGroup.CONNECTIONS, settingsGroupOf(ConnectionKeys.row(key)))
        assertEquals("an unlisted row is still reached", "System · More", settingsPlaceOf("something_new"))
        val listed = SETTINGS_LAYOUT.values.flatten().flatMap { it.keys }
        for (gone in listOf("ui_size", "refresh_rate", "interface_sounds", "play_trailers")) assertFalse(gone, gone in listed)
        assertEquals("no row in two places", listed.size, listed.toSet().size)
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
    fun hideGamesNotInstalledIsInsideHiddenGames() {
        // user, 2026-12-20
        val listed = SETTINGS_LAYOUT.values.flatten().flatMap { it.keys }
        assertFalse(SettingsKeys.HIDE_NOT_INSTALLED in listed)
        assertEquals(listOf(SettingsKeys.HIDDEN_GAMES), SETTINGS_LAYOUT.values.flatten().flatMap { it.keys }.filter { it == SettingsKeys.HIDDEN_GAMES })
        var set: Boolean? = null
        val row = hideNotInstalledItem(false) { set = it } as dev.odinportal.lumen.home.ui.SettingsItem.Toggle
        assertEquals(SettingsKeys.HIDE_NOT_INSTALLED, row.key)
        row.onToggle(true)
        assertEquals(true, set)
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
