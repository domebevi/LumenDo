package dev.odinportal.lumen.core.saves

import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.core.library.GameEntry
import dev.odinportal.lumen.core.library.GameSource
import dev.odinportal.lumen.core.romm.RomMSave
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** LumenDo (user, 2026-12-20): a game's saves are the files that changed while it ran, sent at its end, fetched before. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SaveSyncTest {
    private class Folder : SavesFolder {
        val files = mutableMapOf<String, Pair<ByteArray, Long>>()
        override suspend fun list() = files.map { (path, f) -> SaveBundle.SaveFile(path, f.second) }
        override suspend fun read(path: String) = files[path]?.first
        override suspend fun write(path: String, bytes: ByteArray): Boolean {
            files[path] = bytes to 0L
            return true
        }
    }

    private class Server : SaveServer {
        var stored: RomMSave? = null
        var bytes: ByteArray? = null
        var sends = 0
        var clock = 0
        override suspend fun romId(game: GameEntry) = 11
        override suspend fun latest(romId: Int) = stored
        override suspend fun send(romId: Int, bundle: ByteArray): RomMSave {
            sends++
            bytes = bundle
            return RomMSave(1, romId, SaveBundle.FILE_NAME, SaveBundle.EMULATOR, "v${++clock}", bundle.size.toLong()).also { stored = it }
        }
        override suspend fun fetch(save: RomMSave) = bytes!!
    }

    private val dir: File = Files.createTempDirectory("savesync").toFile()
    private val folder = Folder()
    private val server = Server()
    private var on = true
    private val sync = SaveSync(File(dir, "state.json"), File(dir, "backups"), { on }, { folder }, { server }, clock = { 42L })

    private val game = GameEntry(
        id = "rom:ps2:Gran Turismo 4.chd", title = "Gran Turismo 4", packageName = "xyz.aethersx2.android", component = null,
        source = GameSource.EMULATION, lastPlayedAtMillis = null, totalPlayMillis = 0L, launchExtras = mapOf(Emulation.EXTRA_SYSTEM to "ps2"),
    )

    @Test
    fun onlyTheFilesThatChangedWhileItRanGoAndTheyStayItsOwn() = runBlocking {
        folder.files["other/old.bin"] = byteArrayOf(1) to 1_000L
        sync.launched(game, 10_000)
        folder.files["BASCUS-97328/save"] = byteArrayOf(7) to 15_000L
        assertEquals(SaveSyncResult.SENT, sync.ended(game, 20_000))
        assertEquals(setOf("BASCUS-97328/save"), SaveBundle.unzip(server.bytes!!).keys)

        // next time nothing changes: nothing goes
        sync.launched(game, 30_000)
        assertEquals(SaveSyncResult.NOTHING, sync.ended(game, 40_000))
        assertEquals(1, server.sends)

        // a later change to its file goes, with the files it had
        sync.launched(game, 50_000)
        folder.files["BASCUS-97328/icon"] = byteArrayOf(3) to 55_000L
        assertEquals(SaveSyncResult.SENT, sync.ended(game, 60_000))
        assertEquals(setOf("BASCUS-97328/save", "BASCUS-97328/icon"), SaveBundle.unzip(server.bytes!!).keys)
    }

    @Test
    fun newerSavesFromTheServerComeBeforeTheGameAndWhatTheyReplaceIsBackedUp() = runBlocking {
        sync.launched(game, 10_000)
        folder.files["Card/a.gci"] = byteArrayOf(1) to 15_000L
        sync.ended(game, 20_000)
        // another device sent newer saves
        server.bytes = SaveBundle.zip(mapOf("Card/a.gci" to byteArrayOf(2)))
        server.stored = server.stored!!.copy(updatedAt = "v9")
        assertEquals(SaveSyncResult.FETCHED, sync.beforeLaunch(game))
        assertArrayEquals(byteArrayOf(2), folder.files["Card/a.gci"]!!.first)
        val backup = File(dir, "backups").walk().first { it.isFile }
        assertArrayEquals(byteArrayOf(1), SaveBundle.unzip(backup.readBytes())["Card/a.gci"])
        // in step now
        assertEquals(SaveSyncResult.NOTHING, sync.beforeLaunch(game))
    }

    @Test
    fun whenBothChangedThisDevicesSavesStayAndTheServersAreKept() = runBlocking {
        sync.launched(game, 10_000)
        folder.files["Card/a.gci"] = byteArrayOf(1) to 15_000L
        sync.ended(game, 20_000)
        // changed here (not sent: offline), and on the server
        folder.files["Card/a.gci"] = byteArrayOf(5) to 25_000L
        server.bytes = SaveBundle.zip(mapOf("Card/a.gci" to byteArrayOf(2)))
        server.stored = server.stored!!.copy(updatedAt = "v9")
        assertEquals(SaveSyncResult.KEPT_LOCAL, sync.beforeLaunch(game))
        assertArrayEquals(byteArrayOf(5), folder.files["Card/a.gci"]!!.first)
        assertArrayEquals(byteArrayOf(5), SaveBundle.unzip(server.bytes!!)["Card/a.gci"])
        assertTrue(File(dir, "backups").walk().any { it.name.endsWith("-server.zip") })
    }

    @Test
    fun offForThePlatformMeansNothingIsTouched() = runBlocking {
        on = false
        sync.launched(game, 10_000)
        folder.files["x"] = byteArrayOf(1) to 15_000L
        assertEquals(SaveSyncResult.OFF, sync.ended(game, 20_000))
        assertEquals(SaveSyncResult.OFF, sync.beforeLaunch(game))
        assertEquals(0, server.sends)
    }
}
