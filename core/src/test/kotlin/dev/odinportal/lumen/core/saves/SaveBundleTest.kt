package dev.odinportal.lumen.core.saves

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** LumenDo (user, 2026-12-20): a game's saves zipped for RomM, and which files are the game's. */
class SaveBundleTest {
    @Test
    fun theFilesThatChangedWhileTheGameRanAreItsOwn() {
        val files = listOf(
            SaveBundle.SaveFile("Card A/EUR/01-GALE-zelda.gci", 10_500),
            SaveBundle.SaveFile("Card A/EUR/01-GM4E-mario.gci", 4_000),
            SaveBundle.SaveFile("BISLPM-65880/data", 20_000),
            SaveBundle.SaveFile("late.srm", 23_000),
        )
        assertEquals(setOf("Card A/EUR/01-GALE-zelda.gci", "BISLPM-65880/data"), SaveBundle.changedDuring(files, startedAt = 10_000, endedAt = 20_000))
        // FAT keeps times to two seconds
        assertEquals(setOf("Card A/EUR/01-GALE-zelda.gci", "BISLPM-65880/data"), SaveBundle.changedDuring(files, startedAt = 12_000, endedAt = 18_000))
    }

    @Test
    fun aBundleComesBackAsItWentAndNothingLandsOutsideTheFolder() {
        val files = mapOf("Card A/EUR/a.gci" to byteArrayOf(1, 2, 3), "Game.srm" to byteArrayOf(9))
        val back = SaveBundle.unzip(SaveBundle.zip(files))
        assertEquals(files.keys, back.keys)
        assertArrayEquals(byteArrayOf(1, 2, 3), back["Card A/EUR/a.gci"])

        assertNull(SaveBundle.safePath("../Android/data/x"))
        assertNull(SaveBundle.safePath("/sdcard/x"))
        assertNull(SaveBundle.safePath("a//b"))
        assertEquals("a/b", SaveBundle.safePath("a\\b"))
        assertEquals(emptySet<String>(), SaveBundle.unzip(SaveBundle.zip(mapOf("../evil" to byteArrayOf(1)))).keys)
    }

    @Test
    fun theHashFollowsTheFilesNotTheirOrder() {
        val a = mapOf("x" to byteArrayOf(1), "y" to byteArrayOf(2))
        val b = linkedMapOf("y" to byteArrayOf(2), "x" to byteArrayOf(1))
        assertEquals(SaveBundle.hash(a), SaveBundle.hash(b))
        assertNotEquals(SaveBundle.hash(a), SaveBundle.hash(mapOf("x" to byteArrayOf(1), "y" to byteArrayOf(3))))
    }
}
