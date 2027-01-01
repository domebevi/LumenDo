package dev.odinportal.lumen.core.backup

import dev.odinportal.lumen.core.db.LumenDatabase
import dev.odinportal.lumen.core.db.MetadataStatus
import dev.odinportal.lumen.core.diagnostics.LumenLog
import dev.odinportal.lumen.core.metadata.ArtKind
import dev.odinportal.lumen.core.metadata.SavedGameInfo
import dev.odinportal.lumen.core.metadata.SteamMetadataRepository
import dev.odinportal.lumen.core.metadata.UserArtFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** How much a backup's pictures and videos take, in bytes. */
data class GameBackupSize(val art: Long, val videos: Long)

/** What a backup says of a game beside its art: set again once the game is on the device. */
data class GameMarks(val favourite: Boolean = false, val hidden: Boolean = false)

/**
 * LumenDo (user, 2027-01-01): the games' part of a backup: their details, art, videos and the pictures chosen for them, and
 * each game of the backup found again on this device ([GameLinks]). One that isn't here yet waits, with its files, until a
 * rescan finds it: a backup restored before the ROMS folder is chosen loses nothing.
 */
interface GameBackup {
    /** How many of a backup's games wait for their files to be on the device. */
    val waiting: StateFlow<Int>

    suspend fun size(): GameBackupSize

    /** Adds the games and the platforms' [logos] to [zip], which stays open. */
    suspend fun write(zip: ZipOutputStream, videos: Boolean, logos: Map<String, File>)

    /**
     * Takes the games from [zip] (a backup read past its first entry; null: one without them) and finds them here, with the
     * games [marks] names: their ids in the backup to their ids here. Each platform's logo goes to [keepLogo]. Nothing
     * changes on the device when [zip] can't be read to its end: it throws [IOException].
     */
    suspend fun restore(
        zip: ZipInputStream?,
        videos: Boolean,
        marks: Map<String, GameMarks>,
        keepLogo: suspend (String, File) -> Unit = { _, _ -> },
    ): Map<String, String>

    /** The waiting games that are here now get what they waited for; their ids in the backup to their ids here. */
    suspend fun placeWaiting(): Map<String, String>

    /** What waits is deleted. */
    suspend fun forgetWaiting()
}

