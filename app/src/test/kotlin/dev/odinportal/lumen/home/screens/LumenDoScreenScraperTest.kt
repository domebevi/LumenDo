package dev.odinportal.lumen.home.screens

import dev.odinportal.lumen.core.screenscraper.ScreenScraperQuota
import dev.odinportal.lumen.core.screenscraper.ScreenScraperState
import dev.odinportal.lumen.home.shell.Destination
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** LumenDo (user, 2027-01-01): ScreenScraper without a RomM server, connected in Settings > Connections. */
class LumenDoScreenScraperTest {
    private fun panel(state: ScreenScraperState, open: (Destination) -> Unit = {}, disconnect: () -> Unit = {}) = connections(
        ConnectionsState(
            romm = dev.odinportal.lumen.core.romm.RomMState(), artServer = null, artServerDefault = null, steam = null,
            steamWebApiKey = null, steamAutoSync = true, retro = null, steamGridDb = null,
            pc = dev.odinportal.lumen.core.pchost.PcHostState(), moonlight = false, screenScraper = state,
        ),
        open, {}, {}, {}, {}, {}, {}, {}, disconnectScreenScraper = disconnect,
    ).single { it.item.key == ConnectionKeys.SCREENSCRAPER }

    @Test
    fun thePanelConnectsSaysWhatIsLeftTodayAndWhatIsWrong() {
        var opened: Destination? = null
        var disconnects = 0
        val off = panel(ScreenScraperState(loaded = true), open = { opened = it })
        assertFalse(off.item.ready)
        assertTrue(off.facts.isEmpty())
        off.buttons.single().run()
        assertEquals(Destination.ScreenScraperLogin, opened)
        val on = panel(ScreenScraperState(loaded = true, user = "dome", quota = ScreenScraperQuota(12, 20000)), disconnect = { disconnects++ })
        assertTrue(on.item.ready)
        assertEquals(listOf("Account" to "dome", "Requests today" to "12 of 20000"), on.facts)
        on.buttons.last().run()
        assertEquals(1, disconnects)
        val used = panel(ScreenScraperState(loaded = true, user = "dome", problem = "Used up."))
        assertFalse(used.item.ready)
        assertEquals("Used up.", used.item.about)
        assertEquals("Connections · Artwork", settingsPlaceOf(ConnectionKeys.row(ConnectionKeys.SCREENSCRAPER)))
    }

    @Test
    fun theDeveloperLoginIsAskedForOnce() {
        assertNotNull(screenScraperMissing("", "pw", "dev", "x", known = true))
        assertNotNull(screenScraperMissing("dome", "", "dev", "x", known = true))
        assertNotNull(screenScraperMissing("dome", "pw", "", "", known = false))
        assertNotNull("half of a new one", screenScraperMissing("dome", "pw", "dev", "", known = true))
        assertNull(screenScraperMissing("dome", "pw", "", "", known = true))
        assertNull(screenScraperMissing("dome", "pw", "dev", "x", known = false))
    }
}
