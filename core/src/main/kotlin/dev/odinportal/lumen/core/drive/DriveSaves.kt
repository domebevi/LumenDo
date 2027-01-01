package dev.odinportal.lumen.core.drive

import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.core.library.GameEntry
import dev.odinportal.lumen.core.saves.RemoteSave
import dev.odinportal.lumen.core.saves.SaveBundle
import dev.odinportal.lumen.core.saves.SaveServer
import java.io.IOException
import java.net.URLEncoder
import java.security.MessageDigest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONException
import org.json.JSONObject

/** Why Google Drive couldn't be used, for the player. */
open class DriveException(message: String) : IOException(message)

/** The player has to sign in to Google again: never signed in, or the access was taken back. */
class DriveSignInException : DriveException("Sign in to Google Drive again.")

/** The player's leave to use Google Drive, as short-lived access tokens; nothing of it is stored by LumenDo. */
interface DriveAccess {
    /** A token for Drive, without asking the player anything; null when they have to sign in. */
    suspend fun token(): String?

    /** Drive refused [token]: the next one must be new. */
    suspend fun refused(token: String)
}

/**
 * LumenDo (user, 2026-12-29): the saves on the player's own Google Drive, instead of a RomM server: one zip per game in a
 * [FOLDER_NAME] folder they can see, in a folder per platform (`ps2`, `gba`; user, 2027-01-01), by Drive API v3. The leave asked for (`drive.file`) covers only what LumenDo made itself.
 * A game goes by its system and its file's name without the extension, so another device with the same ROM finds its
 * saves; files and folders are found by a private mark ([MARK]), whatever the player renames them to or wherever they go.
 */
class DriveSaves(private val http: DriveHttp, private val access: DriveAccess) : SaveServer {
    override val place = SaveServer.DRIVE

    private val lastProblem = MutableStateFlow<String?>(null)

    /** Why Drive refused the last call (signed out, full, API off); null once one goes through. Offline isn't one. */
    val problem: StateFlow<String?> = lastProblem

    /** Two games ending together make one folder, not two. */
    private val folderLock = Mutex()
    private var arranged = false

    override suspend fun keyOf(game: GameEntry): String? {
        val system = game.launchExtras[Emulation.EXTRA_SYSTEM] ?: return null
        val file = Emulation.fileNameOf(game.launchExtras[Emulation.EXTRA_DOCUMENT_ID]) ?: return null
        return "$system/${file.replace(EXTENSION, "")}"
    }

    override suspend fun latest(key: String): RemoteSave? = find(markOf(key), FILE_FIELDS)?.let(::saveOf)

    /** The bundle in place of the one there, else a new file; Drive keeps the earlier versions for a while itself. */
    override suspend fun send(key: String, bundle: ByteArray): RemoteSave {
        val existing = find(markOf(key), FILE_FIELDS)?.getString("id")
        val about = JSONObject().put("mimeType", ZIP)
        if (existing == null) {
            about.put("name", "${key.substringAfter('/')}.zip")
                .put("parents", org.json.JSONArray().put(folderLock.withLock { platformFolder(key.substringBefore('/')) }))
                .put("appProperties", JSONObject().put(MARK, markOf(key)))
        }
        val session = call(
            method = if (existing == null) "POST" else "PATCH",
            url = "$UPLOAD${existing?.let { "/$it" }.orEmpty()}?uploadType=resumable&fields=$FILE_FIELDS",
            headers = mapOf("Content-Type" to JSON, "X-Upload-Content-Type" to ZIP, "X-Upload-Content-Length" to bundle.size.toString()),
            body = about.toString().toByteArray(Charsets.UTF_8),
        ).location ?: throw DriveException(BAD_ANSWER)
        return saveOf(json(call("PUT", session, mapOf("Content-Type" to ZIP), bundle)))
    }

