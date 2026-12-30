package dev.odinportal.lumen.privileged

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** LumenDo: Eden is never ended halfway through a shader cache, and a cache that crashed it goes, alone. */
class ShaderCacheTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val eden = "dev.legacy.eden_emulator.nightly"
    private val zelda = 0x01007EF00011E000L

    private fun run(command: String): List<String> {
        val process = ProcessBuilder("sh", "-c", command).start()
        return process.inputStream.bufferedReader().readLines().also { process.waitFor() }
    }

    /** The end command with the first [writing] looks finding a cache file open: what was done, in order. */
    private fun end(writing: Int): List<String> {
        val log = folder.newFile()
        val fakes = "n=0;pidof() { echo 42; };kill() { echo \"kill \$1 \$2\" >>$log; };sleep() { :; };am() { echo \"am \$*\" >>$log; };" +
            "ls() { :; };grep() { n=\$((n+1)); [ \$n -le $writing ]; };"
        // the look is a pipe, whose last part must run in this shell for the count: read from here instead
        val command = ShaderCache.endCommand(eden).replace("ls -l /proc/\$p/fd|grep", "grep")
        assertEquals(listOf("ended"), run(fakes + command))
        return log.readLines()
    }

    @Test
    fun itEndsStoppedWithNoCacheOpen() {
        assertEquals(listOf("kill -19 42", "am force-stop $eden"), end(writing = 0))
        assertEquals(listOf("kill -19 42", "kill -18 42", "kill -19 42", "am force-stop $eden"), end(writing = 1))
        assertEquals("never waits for ever", "am force-stop $eden", end(writing = 99).last())
    }

    @Test
    fun onlyTheGamesCacheGoesAndOnlyWhenItNeverLoaded() {
        val cache = folder.newFolder("cache")
        val games = listOf("01007ef00011e000", "0100152000022000").map { File(cache, "shader/$it").apply { mkdirs() } }
        val bins = games.map { File(it, "vulkan_pipelines.bin").apply { writeText("x") } }
        val launched = File(cache, "launched.json").apply { writeText("{}") }
        val command = ShaderCache.clearCommand(eden, zelda).replace("/storage/emulated/0/Android/data/$eden/files/cache", cache.path)

        launched.setLastModified(1_000_000)
        bins.forEach { it.setLastModified(2_000_000) }
        assertEquals("it loaded, so something else crashed", emptyList<String>(), run(command))
        assertTrue(games[0].exists())

        launched.setLastModified(3_000_000)
        assertEquals(listOf("cleared"), run(command))
        assertFalse(games[0].exists())
        assertTrue(games[1].exists())
        assertEquals("nothing left to clear", emptyList<String>(), run(command))
    }

    @Test
    fun theCommandsAreShortAndTakeOnlyPlainNames() {
        val commands = listOf<(String) -> String>(ShaderCache::endCommand, ShaderCache::waitCommand, { ShaderCache.clearCommand(it, zelda) })
        for (command in commands) {
            assertTrue("${command(eden).length}", command(eden).length <= DeviceQuickSettings.MAX_COMMAND_BYTES)
            assertThrows(IllegalArgumentException::class.java) { command("a.b;reboot") }
        }
        assertEquals(listOf("quiet"), run(ShaderCache.waitCommand(eden)))
    }
}
