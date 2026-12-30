package dev.odinportal.lumen.core.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

/** LumenDo: Roms, Systems and BIOS in one main folder (user, 2026-12-30). */
class MainFoldersTest {
    private fun find(vararg names: String) = MainFolders.find(names.map { LibraryFolders.Folder("id:$it", it) })

    @Test
    fun theThreeFoldersAreFoundInAnyCaseAndSystemsWinsOverSaves() {
        assertEquals(MainFolders.Found("id:ROMS", "id:Systems", "id:bios"), find("Movies", "Saves", "ROMS", "Systems", "bios"))
        assertEquals("the older name", "id:Saves", find("Saves").systems)
        assertFalse(find("Movies", "Roms2").any)
    }

    @Test
    fun aFoldersParentIsTheMainFolder() {
        assertEquals("1234-ABCD:Games", MainFolders.parentOf("1234-ABCD:Games/Roms"))
        assertEquals("1234-ABCD:", MainFolders.parentOf("1234-ABCD:Roms"))
        assertNull(MainFolders.parentOf("primary:"))
        assertEquals("primary:BIOS", MainFolders.inside("primary:", "BIOS"))
        assertEquals("primary:Games/BIOS", MainFolders.inside("primary:Games", "BIOS"))
    }
}
