package dev.odinportal.lumen.home.screens

import org.junit.Assert.assertEquals
import org.junit.Test

/** The Shelf while a trailer plays: the staged cover glides to the row's start, the others slide out and fade. */
class CoverStageTest {
    @Test
    fun theRowStaysPutWithoutATrailer() {
        assertEquals(CoverStage(0f, 1f), coverStage(staged = true, offsetPx = 900f, slidePx = 160f, t = 0f))
        assertEquals(CoverStage(0f, 1f), coverStage(staged = false, offsetPx = 300f, slidePx = 160f, t = 0f))
    }

    @Test
    fun theStagedCoverLandsOnTheFirstSlotAndStaysSolid() {
        assertEquals(CoverStage(-900f, 1f), coverStage(staged = true, offsetPx = 900f, slidePx = 160f, t = 1f))
        assertEquals(CoverStage(-450f, 1f), coverStage(staged = true, offsetPx = 900f, slidePx = 160f, t = 0.5f))
    }

    @Test
    fun theOtherCoversSlideLeftAndVanish() {
        assertEquals(CoverStage(-160f, 0f), coverStage(staged = false, offsetPx = 300f, slidePx = 160f, t = 1f))
        assertEquals(CoverStage(-80f, 0.5f), coverStage(staged = false, offsetPx = 300f, slidePx = 160f, t = 0.5f))
        assertEquals("overshoot is clamped", CoverStage(-160f, 0f), coverStage(staged = false, offsetPx = 0f, slidePx = 160f, t = 1.2f))
    }
}
