package dev.odinportal.lumen.core.romm

import dev.odinportal.lumen.core.library.DiscoveredGame
import dev.odinportal.lumen.core.library.EmuSystem
import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.core.library.GameArtwork
import dev.odinportal.lumen.core.library.GameSource
import dev.odinportal.lumen.core.library.InstallState
import dev.odinportal.lumen.core.metadata.HttpNotFoundException
import dev.odinportal.lumen.core.metadata.SealedStorage
import dev.odinportal.lumen.core.metadata.SecretCipher
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.InetSocketAddress
import java.net.Socket
import java.net.URI
import java.net.URLEncoder
import java.security.GeneralSecurityException
import java.util.Base64

/**
 * A RomM server (rommapp/romm, self-hosted ROM library; players on Reddit, 2026-12-07): its address, a user and their
 * password, or a client API token (`rmm_...`) in place of the password with no user.
 */
data class RomMConfig(val address: String, val username: String, val secret: String) {
    override fun toString(): String = "RomMConfig($address, user=${username.isNotBlank()})"
}

data class RomMPlatform(
    val id: Int,
    val slug: String,
    val fsSlug: String,
    val name: String,
    val igdbSlug: String?,
    val romCount: Int,
    /** LumenDo: the platform's logo (`url_logo`, an IGDB picture the server found; read only), or null. */
    val logoUrl: String? = null,
)

data class RomMRom(
    val id: Int,
    val name: String,
    val fileName: String,
    val sizeBytes: Long,
    val platformId: Int,
    val multipleFiles: Boolean,
    val coverPath: String?,
    /** When the server last changed the ROM (its `updated_at`): its art is fetched again when this moves (LumenDo). */
    val updatedAt: String? = null,
)

/**
 * Which of the server's ROMs are the files already on the device (LumenDo). Pairs, each step only among what is left,
 * and by a name only when one file on each side has it: the same file name (any case); the same name with another
 * extension (`Game (USA).iso` and `Game (USA).chd`); the same name and disc without tags (`Game (USA) (Disc 1).chd` and
 * `Game (Europe) (Disc 1).chd`); the same name without tags and extension ([loose]). [onDevice] then also counts as on
 * the device the server's other copies of a game that is there (another region, the discs behind a `.m3u`), so a game
 * never shows both installed and to download.
 */
object RomMMatch {
    private val EXTENSION = Regex("""\.[\p{L}\p{N}]{1,5}$""")
    private val NKIT = Regex("""\.nkit$""", RegexOption.IGNORE_CASE)
    private val TAGS = Regex("""\([^)]*\)|\[[^\]]*\]|\{[^}]*\}""")
    private val DISC = Regex("""[(\[]\s*(?:disc|disk|cd|dvd)\s*([0-9]+|[a-z])(?:\s*of\s*[0-9]+)?\s*[)\]]""", RegexOption.IGNORE_CASE)
    private val MARKS = Regex("""\p{M}+""")
    private val NOT_WORD = Regex("""[^\p{L}\p{N}]+""")
    private val FILLER = setOf("the", "and")

    private fun stripExtension(fileName: String): String {
        val name = fileName.trim()
        val dot = name.lastIndexOf('.')
        val base = if (dot > 0 && EXTENSION.containsMatchIn(name.substring(dot))) name.substring(0, dot) else name
        return base.replace(NKIT, "")
    }

    // lower case, no accents, words only, without "the" and "and" ("The Legend of Zelda, The" and "Ratchet & Clank")
    private fun words(text: String): String =
        java.text.Normalizer.normalize(text, java.text.Normalizer.Form.NFD).replace(MARKS, "")
            .lowercase()
            .split(NOT_WORD)
            .filter { it.isNotEmpty() && it !in FILLER }
            .joinToString(" ")

    /** A file's name without its tags and extension: `Ratchet & Clank (USA) [!].chd` is `ratchet clank`. */
    fun loose(fileName: String): String = words(stripExtension(fileName).replace(TAGS, " "))

    /** The file's disc (`(Disc 2)`, `(CD 2)`, `(Disc 2 of 3)` are `2`), null when it names none. */
    fun disc(fileName: String): String? =
        DISC.find(fileName)?.groupValues?.get(1)?.lowercase()?.let { it.trimStart('0').ifEmpty { "0" } }