    override suspend fun fetch(save: RemoteSave): ByteArray =
        call("GET", "$FILES/${save.id}?alt=media", maxBytes = SaveBundle.MAX_BYTES).body

    /** The Google account's address, to show whose Drive it is. */
    suspend fun account(): String? =
        json(call("GET", "$API/about?fields=user(emailAddress)")).optJSONObject("user")?.optString("emailAddress")?.takeIf { it.isNotBlank() }

    /**
     * Once, for a folder from before the platforms had theirs: its zips go to their platform's folder, and it gets
     * [FOLDER_NAME] unless the player has renamed it. Files keep their ids and marks, so nothing is ever looked for
     * elsewhere; one the player moved or renamed stays as it is. Stopped halfway, it goes on the next time.
     */
    suspend fun arrange() = folderLock.withLock {
        if (arranged) return@withLock
        val top = find(FOLDER_MARK, "id,name,appProperties") ?: return@withLock
        if (top.optJSONObject("appProperties")?.optString(LAYOUT) != LAYOUT_NOW) {
            val id = top.getString("id")
            val folders = mutableMapOf<String, String>()
            for (file in zipsIn(id)) {
                val (name, system) = OLD_NAME.matchEntire(file.optString("name"))?.destructured ?: continue
                if (Emulation.system(system) == null) continue
                val folder = folders.getOrPut(system) { platformFolder(system) }
                change("${file.getString("id")}?addParents=$folder&removeParents=$id&fields=id", JSONObject().put("name", "$name.zip"))
            }
            val about = JSONObject().put("appProperties", JSONObject().put(LAYOUT, LAYOUT_NOW))
            if (top.optString("name") == OLD_FOLDER_NAME) about.put("name", FOLDER_NAME)
            change("$id?fields=id", about)
        }
        arranged = true
    }

    private suspend fun change(file: String, about: JSONObject) =
        call("PATCH", "$FILES/$file", mapOf("Content-Type" to JSON), about.toString().toByteArray(Charsets.UTF_8))

    private suspend fun zipsIn(folder: String): List<JSONObject> = buildList {
        val query = "'$folder' in parents and mimeType = '$ZIP' and trashed = false"
        var page = ""
        do {
            val answer = json(call("GET", "$FILES?q=${encode(query)}&pageSize=100&fields=${encode("nextPageToken,files(id,name)")}$page"))
            val files = answer.optJSONArray("files") ?: break
            for (i in 0 until files.length()) add(files.getJSONObject(i))
            page = "&pageToken=" + encode(answer.optString("nextPageToken").ifEmpty { break })
        } while (true)
    }

    /** [system]'s folder, made when it isn't there; with [folderLock] held. */
    private suspend fun platformFolder(system: String): String =
        folder("$FOLDER_MARK/$system", system) { put("parents", org.json.JSONArray().put(folder(FOLDER_MARK, FOLDER_NAME) {})) }

    private suspend fun folder(mark: String, name: String, more: suspend JSONObject.() -> Unit): String {
        find(mark, "id")?.let { return it.getString("id") }
        val about = JSONObject().put("name", name).put("mimeType", "application/vnd.google-apps.folder")
            .put("appProperties", JSONObject().put(MARK, mark).put(LAYOUT, LAYOUT_NOW))
        about.more()
        return json(call("POST", "$FILES?fields=id", mapOf("Content-Type" to JSON), about.toString().toByteArray(Charsets.UTF_8)))
            .optString("id").ifBlank { throw DriveException(BAD_ANSWER) }
    }

    /** The newest file marked [mark] that isn't in the bin. */
    private suspend fun find(mark: String, fields: String): JSONObject? {
        val query = "appProperties has { key='$MARK' and value='$mark' } and trashed = false"
        val url = "$FILES?q=${encode(query)}&orderBy=${encode("modifiedTime desc")}&pageSize=1&fields=${encode("files($fields)")}"
        return json(call("GET", url)).optJSONArray("files")?.optJSONObject(0)?.takeIf { it.optString("id").isNotBlank() }
    }

