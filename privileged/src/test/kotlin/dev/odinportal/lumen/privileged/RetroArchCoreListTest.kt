package dev.odinportal.lumen.privileged

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** LumenDo: the list of RetroArch's cores, run in a real shell. */
class RetroArchCoreListTest {
    @get:Rule
    val temp = TemporaryFolder()

    private fun run(folder: String): Map<String, Long>? {
        val process = ProcessBuilder("sh", "-c", RetroArchCoreList.commandIn(folder)).start()
        return RetroArchCoreList.parse(process.inputStream.bufferedReader().readText().also { process.waitFor() })
    }

    @Test
    fun eachCoreIsListedWithItsSize() {
        val cores = temp.newFolder("cores")
        assertEquals("none yet", emptyMap<String, Long>(), run(cores.path))
        File(cores, "mgba_libretro_android.so").writeText("12345")
        File(cores, "snes9x_libretro_android.so").writeText("1")
        File(cores, "notes.txt").writeText("no core")
        assertEquals(mapOf("mgba_libretro_android.so" to 5L, "snes9x_libretro_android.so" to 1L), run(cores.path))
    }

    @Test
    fun withoutItsFolderThereIsNoList() {
        assertNull(run(temp.root.path + "/none"))
        assertNull(RetroArchCoreList.parse(null))
        assertTrue(RetroArchCoreList.command("com.retroarch.aarch64").length <= DeviceQuickSettings.MAX_COMMAND_BYTES)
        assertThrows(IllegalArgumentException::class.java) { RetroArchCoreList.command("x;reboot") }
    }
}