    private fun stem(fileName: String): String = words(stripExtension(fileName))
    private fun looseDisc(fileName: String): String = loose(fileName).takeIf { it.isNotEmpty() }?.let { "$it#${disc(fileName)}" } ?: ""

    /** The ROMs of one system that are on the device: ROM id to the local file name ([local], as on the device). */
    fun match(roms: List<RomMRom>, local: Collection<String>): Map<Int, String> {
        val matched = HashMap<Int, String>()
        val exact = local.associateBy { it.lowercase() }
        roms.forEach { rom -> exact[rom.fileName.lowercase()]?.let { matched[rom.id] = it } }
        for (key in listOf(::stem, ::looseDisc, ::loose)) {
            val used = matched.values.toSet()
            val localByKey = local.filter { it !in used }.groupBy(key).filterKeys { it.isNotEmpty() }
            val romsByKey = roms.filter { it.id !in matched }.groupBy { key(it.fileName) }
            for ((name, romsHere) in romsByKey) {
                val files = localByKey[name] ?: continue
                if (romsHere.size == 1 && files.size == 1) matched[romsHere[0].id] = files[0]
            }
        }
        return matched
    }

    /**
     * The ids of the ROMs of one system that the device has ([match]) or has another copy of: a local file with the same
     * name without tags, unless both name a disc and it's another disc (disc 1 on the device leaves disc 2 to download).
     */
    fun onDevice(roms: List<RomMRom>, local: Collection<String>): Set<Int> {
        val paired = match(roms, local).keys
        val discsByName = local.groupBy(::loose, ::disc).filterKeys { it.isNotEmpty() }
        return roms.filter { rom ->
            rom.id in paired || discsByName[loose(rom.fileName)]?.let { discs ->
                val disc = disc(rom.fileName)
                disc == null || discs.any { it == null || it == disc }
            } == true
        }.mapTo(HashSet()) { it.id }
    }
}

/**
 * A ROM's pictures and videos on the server (`GET /api/roms/{id}`), as server paths ([RomMApi.resourcePath]): RomM's
 * cover and screenshots, and what its ScreenScraper scan saved when that media is turned on (fanart, logo, video), plus
 * IGDB's trailer on YouTube.
 */
data class RomMArt(
    val coverPaths: List<String> = emptyList(),
    val heroPaths: List<String> = emptyList(),
    val logoPaths: List<String> = emptyList(),
    val screenshotPaths: List<String> = emptyList(),
    val videoPath: String? = null,
    val youtubeId: String? = null,
    val summary: String? = null,
) {
    val isEmpty: Boolean get() =
        coverPaths.isEmpty() && heroPaths.isEmpty() && logoPaths.isEmpty() && screenshotPaths.isEmpty() && videoPath == null && youtubeId == null
}

/** Why the server couldn't be used, for the player. */
open class RomMException(message: String) : IOException(message)

/** LumenDo: the server took the login but won't let it change a game (RomM's `roms.write`: the Editor or Admin role). */
class RomMReadOnlyException : RomMException("Your RomM account can't change covers: it needs the Editor or Admin role.")

/** LumenDo: what the server says of a ROM after a change (`PUT /api/roms/{id}`): when it changed, and its cover's path. */
data class RomMUpdated(val updatedAt: String?, val coverPath: String?)

/** LumenDo: a save on the server (RomM 5.4.1 `SaveSchema`): one ROM's file, kept per user, per emulator folder. */
data class RomMSave(
    val id: Int,
    val romId: Int,
    val fileName: String,
    val emulator: String?,
    val updatedAt: String,
    val sizeBytes: Long,
)

