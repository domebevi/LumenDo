package dev.odinportal.lumen.core.emulators

import dev.odinportal.lumen.core.retro.EmulatorFiles
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** LumenDo: the game whose shader cache goes is the one Eden just started, never another. */
@RunWith(RobolectricTestRunner::class)
class EdenShaderCacheTest {
    private val launched = """{"0100152000022000": {"timestamp": 1000, "launch_count": 3}, "01007EF00011E000": {"timestamp": 2000, "launch_count": 1}}"""
    private val cleared = mutableListOf<Pair<String, Long>>()

    private fun cache(json: String?) = EdenShaderCache(
        object : EmulatorFiles {
            override suspend fun read(paths: List<String>): List<ByteArray?> {
                assertEquals(listOf("/storage/emulated/0/Android/data/dev.eden.eden_emulator/files/cache/launched.json"), paths)
                return listOf(json?.toByteArray())
            }
            override suspend fun copy(files: List<Pair<String, String>>) = false
            override suspend fun write(files: List<Pair<String, ByteArray>>) = false
        },
    ) { name, id -> cleared.add(name to id) }

    private fun repair(json: String?, since: Long) = runBlocking { cache(json).repair("dev.eden.eden_emulator", since) }

    @Test
    fun theGameJustStartedIsCleared() {
        assertTrue(repair(launched, 2_000_900))
        assertEquals(listOf("dev.eden.eden_emulator" to 0x01007EF00011E000L), cleared)
        assertEquals("the older form", 0x0100152000022000L, EdenShaderCache.lastStarted("""{"0100152000022000": 3000}""", 0))
    }

    @Test
    fun nothingGoesWhenItIsntKnown() {
        for (json in listOf(null, "", "[]", "{}", """{"../..": 9999}""")) assertFalse("$json", repair(json, 0))
        assertFalse("Eden never got to start a game", repair(launched, 2_001_000))
        assertTrue(cleared.isEmpty())
    }
}
