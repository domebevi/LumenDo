package dev.odinportal.lumen.core.drive

import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.core.library.GameEntry
import dev.odinportal.lumen.core.library.GameSource
import java.net.URLDecoder
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** LumenDo (user, 2026-12-29): the saves on Google Drive, against a Drive that answers as API v3 does. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class DriveSavesTest {
    private class Stored(val id: String, val about: JSONObject, var bytes: ByteArray, var revision: Int, var trashed: Boolean = false)

    private class Drive : DriveHttp {
        val files = mutableListOf<Stored>()
        val requests = mutableListOf<DriveHttp.Request>()
        var goodToken = "t1"
        var refusal: DriveHttp.Response? = null
        private var upload: Pair<String?, JSONObject>? = null

        override suspend fun send(request: DriveHttp.Request): DriveHttp.Response {
            requests += request
            if (request.headers["Authorization"] != "Bearer $goodToken") return DriveHttp.Response(401, ByteArray(0))
            refusal?.let { return it }
            val path = request.url.substringAfter("googleapis.com").substringBefore('?')
            val id = path.substringAfter("/files/", "").ifEmpty { null }
            val params = URLDecoder.decode(request.url, "UTF-8").substringAfter('?', "")
            return when {
                request.url == SESSION -> {
                    val (existing, about) = upload!!
                    val file = files.firstOrNull { it.id == existing }?.also { it.bytes = request.body!!; it.revision++ } ?: add(about, request.body!!)
                    ok(answer(file))
                }
                path.startsWith("/upload/") -> {
                    upload = id to JSONObject(String(request.body!!))
                    DriveHttp.Response(200, ByteArray(0), SESSION)
                }
                request.method == "PATCH" -> {
                    val file = files.first { it.id == id }
                    val about = JSONObject(String(request.body!!))
                    about.optString("name").ifEmpty { null }?.let { file.about.put("name", it) }
                    about.optJSONObject("appProperties")?.let { more -> more.keys().forEach { file.about.getJSONObject("appProperties").put(it, more.get(it)) } }
                    Regex("addParents=([^&]+)").find(params)?.let { file.about.put("parents", JSONArray().put(it.groupValues[1])) }
                    ok(answer(file))
                }
                " in parents" in params -> {
                    val inside = files.filter { it.about.optJSONArray("parents")?.optString(0) == params.substringAfter("q='").substringBefore("'") && it.about.optString("mimeType") == "application/zip" }
                    ok(JSONObject().put("files", JSONArray().apply { inside.forEach { put(answer(it)) } }))
                }
                request.method == "POST" -> ok(answer(add(JSONObject(String(request.body!!)), ByteArray(0))))
                id != null -> DriveHttp.Response(200, files.first { it.id == id }.bytes)
                else -> {
                    val query = URLDecoder.decode(request.url, "UTF-8")
                    val mark = query.substringAfter("value='").substringBefore("'")
                    val found = files.lastOrNull { !it.trashed && it.about.getJSONObject("appProperties").getString("lumendo") == mark }
                    ok(JSONObject().put("files", JSONArray().apply { found?.let { put(answer(it)) } }))
                }
            }
        }

        private fun add(about: JSONObject, bytes: ByteArray) = Stored("f${files.size + 1}", about, bytes, 1).also { files += it }
        private fun answer(file: Stored) = JSONObject().put("id", file.id).put("headRevisionId", "${file.id}-r${file.revision}")
            .put("name", file.about.optString("name")).put("appProperties", file.about.optJSONObject("appProperties"))
        private fun ok(json: JSONObject) = DriveHttp.Response(200, json.toString().toByteArray())
    }

    private class Access(var tokens: List<String?>) : DriveAccess {
        val refused = mutableListOf<String>()
        override suspend fun token() = tokens.first()
        override suspend fun refused(token: String) {
            refused += token
            tokens = tokens.drop(1)
        }
    }

    private val drive = Drive()
    private val saves = DriveSaves(drive, Access(listOf("t1")))

    private fun game(document: String, system: String = "ps2") = GameEntry(
        id = "rom:$system:$document", title = "A game", packageName = "x", component = null, source = GameSource.EMULATION,
        lastPlayedAtMillis = null, totalPlayMillis = 0L,
        launchExtras = mapOf(Emulation.EXTRA_SYSTEM to system, Emulation.EXTRA_DOCUMENT_ID to document),
    )

    @Test
    fun aGameGoesByItsSystemAndFileNameOnAnyDevice() = runBlocking {
        assertEquals("ps2/Gran Turismo 4 (Europe)", saves.keyOf(game("primary:ROMs/ps2/Gran Turismo 4 (Europe).chd")))
        assertEquals("ps2/Gran Turismo 4 (Europe)", saves.keyOf(game("1A2B-3C4D:roms/ps2/Gran Turismo 4 (Europe).iso")))
        assertEquals("nes/Dr. Mario", saves.keyOf(game("primary:nes/Dr. Mario", "nes")))
        assertNotEquals(DriveSaves.markOf("gc/Tetris"), DriveSaves.markOf("nes/Tetris"))
    }

    @Test
    fun theFirstSendMakesTheFolderAndTheNextReplacesTheSameFile() = runBlocking {
        val key = "ps2/Gran Turismo 4"
        assertNull(saves.latest(key))
        val first = saves.send(key, byteArrayOf(1))
        assertEquals(listOf("LumenDo Saves", "ps2", "Gran Turismo 4.zip"), drive.files.map { it.about.getString("name") })
        assertEquals(listOf("LumenDo Saves", "ps2"), listOf(1, 2).map { parentOf(drive.files[it]) })
        assertEquals(first, saves.latest(key))
        assertArrayEquals(byteArrayOf(1), saves.fetch(first))

        val second = saves.send(key, byteArrayOf(2))
        assertEquals(3, drive.files.size)
        assertEquals(first.id, second.id)
        assertNotEquals(first.version, second.version)
        assertArrayEquals(byteArrayOf(2), saves.fetch(second))

        // another platform has a folder of its own in the same one
        saves.send("gc/Tetris", byteArrayOf(3))
        assertEquals(listOf("LumenDo Saves", "ps2", "Gran Turismo 4.zip", "gc", "Tetris.zip"), drive.files.map { it.about.getString("name") })
        assertEquals("LumenDo Saves", parentOf(drive.files[3]))
    }

    private fun parentOf(file: Stored) = drive.files.first { it.id == file.about.getJSONArray("parents").getString(0) }.about.getString("name")

    /** The folder as LumenDo made it until 2027-01-01, with [names]' zips in it. */
    private fun oldFolder(name: String, vararg names: String) {
        fun marked(mark: String) = JSONObject().put("lumendo", mark)
        drive.files += Stored("top", JSONObject().put("name", name).put("appProperties", marked("folder")), ByteArray(0), 1)
        for (file in names) {
            val key = file.substringAfter('(').substringBefore(')') + "/" + file.substringBefore(" (")
            val about = JSONObject().put("name", file).put("mimeType", "application/zip").put("parents", JSONArray().put("top"))
            drive.files += Stored(file, about.put("appProperties", marked(DriveSaves.markOf(key))), byteArrayOf(7), 1)
        }
    }

    @Test
    fun theOldFolderIsArrangedOnceAndItsZipsAreStillFound() = runBlocking {
        oldFolder("LumenDo", "Tetris (gba).zip", "Zelda (gba).zip", "My own name.zip")
        val before = saves.latest("gba/Tetris")
        saves.arrange()
        assertEquals(before, saves.latest("gba/Tetris"))
        assertEquals(listOf("LumenDo Saves", "Tetris.zip", "Zelda.zip", "My own name.zip", "gba"), drive.files.map { it.about.getString("name") })
        assertEquals(listOf("gba", "gba", "LumenDo Saves", "LumenDo Saves"), drive.files.drop(1).map(::parentOf))
        // never again, also after a restart: a name the player gives it stays
        drive.files.first().about.put("name", "LumenDo")
        DriveSaves(drive, Access(listOf("t1"))).arrange()
        assertEquals("LumenDo", drive.files.first().about.getString("name"))
    }

    @Test
    fun aFolderThePlayerRenamedKeepsItsName() = runBlocking {
        oldFolder("Salvataggi", "Tetris (gba).zip")
        saves.arrange()
        assertEquals("Salvataggi", drive.files.first().about.getString("name"))
        assertEquals("gba", parentOf(drive.files[1]))
    }

    @Test
    fun whatIsInTheBinIsGone() = runBlocking {
        saves.send("ps2/A", byteArrayOf(1))
        drive.files.forEach { it.trashed = true }
        assertNull(saves.latest("ps2/A"))
        saves.send("ps2/A", byteArrayOf(2))
        assertEquals(6, drive.files.size)
    }

    @Test
    fun aRefusedTokenIsReplacedOnceThenThePlayerSignsIn() = runBlocking {
        val access = Access(listOf("old", "t1"))
        assertNull(DriveSaves(drive, access).latest("ps2/A"))
        assertEquals(listOf("old"), access.refused)

        assertThrows(DriveSignInException::class.java) { runBlocking { DriveSaves(drive, Access(listOf("old", "older", "x"))).latest("ps2/A") } }
        assertThrows(DriveSignInException::class.java) { runBlocking { DriveSaves(drive, Access(listOf(null))).latest("ps2/A") } }
        Unit
    }

    @Test
    fun aRefusalSaysWhy() {
        drive.refusal = DriveHttp.Response(403, """{"error":{"code":403,"errors":[{"reason":"accessNotConfigured"}]}}""".toByteArray())
        val off = assertThrows(DriveException::class.java) { runBlocking { saves.latest("ps2/A") } }
        assertTrue(off.message!!.contains("API is off"))
        assertEquals(off.message, saves.problem.value)
        drive.refusal = DriveHttp.Response(500, "oops".toByteArray())
        val down = assertThrows(DriveException::class.java) { runBlocking { saves.send("ps2/A", byteArrayOf(1)) } }
        assertTrue(down.message!!.contains("500"))
        drive.refusal = null
        runBlocking { saves.latest("ps2/A") }
        assertNull(saves.problem.value)
    }

    @Test
    fun theTokenGoesToGoogleOnly() {
        val http = UrlConnectionDriveHttp { error("never opened") }
        for (url in listOf("https://example.com/x", "http://www.googleapis.com/x")) {
            assertThrows(IllegalArgumentException::class.java) { runBlocking { http.send(DriveHttp.Request("GET", url)) } }
        }
    }

    private companion object {
        const val SESSION = "https://www.googleapis.com/upload/drive/v3/files?uploadType=resumable&upload_id=1"
    }
}
