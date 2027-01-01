package dev.odinportal.lumen.core.emulators

import android.net.Uri
import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.core.library.FolderEntry
import dev.odinportal.lumen.core.library.SafLocation
import dev.odinportal.lumen.core.retro.ConfigText
import dev.odinportal.lumen.core.retro.EmulatorFiles
import dev.odinportal.lumen.privileged.LeftoverEnd
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** LumenDo (user, 2027-01-01): BIOS with a folder per system, what is missing, and Eden's keys and firmware. */
@RunWith(RobolectricTestRunner::class)
class EmulatorBiosTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val card = "/storage/1234-ABCD"
    private val disk = mutableMapOf<String, ByteArray>()
    private val made = mutableListOf<String>()
    private val eden = "/storage/emulated/0/Android/data/dev.eden.eden_emulator/files"
    private val registered = "$eden/nand/system/Contents/registered"
    private var opened = true

    /** Copies only that much of each file, as when root is stopped. */
    private var cutAt: Int? = null
    private val files = object : EmulatorFiles {
        override suspend fun read(paths: List<String>) = paths.map { disk[it] }
        override suspend fun write(files: List<Pair<String, ByteArray>>) = true.also { disk += files }
        override suspend fun copy(files: List<Pair<String, String>>) = true.also {
            files.forEach { (from, to) -> disk[to] = (disk[from] ?: File(from).readBytes()).let { bytes -> bytes.copyOf(minOf(cutAt ?: bytes.size, bytes.size)) } }
        }
    }
    private val bios = EmulatorBios(
        bios = { "content://com.android.externalstorage.documents/tree/1234-ABCD%3ABIOS" },
        list = ::list,
        make = { _, name -> name.also { made += it } },
        open = { disk[EmulatorSettings.pathOf(it)]?.inputStream() },
        files = files,
        firmware = { if (opened) disk.filterKeys { it.startsWith("$registered/") }.map { it.key.substringAfterLast('/') to it.value.size.toLong() }.toMap() else null },
        scratch = { File(temp.root, "bios") },
    )

    private fun list(location: String): List<FolderEntry>? {
        val top = EmulatorSettings.pathOf(location)!!
        val inside = disk.keys.filter { it.startsWith("$top/") }.map { it.removePrefix("$top/") }.ifEmpty { return null }
        val id = SafLocation.documentId(Uri.parse(location))
        return inside.groupBy { it.substringBefore('/') }.map { (name, paths) ->
            FolderEntry(SafLocation.folderInside(Uri.parse(location), "$id/$name").toString(), name, isDirectory = paths.any { '/' in it })
        }
    }

    private fun put(path: String, size: Int = 3) {
        disk["$card/BIOS/$path"] = ByteArray(size) { it.toByte() }
    }

    private fun found() = runBlocking { bios.scan() }!!.filter { it.found }.map { it.file.label }

    @Test
    fun eachSystemsFileIsFoundInItsFolderOrLoose() {
        put("psx/SCPH5501.BIN")
        put("dc/dc_boot.bin")
        put("syscard3.pce")
        put("notes/prod.keys")
        put("other.bin")
        assertEquals(listOf("PlayStation", "Dreamcast", "PC Engine CD"), found())
        runBlocking { bios.makeFolders() }
        assertEquals("only the ones that aren't there", listOf("ps2", "switch", "segacd", "pcengine", "fbneo", "nds", "gba", "nes"), made)
        for (file in EmulatorBios.FILES) assertNotNull(file.label, Emulation.system(file.system))
    }

    @Test
    fun retroArchLooksInTheSystemsFolderOnceItHasSomething() = runBlocking {
        put("psx/scph5501.bin")
        put("dc/dc_boot.bin")
        put("gba_bios.bin")
        assertEquals("$card/BIOS/psx", bios.folderFor("psx"))
        assertEquals("Flycast looks for dc itself", "$card/BIOS", bios.folderFor("dreamcast"))
        assertEquals("$card/BIOS", bios.folderFor("gba"))
        assertTrue(bios.isInBios("$card/bios/psx"))
        assertFalse(bios.isInBios("/storage/emulated/0/RetroArch/system"))
    }

    @Test
    fun aGameStartsWithItsSystemsFolderUnlessThePlayerChoseAnother() = runBlocking {
        val cfg = "/storage/emulated/0/Android/data/com.retroarch.aarch64/files/retroarch.cfg"
        val essentials = EmulatorEssentials(EmulatorFileEditor(files) { LeftoverEnd.ENDED }, { null }, null, bios) { null }
        fun set() = ConfigText.get(String(disk.getValue(cfg)), null, "system_directory")
        put("psx/scph5501.bin")
        disk[cfg] = "system_directory = \"$card/BIOS\"\n".toByteArray()
        essentials.beforeLaunch("com.retroarch.aarch64", "psx")
        assertEquals("$card/BIOS/psx", set())
        essentials.beforeLaunch("com.retroarch.aarch64", "snes")
        assertEquals("$card/BIOS", set())
        disk[cfg] = "system_directory = \"$card/Mine\"\n".toByteArray()
        essentials.beforeLaunch("com.retroarch.aarch64", "psx")
        assertEquals("$card/Mine", set())
    }

    @Test
    fun edenIsGivenTheKeysItDoesntHave() = runBlocking {
        put("switch/prod.keys", 5)
        opened = false
        assertTrue(bios.hasForEden())
        assertEquals("never opened", emptyList<BiosGift>(), bios.gifts())
        opened = true
        assertEquals(listOf(BiosGift.KEYS), bios.gifts())
        assertTrue(bios.give(BiosGift.KEYS))
        assertArrayEquals(disk["$card/BIOS/switch/prod.keys"], disk["$eden/keys/prod.keys"])
        disk["$eden/keys/prod.keys"] = ByteArray(9)
        assertEquals("its own stay", emptyList<BiosGift>(), bios.gifts())
    }

    @Test
    fun aFirmwareCutShortIsTakenUpAgain() = runBlocking {
        val (one, two) = listOf("0123456789abcdef0123456789abcdef.nca", "fedcba9876543210fedcba9876543210.cnmt.nca")
        val zip = ByteArrayOutputStream()
        ZipOutputStream(zip).use { out ->
            for ((name, size) in listOf("fw/$one" to 40, "fw/readme.txt" to 1, two to 20)) {
                out.putNextEntry(ZipEntry(name))
                out.write(ByteArray(size))
            }
        }
        disk["$card/BIOS/switch/Firmware 20.zip"] = zip.toByteArray()
        assertEquals(listOf(BiosGift.FIRMWARE), bios.gifts())
        cutAt = 30
        assertFalse(bios.give(BiosGift.FIRMWARE))
        assertEquals("half of it is there", listOf(BiosGift.FIRMWARE), bios.gifts())
        cutAt = null
        assertTrue(bios.give(BiosGift.FIRMWARE))
        assertEquals(40 to 20, disk["$registered/$one"]?.size to disk["$registered/$two"]?.size)
        assertNull("nothing else goes there", disk["$registered/readme.txt"])
        assertEquals(emptyList<BiosGift>(), bios.gifts())
    }
}
