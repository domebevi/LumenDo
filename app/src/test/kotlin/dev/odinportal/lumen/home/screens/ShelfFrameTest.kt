package dev.odinportal.lumen.home.screens

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** LumenDo: the Shelf's art and trailer frame sits at the top right, 16:9, clear of the covers. */
class ShelfFrameTest {
    @Test
    fun onTheHandheldTheFrameIsTwoThirdsWideAndSixteenByNine() {
        // the Odin 2 Portal at the default UI size: 1536 x 864 su
        val (width, height) = shelfFrameSize(1536f, 864f)
        assertEquals(1536f * SHELF_FRAME_WIDTH_SHARE, width, 0.01f)
        assertEquals(width * 9f / 16f, height, 0.01f)
        assertTrue("the frame ends above the screen's lower third: $height", height < 864f * SHELF_FRAME_MAX_HEIGHT_SHARE)
    }

    @Test
    fun aTallWindowCapsTheFrameHeight() {
        val (_, height) = shelfFrameSize(1536f, 1000f * 0.6f)
        assertEquals(600f * SHELF_FRAME_MAX_HEIGHT_SHARE, height, 0.01f)
    }

    /** The game's page: a bigger frame, still 16:9, never taller than the screen. */
    @Test
    fun theGamesPageFrameIsBiggerAndStaysSixteenByNine() {
        val (shelfWidth, _) = shelfFrameSize(1536f, 864f)
        val (width, height) = shelfFrameSize(1536f, 864f, widthShare = 0.85f, maxHeightShare = 1f)
        assertTrue(width > shelfWidth)
        assertEquals(width * 9f / 16f, height, 0.01f)
        assertTrue(height <= 864f)
    }
}
