package dev.odinportal.lumen.core.saves

import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.core.library.GameEntry
import dev.odinportal.lumen.core.romm.RomMSave
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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

/** The RomM server's side of the saves: one bundle per game ([SaveBundle.FILE_NAME] in the `lumendo` emulator folder). */
interface SaveServer {
    /** The server's ROM for [game]; null when the server doesn't have it or none is connected. */
    suspend fun romId(game: GameEntry): Int?
    suspend fun latest(romId: Int): RomMSave?
    suspend fun send(romId: Int, bundle: ByteArray): RomMSave
    suspend fun fetch(save: RomMSave): ByteArray
}

/** What one sync did. */
enum class SaveSyncResult { NOTHING, SENT, FETCHED, KEPT_LOCAL, FAILED, OFF }

/**
 * LumenDo (user, 2026-12-20): each game's saves kept in step with the RomM server, for the platforms the player turned it
 * on for. A game's saves are the files of its platform's saves folder that changed while it was played (any emulator:
 * folder memory cards, Dolphin's GCI files, PSP SAVEDATA, RetroArch's `.srm`), learned session after session; they go
 * to the server as one zip when the game ends, and come back before it starts when the server has newer ones. Whatever a
 * fetch would overwrite is zipped into [backups] first; when both sides changed, this device's saves stay and the
 * server's are kept as a backup.
 */