/** [dir] (`files/restored`) holds a folder per waiting game: `game.json`, its art and the chosen pictures. */
class StoredGameBackup(
    private val database: LumenDatabase,
    private val metadata: SteamMetadataRepository,
    private val dir: File,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) : GameBackup {
    private val games = database.gameDao()
    private val lock = Mutex()
    private val count = MutableStateFlow(0)
    override val waiting: StateFlow<Int> = count

    /** [count] says what is in [dir] (read at the first use, off the main thread). */
    @Volatile private var counted = false

    /** The games already found, so no later one is taken for the same. */
    private val takenFile = File(dir, "taken.json")

    private class Saved(val game: JSONObject, val art: Map<String, File>, val chosen: List<File>)

    private suspend fun saved(videos: Boolean): List<Saved> {
        val rows = database.metadataDao().getAll().associateBy { it.gameId }
        val chosenNames = ArtKind.entries.map { it.file } + UserArtFiles.BLUR
        return games.present().mapNotNull { game ->
            val out = JSONObject().put("id", game.id)
            game.customTitle?.takeIf { it.isNotBlank() }?.let { out.put("name", it) }
            var art = emptyMap<String, File>()
            rows[game.id]?.takeIf { it.status == MetadataStatus.OK }?.let { row ->
                val (info, files) = SavedGameInfo.write(row, videos)
                out.put("info", info)
                art = files
                database.metadataDao().match(game.id)?.let { out.put("match", SavedGameInfo.writeMatch(it)) }
            }
            val chosen = metadata.chosenArt(game.id).filter { it.name in chosenNames }
            if (out.length() == 1 && chosen.isEmpty()) null else Saved(out, art, chosen)
        }
    }

    override suspend fun size(): GameBackupSize = withContext(dispatcher) {
        var art = 0L
        var videos = 0L
        for (game in saved(videos = true)) {
            for (file in game.art.values + game.chosen) if (SavedGameInfo.isVideo(file.name)) videos += file.length() else art += file.length()
        }
        GameBackupSize(art, videos)
    }

    override suspend fun write(zip: ZipOutputStream, videos: Boolean, logos: Map<String, File>) = withContext(dispatcher) {
        val all = saved(videos)
        zip.putNextEntry(ZipEntry(GAMES))
        zip.write(JSONObject().put("games", JSONArray(all.map { it.game })).toString().toByteArray(Charsets.UTF_8))
        zip.closeEntry()
        // pictures and videos are packed already
        zip.setLevel(Deflater.NO_COMPRESSION)
        fun add(name: String, file: File) {
            val input = try {
                file.inputStream()
            } catch (_: IOException) {
                return // replaced by a newer one meanwhile: the game gets it again on the other device
            }
            zip.putNextEntry(ZipEntry(name))
            input.use { it.copyTo(zip) }
            zip.closeEntry()
        }
        all.forEachIndexed { index, game ->
            game.art.forEach { (name, file) -> add("$ART/$index/$name", file) }
            game.chosen.forEach { add("$CHOSEN/$index/${it.name}", it) }
        }
        logos.forEach { (system, file) -> add("$LOGOS/$system.webp", file) }
        // a file cut short has no end
        zip.putNextEntry(ZipEntry(END))
        zip.closeEntry()
    }

    override suspend fun restore(
        zip: ZipInputStream?,
        videos: Boolean,
        marks: Map<String, GameMarks>,
        keepLogo: suspend (String, File) -> Unit,
    ): Map<String, String> = withContext(dispatcher) {
        lock.withLock {
            clearStaging()
            val staging = File(dir, STAGING + System.nanoTime().toString(36))
            try {
                staging.mkdirs()
                val ids = if (zip == null) emptyList() else unpack(zip, staging, videos)
                // the games the backup names without art of theirs (played, favourite, in a collection)
                var next = ids.size
                for ((id, mark) in marks) {
                    val at = ids.indexOf(id).takeIf { it >= 0 } ?: next++
                    val file = File(File(staging, at.toString()).apply { mkdirs() }, GAME)
                    val game = if (file.isFile) JSONObject(file.readText()) else JSONObject().put("id", id)
                    file.writeText(game.put("favourite", mark.favourite).put("hidden", mark.hidden).toString())
                }
            } catch (e: JSONException) {
                staging.deleteRecursively()
                throw IOException("The backup's games can't be read", e)
            } catch (e: Throwable) {
                staging.deleteRecursively()
                throw e
            }
            // all of it is here: from now on it is only moved to its place
            val incoming = staging.listFiles()?.filter { File(it, GAME).isFile }.orEmpty().associateBy(::idOf)
            val stamp = System.nanoTime().toString(36)
            val before = waitingFolders().associateBy(::idOf)
            for ((id, folder) in incoming) {
                before[id]?.let { joinWaiting(it, folder) }
                if (folder.isDirectory) folder.renameTo(File(dir, "$stamp-${folder.name}"))
            }
            File(staging, LOGOS).listFiles()?.forEach { keepLogo(it.name.removeSuffix(".webp"), it) }
            staging.deleteRecursively()
            place(restoring = true)
        }
    }

    /** A game that waited already ([old]) and comes again ([new]): one of them stays, with the art if either has it. */
    private fun joinWaiting(old: File, new: File) {
        val oldGame = readGame(old) ?: return
        val newGame = readGame(new) ?: return
        val keepsOld = !newGame.has("info") && !File(new, CHOSEN).isDirectory
        val (kept, other) = if (keepsOld) oldGame to newGame else newGame to oldGame
        for (mark in listOf("favourite", "hidden")) if (other.optBoolean(mark)) kept.put(mark, true)
        if (!kept.has("name")) kept.putOpt("name", other.opt("name"))
        File(if (keepsOld) old else new, GAME).writeText(kept.toString())
        (if (keepsOld) new else old).deleteRecursively()
    }

    /** [zip]'s files into [into], a folder per game; the games' ids, in order. */
    private fun unpack(zip: ZipInputStream, into: File, videos: Boolean): List<String> {
        var ids = emptyList<String>()
        var ended = false
        while (true) {
            val entry = zip.nextEntry ?: break
            if (entry.isDirectory) continue
            if (entry.name == END) ended = true
            if (entry.name == GAMES) {
                val list = JSONObject(readText(zip)).optJSONArray("games") ?: JSONArray()
                ids = (0 until list.length()).map { index ->
                    val game = list.optJSONObject(index) ?: return@map ""
                    val id = game.optString("id")
                    if (id.isNotEmpty()) File(File(into, index.toString()).apply { mkdirs() }, GAME).writeText(game.toString())
                    id
                }
                continue
            }
            // only the names a backup writes: never a path of the file's own making
            val parts = entry.name.split('/')
            val name = parts.last()
            if (!SavedGameInfo.isFileName(name) || (SavedGameInfo.isVideo(name) && !videos)) continue
            val folder = when {
                parts.size == 2 && parts[0] == LOGOS -> File(into, LOGOS)
                parts.size == 3 && parts[0] in setOf(ART, CHOSEN) && ids.getOrNull(parts[1].toIntOrNull() ?: -1).orEmpty().isNotEmpty() ->
                    File(File(into, parts[1].toInt().toString()), parts[0])
                else -> continue
            }
            folder.mkdirs()
            File(folder, name).outputStream().use { zip.copyTo(it) }
        }
        if (!ended) throw IOException("The backup is cut short")
        return ids
    }

    override suspend fun placeWaiting(): Map<String, String> = withContext(dispatcher) {
        if (counted && count.value == 0) return@withContext emptyMap()
        lock.withLock {
            clearStaging()
            place(restoring = false)
        }
    }

    override suspend fun forgetWaiting() = withContext(dispatcher) {
        lock.withLock {
            dir.deleteRecursively()
            counted = true
            count.value = 0
        }
    }

    private suspend fun place(restoring: Boolean): Map<String, String> {
        val folders = waitingFolders().associateBy(::idOf)
        if (folders.isEmpty()) {
            counted = true
            count.value = 0
            return emptyMap()
        }
        val present = games.present().mapTo(HashSet()) { it.id }
        val taken = if (restoring) emptySet() else readTaken()
        val found = GameLinks.find(folders.keys, present, taken)
        for ((old, new) in found) {
            val folder = folders.getValue(old)
            try {
                place(folder, old, new, restoring)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // one game's broken details never keep the others from theirs
                LumenLog.w(TAG, "A game of the backup wasn't restored", e.message)
            }
            folder.deleteRecursively()
        }
        // an app or a PC game played once and not here: its play time is kept under its own id, nothing else waits
        folders.filterKeys { it !in found && !GameLinks.isRom(it) }.values.forEach { if (!worthWaiting(it)) it.deleteRecursively() }
        val left = waitingFolders().size
        if (left == 0) dir.listFiles()?.filter { !it.name.startsWith(STAGING) }?.forEach { it.deleteRecursively() } else writeTaken(taken + found.values)
        counted = true
        count.value = left
        return found
    }

    private suspend fun place(folder: File, old: String, new: String, restoring: Boolean) {
        val game = JSONObject(File(folder, GAME).readText())
        metadata.restoreGame(new, game.optJSONObject("info"), game.optJSONObject("match"), File(folder, ART), File(folder, CHOSEN), replaceChosen = restoring)
        val name = game.optString("name").trim()
        if (name.isNotEmpty() && (restoring || games.get(new)?.customTitle.isNullOrBlank())) games.setCustomTitle(new, name)
        if (game.optBoolean("favourite")) games.setFavourite(new, true)
        if (game.optBoolean("hidden")) games.setHidden(new, true)
        if (old != new) database.sessionDao().moveSessions(old, new)
    }

    private fun worthWaiting(folder: File): Boolean {
        val game = readGame(folder) ?: return false
        return game.has("info") || game.has("name") || game.optBoolean("favourite") || game.optBoolean("hidden") || File(folder, CHOSEN).isDirectory
    }

    private fun waitingFolders(): List<File> = dir.listFiles()?.filter { !it.name.startsWith(STAGING) && File(it, GAME).isFile }.orEmpty()

    private fun readGame(folder: File): JSONObject? = runCatching { JSONObject(File(folder, GAME).readText()) }.getOrNull()

    private fun idOf(folder: File): String = readGame(folder)?.optString("id").orEmpty()

    /** What a restore that was cut short left. */
    private fun clearStaging() {
        dir.listFiles()?.filter { it.name.startsWith(STAGING) }?.forEach { it.deleteRecursively() }
    }

    private fun readTaken(): Set<String> = runCatching {
        val saved = JSONArray(takenFile.readText())
        (0 until saved.length()).mapTo(HashSet()) { saved.getString(it) }
    }.getOrDefault(emptySet())

    private fun writeTaken(ids: Set<String>) {
        try {
            takenFile.writeText(JSONArray(ids).toString())
        } catch (e: IOException) {
            LumenLog.w(TAG, "Found games not kept", e.message)
        }
    }

    private fun readText(input: InputStream): String {
        val bytes = input.readNBytes(MAX_GAMES_BYTES + 1)
        if (bytes.size > MAX_GAMES_BYTES) throw IOException("The backup's games are too long")
        return String(bytes, Charsets.UTF_8)
    }

    private companion object {
        const val TAG = "LumenBackup"
        const val GAMES = "games.json"
        const val GAME = "game.json"
        const val END = "end"
        const val ART = "art"
        const val CHOSEN = "chosen"
        const val LOGOS = "logos"
        const val STAGING = ".staging-"
        const val MAX_GAMES_BYTES = 64 * 1024 * 1024
    }
}
