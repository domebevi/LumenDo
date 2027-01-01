package dev.odinportal.lumen.core.backup

import org.junit.Assert.assertEquals
import org.junit.Test

/** LumenDo (user, 2027-01-01): a backup's games found again on a new device, whose card has another id. */
class GameLinksTest {
    private fun find(saved: String, vararg device: String) = GameLinks.find(listOf(saved), device.toSet())[saved]

    @Test
    fun appsAndPcGamesKeepTheirIds() {
        assertEquals("android:com.a", find("android:com.a", "android:com.a", "android:com.b"))
        assertEquals(null, find("android:com.a", "android:com.b"))
        assertEquals(null, find("gamenative:STEAM:1", "droiddeck:STEAM:1"))
    }

    @Test
    fun aRomIsFoundOnAnotherCardInAnotherFolderAndWithAnotherType() {
        val saved = "rom:psx:1234-ABCD:ROMs/psx/RPG/Crash (USA).chd"
        assertEquals("rom:psx:9999-0000:Games/PSX/RPG/Crash (USA).chd", find(saved, "rom:psx:9999-0000:Games/PSX/RPG/Crash (USA).chd"))
        assertEquals("rom:psx:primary:ROMS/psx/Crash (USA).chd", find(saved, "rom:psx:primary:ROMS/psx/Crash (USA).chd"))
        assertEquals("rom:psx:primary:ROMS/psx/Crash (USA).pbp", find(saved, "rom:psx:primary:ROMS/psx/Crash (USA).pbp"))
        assertEquals("rom:psx:primary:ROMS/psx/Crash.chd", find(saved, "rom:psx:primary:ROMS/psx/Crash.chd"))
    }

    @Test
    fun anotherConsoleAnotherDiscOrAnUnclearNameIsNotTheSameGame() {
        assertEquals(null, find("rom:gb:1-1:ROMs/gb/Tetris.zip", "rom:nes:2-2:ROMs/nes/Tetris.zip"))
        assertEquals(null, find("rom:psx:1-1:ROMs/psx/FF7 (Disc 1).chd", "rom:psx:2-2:ROMs/psx/FF7 (Disc 2).chd"))
        assertEquals(null, find("rom:gba:1-1:ROMs/gba/Zelda.gba", "rom:gba:2-2:ROMs/gba/Zelda (USA).gba", "rom:gba:2-2:ROMs/gba/Zelda (Europe).gba"))
    }

    @Test
    fun twoCopiesInFoldersStayApartAndATakenGameIsNotGivenTwice() {
        val saved = listOf("rom:gba:1-1:ROMs/gba/a/Zelda.gba", "rom:gba:1-1:ROMs/gba/b/Zelda.gba")
        val device = setOf("rom:gba:2-2:R/gba/a/Zelda.gba", "rom:gba:2-2:R/gba/b/Zelda.gba")
        assertEquals(mapOf(saved[0] to "rom:gba:2-2:R/gba/a/Zelda.gba", saved[1] to "rom:gba:2-2:R/gba/b/Zelda.gba"), GameLinks.find(saved, device))
        assertEquals(emptyMap<String, String>(), GameLinks.find(saved, setOf("rom:gba:2-2:R/gba/Zelda.gba"), taken = setOf("rom:gba:2-2:R/gba/Zelda.gba")))
    }
}