/** RomM's API (backend/endpoints: `GET /api/platforms`, `GET /api/roms`, `GET /api/roms/{id}/content/{file}`). */
object RomMApi {
    /**
     * LumenDo: the ROMs folder's entry for the RomM game [romm] once its file is downloaded (same system, same file name):
     * the game changes id then, and its page follows it. Null while the file isn't in the library.
     */
    fun localCopy(romm: dev.odinportal.lumen.core.library.GameEntry, games: List<dev.odinportal.lumen.core.library.GameEntry>): dev.odinportal.lumen.core.library.GameEntry? {
        if (!isRomM(romm.launchExtras)) return null
        val file = romm.launchExtras[EXTRA_FILE]?.takeIf { it.isNotBlank() } ?: return null
        val system = romm.launchExtras[Emulation.EXTRA_SYSTEM] ?: return null
        return games.firstOrNull { game ->
            !isRomM(game.launchExtras) && game.launchExtras[Emulation.EXTRA_SYSTEM] == system &&
                Emulation.fileNameOf(game.launchExtras[Emulation.EXTRA_DOCUMENT_ID]).equals(file, ignoreCase = true)
        }
    }

    fun parsePlatforms(json: String): List<RomMPlatform> = try {
        val array = JSONArray(json)
        (0 until array.length()).mapNotNull { i ->
            val o = array.optJSONObject(i) ?: return@mapNotNull null
            RomMPlatform(
                id = o.optInt("id", -1).takeIf { it >= 0 } ?: return@mapNotNull null,
                slug = o.optString("slug"),
                fsSlug = o.optString("fs_slug"),
                name = o.optString("custom_name").takeIf { it.isNotBlank() && it != "null" } ?: o.optString("name"),
                igdbSlug = o.optString("igdb_slug").takeIf { it.isNotBlank() && it != "null" },
                romCount = o.optInt("rom_count", 0),
                logoUrl = o.optString("url_logo").takeIf { it.startsWith("https://") },
            )
        }
    } catch (e: JSONException) {
        throw RomMException("The server's platform list couldn't be read.")
    }

    /** A page of ROMs: `{items, total}` (RomM 4) or a plain list (older servers); the total is null for a list. */
    fun parseRoms(json: String): Pair<List<RomMRom>, Int?> = try {
        val trimmed = json.trimStart()
        val (array, total) = if (trimmed.startsWith("[")) {
            JSONArray(trimmed) to null
        } else {
            val o = JSONObject(trimmed)
            (o.optJSONArray("items") ?: JSONArray()) to o.optInt("total", -1).takeIf { it >= 0 }
        }
        (0 until array.length()).mapNotNull { i ->
            val o = array.optJSONObject(i) ?: return@mapNotNull null
            val fileName = o.optString("fs_name").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            RomMRom(
                id = o.optInt("id", -1).takeIf { it >= 0 } ?: return@mapNotNull null,
                name = o.optString("name").takeIf { it.isNotBlank() && it != "null" } ?: Emulation.titleOf(fileName),
                fileName = fileName,
                sizeBytes = o.optLong("fs_size_bytes", 0),
                platformId = o.optInt("platform_id", -1),
                multipleFiles = o.optBoolean("has_multiple_files", o.optBoolean("multi", false)),
                coverPath = o.optString("path_cover_large").takeIf { it.isNotBlank() && it != "null" },
                updatedAt = o.optString("updated_at").takeIf { it.isNotBlank() && it != "null" },
            )
        } to total
    } catch (e: JSONException) {
        throw RomMException("The server's game list couldn't be read.")
    }

    /** A ROM's art ([RomMArt]) from its detail (RomM 4.x/5.x `DetailedRomSchema`); fields the server lacks are left out. */
    fun parseArt(json: String): RomMArt = try {
        val o = JSONObject(json)
        fun text(obj: JSONObject?, key: String): String? = obj?.optString(key)?.takeIf { it.isNotBlank() && it != "null" }
        val ss = o.optJSONObject("ss_metadata")
        val shots = o.optJSONArray("merged_screenshots")
        RomMArt(
            coverPaths = listOfNotNull(text(o, "path_cover_large")?.let(::resourcePath)),
            heroPaths = listOfNotNull(text(ss, "fanart_path")?.let(::resourcePath)),
            logoPaths = listOfNotNull(text(ss, "logo_path"), text(ss, "wheel_path")).mapNotNull(::resourcePath),
            screenshotPaths = (0 until (shots?.length() ?: 0)).mapNotNull { i -> shots?.optString(i)?.takeIf { it.isNotBlank() }?.let(::resourcePath) },
            videoPath = text(o, "path_video")?.let(::resourcePath),
            youtubeId = text(o, "youtube_video_id")?.takeIf { YOUTUBE_ID.matches(it) },
            summary = text(o, "summary"),
        )
    } catch (e: JSONException) {
        throw RomMException("The server's game details couldn't be read.")
    }