class SaveSync(
    private val stateFile: File,
    private val backups: File,
    private val enabled: suspend (String) -> Boolean,
    private val folderFor: suspend (String) -> SavesFolder?,
    private val server: suspend () -> SaveServer?,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val lock = Mutex()

    /** What is known of a game's saves: its files, their hash when last in step with the server, the server's version. */
    data class Record(
        val paths: Set<String> = emptySet(),
        val hash: String? = null,
        val serverVersion: String? = null,
        val launchedAt: Long? = null,
    )

    suspend fun record(gameId: String): Record? = lock.withLock { load()[gameId] }

    private fun systemOf(game: GameEntry): String? = game.launchExtras[Emulation.EXTRA_SYSTEM]?.takeIf { game.id.startsWith("rom:") }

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
        val folder = folderFor(system) ?: return@guarded SaveSyncResult.FAILED
        val files = folder.list()
        val changed = SaveBundle.changedDuring(files, launchedAt, at)
        val present = files.map { it.path }.toSet()
        val paths = (record.paths + changed).filter { it in present }.toSet()
        update(game.id) { it.copy(paths = paths, launchedAt = null) }
        if (paths.isEmpty()) return@guarded SaveSyncResult.NOTHING
        send(game, folder, paths, force = false)
    }

    /** Before [game] starts: the server's saves when newer, else this device's when they weren't sent yet. */
    suspend fun beforeLaunch(game: GameEntry): SaveSyncResult = guarded {
        val system = systemOf(game) ?: return@guarded SaveSyncResult.OFF
        if (!enabled(system)) return@guarded SaveSyncResult.OFF
        val folder = folderFor(system) ?: return@guarded SaveSyncResult.FAILED
        get(game, folder, force = false)
    }

    /** Settings > Platforms > Send saves: every game of [system] with saves here, sent even when the server has them. */
    suspend fun sendAll(system: String, games: List<GameEntry>): Int {
        val folder = folderFor(system) ?: return 0
        val known = lock.withLock { load() }
        return games.filter { systemOf(it) == system }.count { game ->
            val paths = known[game.id]?.paths.orEmpty()
            paths.isNotEmpty() && guarded { send(game, folder, paths, force = true) } == SaveSyncResult.SENT
        }
    }

    /** Settings > Platforms > Get saves: every game of [system] the server has saves for, fetched when they differ. */
    suspend fun getAll(system: String, games: List<GameEntry>): Int {
        val folder = folderFor(system) ?: return 0
        return games.filter { systemOf(it) == system }.count { game -> guarded { get(game, folder, force = true) } == SaveSyncResult.FETCHED }
    }

    private suspend fun send(game: GameEntry, folder: SavesFolder, paths: Set<String>, force: Boolean): SaveSyncResult {
        val files = readAll(folder, paths)
        if (files.isEmpty()) return SaveSyncResult.NOTHING
        val hash = SaveBundle.hash(files)
        val record = lock.withLock { load()[game.id] }
        if (!force && record?.hash == hash && record.serverVersion != null) return SaveSyncResult.NOTHING
        val remote = server() ?: return SaveSyncResult.FAILED
        val romId = remote.romId(game) ?: return SaveSyncResult.NOTHING
        val sent = remote.send(romId, SaveBundle.zip(files))
        update(game.id) { it.copy(paths = it.paths + files.keys, hash = hash, serverVersion = sent.updatedAt) }
        return SaveSyncResult.SENT
    }

    private suspend fun get(game: GameEntry, folder: SavesFolder, force: Boolean): SaveSyncResult {
        val remote = server() ?: return SaveSyncResult.FAILED
        val romId = remote.romId(game) ?: return SaveSyncResult.NOTHING
        val record = lock.withLock { load()[game.id] } ?: Record()
        val local = readAll(folder, record.paths)
        val localChanged = local.isNotEmpty() && SaveBundle.hash(local) != record.hash
        val latest = remote.latest(romId)
        if (latest == null || (latest.updatedAt == record.serverVersion && !force)) {
            // the server has nothing newer: what changed here and wasn't sent (offline at the end) goes now
            return if (localChanged && !force) send(game, folder, record.paths, force = false) else SaveSyncResult.NOTHING
        }
        val bundle = remote.fetch(latest)
        val incoming = SaveBundle.unzip(bundle)
        if (incoming.isEmpty()) return SaveSyncResult.NOTHING
        if (localChanged && !force) {
            // both changed: this device's saves stay (and go up); the server's are kept here
            keepBackup(game.id, "server", incoming)
            return send(game, folder, record.paths, force = true).let { if (it == SaveSyncResult.SENT) SaveSyncResult.KEPT_LOCAL else it }
        }
        val current = readAll(folder, incoming.keys)
        val paths = record.paths + incoming.keys
        if (current.isNotEmpty() && SaveBundle.hash(current) == SaveBundle.hash(incoming)) {
            val hash = SaveBundle.hash(readAll(folder, paths))
            update(game.id) { it.copy(paths = paths, hash = hash, serverVersion = latest.updatedAt) }
            return SaveSyncResult.NOTHING
        }
        if (current.isNotEmpty()) keepBackup(game.id, "device", current)
        for ((path, bytes) in incoming) {
            if (!folder.write(path, bytes)) return SaveSyncResult.FAILED
        }
        val hash = SaveBundle.hash(readAll(folder, paths))
        update(game.id) { it.copy(paths = paths, hash = hash, serverVersion = latest.updatedAt) }
        return SaveSyncResult.FETCHED
    }

    private suspend fun readAll(folder: SavesFolder, paths: Set<String>): Map<String, ByteArray> =
        paths.mapNotNull { path -> folder.read(path)?.let { path to it } }.toMap()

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
                    hash = r.optString("hash").takeIf { it.isNotBlank() },
                    serverVersion = r.optString("server").takeIf { it.isNotBlank() },
                    launchedAt = r.optLong("launched", 0L).takeIf { it > 0 },
                )
            }
        }
    } catch (_: JSONException) {
        emptyMap()
    } catch (_: IOException) {
        emptyMap()
    }

    private fun save(all: Map<String, Record>) {
        val o = JSONObject()
        for ((id, r) in all) {
            o.put(
                id,
                JSONObject().apply {
                    put("paths", JSONArray(r.paths.sorted()))
                    r.hash?.let { put("hash", it) }
                    r.serverVersion?.let { put("server", it) }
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
    }
}
