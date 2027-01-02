package dev.odinportal.lumen.home.shell

import dev.odinportal.lumen.core.backup.BackupArchive
import dev.odinportal.lumen.core.backup.GameBackup
import dev.odinportal.lumen.core.backup.GameBackupSize
import dev.odinportal.lumen.core.backup.GameMarks
import dev.odinportal.lumen.core.library.EmulatorChoices
import dev.odinportal.lumen.core.session.BackedUpSession
import dev.odinportal.lumen.core.session.PlayHistoryStore
import dev.odinportal.lumen.core.settings.TextSize
import dev.odinportal.lumen.home.fakes.FakeShell
import dev.odinportal.lumen.home.fakes.fakeGame
import dev.odinportal.lumen.home.screens.BackupKeys
import dev.odinportal.lumen.home.screens.backupItems
import dev.odinportal.lumen.home.ui.SettingsItem
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** LumenDo (user, 2027-01-01): a backup's parts, ticked when it is saved and when it is restored. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class LumenDoBackupTest {
    private class Files : BackupFiles {
        var name: String? = null
        var bytes = ByteArray(0)
        override fun save(name: String, write: suspend (OutputStream) -> Unit, done: (Boolean) -> Unit): Boolean {
            this.name = name
            val out = ByteArrayOutputStream()
            runBlocking { write(out) }
            bytes = out.toByteArray()
            done(true)
            return true
        }

        override fun open(done: (BackupSource?) -> Unit): Boolean {
            done(BackupSource { ByteArrayInputStream(bytes) })
            return true
        }
    }

    private class Games(private val found: Map<String, String> = emptyMap()) : GameBackup {
        override val waiting: StateFlow<Int> = MutableStateFlow(0)
        var marks: Map<String, GameMarks>? = null
        var gotArt: Boolean? = null
        override suspend fun size() = GameBackupSize(1, 1)
        override suspend fun write(zip: ZipOutputStream, videos: Boolean, logos: Map<String, File>) {
            zip.putNextEntry(ZipEntry("games.json"))
            zip.closeEntry()
        }

        override suspend fun restore(archive: BackupArchive?, videos: Boolean, marks: Map<String, GameMarks>, keepLogo: suspend (String, File) -> Unit): Map<String, String> {
            gotArt = archive != null && "games.json" in archive.files
            this.marks = marks
            return found.filterKeys { it in marks }
        }

        override suspend fun placeWaiting(): Map<String, String> = emptyMap()
        override suspend fun forgetWaiting() = Unit
    }

    private class History(val sessions: MutableList<BackedUpSession> = mutableListOf()) : PlayHistoryStore {
        override suspend fun backUp(): List<BackedUpSession> = sessions.toList()
        override suspend fun restore(sessions: List<BackedUpSession>): Int {
            this.sessions += sessions
            return sessions.size
        }
    }

    private val files = Files()

    private fun TestScope.console(games: Games, history: History = History()): Pair<FakeShell, ShellController> {
        val shell = FakeShell((1..3).map { fakeGame(it) }, backgroundScope, backupFiles = files, gameBackup = games, playHistory = history)
        return shell to ShellController(shell.deps, startWithOnboarding = false)
    }

    /** The restore reads the file on another thread: waits for it, then lets what follows run. */
    private suspend fun TestScope.until(done: () -> Boolean) {
        repeat(500) {
            runCurrent()
            if (done()) return
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { delay(10) }
        }
        error("It never finished")
    }

    private fun session(game: String) = BackedUpSession(game, "p", "EMULATION", 1_000, 61_000)

    /** The case asked for: a new console with its own settings, and the old one's art and play time. */
    @Test
    fun theNewConsoleKeepsItsSettingsAndTakesArtAndPlayTime() = runTest {
        val (oldShell, old) = console(Games(), History(mutableListOf(session("old1"))))
        oldShell.settings.state.value = oldShell.settings.state.value.copy(textSize = TextSize.P150)
        old.collections.create("Couch co-op", "old1")
        old.backUp(BackupPart.entries.toSet())
        assertTrue(files.name!!.endsWith(".zip"))

        val games = Games(found = mapOf("old1" to "g1"))
        val history = History()
        val (newShell, new) = console(games, history)
        newShell.settings.state.value = newShell.settings.state.value.copy(autoBackup = true)
        val settings = newShell.settings.state.value
        new.pickBackup()
        until { new.backups.picked != null }
        assertEquals(Destination.RestoreBackup, new.navigator.current.destination)
        assertEquals(BackupPart.entries.toSet(), new.backups.picked!!.parts)

        new.restoreBackup(new.backups.picked!!, setOf(BackupPart.ARTWORK, BackupPart.PLAY_TIME))
        until { !new.backups.restoring }
        assertEquals(settings, newShell.settings.state.value)
        assertTrue(new.collections.all.value.isEmpty())
        assertEquals(true, games.gotArt)
        assertEquals("play time follows the game to its new id", listOf(session("g1")), history.sessions)
        assertEquals(setOf("old1"), games.marks!!.keys)
    }

    @Test
    fun withoutArtItIsPlainTextAndRestoresByPart() = runTest {
        val (_, old) = console(Games())
        old.collections.create("Couch co-op", "old1")
        old.backUp(setOf(BackupPart.COLLECTIONS, BackupPart.FAVOURITES))
        assertTrue(files.name!!.endsWith(".json"))

        val games = Games(found = mapOf("old1" to "g2"))
        val (_, new) = console(games)
        new.pickBackup()
        until { new.backups.picked != null }
        assertEquals(setOf(BackupPart.FAVOURITES, BackupPart.COLLECTIONS), new.backups.picked!!.parts)
        new.restoreBackup(new.backups.picked!!, setOf(BackupPart.COLLECTIONS))
        until { !new.backups.restoring }
        assertEquals(listOf("g2"), new.collections.all.value.single().gameIds)
        assertEquals(false, games.gotArt)
    }

    @Test
    fun aBackupFromBeforeThePartsStillOpens() {
        val old = """{"lumenBackup":1,"shell":{"musicVolume":40},"ui":{},"favourites":["a"],"hidden":[],"playHistory":[{"game":"a","start":1,"end":2}]}"""
        val read = BackupParts.read(fileOf(old.toByteArray()))
        assertEquals(setOf(BackupPart.SETTINGS, BackupPart.PLAY_TIME, BackupPart.FAVOURITES), read.parts)
        assertNull(read.archive)
    }

    /** User, 2027-01-02: "Opening the backup" came up in red, as if it had failed. */
    @Test
    fun openingABackupIsNewsAndOnlyARefusalIsAProblem() = runBlocking<Unit> {
        // a clock of its own: runTest's runs ahead while the file is read, and the notices would be gone before a look
        with(TestScope()) { openingABackup() }
    }

    private suspend fun TestScope.openingABackup() {
        val (_, old) = console(Games())
        old.backUp(setOf(BackupPart.SETTINGS))
        val (_, new) = console(Games())
        new.pickBackup()
        until { new.backups.picked != null }
        assertEquals("Opening the backup", new.notices.current!!.title)
        assertEquals(NoticeKind.INFO, new.notices.current!!.kind)

        files.bytes = "else".toByteArray()
        val (_, other) = console(Games())
        other.pickBackup()
        until { other.notices.current?.kind == NoticeKind.ALERT }
        assertEquals("Couldn't open the backup", other.notices.current!!.title)
        assertTrue("the refusal takes the place of the news", other.notices.queued.isEmpty())
    }

    private fun fileOf(bytes: ByteArray) = File.createTempFile("backup", null).apply {
        deleteOnExit()
        writeBytes(bytes)
    }

    private fun refusal(source: BackupSource): String = try {
        BackupParts.take(source)
        "taken"
    } catch (e: BackupUnreadable) {
        e.words
    }

    @Test
    fun aRefusedFileSaysWhy() {
        fun bytes(bytes: ByteArray) = BackupSource { ByteArrayInputStream(bytes) }
        assertTrue(refusal(bytes("""{"name":"else"}""".toByteArray())).contains("isn't a LumenDo backup"))
        assertTrue(refusal(bytes(ByteArray(0))).contains("isn't a LumenDo backup"))
        assertTrue(refusal(bytes("PK not a zip".toByteArray())).contains("damaged"))
        assertTrue(refusal(BackupSource { throw SecurityException("no grant") }).contains("can't open"))
        assertTrue(refusal(BackupSource { null }).contains("can't open"))
    }

    @Test
    fun aPartLeftOutIsNotInTheFile() {
        val text = """{"lumenBackup":1,"shell":{},"emulators":{},"favourites":[],"collections":[],"playHistory":[]}"""
        val only = BackupParts.only(text, setOf(BackupPart.ARTWORK, BackupPart.PLAY_TIME))
        assertEquals(setOf(BackupPart.ARTWORK, BackupPart.PLAY_TIME), BackupParts.of(only))
        for (gone in listOf("shell", "emulators", "favourites", "collections")) assertFalse(gone, org.json.JSONObject(only).has(gone))
    }

    @Test
    fun everyIdFollowsItsGame() = runTest {
        val (_, controller) = console(Games())
        val backup = controller.currentBackup().copy(
            favourites = setOf("old", "x"), hidden = setOf("old"),
            emulators = EmulatorChoices(mapOf("psx" to "e"), mapOf("old" to "e"), mapOf("old" to "r")),
            collections = listOf(GameCollection("c", "C", listOf("old", "new"))), platforms = listOf(GameCollection("p", "P", listOf("old"))),
            playHistory = listOf(session("old")),
        )
        val here = backup.withIds(mapOf("old" to "new"))
        assertEquals(setOf("new", "x"), here.favourites)
        assertEquals(setOf("new"), here.hidden)
        assertEquals(EmulatorChoices(mapOf("psx" to "e"), mapOf("new" to "e"), mapOf("new" to "r")), here.emulators)
        assertEquals(listOf("new"), here.collections.single().gameIds)
        assertEquals(listOf("new"), here.platforms.single().gameIds)
        assertEquals("new", here.playHistory.single().gameId)
    }

    @Test
    fun videosComeWithTheirGamesInfoAndNothingTickedDoesNothing() {
        assertEquals(setOf(BackupPart.ARTWORK, BackupPart.VIDEOS), emptySet<BackupPart>().with(BackupPart.VIDEOS, true))
        assertEquals(emptySet<BackupPart>(), setOf(BackupPart.ARTWORK, BackupPart.VIDEOS).with(BackupPart.ARTWORK, false))
        fun go(ticked: Set<BackupPart>, busy: String? = null) =
            backupItems(BackupPart.entries, ticked, null, "Back up", null, busy, {}, {}).last() as SettingsItem.Action
        assertEquals(BackupKeys.GO, go(emptySet()).key)
        assertNull(go(emptySet()).onActivate)
        assertNull(go(setOf(BackupPart.SETTINGS), busy = "Saving").onActivate)
        assertTrue(go(setOf(BackupPart.SETTINGS)).onActivate != null)
    }
}