    /** LumenDo: the ROM the server sends back after a change (`DetailedRomSchema`): its `updated_at` and cover. */
    fun parseUpdated(json: String): RomMUpdated = try {
        val o = JSONObject(json)
        fun text(key: String): String? = o.optString(key).takeIf { it.isNotBlank() && it != "null" }
        RomMUpdated(updatedAt = text("updated_at"), coverPath = text("path_cover_large")?.let(::resourcePath))
    } catch (e: JSONException) {
        throw RomMException("The server's answer couldn't be read.")
    }

    /**
     * LumenDo: a `multipart/form-data` body holding one file, [bytes] as [field] named [fileName] ([mime]), between
     * [boundary]s (RFC 7578), as RomM's edit (`PUT /api/roms/{id}`, field `artwork`) takes a cover.
     */
    /** LumenDo: `GET /api/saves?rom_id=` (a list) or one save (`POST /api/saves`), as [RomMSave]s. */
    fun parseSaves(json: String): List<RomMSave> = try {
        val trimmed = json.trim()
        val items = if (trimmed.startsWith("[")) JSONArray(trimmed).let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } else listOf(JSONObject(trimmed))
        items.mapNotNull { o ->
            fun text(key: String): String? = o.optString(key).takeIf { it.isNotBlank() && it != "null" }
            RomMSave(
                id = o.optInt("id", -1).takeIf { it >= 0 } ?: return@mapNotNull null,
                romId = o.optInt("rom_id", -1),
                fileName = text("file_name") ?: return@mapNotNull null,
                emulator = text("emulator"),
                updatedAt = text("updated_at") ?: return@mapNotNull null,
                sizeBytes = o.optLong("file_size_bytes", 0L),
            )
        }
    } catch (e: JSONException) {
        throw RomMException("The server's saves couldn't be read.")
    }

    fun multipartFile(boundary: String, field: String, fileName: String, mime: String, bytes: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        val head = "--$boundary\r\nContent-Disposition: form-data; name=\"$field\"; filename=\"$fileName\"\r\n" +
            "Content-Type: $mime\r\n\r\n"
        out.write(head.toByteArray(Charsets.UTF_8))
        out.write(bytes)
        out.write("\r\n--$boundary--\r\n".toByteArray(Charsets.UTF_8))
        return out.toByteArray()
    }

    /**
     * The server path of one of RomM's resource paths: cover and screenshot paths come whole (`/assets/romm/resources/...`),
     * media paths relative to the resources folder (`roms/12/345/fanart/fanart.png`). Null for a link to another server,
     * which Lumen doesn't follow.
     */
    fun resourcePath(path: String): String? {
        val p = path.trim()
        if (p.isEmpty() || p.contains("://") || p.startsWith("//") || p.contains("..")) return null
        val whole = if (p.startsWith("/")) p else "$RESOURCES/$p"
        return whole.replace(" ", "%20")
    }

    private const val RESOURCES = "/assets/romm/resources"
    private val YOUTUBE_ID = Regex("[A-Za-z0-9_-]{11}")

    /** Lumen's system for a RomM platform: by its slug, its folder name, or its IGDB slug; null for one Lumen can't play. */
    fun systemFor(platform: RomMPlatform): EmuSystem? =
        Emulation.systemForFolder(platform.fsSlug)
            ?: Emulation.systemForFolder(platform.slug)
            ?: Emulation.systems.firstOrNull { s -> platform.slug in s.igdbPlatforms || platform.igdbSlug in s.igdbPlatforms }

    /**
     * The library entry for [rom] on [platform] ([system]): not installed until its file is in the ROMs folder, then the
     * ROMs folder's own entry stands for it ([RomMLibrary.discover]).
     */
    fun entry(serverKey: String, rom: RomMRom, system: EmuSystem, address: String): DiscoveredGame = DiscoveredGame(
        id = "romm:$serverKey:${rom.id}",
        title = rom.name,
        packageName = "",
        componentClass = null,
        source = GameSource.EMULATION,
        artwork = GameArtwork(),
        launchExtras = mapOf(
            Emulation.EXTRA_SYSTEM to system.id,
            EXTRA_ROM_ID to rom.id.toString(),
            EXTRA_FILE to rom.fileName,
            EXTRA_SIZE to rom.sizeBytes.toString(),
            EXTRA_SERVER to address,
        ),
        installState = InstallState.NOT_INSTALLED,
    )

    const val EXTRA_ROM_ID = "romm.rom"
    const val EXTRA_FILE = "romm.file"
    const val EXTRA_SIZE = "romm.size"
    const val EXTRA_SERVER = "romm.server"

    fun isRomM(extras: Map<String, String>): Boolean = extras[EXTRA_ROM_ID] != null

    /** A ROMs-folder game's file name, from its document (`primary:ROMs/ps2/Game.chd` -> `Game.chd`). */
    fun fileNameOf(extras: Map<String, String>): String? =
        (extras[EXTRA_FILE] ?: extras[Emulation.EXTRA_DOCUMENT_ID]?.let { id -> id.substringAfterLast('/').substringAfterLast(':') })
            ?.takeIf { it.isNotBlank() }
}

