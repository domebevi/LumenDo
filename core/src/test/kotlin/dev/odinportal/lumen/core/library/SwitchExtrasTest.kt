package dev.odinportal.lumen.core.library

import org.junit.Assert.assertEquals
import org.junit.Test

/** LumenDo: a Switch game's updates and DLC aren't games of their own; a game is never lost with them. */
class SwitchExtrasTest {
    private fun kept(vararg files: String) =
        SwitchExtras.removed(files.map { "primary:ROMs/switch/$it" }) { it }.map { it.removePrefix("primary:ROMs/switch/") }

    @Test
    fun theTitleIdSaysWhatAFileIs() {
        assertEquals(
            listOf("Zelda [01007EF00011E000][v0].nsp"),
            kept("Zelda [01007EF00011E000][v0].nsp", "Zelda [01007EF00011E800][v786432].nsp", "Zelda [01007EF00011F001][v0].nsp"),
        )
        // the game packed with its update, the update's version in the name
        assertEquals(1, kept("Mario Kart [0100152000022000][v1048576].nsp").size)
        assertEquals(1, kept("Mario Kart [0100152000022000+0100152000022800].nsp").size)
    }

    @Test
    fun withoutOneTheNameDoesWhenTheGameIsThereToo() {
        assertEquals(
            listOf("Mario Kart 8 Deluxe.xci"),
            kept("Mario Kart 8 Deluxe.xci", "Mario Kart 8 Deluxe Update 3.0.3.nsp", "Mario Kart 8 Deluxe (v3.0.3).nsp", "Mario Kart 8 Deluxe/DLC/Mario Kart 8 Deluxe Booster.nsz"),
        )
        for (alone in listOf("Zelda (Base + Update + DLC).nsp", "Zelda v1.0.0.nsp", "Zelda (Update 1.6.0).xci")) {
            assertEquals(listOf(alone, "Kirby.nsp"), kept(alone, "Kirby.nsp"))
        }
    }

    /** Peanuts Native makes an entry per game of a collection, with the title ID of that program. */
    @Test
    fun aNativePortsFileIsAlwaysAGame() {
        val files = arrayOf("Kingdom Hearts [0100000000010001].nutshell", "Kingdom Hearts II [0100000000010003].nutshell", "0100000000010001.nup")
        assertEquals(files.toList(), kept(*files))
    }
}
