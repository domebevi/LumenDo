package dev.odinportal.lumen.core.saves

import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.core.library.GameEntry
import dev.odinportal.lumen.core.library.GameSource
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.Deflater
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** LumenDo (user, 2027-01-01): saves from before the sync go to a game only when it is certainly theirs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SaveMatchTest {
    private fun game(system: String, file: String) = GameEntry(
        id = "rom:$system:$file", title = file, packageName = "x", component = null, source = GameSource.EMULATION,
        lastPlayedAtMillis = null, totalPlayMillis = 0L,
        launchExtras = mapOf(Emulation.EXTRA_SYSTEM to system, Emulation.EXTRA_DOCUMENT_ID to "primary:ROMS/$system/$file"),
    )

    private fun match(system: String, games: List<GameEntry>, vararg paths: String, discs: Map<String, DiscId> = emptyMap()) = runBlocking {
        SaveMatch.of(system, games, paths.map { SaveBundle.SaveFile(it, 0L) }) { discs[it.id] }
    }

    private fun reader(bytes: ByteArray) = DiscReader { offset, size ->
        if (offset + size > bytes.size) null else bytes.copyOfRange(offset.toInt(), offset.toInt() + size)
    }

    @Test
    fun aSaveNamedAsTheRomIsItsGames() {
        val mario = game("snes", "Super Mario World (Europe).sfc")
        val games = listOf(mario, game("nes", "Tetris.nes"), game("gb", "Tetris.gb"))
        val found = match("snes", games, "snes/Super Mario World (Europe).srm", "Super Mario World (Europe).srm", "snes/Another.srm", "nes/Tetris.srm")
        assertEquals(mapOf(mario.id to setOf("snes/Super Mario World (Europe).srm", "Super Mario World (Europe).srm")), found.files)
        assertEquals(listOf("snes/Another.srm"), found.left)
        // the same name on two platforms: only where the folder says which
        val tetris = match("gb", games, "gb/Tetris.srm", "Tetris.srm")
        assertEquals(setOf("gb/Tetris.srm"), tetris.files.values.single())
        assertEquals(listOf("Tetris.srm"), tetris.left)
    }

    @Test
    fun anotherPlatformsFolderIsNeverThisGames() {
        // the SNES game isn't in the library any more; the NES one of the same name is
        assertEquals(emptyMap<String, Set<String>>(), match("nes", listOf(game("nes", "Tetris.nes")), "snes/Tetris.srm").files)
    }

    @Test
    fun aSaveUnderTheDiscsCodeIsItsGames() {
        val melee = game("gc", "Melee.rvz")
        val one = game("gc", "RE (Disc 1).rvz")
        val two = game("gc", "RE (Disc 2).rvz")
        val discs = mapOf(melee.id to DiscId("GALE01"), one.id to DiscId("GBIE08", 0), two.id to DiscId("GBIE08", 1))
        val found = match("gc", listOf(melee, one, two), "USA/Card A/01-GALE-Smash.gci", "USA/Card A/08-GBIE-re.gci", "USA/Card A/01-GZLE-z.gci", "SRAM.raw", discs = discs)
        assertEquals(mapOf(melee.id to setOf("USA/Card A/01-GALE-Smash.gci"), one.id to setOf("USA/Card A/08-GBIE-re.gci")), found.files)
        assertEquals(listOf("USA/Card A/01-GZLE-z.gci"), found.left)

        assertEquals(true, DiscId.owns("wii", "RSBE01", "00010000/52534245/data/save.bin"))
        assertEquals(false, DiscId.owns("wii", "RSBE01", "00010000/52534250/data/save.bin"))
        assertEquals(true, DiscId.owns("psp", "ULUS10041", "ULUS10041S00/PARAM.SFO"))
        assertEquals(true, DiscId.owns("ps2", "SLUS-21168", "Mcd001.ps2/BASLUS-21168GOW/icon.sys"))
        // a memory card in one file is every game's
        assertEquals(listOf("Mcd001.ps2"), match("ps2", listOf(game("ps2", "A.iso")), "Mcd001.ps2", discs = mapOf("rom:ps2:A.iso" to DiscId("SLUS-21168"))).left)
    }

    @Test
    fun theCodeIsReadFromEachFormat() {
        val head = ByteArray(0x20).also {
            "GALE01".toByteArray().copyInto(it)
            it[6] = 1
            ByteBuffer.wrap(it).putInt(0x1C, 0xC2339F3D.toInt())
        }
        assertEquals(DiscId("GALE01", 1), DiscId.of("gc", reader(head)))
        assertEquals(DiscId("GALE01", 1), DiscId.of("gc", reader("RVZ\u0001".toByteArray() + ByteArray(0x54) + head)))
        val wbfs = ("WBFS".toByteArray() + ByteArray(0x1FC)).also { it[8] = 9 }
        assertEquals(DiscId("GALE01", 1), DiscId.of("wii", reader(wbfs + head)))
        assertNull(DiscId.of("gc", reader(ByteArray(64))))

        val psp = ByteArray(17 * 2048)
        "CD001".toByteArray().copyInto(psp, 16 * 2048 + 1)
        "ULUS-10041|".toByteArray().copyInto(psp, 16 * 2048 + 883)
        assertEquals(DiscId("ULUS10041"), DiscId.of("psp", reader(psp)))
        assertEquals(DiscId("ULUS10041"), DiscId.of("psp", reader(cso(psp))))
        assertNull(DiscId.of("psp", reader("MComprHD".toByteArray() + ByteArray(40_000))))
    }

    @Test
    fun aPlayStation2DiscIsReadByItsBootFile() {
        val iso = ByteArray(20 * 2048)
        val le = ByteBuffer.wrap(iso).order(ByteOrder.LITTLE_ENDIAN)
        "CD001".toByteArray().copyInto(iso, 16 * 2048 + 1)
        le.putInt(16 * 2048 + 158, 18).putInt(16 * 2048 + 166, 2048)
        fun entry(at: Int, name: String, sector: Int, size: Int): Int {
            iso[at] = (33 + name.length + 1).toByte()
            le.putInt(at + 2, sector).putInt(at + 10, size)
            iso[at + 32] = name.length.toByte()
            name.toByteArray().copyInto(iso, at + 33)
            return at + iso[at]
        }
        val boot = "BOOT2 = cdrom0:\\SLUS_211.68;1\r\nVER = 1.00\r\n"
        entry(entry(18 * 2048, "DATA", 30, 10), "SYSTEM.CNF;1", 19, boot.length)
        boot.toByteArray().copyInto(iso, 19 * 2048)
        assertEquals(DiscId("SLUS-21168"), DiscId.of("ps2", reader(iso)))
        assertEquals(DiscId("SLUS-21168"), DiscId.of("ps2", reader(cso(iso))))
    }

    private fun cso(iso: ByteArray): ByteArray {
        val blocks = iso.toList().chunked(2048).map { block ->
            val deflater = Deflater(9, true).apply { setInput(block.toByteArray()); finish() }
            val buffer = ByteArray(4096)
            buffer.copyOf(deflater.deflate(buffer))
        }
        val out = ByteArrayOutputStream()
        val head = ByteBuffer.allocate(24 + 4 * (blocks.size + 1)).order(ByteOrder.LITTLE_ENDIAN)
        head.put("CISO".toByteArray()).putInt(24).putLong(iso.size.toLong()).putInt(2048).putInt(1)
        var at = head.capacity()
        for (block in blocks) head.putInt(at).also { at += block.size }
        head.putInt(at)
        out.write(head.array())
        blocks.forEach(out::write)
        return out.toByteArray()
    }

    @Test
    fun aNupsTitleIdIsReadFromItsPackages() {
        fun nup(vararg packages: Pair<Long, Int>): ByteArray {
            val out = ByteBuffer.allocate(0x80 + 0x30 + 0x40 * packages.size).order(ByteOrder.LITTLE_ENDIAN)
            out.put("NUP\u0001".toByteArray()).putLong(8, 0x80L).putInt(0x48, packages.size)
            "TOC\u0001".toByteArray().copyInto(out.array(), 0x80)
            packages.forEachIndexed { i, (id, kind) -> out.putLong(0xB0 + 0x40 * i, id).put(0xB0 + 0x40 * i + 0x18, kind.toByte()) }
            return out.array()
        }
        val zelda = 0x0100F2C0115B6000L
        assertEquals(DiscId("0100F2C0115B6000"), DiscId.of("switch", reader(nup(zelda to 0, zelda + 0x800 to 1, zelda + 0x1001 to 2))))
        assertEquals("an update that holds the game", DiscId("0100F2C0115B6000"), DiscId.of("switch", reader(nup(zelda + 0x800 to 1))))
        assertNull("a collection", DiscId.of("switch", reader(nup(zelda + 1 to 0, zelda + 2 to 0))))
        assertEquals(true, DiscId.owns("switch", "0100F2C0115B6000", "0100F2C0115B6000_device/a"))
        assertEquals(false, DiscId.owns("switch", "0100F2C0115B6000", "0100F2C0115B7000/a"))
    }
}