/**
 * Talks to the server. A RomM server usually runs at home over plain HTTP (`http://192.168.1.50:8080`), which Lumen's
 * own network settings refuse; plain HTTP is used here only for an address on the local network ([isLocal]), everything
 * else needs HTTPS.
 */
class RomMClient(private val config: RomMConfig) {
    private val base: URI = parseAddress(config.address) ?: throw RomMException("Enter the server's address, such as http://192.168.1.50:8080.")

    private val authorization: String =
        if (config.username.isBlank()) "Bearer ${config.secret.trim()}"
        else "Basic " + Base64.getEncoder().encodeToString("${config.username}:${config.secret}".toByteArray(Charsets.UTF_8))

    fun platforms(): List<RomMPlatform> = RomMApi.parsePlatforms(getText("/api/platforms"))

    /** Every ROM of [platformId], a page of [PAGE] at a time. */
    fun roms(platformId: Int): List<RomMRom> {
        val all = mutableListOf<RomMRom>()
        var offset = 0
        while (true) {
            val (page, total) = RomMApi.parseRoms(getText("/api/roms?platform_ids=$platformId&limit=$PAGE&offset=$offset&with_provider_metadata=false"))
            all += page.filter { it.platformId == platformId || it.platformId < 0 }
            offset += page.size
            if (page.isEmpty() || total == null || offset >= total || offset >= MAX_ROMS) break
        }
        return all
    }

    /** Streams [rom]'s file to [sink], reporting bytes done of the total; RomM zips a game of several files. */
    fun download(rom: RomMRom, sink: (InputStream, Long) -> Unit) {
        val path = "/api/roms/${rom.id}/content/" + URLEncoder.encode(rom.fileName, "UTF-8").replace("+", "%20")
        request(path) { status, length, body ->
            check(status, path)
            sink(body, length)
        }
    }

    /** A ROM's art ([RomMArt]). */
    fun art(romId: Int): RomMArt = RomMApi.parseArt(getText("/api/roms/$romId"))

    /**
     * LumenDo: [webp] as ROM [romId]'s cover (`PUT /api/roms/{id}`, the file in `artwork`, as RomM's own Edit sends it):
     * RomM keeps it and locks it, so a later scan leaves it. [RomMReadOnlyException] when the account can't change games.
     */
    fun uploadCover(romId: Int, webp: ByteArray): RomMUpdated {
        val boundary = "LumenDo" + java.util.UUID.randomUUID().toString().replace("-", "")
        val body = RomMApi.multipartFile(boundary, "artwork", "cover.webp", "image/webp", webp)
        val path = "/api/roms/$romId"
        return request(path, "PUT", "multipart/form-data; boundary=$boundary", body) { status, _, input ->
            if (status == 403) throw RomMReadOnlyException()
            if (status == 404) throw HttpNotFoundException(path, status)
            check(status, path)
            RomMApi.parseUpdated(String(readAll(input), Charsets.UTF_8))
        }
    }

