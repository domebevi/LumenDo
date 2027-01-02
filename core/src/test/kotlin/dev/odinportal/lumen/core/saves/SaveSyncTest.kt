package dev.odinportal.lumen.core.saves

import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.core.library.GameEntry
import dev.odinportal.lumen.core.library.GameSource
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

    private class Server(override val place: String = SaveServer.ROMM) : SaveServer {
        var stored: RemoteSave? = null
        var bytes: ByteArray? = null
        var sends = 0
        var clock = 0
        override suspend fun keyOf(game: GameEntry) = "11"
        var failure: Exception? = null
        override suspend fun latest(key: String): RemoteSave? {
            failure?.let { throw it }
            return stored
        }
        override suspend fun send(key: String, bundle: ByteArray): RemoteSave {
            sends++
            bytes = bundle
            return RemoteSave("1", "v${++clock}").also { stored = it }
        }
        override suspend fun fetch(save: RemoteSave) = bytes!!
    }

    private val dir: File = Files.createTempDirectory("savesync").toFile()
    private val folder = Folder()
    private var server = Server()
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

    /** LumenDo: with every platform on, one whose saves can't be found (or with no place connected) says nothing. */
    @Test
    fun aPlatformWithNothingToSyncWithStaysQuiet() = runBlocking {
        val noFolder = SaveSync(File(dir, "a.json"), File(dir, "backups"), { true }, { null }, { server }, clock = { 42L })
        assertEquals(SaveSyncResult.OFF, noFolder.beforeLaunch(game))
        noFolder.launched(game, 10_000)
        assertEquals(SaveSyncResult.OFF, noFolder.ended(game, 20_000))
        val noServer = SaveSync(File(dir, "b.json"), File(dir, "backups"), { true }, { folder }, { null }, clock = { 42L })
        assertEquals(SaveSyncResult.OFF, noServer.beforeLaunch(game))
    }

    @Test
    fun newerSavesFromTheServerComeBeforeTheGameAndWhatTheyReplaceIsBackedUp() = runBlocking {
        sync.launched(game, 10_000)
        folder.files["Card/a.gci"] = byteArrayOf(1) to 15_000L
        sync.ended(game, 20_000)
        // another device sent newer saves
        server.bytes = SaveBundle.zip(mapOf("Card/a.gci" to byteArrayOf(2)))
        server.stored = server.stored!!.copy(version = "v9")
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
        server.stored = server.stored!!.copy(version = "v9")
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

    @Test
    fun anotherPlaceStartsAfreshAndTheFirstKeepsItsOwnStep() = runBlocking {
        val romm = server
        sync.launched(game, 10_000)
        folder.files["Card/a.gci"] = byteArrayOf(1) to 15_000L
        sync.ended(game, 20_000)
        // now with Drive, which has nothing: the saves go though they didn't change since RomM got them
        server = Server(SaveServer.DRIVE)
        assertEquals(SaveSyncResult.SENT, sync.beforeLaunch(game))
        assertArrayEquals(byteArrayOf(1), SaveBundle.unzip(server.bytes!!)["Card/a.gci"])
        assertEquals(SaveSyncResult.NOTHING, sync.beforeLaunch(game))
        // back with RomM: still in step
        server = romm
        assertEquals(SaveSyncResult.NOTHING, sync.beforeLaunch(game))
        assertEquals(1, romm.sends)
    }

    @Test
    fun theSameSavesOnAPlaceSeenForTheFirstTimeAreNoConflict() = runBlocking {
        sync.launched(game, 10_000)
        folder.files["Card/a.gci"] = byteArrayOf(1) to 15_000L
        sync.ended(game, 20_000)
        server = Server(SaveServer.DRIVE).apply {
            bytes = SaveBundle.zip(mapOf("Card/a.gci" to byteArrayOf(1)))
            stored = RemoteSave("1", "v5")
        }
        assertEquals(SaveSyncResult.NOTHING, sync.beforeLaunch(game))
        assertEquals(0, server.sends)
        assertTrue(File(dir, "backups").walk().none { it.isFile })
    }

    @Test
    fun newerSavesThatASendReplacesAreBackedUp() = runBlocking {
        sync.launched(game, 10_000)
        folder.files["Card/a.gci"] = byteArrayOf(1) to 15_000L
        sync.ended(game, 20_000)
        // offline at the start, so another device's saves weren't seen; online again at the end
        sync.launched(game, 30_000)
        server.bytes = SaveBundle.zip(mapOf("Card/a.gci" to byteArrayOf(2)))
        server.stored = server.stored!!.copy(version = "v9")
        folder.files["Card/a.gci"] = byteArrayOf(3) to 35_000L
        assertEquals(SaveSyncResult.SENT, sync.ended(game, 40_000))
        val backup = File(dir, "backups").walk().first { it.name.endsWith("-server.zip") }
        assertArrayEquals(byteArrayOf(2), SaveBundle.unzip(backup.readBytes())["Card/a.gci"])
    }

    @Test
    fun anEmptiedFolderSendsNothingAndTheSavesComeBack() = runBlocking {
        sync.launched(game, 10_000)
        folder.files["Card/a.gci"] = byteArrayOf(1) to 15_000L
        folder.files["Card/b.gci"] = byteArrayOf(2) to 15_000L
        sync.ended(game, 20_000)
        // the folder was deleted or renamed: the session ends with nothing in it
        folder.files.clear()
        sync.launched(game, 30_000)
        assertEquals(SaveSyncResult.NOTHING, sync.ended(game, 40_000))
        assertEquals(1, server.sends)
        // the server has nothing newer, and its saves come back all the same
        assertEquals(SaveSyncResult.FETCHED, sync.beforeLaunch(game))
        assertEquals(setOf("Card/a.gci", "Card/b.gci"), folder.files.keys)
        assertEquals(1, server.sends)
    }

    @Test
    fun savesMissingHereAreBackedUpBeforeASendReplacesThem() = runBlocking {
        sync.launched(game, 10_000)
        folder.files["Card/a.gci"] = byteArrayOf(1) to 15_000L
        folder.files["Card/b.gci"] = byteArrayOf(2) to 15_000L
        sync.ended(game, 20_000)
        // offline at the start, in a new folder: the game makes one new save
        folder.files.clear()
        sync.launched(game, 30_000)
        folder.files["Card/a.gci"] = byteArrayOf(3) to 35_000L
        assertEquals(SaveSyncResult.SENT, sync.ended(game, 40_000))
        val backup = File(dir, "backups").walk().first { it.name.endsWith("-server.zip") }
        assertEquals(setOf("Card/a.gci", "Card/b.gci"), SaveBundle.unzip(backup.readBytes()).keys)
        assertEquals(setOf("Card/a.gci"), sync.record(game.id)!!.paths)
        // in step: one backup is enough
        assertEquals(SaveSyncResult.NOTHING, sync.beforeLaunch(game))
    }

    @Test
    fun aFileMissingBeforeTheGameIsBackedUpTooWhenTheRestGoes() = runBlocking {
        sync.launched(game, 10_000)
        folder.files["Card/a.gci"] = byteArrayOf(1) to 15_000L
        folder.files["Card/b.gci"] = byteArrayOf(2) to 15_000L
        sync.ended(game, 20_000)
        folder.files.remove("Card/b.gci")
        assertEquals(SaveSyncResult.SENT, sync.beforeLaunch(game))
        val backup = File(dir, "backups").walk().first { it.name.endsWith("-server.zip") }
        assertArrayEquals(byteArrayOf(2), SaveBundle.unzip(backup.readBytes())["Card/b.gci"])
    }

    @Test
    fun aStateFromBeforeDriveIsRomMs() = runBlocking {
        folder.files["Card/a.gci"] = byteArrayOf(1) to 15_000L
        val hash = SaveBundle.hash(mapOf("Card/a.gci" to byteArrayOf(1)))
        File(dir, "state.json").writeText("""{"${game.id}":{"paths":["Card/a.gci"],"hash":"$hash","server":"v1"}}""")
        server.stored = RemoteSave("1", "v1")
        assertEquals(mapOf(SaveServer.ROMM to SaveSync.Step(hash, "v1")), sync.record(game.id)!!.steps)
        assertEquals(SaveSyncResult.NOTHING, sync.beforeLaunch(game))
        assertEquals(0, server.sends)
    }

    private val nes = game.copy(
        id = "rom:nes:Tetris.nes",
        launchExtras = mapOf(Emulation.EXTRA_SYSTEM to "nes", Emulation.EXTRA_DOCUMENT_ID to "primary:ROMS/nes/Tetris.nes"),
    )

    @Test
    fun sendSavesTakesTheOnesFromBeforeTheSync() = runBlocking {
        // user, 2027-01-01: "No saves sent" on a sync just turned on
        folder.files["nes/Tetris.srm"] = byteArrayOf(1) to 1_000L
        folder.files["nes/Gone.srm"] = byteArrayOf(2) to 1_000L
        assertEquals(SavesMoved(games = 1, unmatched = 1), sync.sendAll("nes", listOf(nes)))
        assertEquals(setOf("nes/Tetris.srm"), SaveBundle.unzip(server.bytes!!).keys)
        assertEquals(setOf("nes/Tetris.srm"), sync.record(nes.id)!!.paths)
    }

    @Test
    fun sendSavesLeavesOtherSavesTheServerHas() = runBlocking {
        folder.files["nes/Tetris.srm"] = byteArrayOf(1) to 1_000L
        server.bytes = SaveBundle.zip(mapOf("nes/Tetris.srm" to byteArrayOf(9)))
        server.stored = RemoteSave("1", "v5")
        assertEquals(SavesMoved(differ = 1), sync.sendAll("nes", listOf(nes)))
        assertEquals(0, server.sends)
        // the same ones there already: nothing to send, and in step from now on
        server.bytes = SaveBundle.zip(mapOf("nes/Tetris.srm" to byteArrayOf(1)))
        assertEquals(SavesMoved(games = 1), sync.sendAll("nes", listOf(nes)))
        assertEquals(0, server.sends)
        assertEquals("v5", sync.record(nes.id)!!.steps[SaveServer.ROMM]!!.version)
    }

    @Test
    fun whatStopsSendSavesIsSaid() = runBlocking {
        folder.files["nes/Tetris.srm"] = byteArrayOf(1) to 1_000L
        server.failure = dev.odinportal.lumen.core.drive.DriveException("Your Google Drive is full.")
        assertEquals("Your Google Drive is full.", sync.sendAll("nes", listOf(nes)).problem)
        assertEquals("Your Google Drive is full.", sync.getAll("nes", listOf(nes)).problem)
        server.failure = java.net.ConnectException()
        assertEquals("Can't reach RomM.", sync.sendAll("nes", listOf(nes)).problem)
    }

    private val id = "0100F2C0115B6000"
    private fun switchGame(file: String) = game.copy(
        id = "rom:switch:$file",
        launchExtras = mapOf(Emulation.EXTRA_SYSTEM to "switch", Emulation.EXTRA_DOCUMENT_ID to "primary:ROMS/switch/$file"),
    )
    private fun peanuts() = SaveSync(File(dir, "state.json"), File(dir, "backups"), { on }, { PeanutsSaves(folder) }, { server }, discOf = { DiscId(id) }, clock = { 42L })

    @Test
    fun aPeanutsGameSendsItsWholeSaveWithoutWorkingFiles() = runBlocking {
        for (path in listOf("$id/system.dat", "${id}_device/d", "$id.work/system.dat", "$id.lock", "0100000000010000/other")) folder.files[path] = byteArrayOf(1) to 1_000L
        folder.files["$id/slot/1.sav"] = byteArrayOf(2) to 50_000L
        val nup = switchGame("Zelda.nup")
        peanuts().launched(nup, 40_000L)
        assertEquals(SaveSyncResult.SENT, peanuts().ended(nup, 60_000L))
        assertEquals(setOf("$id/system.dat", "$id/slot/1.sav", "${id}_device/d"), SaveBundle.unzip(server.bytes!!).keys)
        // Eden's games don't sync
        assertEquals(false, peanuts().syncs(switchGame("Zelda.nsp")))
        assertEquals(SavesMoved(), peanuts().getAll("switch", listOf(switchGame("Zelda.nsp"))))
    }

    @Test
    fun aSavePeanutsIsHalfwayThroughIsLeftAlone() = runBlocking {
        folder.files["$id/system.dat"] = byteArrayOf(1) to 1_000L
        folder.files["$id.pend2"] = byteArrayOf(0) to 1_000L
        val nup = switchGame("Zelda.nup")
        assertEquals(SavesMoved(), peanuts().sendAll("switch", listOf(nup)))
        server.bytes = SaveBundle.zip(mapOf("$id/system.dat" to byteArrayOf(9)))
        server.stored = RemoteSave("1", "v5")
        assertEquals(SaveSyncResult.FAILED, peanuts().beforeLaunch(nup))
        assertEquals(listOf<Byte>(1), folder.files["$id/system.dat"]!!.first.toList())
    }

    @Test
    fun savesTooBigAreSaidAndNeverCut() = runBlocking {
        folder.files["nes/Tetris.srm"] = ByteArray(SaveBundle.MAX_BYTES + 1) to 1_000L
        assertEquals(SavesMoved(tooBig = 1), sync.sendAll("nes", listOf(nes)))
        assertEquals(0, server.sends)
    }
}
