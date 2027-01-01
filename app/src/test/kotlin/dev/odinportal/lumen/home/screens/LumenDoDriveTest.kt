package dev.odinportal.lumen.home.screens

import dev.odinportal.lumen.core.saves.SaveServer
import dev.odinportal.lumen.core.saves.SaveSyncResult
import dev.odinportal.lumen.core.saves.SavesMoved
import dev.odinportal.lumen.home.drive.DriveState
import dev.odinportal.lumen.home.shell.NoticeKind
import dev.odinportal.lumen.home.shell.SavesNews
import dev.odinportal.lumen.home.shell.gotNotice
import dev.odinportal.lumen.home.shell.savesNewsOf
import dev.odinportal.lumen.home.shell.sentNotice
import dev.odinportal.lumen.home.ui.SettingsItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** LumenDo (user, 2026-12-29): Google Drive instead of RomM for the saves, chosen in Settings > Connections. */
class LumenDoDriveTest {
    private fun panel(drive: DriveState, connect: () -> Unit = {}, disconnect: () -> Unit = {}) = connections(
        ConnectionsState(
            romm = dev.odinportal.lumen.core.romm.RomMState(), artServer = null, artServerDefault = null, steam = null,
            steamWebApiKey = null, steamAutoSync = true, retro = null, steamGridDb = null,
            pc = dev.odinportal.lumen.core.pchost.PcHostState(), moonlight = false, drive = drive,
        ),
        {}, {}, {}, {}, {}, {}, {}, {}, connectDrive = connect, disconnectDrive = disconnect,
    ).single { it.item.key == ConnectionKeys.DRIVE }

    @Test
    fun onlyConnectedPlacesAreOfferedForTheSaves() {
        assertTrue(savesPlaceRows(savesPlaces(romM = false, drive = false), SaveServer.ROMM) {}.isEmpty())
        var set: String? = null
        val both = savesPlaceRows(savesPlaces(romM = true, drive = true), SaveServer.ROMM) { set = it }.single() as SettingsItem.Choice
        assertEquals(listOf("Off", "RomM", "Google Drive"), both.options)
        assertEquals("RomM", both.value)
        both.onSelect(2)
        assertEquals(SaveServer.DRIVE, set)
        both.onSelect(0)
        assertEquals(SaveServer.NOWHERE, set)
        val drive = savesPlaceRows(savesPlaces(romM = false, drive = true), SaveServer.ROMM) {}.single() as SettingsItem.Choice
        assertEquals("a place no longer connected syncs nothing", "Off", drive.value)
        assertEquals("Connections · Saves", settingsPlaceOf(ConnectionKeys.SAVES_PLACE))
    }

    @Test
    fun thePanelConnectsSaysWhoseDriveItIsAndWhatIsWrong() {
        var connects = 0
        var disconnects = 0
        val off = panel(DriveState(), connect = { connects++ })
        assertFalse(off.item.ready)
        off.buttons.single().run()
        assertEquals(1, connects)
        val on = panel(DriveState(connected = true, account = "dome@example.com"), disconnect = { disconnects++ })
        assertTrue(on.item.ready)
        assertEquals(listOf("Account" to "dome@example.com"), on.facts)
        on.buttons.single().run()
        assertEquals(1, disconnects)
        val full = panel(DriveState(connected = true, account = "", problem = "Your Google Drive is full."))
        assertFalse(full.item.ready)
        assertEquals("Your Google Drive is full.", full.item.about)
        assertEquals(listOf("Sign in again", "Disconnect"), full.buttons.map { it.label })
        assertTrue(full.facts.isEmpty())
    }

    @Test
    fun aPlatformsRowsNameThePlace() {
        val rows = platformSaveSyncItems(SaveServer.DRIVE, on = true, ready = true, toggle = {}, send = {}, get = {})
        assertEquals("Sync saves with Google Drive", (rows.first() as SettingsItem.Toggle).label)
        assertEquals(3, rows.size)
        assertTrue(platformSaveSyncItems(SaveServer.ROMM, on = true, ready = false, toggle = {}, send = {}, get = {}).isEmpty())
    }

    @Test
    fun sendSavesSaysWhyNothingWentAndChecksOnlyWhatDid() {
        // user, 2027-01-01: "No saves sent" came with a check, and the same for an error
        assertEquals(Triple("No saves sent", "Play and save once in each game first", NoticeKind.INFO), sentNotice(SavesMoved(unmatched = 3), "Google Drive"))
        assertEquals(Triple("No saves sent", "No saves found", NoticeKind.INFO), sentNotice(SavesMoved(), "Google Drive"))
        assertEquals(Triple("Saves not sent", "Your Google Drive is full.", NoticeKind.ALERT), sentNotice(SavesMoved(problem = "Your Google Drive is full."), "Google Drive"))
        assertEquals(Triple("Saves sent", "2 games", NoticeKind.DONE), sentNotice(SavesMoved(games = 2), "Google Drive"))
        assertEquals(Triple("No new saves", "", NoticeKind.INFO), gotNotice(SavesMoved(), "Google Drive"))
        assertEquals(Triple("Saves not fetched", "Can't reach Google Drive.", NoticeKind.ALERT), gotNotice(SavesMoved(problem = "Can't reach Google Drive."), "Google Drive"))
    }

    @Test
    fun aSyncSaysWhatItDidOnlyWhenSomethingMovedOrFailed() {
        // user, 2027-01-01: "quando avviene un sync fai apparire un popup durante il gioco che avvisi"
        fun news(result: SaveSyncResult, starting: Boolean) = savesNewsOf(result, SaveServer.DRIVE, starting)
        assertEquals(SavesNews("Saves from Google Drive", ok = true), news(SaveSyncResult.FETCHED, starting = true))
        assertEquals(SavesNews("Couldn't check saves on Google Drive", ok = false), news(SaveSyncResult.FAILED, starting = true))
        assertEquals(SavesNews("Saves sent to Google Drive", ok = true), news(SaveSyncResult.SENT, starting = false))
        assertEquals(SavesNews("Saves not sent to Google Drive", ok = false), news(SaveSyncResult.FAILED, starting = false))
        assertEquals(null, news(SaveSyncResult.NOTHING, starting = false))
    }
}