    /** LumenDo: ROM [romId]'s saves (`GET /api/saves?rom_id=`). */
    fun saves(romId: Int): List<RomMSave> = RomMApi.parseSaves(getText("/api/saves?rom_id=$romId"))

    /**
     * LumenDo: [bytes] as ROM [romId]'s save [fileName] in the server's [emulator] folder (`POST /api/saves`, the file in
     * `saveFile`); a save of the same name there is replaced. [RomMReadOnlyException] when the account can't write saves.
     */
    fun uploadSave(romId: Int, emulator: String, fileName: String, bytes: ByteArray): RomMSave {
        val boundary = "LumenDo" + java.util.UUID.randomUUID().toString().replace("-", "")
        val body = RomMApi.multipartFile(boundary, "saveFile", fileName, "application/octet-stream", bytes)
        val path = "/api/saves?rom_id=$romId&emulator=" + URLEncoder.encode(emulator, "UTF-8")
        return request(path, "POST", "multipart/form-data; boundary=$boundary", body) { status, _, input ->
            if (status == 403) throw RomMReadOnlyException()
            if (status == 404) throw HttpNotFoundException(path, status)
            check(status, path)
            RomMApi.parseSaves(String(readAll(input), Charsets.UTF_8)).firstOrNull() ?: throw RomMException("The server's answer couldn't be read.")
        }
    }

    /** LumenDo: save [saveId]'s file (`GET /api/saves/{id}/content`), at most [maxBytes]. */
    fun saveContent(saveId: Int, maxBytes: Int): ByteArray = bytes("/api/saves/$saveId/content", maxBytes)

