package dev.odinportal.lumen.core.saves

import dev.odinportal.lumen.core.drive.DriveException
import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.core.library.GameEntry
import dev.odinportal.lumen.core.romm.RomMException
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** A platform's saves folder, by paths inside it. */
interface SavesFolder {
    /** Every file in it, folders walked. */
    suspend fun list(): List<SaveBundle.SaveFile>
    suspend fun read(path: String): ByteArray?

    /** Writes [bytes] at [path], making the folders on the way; false when it can't. */
    suspend fun write(path: String, bytes: ByteArray): Boolean
}

/** A game's bundle where the saves are kept: its [id] there, and a [version] that changes with its contents. */
data class RemoteSave(val id: String, val version: String)

/** Where the saves are kept, the RomM server or Google Drive: one bundle per game. */
interface SaveServer {
    /** Which place this is ([ROMM], [DRIVE]): what is in step with one says nothing of the other. */
    val place: String

    /** What [game] goes by there; null when the place can't hold its saves (a ROM the RomM server doesn't have). */
    suspend fun keyOf(game: GameEntry): String?
    suspend fun latest(key: String): RemoteSave?
    suspend fun send(key: String, bundle: ByteArray): RemoteSave
    suspend fun fetch(save: RemoteSave): ByteArray

    companion object {
        const val ROMM = "romm"
        const val DRIVE = "drive"

        /** Settings > Connections > Sync saves with: Off. */
        const val NOWHERE = "off"

        fun nameOf(place: String): String = if (place == DRIVE) "Google Drive" else "RomM"
    }
}

/**
 * What Send saves or Get saves did: [games] whose saves went or came, and why others didn't. [unmatched]: files that may be
 * any game's; [differ]: games with other saves on the server; [absent]: games the server doesn't have; [tooBig]: games
 * whose saves are over [SaveBundle.MAX_BYTES]; [problem]: what stopped it, for the player.
 */
data class SavesMoved(val games: Int = 0, val unmatched: Int = 0, val differ: Int = 0, val absent: Int = 0, val tooBig: Int = 0, val problem: String? = null)

/** A game's saves are over [SaveBundle.MAX_BYTES]: none of them go, as a part would be no save at all. */
private class SavesTooBig : Exception()

/** What one sync did. */
enum class SaveSyncResult { NOTHING, SENT, FETCHED, KEPT_LOCAL, FAILED, OFF }

/**
 * LumenDo (user, 2026-12-20): each game's saves kept in step with the RomM server or Google Drive ([SaveServer]), for the
 * platforms the player turned it on for. A game's saves are the files of its platform's saves folder that changed while it was played (any emulator:
 * folder memory cards, Dolphin's GCI files, PSP SAVEDATA, RetroArch's `.srm`), learned session after session; they go
 * to the server as one zip when the game ends, and come back before it starts when the server has newer ones. Whatever a
 * fetch would overwrite is zipped into [backups] first; when both sides changed, this device's saves stay and the
 * server's are kept as a backup, as is anything newer there that a send would replace. A saves folder that is gone or
 * empty never empties the server: nothing is sent, and the saves come back before the next game.
 */
