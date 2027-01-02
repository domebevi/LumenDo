package dev.odinportal.lumen.core.backup

import android.net.Uri
import dev.odinportal.lumen.core.db.GameEntity
import dev.odinportal.lumen.core.db.LumenDatabase
import dev.odinportal.lumen.core.db.MetadataEntity
import dev.odinportal.lumen.core.db.MetadataMatchEntity
import dev.odinportal.lumen.core.db.SessionEntity
import dev.odinportal.lumen.core.library.AndroidLibraryRepository
import dev.odinportal.lumen.core.metadata.SteamMetadataRepository
import dev.odinportal.lumen.core.settings.MediaDownloads
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** LumenDo (user, 2027-01-01): the games' info, art and play time from one console to another. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class GameBackupTest {
    private val context = RuntimeEnvironment.getApplication()
    private val userArt = File(context.filesDir, "user_art")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val devices = mutableListOf<Device>()

    private inner class Device {
        val db = LumenDatabase.createInMemory(context)
        val files: File = Files.createTempDirectory("device").toFile()
        // a console LumenDo has started on before: its art follows today's rules, nothing is set to be fetched again
        val art = File(files, "art").apply {
            mkdirs()
            File(this, ".art-rules").writeText("5")
        }
        private val library = AndroidLibraryRepository(context, db, scope, sources = emptyList())
        private val metadata = SteamMetadataRepository(
            context, db, library, scope, MutableStateFlow<MediaDownloads?>(null),
            artRoot = art, ingestDispatcher = Dispatchers.IO.limitedParallelism(1), autoIngest = false,
        )
        val backup = StoredGameBackup(db, metadata, File(files, "restored"))

        init {
            devices += this
        }

        suspend fun add(id: String) = db.gameDao().insert(
            GameEntity(id, "EMULATION", "Crash", "com.retroarch", null, null, null, null, null, emptyMap(), updatedAt = 1),
        )
    }

    @Before
    fun setUp() {
        userArt.deleteRecursively()
    }

    @After
    fun tearDown() {
        scope.cancel()
        devices.forEach {
            it.db.close()
            it.files.deleteRecursively()
        }
        userArt.deleteRecursively()
    }

    private suspend fun odin2(): Device = Device().apply {
        add(OLD)
        db.gameDao().setCustomTitle(OLD, "My Crash")
        val dir = File(art, "x").apply { mkdirs() }
        fun file(name: String) = Uri.fromFile(File(dir, name).apply { writeText(name) }).toString()
        db.metadataDao().upsert(
            MetadataEntity(
                gameId = OLD, description = "A marsupial", developer = "Naughty Dog", publisher = null, releaseDate = "1996", genresJson = """["Platform"]""",
                coverUri = file("cover.webp"), squareUri = file("tile.webp"), heroUri = file("hero.webp"), heroBlurUri = null, logoUri = null,
                screenshotsJson = "[]", screenshotsFullJson = "[]",
                trailersJson = """[{"title":"Video","mp4":"${file("trailer_0.mp4")}"}]""",
                dominantColor = 7, heroBrightness = 0.5f, source = "igdb", status = "OK", attempts = 0, artBytes = 30, artEvicted = false,
                fetchedAtMillis = 99, trailerCheckedAt = 98,
            ),
        )
        db.metadataDao().upsertMatch(MetadataMatchEntity(OLD, "igdb", "5", "Crash", manual = true, updatedAt = 1))
        db.sessionDao().insert(SessionEntity(gameId = OLD, packageName = "com.retroarch", startedAt = 1_000, endedAt = 61_000, source = "EMULATION", endReason = null))
        // the background the player chose
        File(userArt, java.net.URLEncoder.encode(OLD, Charsets.UTF_8)).apply { mkdirs() }.let { File(it, "hero.webp").writeText("mine") }
    }

    private suspend fun Device.saved(videos: Boolean = true): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { backup.write(it, videos, emptyMap()) }
        // what comes after is another console: nothing of this one's is left
        userArt.deleteRecursively()
        return out.toByteArray()
    }

    private fun zip(bytes: ByteArray) =
        BackupArchive(File.createTempFile("backup", ".zip", devices.first().files).apply { writeBytes(bytes) })

    /** [bytes] packed again by another app: sorted, in a folder, not compressed. */
    private fun repacked(bytes: ByteArray): ByteArray {
        val files = ZipInputStream(ByteArrayInputStream(bytes)).use { zip -> generateSequence { zip.nextEntry?.let { it.name to zip.readBytes() } }.toList() }
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("LumenDo/"))
            zip.closeEntry()
            for ((name, data) in (files + ("backup.json" to "{}".toByteArray())).sortedBy { it.first }) {
                zip.putNextEntry(
                    ZipEntry("LumenDo/$name").apply {
                        method = ZipEntry.STORED
                        size = data.size.toLong()
                        crc = CRC32().apply { update(data) }.value
                    },
                )
                zip.write(data)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    /** LumenDo (user, 2027-01-02): a good backup was refused; who packed it and in which order doesn't matter. */
    @Test
    fun aBackupPackedAgainByAnotherAppIsReadTheSame() = runBlocking {
        val bytes = repacked(odin2().saved())
        val odin3 = Device().apply { add(NEW) }
        assertEquals("{}", zip(bytes).text(BackupArchive.TEXT, 100))
        assertEquals(mapOf(OLD to NEW), odin3.backup.restore(zip(bytes), videos = true, marks = emptyMap()))
        assertEquals("cover.webp", textOf(odin3.db.metadataDao().get(NEW)!!.coverUri))
    }

    @Test
    fun aDamagedPictureIsLeftOutAndTheRestComesBack() = runBlocking {
        val bytes = repacked(odin2().saved())
        // the stored picture's own bytes ("tile.webp" after its name): one changed
        val text = String(bytes, Charsets.ISO_8859_1)
        bytes[text.indexOf("tile.webptile.webp") + "tile.webp".length] = 'X'.code.toByte()
        val odin3 = Device().apply { add(NEW) }
        odin3.backup.restore(zip(bytes), videos = true, marks = emptyMap())
        val row = odin3.db.metadataDao().get(NEW)!!
        assertNull(row.squareUri)
        assertEquals("cover.webp", textOf(row.coverUri))
    }

    private fun textOf(uri: String?) = File(Uri.parse(uri).path!!).readText()

    @Test
    fun aGameGetsItsInfoArtAndVideoUnderItsNewId() = runBlocking {
        val bytes = odin2().saved()
        val odin3 = Device().apply { add(NEW) }
        assertEquals(mapOf(OLD to NEW), odin3.backup.restore(zip(bytes), videos = true, marks = emptyMap()))

        val row = odin3.db.metadataDao().get(NEW)!!
        assertEquals("A marsupial", row.description)
        assertEquals("""["Platform"]""", row.genresJson)
        assertEquals(99L, row.fetchedAtMillis)
        assertEquals("cover.webp", textOf(row.coverUri))
        assertTrue("its art is this console's own copy", Uri.parse(row.coverUri).path!!.startsWith(odin3.art.path))
        assertTrue(row.trailersJson.contains("trailer_0.mp4"))
        assertTrue(odin3.db.metadataDao().match(NEW)!!.manual)
        assertEquals("My Crash", odin3.db.gameDao().get(NEW)!!.customTitle)
        assertEquals("mine", File(File(userArt, java.net.URLEncoder.encode(NEW, Charsets.UTF_8)), "hero.webp").readText())
        assertNull(odin3.db.metadataDao().get(OLD))
        assertEquals(0, odin3.backup.waiting.value)
    }

    @Test
    fun aGameThatIsNotThereYetWaitsAndThenGetsEverything() = runBlocking {
        val bytes = odin2().saved()
        val odin3 = Device()
        // the ROMS folder isn't chosen yet; the play time is already in, under the old id
        assertEquals(emptyMap<String, String>(), odin3.backup.restore(zip(bytes), videos = true, marks = mapOf(OLD to GameMarks(favourite = true))))
        odin3.db.sessionDao().insert(SessionEntity(gameId = OLD, packageName = "com.retroarch", startedAt = 1_000, endedAt = 61_000, source = "EMULATION", endReason = null))
        assertEquals(1, odin3.backup.waiting.value)

        odin3.add(NEW)
        assertEquals(mapOf(OLD to NEW), odin3.backup.placeWaiting())
        assertEquals("cover.webp", textOf(odin3.db.metadataDao().get(NEW)!!.coverUri))
        assertTrue(odin3.db.gameDao().get(NEW)!!.favourite)
        assertEquals(60_000L, odin3.db.sessionDao().playStats(NEW)!!.totalPlayMillis)
        assertEquals(0, odin3.backup.waiting.value)
        assertEquals(emptyMap<String, String>(), odin3.backup.placeWaiting())
    }

    @Test
    fun aSecondRestoreWithoutArtKeepsTheArtThatWaits() = runBlocking {
        val bytes = odin2().saved()
        val odin3 = Device()
        odin3.backup.restore(zip(bytes), videos = true, marks = emptyMap())
        odin3.backup.restore(null, videos = false, marks = mapOf(OLD to GameMarks(favourite = true)))
        assertEquals(1, odin3.backup.waiting.value)
        odin3.add(NEW)
        odin3.backup.placeWaiting()
        assertEquals("cover.webp", textOf(odin3.db.metadataDao().get(NEW)!!.coverUri))
        assertTrue(odin3.db.gameDao().get(NEW)!!.favourite)
    }

    @Test
    fun withoutVideosTheGameLooksForAnotherTrailer() = runBlocking {
        for (bytes in listOf(odin2().saved(videos = false), odin2().saved(videos = true))) {
            val odin3 = Device().apply { add(NEW) }
            odin3.backup.restore(zip(bytes), videos = false, marks = emptyMap())
            val row = odin3.db.metadataDao().get(NEW)!!
            assertEquals("[]", row.trailersJson)
            assertEquals(0L, row.trailerCheckedAt)
            assertEquals("cover.webp", textOf(row.coverUri))
            assertFalse(odin3.art.walkTopDown().any { it.name.endsWith(".mp4") })
        }
    }

    @Test
    fun aFileCutShortChangesNothing() = runBlocking {
        val bytes = odin2().saved()
        val odin3 = Device().apply { add(NEW) }
        // also cut right between two entries, which a zip reader takes for the end
        for (size in listOf(bytes.size / 2, String(bytes, Charsets.ISO_8859_1).lastIndexOf("PK\u0003\u0004"))) {
            try {
                odin3.backup.restore(zip(bytes.copyOf(size)), videos = true, marks = emptyMap())
                fail("a backup cut short at $size was restored")
            } catch (_: IOException) {
            }
            assertNull(odin3.db.metadataDao().get(NEW))
            assertEquals(0, odin3.backup.waiting.value)
        }
    }

    @Test
    fun onlyRomsWaitForTheirPlayTimeAlone() = runBlocking {
        val odin3 = Device()
        odin3.backup.restore(null, videos = false, marks = mapOf(OLD to GameMarks(), "android:com.gone" to GameMarks(), "android:com.later" to GameMarks(favourite = true)))
        assertEquals(2, odin3.backup.waiting.value)
        odin3.backup.forgetWaiting()
        assertEquals(0, odin3.backup.waiting.value)
    }

    private companion object {
        const val OLD = "rom:psx:1234-ABCD:ROMs/psx/Crash (USA).chd"
        const val NEW = "rom:psx:9999-0000:ROMS/psx/Crash (USA).chd"
    }
}
