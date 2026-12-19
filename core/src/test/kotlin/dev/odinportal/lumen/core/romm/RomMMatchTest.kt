package dev.odinportal.lumen.core.romm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The server's ROMs paired with the files already on the device (LumenDo). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RomMMatchTest {
    private fun rom(id: Int, file: String, updated: String? = null) =
        RomMRom(id, file, file, 0, 1, multipleFiles = false, coverPath = null, updatedAt = updated)

    @Test
    fun aNameLosesItsTagsExtensionAndCase() {
        assertEquals("ratchet clank", RomMMatch.loose("Ratchet & Clank (USA) (En,Fr) [!].chd"))
        assertEquals("ratchet clank", RomMMatch.loose("ratchet_clank (Europe).iso"))
        assertEquals("dr mario", RomMMatch.loose("Dr. Mario"))
        assertEquals("metroid prime", RomMMatch.loose("Metroid Prime {v1.02}.rvz"))
    }

    @Test
    fun theSameFileNamePairsInAnyCase() {
        assertEquals(mapOf(1 to "game (usa).chd"), RomMMatch.match(listOf(rom(1, "Game (USA).chd")), listOf("game (usa).chd")))
    }

    @Test
    fun anotherRegionOrFormatPairsWhenItIsTheOnlyOne() {
        val matched = RomMMatch.match(
            listOf(rom(1, "Okami (USA).iso"), rom(2, "Shadow of the Colossus (USA).chd")),
            listOf("okami (europe) (en,fr,de).chd", "ico (usa).chd"),
        )
        assertEquals(mapOf(1 to "okami (europe) (en,fr,de).chd"), matched)
    }

    @Test
    fun regionalCopiesNeverPairByGuess() {
        val copies = RomMMatch.match(listOf(rom(1, "Okami (USA).iso"), rom(2, "Okami (Europe).iso")), listOf("okami.chd"))
        assertTrue("two ROMs on the server have its name", copies.isEmpty())
    }

    @Test
    fun discsPairByTheirNumber() {
        val discs = RomMMatch.match(
            listOf(rom(1, "Final Fantasy X (USA) (Disc 1).chd"), rom(2, "Final Fantasy X (USA) (Disc 2).chd")),
            listOf("final fantasy x (europe) (disc 1).chd", "final fantasy x (europe) (disc 2).chd"),
        )
        assertEquals(mapOf(1 to "final fantasy x (europe) (disc 1).chd", 2 to "final fantasy x (europe) (disc 2).chd"), discs)
        assertEquals("2", RomMMatch.disc("Game (CD 02 of 3).chd"))
        assertEquals(null, RomMMatch.disc("Game (USA).chd"))
    }

    @Test
    fun theSameNameWithAnotherExtensionPairsBeforeTheTags() {
        // the USA copy, converted to chd: Europe stays apart, though both are "okami" without tags
        val matched = RomMMatch.match(listOf(rom(1, "Okami (USA).iso"), rom(2, "Okami (Europe).iso")), listOf("okami (usa).chd"))
        assertEquals(mapOf(1 to "okami (usa).chd"), matched)
    }

    @Test
    fun accentsArticlesAndAmpersandsDoNotSplitAName() {
        assertEquals(RomMMatch.loose("Pokemon Stadium (USA).z64"), RomMMatch.loose("Pokémon Stadium (Europe).n64"))
        assertEquals(RomMMatch.loose("Legend of Zelda, The - Wind Waker.rvz"), RomMMatch.loose("The Legend of Zelda - Wind Waker (USA).iso"))
        assertEquals(RomMMatch.loose("Ratchet and Clank.iso"), RomMMatch.loose("Ratchet & Clank (USA).chd"))
        assertEquals("metroid prime", RomMMatch.loose("Metroid Prime (USA).nkit.iso"))
    }

    @Test
    fun anotherCopyOfAnInstalledGameIsNotOfferedToDownload() {
        val roms = listOf(
            rom(1, "Okami (USA).iso"), rom(2, "Okami (Europe).iso"),
            rom(3, "Final Fantasy VII (USA) (Disc 1).chd"), rom(4, "Final Fantasy VII (USA) (Disc 2).chd"),
            rom(5, "Xenogears (USA) (Disc 1).chd"), rom(6, "Xenogears (USA) (Disc 2).chd"),
            rom(7, "Ico (USA).iso"),
        )
        // a playlist stands for every disc; one disc on the device leaves the others to download
        val local = listOf("okami.chd", "final fantasy vii.m3u", "xenogears (japan) (disc 1).chd")
        assertEquals(setOf(1, 2, 3, 4, 5), RomMMatch.onDevice(roms, local))
    }

    @Test
    fun aServerGameOfSeveralFilesIsOnTheDeviceWhenItsDiscsAre() {
        val folder = RomMRom(9, "Parasite Eve", "Parasite Eve (USA)", 0, 1, multipleFiles = true, coverPath = null)
        assertEquals(setOf(9), RomMMatch.onDevice(listOf(folder), listOf("parasite eve (usa) (disc 1).chd", "parasite eve (usa) (disc 2).chd")))
    }

    @Test
    fun anExactPairIsNotTakenAgainByAName() {
        val matched = RomMMatch.match(listOf(rom(1, "Okami (USA).chd"), rom(2, "Okami (Europe).chd")), listOf("okami (usa).chd"))
        assertEquals(mapOf(1 to "okami (usa).chd"), matched)
    }

    @Test
    fun theServersUpdateTimeIsRead() {
        val (roms, _) = RomMApi.parseRoms("""[{"id":7,"fs_name":"Game.chd","platform_id":1,"updated_at":"2026-12-11T20:00:00Z"}]""")
        assertEquals("2026-12-11T20:00:00Z", roms.single().updatedAt)
    }

    @Test
    fun aDownloadedGameIsFoundInTheRomsFolderBySystemAndFileName() {
        fun entry(id: String, extras: Map<String, String>) = dev.odinportal.lumen.core.library.GameEntry(
            id, "Okami", "", null, dev.odinportal.lumen.core.library.GameSource.EMULATION, null, 0L, launchExtras = extras,
        )
        val romm = entry(
            "romm:s:7",
            mapOf(dev.odinportal.lumen.core.library.Emulation.EXTRA_SYSTEM to "ps2", RomMApi.EXTRA_ROM_ID to "7", RomMApi.EXTRA_FILE to "Okami (USA).chd"),
        )
        val other = entry("rom:gc:1", mapOf(dev.odinportal.lumen.core.library.Emulation.EXTRA_SYSTEM to "gc", dev.odinportal.lumen.core.library.Emulation.EXTRA_DOCUMENT_ID to "primary:Roms/gc/Okami (USA).chd"))
        assertEquals("not downloaded yet", null, RomMApi.localCopy(romm, listOf(romm, other)))
        val local = entry("rom:ps2:2", mapOf(dev.odinportal.lumen.core.library.Emulation.EXTRA_SYSTEM to "ps2", dev.odinportal.lumen.core.library.Emulation.EXTRA_DOCUMENT_ID to "primary:Roms/ps2/okami (usa).chd"))
        assertEquals(local, RomMApi.localCopy(romm, listOf(romm, other, local)))
        assertEquals("a game not from RomM follows nothing", null, RomMApi.localCopy(local, listOf(local)))
    }
}