class SaveSync(
    private val stateFile: File,
    private val backups: File,
    private val enabled: suspend (String) -> Boolean,
    private val folderFor: suspend (String) -> SavesFolder?,
    private val server: suspend () -> SaveServer?,
    /** What a game's disc says it is; null when Lumen can't read it. */
    private val discOf: suspend (GameEntry) -> DiscId? = { null },
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Mutex()

    /** A game's saves when last in step with a place: their hash here and their version there. */
    data class Step(val hash: String, val version: String)

    /** What is known of a game's saves: its files, and when they were last in step with each place. */
    data class Record(
        val paths: Set<String> = emptySet(),
        val steps: Map<String, Step> = emptyMap(),
        val launchedAt: Long? = null,
    )

    suspend fun record(gameId: String): Record? = lock.withLock { load()[gameId] }

    private fun systemOf(game: GameEntry): String? = game.launchExtras[Emulation.EXTRA_SYSTEM]
        ?.takeIf { game.id.startsWith("rom:") && (it != "switch" || PeanutsSaves.plays(game)) }

    /** Whether [game]'s saves sync: a ROM on a platform it is on for. */
    suspend fun syncs(game: GameEntry): Boolean = systemOf(game)?.let { enabled(it) } == true

    /** [game] was launched at [at]: the files changing from then on are its own. */
    suspend fun launched(game: GameEntry, at: Long) {
        if (!syncs(game)) return
        update(game.id) { it.copy(launchedAt = at) }
    }

    /** [game] ended at [at]: its files that changed go to the server (with those it had before). */
    suspend fun ended(game: GameEntry, at: Long): SaveSyncResult = guarded {
        val system = systemOf(game) ?: return@guarded SaveSyncResult.OFF
        if (!enabled(system)) return@guarded SaveSyncResult.OFF
        val record = lock.withLock { load()[game.id] } ?: return@guarded SaveSyncResult.NOTHING
        val launchedAt = record.launchedAt ?: return@guarded SaveSyncResult.NOTHING
        val folder = folderFor(system) ?: return@guarded withoutFolder(game)
        val files = folder.list()
        val changed = SaveBundle.changedDuring(files, launchedAt, at)
        // one that isn't there now stays known: with the folder gone or moved, the server's saves are still this game's
        // a Switch save is many files that only work together: all of them, also those that didn't change
        val whole = if (system == "switch") SaveMatch.of(system, listOf(game), files, discOf).files[game.id].orEmpty() else emptySet()
        val paths = record.paths + changed + whole
        update(game.id) { it.copy(paths = paths, launchedAt = null) }
        if (paths.isEmpty()) return@guarded SaveSyncResult.NOTHING
        send(game, folder, paths, force = false)
    }

    /** A platform whose saves can't be found doesn't sync; only a game that did before has something to miss. */
    private suspend fun withoutFolder(game: GameEntry) = if (record(game.id)?.paths.isNullOrEmpty()) SaveSyncResult.OFF else SaveSyncResult.FAILED

    /** Before [game] starts: the server's saves when newer, else this device's when they weren't sent yet. */
    suspend fun beforeLaunch(game: GameEntry): SaveSyncResult = guarded {
        val system = systemOf(game) ?: return@guarded SaveSyncResult.OFF
        if (!enabled(system)) return@guarded SaveSyncResult.OFF
        val folder = folderFor(system) ?: return@guarded withoutFolder(game)
        get(game, folder, force = false)
    }

    /**
     * Settings > Platforms > Send saves: every game of [system] with saves here, sent even when the server has them. Files
     * from before the sync count too, where [SaveMatch] is sure whose they are ([games]: every platform's). Other saves the
     * server already has, never in step with these, are left alone: this may be a new device.
     */
    suspend fun sendAll(system: String, games: List<GameEntry>): SavesMoved {
        val folder = folderFor(system) ?: return SavesMoved(problem = NO_FOLDER)
        val remote = server() ?: return SavesMoved(problem = NOT_CONNECTED)
        val known = lock.withLock { load() }
        val files = folder.list()
        val match = SaveMatch.of(system, games.filter { systemOf(it) != null }, files, discOf)
        val knownPaths = known.values.flatMap { it.paths }.toSet()
        var moved = SavesMoved(unmatched = match.left.count { it !in knownPaths })
        for (game in games.filter { systemOf(it) == system }) {
            val record = known[game.id]
            val paths = record?.paths.orEmpty() + match.files[game.id].orEmpty()
            if (paths.isEmpty()) continue
            moved = moving(remote, moved) {
                val key = remote.keyOf(game) ?: return@moving moved.copy(absent = moved.absent + 1)
                if (record?.steps?.get(remote.place) == null) {
                    val theirs = remote.latest(key)?.let { it to SaveBundle.unzip(remote.fetch(it)) }
                    if (theirs != null && theirs.second.isNotEmpty()) {
                        val mine = readAll(folder, paths)
                        val hash = SaveBundle.hash(mine)
                        if (hash != SaveBundle.hash(theirs.second)) return@moving moved.copy(differ = moved.differ + 1)
                        inStep(game, remote, mine.keys, hash, theirs.first)
                        return@moving moved.copy(games = moved.games + 1)
                    }
                }
                if (send(game, folder, paths, force = true) == SaveSyncResult.SENT) moved.copy(games = moved.games + 1) else moved
            }
            if (moved.problem != null) break
        }
        return moved
    }

    /** Settings > Platforms > Get saves: every game of [system] the server has saves for, fetched when they differ. */
    suspend fun getAll(system: String, games: List<GameEntry>): SavesMoved {
        val folder = folderFor(system) ?: return SavesMoved(problem = NO_FOLDER)
        val remote = server() ?: return SavesMoved(problem = NOT_CONNECTED)
        var moved = SavesMoved()
        for (game in games.filter { systemOf(it) == system }) {
            moved = moving(remote, moved) {
                when (get(game, folder, force = true)) {
                    SaveSyncResult.FETCHED -> moved.copy(games = moved.games + 1)
                    SaveSyncResult.FAILED -> moved.copy(problem = "Couldn't write in the saves folder.")
                    else -> moved
                }
            }
            if (moved.problem != null) break
        }
        return moved
    }

    /** [action]'s tally, or [now] with why the server couldn't be used: the next game would fail the same way. */
    private suspend fun moving(remote: SaveServer, now: SavesMoved, action: suspend () -> SavesMoved): SavesMoved = try {
        action()
    } catch (e: CancellationException) {
        throw e
    } catch (_: SavesTooBig) {
        now.copy(tooBig = now.tooBig + 1)
    } catch (e: DriveException) {
        now.copy(problem = e.message)
    } catch (e: RomMException) {
        now.copy(problem = e.message)
    } catch (_: IOException) {
        now.copy(problem = "Can't reach ${SaveServer.nameOf(remote.place)}.")
    } catch (_: Exception) {
        now.copy(problem = "Something went wrong with a game's saves.")
    }

    /**
     * [serverKept]: what the server has was already dealt with; else anything newer there is backed up before it goes, as
     * are saves this device had and doesn't any more (its folder gone, moved, or a file deleted).
     */
    private suspend fun send(game: GameEntry, folder: SavesFolder, paths: Set<String>, force: Boolean, serverKept: Boolean = false): SaveSyncResult {
        val files = readAll(folder, paths)
        if (files.isEmpty()) return SaveSyncResult.NOTHING
        val hash = SaveBundle.hash(files)
        val remote = server() ?: return SaveSyncResult.OFF
        val step = lock.withLock { load()[game.id] }?.steps?.get(remote.place)
        if (!force && step?.hash == hash) return SaveSyncResult.NOTHING
        val key = remote.keyOf(game) ?: return SaveSyncResult.NOTHING
        if (!serverKept) {
            val latest = remote.latest(key)
            if (latest != null && (latest.version != step?.version || files.size < paths.size)) {
                val theirs = SaveBundle.unzip(remote.fetch(latest))
                if (theirs.isNotEmpty() && SaveBundle.hash(theirs) != hash) keepBackup(game.id, "server", theirs)
            }
        }
        val sent = remote.send(key, SaveBundle.zip(files))
        update(game.id) { it.copy(paths = files.keys, steps = it.steps + (remote.place to Step(hash, sent.version))) }
        return SaveSyncResult.SENT
    }

    private suspend fun get(game: GameEntry, folder: SavesFolder, force: Boolean): SaveSyncResult {
        val remote = server() ?: return SaveSyncResult.OFF
        val key = remote.keyOf(game) ?: return SaveSyncResult.NOTHING
        val record = lock.withLock { load()[game.id] } ?: Record()
        val step = record.steps[remote.place]
        val local = readAll(folder, record.paths)
        val localHash = SaveBundle.hash(local)
        val localChanged = local.isNotEmpty() && localHash != step?.hash
        val latest = remote.latest(key)
        if (latest == null) {
            // nothing there: not sent yet, deleted there, or another account or server
            return if (local.isNotEmpty() && !force) send(game, folder, record.paths, force = true, serverKept = true) else SaveSyncResult.NOTHING
        }
        // no saves here at all (a new or emptied folder): the server's come back, even when it has nothing newer
        if (latest.version == step?.version && !force && local.isNotEmpty()) {
            if (!localChanged) return SaveSyncResult.NOTHING
            // the server has nothing newer: what changed here and wasn't sent (offline at the end) goes now. The folder may
            // be another one with older or fewer saves, so what it replaces is kept
            val theirs = SaveBundle.unzip(remote.fetch(latest))
            if (theirs.isNotEmpty() && SaveBundle.hash(theirs) != localHash) keepBackup(game.id, "server", theirs)
            return send(game, folder, record.paths, force = false, serverKept = true)
        }
        val incoming = SaveBundle.unzip(remote.fetch(latest))
        if (incoming.isEmpty()) return SaveSyncResult.NOTHING
        if (localChanged && !force && localHash != SaveBundle.hash(incoming)) {
            // both changed: this device's saves stay (and go up); the server's are kept here
            keepBackup(game.id, "server", incoming)
            return send(game, folder, record.paths, force = true, serverKept = true).let { if (it == SaveSyncResult.SENT) SaveSyncResult.KEPT_LOCAL else it }
        }
        val current = readAll(folder, incoming.keys)
        val paths = record.paths + incoming.keys
        if (current.isNotEmpty() && SaveBundle.hash(current) == SaveBundle.hash(incoming)) {
            inStep(game, remote, paths, SaveBundle.hash(readAll(folder, paths)), latest)
            return SaveSyncResult.NOTHING
        }
        if (current.isNotEmpty()) keepBackup(game.id, "device", current)
        // once begun it is finished, even if the launch stops waiting: half-written saves would pass for the player's own
        return withContext(NonCancellable) {
            for ((path, bytes) in incoming) {
                if (!folder.write(path, bytes)) return@withContext SaveSyncResult.FAILED
            }
            inStep(game, remote, paths, SaveBundle.hash(readAll(folder, paths)), latest)
            SaveSyncResult.FETCHED
        }
    }

    private suspend fun inStep(game: GameEntry, remote: SaveServer, paths: Set<String>, hash: String, save: RemoteSave) =
        update(game.id) { it.copy(paths = it.paths + paths, steps = it.steps + (remote.place to Step(hash, save.version))) }

    private suspend fun readAll(folder: SavesFolder, paths: Set<String>): Map<String, ByteArray> =
        buildMap {
            var total = 0L
            for (path in paths) {
                val bytes = folder.read(path) ?: continue
                total += bytes.size
                if (total > SaveBundle.MAX_BYTES) throw SavesTooBig()
                put(path, bytes)
            }
        }

    /** [files] zipped into `backups/<game>/<when>-<side>.zip`; the newest [KEEP_BACKUPS] of a game stay. */
    private fun keepBackup(gameId: String, side: String, files: Map<String, ByteArray>) {
        val dir = File(backups, gameId.replace(Regex("[^A-Za-z0-9_.-]"), "_"))
        dir.mkdirs()
        File(dir, "${clock()}-$side.zip").writeBytes(SaveBundle.zip(files))
        dir.listFiles().orEmpty().sortedByDescending { it.name }.drop(KEEP_BACKUPS).forEach { it.delete() }
    }

    private suspend fun guarded(action: suspend () -> SaveSyncResult): SaveSyncResult = try {
        action()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        SaveSyncResult.FAILED
    }

    private suspend fun update(gameId: String, change: (Record) -> Record) = lock.withLock {
        val all = load()
        save(all + (gameId to change(all[gameId] ?: Record())))
    }

    private fun load(): Map<String, Record> = try {
        if (!stateFile.isFile) emptyMap() else {
            val o = JSONObject(stateFile.readText())
            o.keys().asSequence().associateWith { id ->
                val r = o.getJSONObject(id)
                val paths = r.optJSONArray("paths") ?: JSONArray()
                Record(
                    paths = (0 until paths.length()).mapNotNull { SaveBundle.safePath(paths.optString(it)) }.toSet(),
                    steps = stepsOf(r),
                    launchedAt = r.optLong("launched", 0L).takeIf { it > 0 },
                )
            }
        }
    } catch (_: JSONException) {
        emptyMap()
    } catch (_: IOException) {
        emptyMap()
    }

    /** Each place's step; a file from before Google Drive has one `hash` and `server`, RomM's. */
    private fun stepsOf(r: JSONObject): Map<String, Step> {
        fun step(o: JSONObject, version: String): Step? {
            val hash = o.optString("hash").takeIf { it.isNotBlank() } ?: return null
            return Step(hash, o.optString(version).takeIf { it.isNotBlank() } ?: return null)
        }
        val steps = r.optJSONObject("steps") ?: return step(r, "server")?.let { mapOf(SaveServer.ROMM to it) }.orEmpty()
        return steps.keys().asSequence().mapNotNull { place -> steps.optJSONObject(place)?.let { step(it, "version") }?.let { place to it } }.toMap()
    }

    private fun save(all: Map<String, Record>) {
        val o = JSONObject()
        for ((id, r) in all) {
            o.put(
                id,
                JSONObject().apply {
                    put("paths", JSONArray(r.paths.sorted()))
                    put(
                        "steps",
                        JSONObject().apply {
                            for ((place, step) in r.steps) put(place, JSONObject().put("hash", step.hash).put("version", step.version))
                        },
                    )
                    r.launchedAt?.let { put("launched", it) }
                },
            )
        }
        stateFile.parentFile?.mkdirs()
        val temp = File(stateFile.parentFile, stateFile.name + ".tmp")
        temp.writeText(o.toString())
        if (!temp.renameTo(stateFile)) {
            stateFile.writeText(o.toString())
            temp.delete()
        }
    }

    companion object {
        const val KEEP_BACKUPS = 10
        private const val NO_FOLDER = "Saves folder not found."
        private const val NOT_CONNECTED = "Not connected."
    }
}
