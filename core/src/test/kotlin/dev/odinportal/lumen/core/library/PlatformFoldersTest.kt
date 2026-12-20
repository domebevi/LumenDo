package dev.odinportal.lumen.core.library

import org.junit.Assert.assertEquals
import org.junit.Test

/** LumenDo (user, 2026-12-20): a platform's games come from the folder named for it in the ROMs folder, or one chosen for it. */
class PlatformFoldersTest {
    private fun dir(id: String) = SafTree.Document(id, id.substringAfterLast('/').substringAfterLast(':'), isDirectory = true)
    private fun file(id: String) = SafTree.Document(id, id.substringAfterLast('/'), isDirectory = false)

    @Test
    fun theRomsFolderIsReadOnlyWithAutoOnAndEachChosenFolderStandsForItsPlatform() {
        val roms = "content://roms"
        val folders = PlatformFolders(chosen = mapOf("gc" to "content://dolphin/GC"))
        assertEquals(listOf(PlatformTree(roms, null), PlatformTree("content://dolphin/GC", "gc")), folders.trees(roms))
        assertEquals(listOf(PlatformTree("content://dolphin/GC", "gc")), folders.copy(auto = false).trees(roms))
        assertEquals(emptyList<PlatformTree>(), PlatformFolders().trees(null))
    }

    @Test
    fun theChosenFoldersSurviveBeingStoredEvenWithAnEqualsSignInTheirAddress() {
        val chosen = mapOf("gc" to "content://x/tree/a%3Db", "ps2" to "content://y/tree/c=d")
        assertEquals(chosen, PlatformFolders.decode(PlatformFolders.encode(chosen)))
        assertEquals(emptyMap<String, String>(), PlatformFolders.decode(setOf("bad", "=x", "gc=")))
    }

    @Test
    fun aChosenFolderIsReadAsItsPlatformWhateverItsNameAndTheRomsFolderSkipsThatPlatform() {
        val tree = mapOf(
            "primary:ROMS" to listOf(dir("primary:ROMS/gc"), dir("primary:ROMS/snes"), file("primary:ROMS/Zelda.rvz")),
            "primary:ROMS/gc" to listOf(file("primary:ROMS/gc/Old.iso")),
            "primary:ROMS/snes" to listOf(file("primary:ROMS/snes/Mario.sfc")),
            "primary:Mine" to listOf(file("primary:Mine/Wind Waker.rvz")),
        )
        fun names(list: List<Pair<EmuSystem, SafTree.Document>>) = list.map { it.first.id to it.second.name }.sortedBy { it.second }
        assertEquals(
            listOf("snes" to "Mario.sfc"),
            names(EmulationSource.scan("primary:ROMS", skip = setOf("gc")) { tree[it].orEmpty() }),
        )
        assertEquals(
            listOf("gc" to "Wind Waker.rvz"),
            names(EmulationSource.scan("primary:Mine", Emulation.system("gc")) { tree[it].orEmpty() }),
        )
    }
}
