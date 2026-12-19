package dev.odinportal.lumen.core.metadata

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** LumenDo: a cover chosen in Lumen and the one on RomM, kept in step both ways (user, 2026-12-19). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CoverSyncTest {
    @get:Rule val temp = TemporaryFolder()

    private val t0 = CoverSync.parseTime("2026-12-19T21:00:00+00:00")!!

    @Test
    fun withoutAChosenCoverNothingIsDone() {
        assertEquals(CoverOutcome.NOTHING, CoverSync.decide(CoverSyncEntry(baseline = "a"), hasLocalCover = false, serverHash = "b", serverChangedAt = t0))
    }

    @Test
    fun aCoverChosenBeforeKeepingInStepTakesTheServersAsItsBaselineAndBothStay() {
        assertEquals(CoverOutcome.ADOPT, CoverSync.decide(null, true, "a", t0))
    }

    @Test
    fun theServersOwnCoverUnchangedLeavesTheChoice() {
        assertEquals(CoverOutcome.NOTHING, CoverSync.decide(CoverSyncEntry(baseline = "a"), true, "a", t0))
        // its other changes move updated_at but not the cover: a cover waiting to go still goes
        assertEquals(CoverOutcome.KEEP_LOCAL, CoverSync.decide(CoverSyncEntry(pendingSince = t0, baseline = "a"), true, "a", t0 + 60_000))
    }

    @Test
    fun aCoverChangedOnTheServerReplacesTheOneChosenInLumen() {
        assertEquals(CoverOutcome.TAKE_SERVER, CoverSync.decide(CoverSyncEntry(baseline = "a"), true, "b", t0))
    }

    @Test
    fun withBothChangedTheLaterWins() {
        val waiting = CoverSyncEntry(pendingSince = t0, baseline = "a")
        assertEquals(CoverOutcome.TAKE_SERVER, CoverSync.decide(waiting, true, "b", t0 + 1))
        assertEquals(CoverOutcome.KEEP_LOCAL, CoverSync.decide(waiting, true, "b", t0 - 1))
        // when the server's time can't be read, the player's choice stays
        assertEquals(CoverOutcome.KEEP_LOCAL, CoverSync.decide(waiting, true, "b", null))
    }

    @Test
    fun aFirstChoiceGoesEvenWithNoBaseline() {
        assertEquals(CoverOutcome.KEEP_LOCAL, CoverSync.decide(CoverSyncEntry(pendingSince = t0), true, "z", t0 + 1))
    }

    @Test
    fun rommsTimesAreRead() {
        assertEquals(t0 + 123, CoverSync.parseTime("2026-12-19T21:00:00.123456+00:00"))
        assertEquals(t0 - 3_600_000, CoverSync.parseTime("2026-12-19T21:00:00+01:00"))
        assertEquals(t0, CoverSync.parseTime("2026-12-19T21:00:00"))
        assertNull(CoverSync.parseTime("yesterday"))
        assertNull(CoverSync.parseTime(null))
    }

    @Test
    fun theStateOutlivesTheAppAndAChoiceMadeWhileSendingStillWaits() {
        val file = File(temp.root, "cover-sync.json")
        val state = CoverSyncState(file)
        state.chosen("g", 1)
        state.chosen("g", 2)
        // the cover chosen at 1 went, but the one chosen at 2 hasn't yet
        state.sent("g", 1, "h1")
        assertEquals(CoverSyncEntry(pendingSince = 2, baseline = "h1"), state.get("g"))
        state.sent("g", 2, "h2")
        assertEquals(CoverSyncEntry(baseline = "h2"), CoverSyncState(file).get("g"))
        assertTrue(CoverSyncState(file).pending().isEmpty())
        state.chosen("g", 3)
        state.dropPending("g", at = 4)
        assertEquals(mapOf("g" to 3L), CoverSyncState(file).pending())
        state.dropPending("g")
        assertEquals(CoverSyncEntry(baseline = "h2"), CoverSyncState(file).get("g"))
        state.inStep("g", "h3")
        assertEquals(CoverSyncEntry(baseline = "h3"), CoverSyncState(file).get("g"))
    }

    @Test
    fun theSameBytesHashTheSame() {
        assertEquals(CoverSync.hash(byteArrayOf(1, 2, 3)), CoverSync.hash(byteArrayOf(1, 2, 3)))
        assertTrue(CoverSync.hash(byteArrayOf(1, 2, 3)) != CoverSync.hash(byteArrayOf(1, 2, 4)))
    }
}