    /** A file on the server ([RomMApi.resourcePath]) of at most [maxBytes]; a missing one is [HttpNotFoundException]. */
    fun bytes(path: String, maxBytes: Int): ByteArray = request(path) { status, length, body ->
        if (status == 404 || status == 403) throw HttpNotFoundException(path, status)
        check(status, path)
        if (length > maxBytes) throw RomMException("The server's file is too big.")
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16_384)
        while (true) {
            val n = body.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            if (out.size() > maxBytes) throw RomMException("The server's file is too big.")
        }
        out.toByteArray()
    }

    /** A file on the server saved to [file], at most [maxBytes]; false (and nothing left behind) when it can't be. */
    fun saveTo(path: String, file: java.io.File, maxBytes: Long): Boolean {
        val partial = java.io.File(file.parentFile, file.name + ".part")
        return try {
            request(path) { status, length, body ->
                if (status !in 200..299 || length > maxBytes) return@request false
                var total = 0L
                partial.outputStream().use { out ->
                    val buffer = ByteArray(65_536)
                    while (true) {
                        val n = body.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > maxBytes) return@request false
                        out.write(buffer, 0, n)
                    }
                }
                total > 0 && partial.renameTo(file)
            }
        } catch (_: IOException) {
            false
        } finally {
            partial.delete()
        }
    }

    private fun getText(path: String): String = request(path) { status, _, body ->
        check(status, path)
        String(readAll(body), Charsets.UTF_8)
    }

    private fun check(status: Int, path: String) {
        when (status) {
            in 200..299 -> Unit
            401, 403 -> throw RomMException("The server didn't accept the username and password (or the token).")
            404 -> throw RomMException(if (path.startsWith("/api/platforms")) "That address isn't a RomM server." else "The server doesn't have that game any more.")
            else -> throw RomMException("The server answered $status.")
        }
    }

    /** A GET, or (LumenDo) another [method] sending [body] as [contentType]. */
    private fun <T> request(
        path: String,
        method: String = "GET",
        contentType: String? = null,
        body: ByteArray? = null,
        read: (Int, Long, InputStream) -> T,
    ): T {
        val url = base.resolve(base.path.trimEnd('/') + path)
        val send = Outgoing(method, contentType, body)
        return if (base.scheme == "https") httpsRequest(url, send, read) else plainRequest(url, send, read)
    }

    private class Outgoing(val method: String, val contentType: String?, val body: ByteArray?)

    private fun <T> httpsRequest(url: URI, send: Outgoing, read: (Int, Long, InputStream) -> T): T {
        val connection = url.toURL().openConnection() as HttpURLConnection
        connection.connectTimeout = TIMEOUT_MS
        connection.readTimeout = READ_TIMEOUT_MS
        connection.setRequestProperty("Authorization", authorization)
        connection.setRequestProperty("Accept", "application/json, */*")
        try {
            if (send.body != null) {
                connection.requestMethod = send.method
                connection.doOutput = true
                send.contentType?.let { connection.setRequestProperty("Content-Type", it) }
                connection.setFixedLengthStreamingMode(send.body.size)
                connection.outputStream.use { it.write(send.body) }
            }
            val status = connection.responseCode
            val body = if (status in 200..299) connection.inputStream else (connection.errorStream ?: InputStream.nullInputStream())
            return body.use { read(status, connection.contentLengthLong, it) }
        } catch (e: IOException) {
            if (e is RomMException || e is HttpNotFoundException) throw e
            throw RomMException("The server didn't answer at ${config.address}.")
        } finally {
            connection.disconnect()
        }
    }

    /** HTTP/1.1 over a socket for a local server ([isLocal]), with redirects to the same kind of address followed. */
    private fun <T> plainRequest(url: URI, send: Outgoing, read: (Int, Long, InputStream) -> T, redirects: Int = 0): T {
        val host = url.host ?: throw RomMException("Enter the server's address, such as http://192.168.1.50:8080.")
        if (!isLocal(host)) throw RomMException("Use https:// for a server outside your home network.")
        val port = if (url.port > 0) url.port else 80
        val target = (url.rawPath.ifEmpty { "/" }) + (url.rawQuery?.let { "?$it" } ?: "")
        try {
            Socket().use { socket ->
                socket.connect(InetSocketAddress(host, port), TIMEOUT_MS)
                socket.soTimeout = READ_TIMEOUT_MS
                val head = plainHead(send, target, "$host:$port", authorization)
                socket.getOutputStream().apply {
                    write(head.toByteArray(Charsets.ISO_8859_1))
                    send.body?.let { write(it) }
                    flush()
                }
                val input = BufferedInputStream(socket.getInputStream())
                val statusLine = readLine(input) ?: throw RomMException("The server didn't answer at ${config.address}.")
                val status = statusLine.split(' ').getOrNull(1)?.toIntOrNull() ?: throw RomMException("That address isn't a RomM server.")
                val headers = mutableMapOf<String, String>()
                while (true) {
                    val line = readLine(input) ?: break
                    if (line.isEmpty()) break
                    val colon = line.indexOf(':')
                    if (colon > 0) headers[line.substring(0, colon).trim().lowercase()] = line.substring(colon + 1).trim()
                }
                // only a GET follows a redirect: a change isn't sent twice (LumenDo)
                if (status in 300..399 && redirects < 3 && send.body == null) {
                    val location = headers["location"] ?: throw RomMException("The server answered $status.")
                    return plainRequest(url.resolve(location), send, read, redirects + 1)
                }
                val length = headers["content-length"]?.toLongOrNull() ?: -1L
                val body: InputStream = when {
                    headers["transfer-encoding"]?.contains("chunked", ignoreCase = true) == true -> ChunkedInput(input)
                    length >= 0 -> LimitedInput(input, length)
                    else -> input
                }
                return read(status, length, body)
            }
        } catch (e: IOException) {
            if (e is RomMException || e is HttpNotFoundException) throw e
            throw RomMException("The server didn't answer at ${config.address}.")
        }
    }

    private class LimitedInput(private val source: InputStream, private var left: Long) : InputStream() {
        override fun read(): Int = if (left <= 0) -1 else source.read().also { if (it >= 0) left-- }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (left <= 0) return -1
            val n = source.read(b, off, minOf(len.toLong(), left).toInt())
            if (n > 0) left -= n
            return n
        }
    }

    private class ChunkedInput(private val source: InputStream) : InputStream() {
        private var left = 0L
        private var done = false
        private fun next(): Boolean {
            if (done) return false
            if (left > 0) return true
            var line = readLine(source) ?: return false.also { done = true }
            if (line.isEmpty()) line = readLine(source) ?: return false.also { done = true }
            left = line.substringBefore(';').trim().toLongOrNull(16) ?: 0L
            if (left == 0L) done = true
            return !done
        }
        override fun read(): Int {
            if (!next()) return -1
            return source.read().also { if (it >= 0) left-- }
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (!next()) return -1
            val n = source.read(b, off, minOf(len.toLong(), left).toInt())
            if (n > 0) left -= n
            return n
        }
    }

    companion object {
        private const val PAGE = 500
        private const val MAX_ROMS = 20_000
        private const val TIMEOUT_MS = 8_000
        private const val READ_TIMEOUT_MS = 60_000

        /** The request line and headers sent to a local server; a body's type and length with it (LumenDo). */
        private fun plainHead(send: Outgoing, target: String, hostPort: String, authorization: String): String = buildString {
            append("${send.method} $target HTTP/1.1\r\nHost: $hostPort\r\nAuthorization: $authorization\r\n")
            append("Accept: application/json, */*\r\nUser-Agent: Lumen\r\nConnection: close\r\n")
            if (send.body != null) {
                send.contentType?.let { append("Content-Type: $it\r\n") }
                append("Content-Length: ${send.body.size}\r\n")
            }
            append("\r\n")
        }

        /** `192.168.1.50:8080` or `http://...`; a scheme is added when it has none (http, as servers at home are). */
        fun parseAddress(text: String): URI? {
            val trimmed = text.trim().trimEnd('/')
            if (trimmed.isEmpty()) return null
            val withScheme = if (trimmed.contains("://")) trimmed else "http://$trimmed"
            return try {
                URI(withScheme).takeIf { (it.scheme == "http" || it.scheme == "https") && !it.host.isNullOrBlank() }
            } catch (_: Exception) {
                null
            }
        }

        /** A host on the home network: private IPv4 ranges, `localhost`, `.local`/`.lan`/`.home` names, a name without dots. */
        fun isLocal(host: String): Boolean {
            val h = host.lowercase().trim('[', ']')
            if (h == "localhost" || h.endsWith(".local") || h.endsWith(".lan") || h.endsWith(".home") || h.endsWith(".internal")) return true
            val parts = h.split('.').map { it.toIntOrNull() }
            if (parts.size == 4 && parts.all { it != null && it in 0..255 }) {
                val (a, b) = parts[0]!! to parts[1]!!
                return a == 10 || a == 127 || (a == 192 && b == 168) || (a == 172 && b in 16..31) || (a == 100 && b in 64..127) || (a == 169 && b == 254)
            }
            return !h.contains('.') && !h.contains(':')
        }

        internal fun readLine(input: InputStream): String? {
            val out = ByteArrayOutputStream()
            while (true) {
                val c = input.read()
                if (c < 0) return if (out.size() == 0) null else out.toString(Charsets.ISO_8859_1.name())
                if (c == '\n'.code) break
                if (c != '\r'.code) out.write(c)
                if (out.size() > 16_384) throw IOException("header too long")
            }
            return out.toString(Charsets.ISO_8859_1.name())
        }

        private fun readAll(input: InputStream): ByteArray {
            val out = ByteArrayOutputStream()
            val buffer = ByteArray(16_384)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                out.write(buffer, 0, n)
                if (out.size() > 64 * 1024 * 1024) throw RomMException("The server's answer is too big.")
            }
            return out.toByteArray()
        }
    }
}

/** The server's settings, sealed like the PC host's ([dev.odinportal.lumen.core.pchost.PcHostStore]). */
class RomMStore(private val cipher: SecretCipher, private val storage: SealedStorage) {
    suspend fun load(): RomMConfig? {
        val sealed = storage.read(NAME) ?: return null
        return try {
            val json = JSONObject(String(cipher.decrypt(sealed), Charsets.UTF_8))
            RomMConfig(json.optString("address"), json.optString("user"), json.optString("secret")).takeIf { it.address.isNotBlank() }
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: JSONException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    suspend fun save(config: RomMConfig?) {
        if (config == null) return storage.write(NAME, null)
        val json = JSONObject().put("address", config.address).put("user", config.username).put("secret", config.secret)
        storage.write(NAME, cipher.encrypt(json.toString().toByteArray(Charsets.UTF_8)))
    }

    companion object {
        const val NAME = "romm"
    }
}