    /** One call with the player's token; a token Drive refuses is replaced once. */
    private suspend fun call(
        method: String,
        url: String,
        headers: Map<String, String> = emptyMap(),
        body: ByteArray? = null,
        maxBytes: Int = DriveHttp.MAX_JSON_BYTES,
    ): DriveHttp.Response {
        repeat(2) {
            val token = access.token() ?: throw refused(DriveSignInException())
            val response = http.send(DriveHttp.Request(method, url, headers + ("Authorization" to "Bearer $token"), body, maxBytes))
            if (response.status in 200..299) {
                lastProblem.value = null
                return response
            }
            if (response.status != 401) throw refused(refusal(response))
            access.refused(token)
        }
        throw refused(DriveSignInException())
    }

    private fun refused(why: DriveException): DriveException = why.also { lastProblem.value = it.message }

    private fun refusal(response: DriveHttp.Response): DriveException {
        val reason = try {
            JSONObject(String(response.body, Charsets.UTF_8)).optJSONObject("error")?.optJSONArray("errors")?.optJSONObject(0)?.optString("reason")
        } catch (_: JSONException) {
            null
        }
        return DriveException(
            when (reason) {
                "storageQuotaExceeded" -> "Your Google Drive is full."
                "accessNotConfigured" -> "The Google Drive API is off in your Google project."
                else -> "Google Drive couldn't be used (HTTP ${response.status})."
            },
        )
    }

    private fun json(response: DriveHttp.Response): JSONObject = try {
        JSONObject(String(response.body, Charsets.UTF_8))
    } catch (_: JSONException) {
        throw DriveException(BAD_ANSWER)
    }

    /** `headRevisionId` changes with the contents only, not when the player renames or moves the file. */
    private fun saveOf(file: JSONObject): RemoteSave {
        val id = file.optString("id")
        val version = file.optString("headRevisionId")
        if (id.isBlank() || version.isBlank()) throw DriveException(BAD_ANSWER)
        return RemoteSave(id, version)
    }

    companion object {
        /** The one leave LumenDo asks for: the files it made itself. */
        const val SCOPE = "https://www.googleapis.com/auth/drive.file"
        const val FOLDER_NAME = "LumenDo Saves"
        private const val OLD_FOLDER_NAME = "LumenDo"

        private const val API = "https://${DriveHttp.HOST}/drive/v3"
        private const val FILES = "$API/files"
        private const val UPLOAD = "https://${DriveHttp.HOST}/upload/drive/v3/files"
        private const val FILE_FIELDS = "id,headRevisionId"
        private const val MARK = "lumendo"
        private const val FOLDER_MARK = "folder"

        /** How the folder is arranged, a private property of it: [LAYOUT_NOW] has a folder per platform. */
        private const val LAYOUT = "layout"
        private const val LAYOUT_NOW = "2"

        /** `Gran Turismo 4 (ps2).zip`: a zip's name when they were all in one folder. */
        private val OLD_NAME = Regex("(.+) \\(([a-z0-9]+)\\)\\.zip")
        private const val ZIP = "application/zip"
        private const val JSON = "application/json; charset=UTF-8"
        private const val BAD_ANSWER = "Google Drive's answer couldn't be read."

        /** `.chd`, `.m3u`, `.7z`: short, with a letter, so `v1.02` and `Dr. Mario` stay whole. */
        private val EXTENSION = Regex("\\.(?=[0-9]*[A-Za-z])[A-Za-z0-9]{1,5}$")

        /** A game's mark: a private property holds 124 bytes at most, a file name can be longer. */
        internal fun markOf(key: String): String =
            MessageDigest.getInstance("SHA-256").digest(key.lowercase().toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }

        private fun encode(text: String): String = URLEncoder.encode(text, "UTF-8")
    }
}
