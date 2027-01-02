package dev.odinportal.lumen.home.shell

import dev.odinportal.lumen.core.backup.BackupArchive
import org.json.JSONException
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.io.InputStream

/**
 * LumenDo (user, 2027-01-01): what a backup can hold, each ticked or not when it is saved and again when it is restored.
 * [keys] are the part's entries in the backup's `backup.json`; the games' art and videos are files beside it.
 */
enum class BackupPart(val label: String, val keys: List<String>) {
    SETTINGS("Settings", listOf("shell", "ui", "downloads", "emulators", "parental", "retroAchievements")),
    ARTWORK("Game info and artwork", emptyList()),
    VIDEOS("Videos", emptyList()),
    PLAY_TIME("Play time", listOf("playHistory")),
    FAVOURITES("Favourites and hidden games", listOf("favourites", "hidden")),
    COLLECTIONS("Collections and platforms", listOf("collections", "platforms")),
}

/** This set with [part] ticked or not. Videos go with the games' info, which says whose they are. */
fun Set<BackupPart>.with(part: BackupPart, on: Boolean): Set<BackupPart> = when {
    on && part == BackupPart.VIDEOS -> this + part + BackupPart.ARTWORK
    on -> this + part
    part == BackupPart.ARTWORK -> this - part - BackupPart.VIDEOS
    else -> this - part
}

object BackupParts {
    private const val MEDIA = "media"
    internal const val MAX_TEXT_BYTES = 16 * 1024 * 1024

    /** [text] (a [SettingsBackup]'s) with only [parts] in it, and a note of whether art and videos come with it. */
    fun only(text: String, parts: Set<BackupPart>): String {
        val root = JSONObject(text)
        BackupPart.entries.filter { it !in parts }.flatMap { it.keys }.forEach { root.remove(it) }
        root.remove(MEDIA)
        if (BackupPart.ARTWORK in parts) root.put(MEDIA, JSONObject().put("videos", BackupPart.VIDEOS in parts))
        return root.toString(2)
    }

    /** What [text] holds. One saved before the parts holds all it has entries for. Throws when it isn't a backup. */
    fun of(text: String): Set<BackupPart> {
        val root = JSONObject(text)
        require(root.has("lumenBackup")) { "This file isn't a LumenDo backup" }
        return BackupPart.entries.filterTo(LinkedHashSet()) { part ->
            when (part) {
                BackupPart.ARTWORK -> root.has(MEDIA)
                BackupPart.VIDEOS -> root.optJSONObject(MEDIA)?.optBoolean("videos") == true
                else -> part.keys.any(root::has)
            }
        }
    }

    /** The games [backup] names in [parts], under their ids in the backup. */
    fun gamesIn(backup: SettingsBackup, parts: Set<BackupPart>): Set<String> = buildSet {
        if (BackupPart.SETTINGS in parts) addAll(backup.emulators.games.keys + backup.emulators.runners.keys)
        if (BackupPart.PLAY_TIME in parts) backup.playHistory.forEach { add(it.gameId) }
        if (BackupPart.FAVOURITES in parts) addAll(backup.favourites + backup.hidden)
        if (BackupPart.COLLECTIONS in parts) (backup.collections + backup.platforms).forEach { addAll(it.gameIds) }
    }

    /** The backup in [file], a zip with its art or the text on its own. Throws [BackupUnreadable] when it isn't one. */
    fun read(file: File): ReadBackup {
        val zipped = file.inputStream().use { it.read() == 'P'.code && it.read() == 'K'.code }
        val archive = try {
            if (zipped) BackupArchive(file) else null
        } catch (e: IOException) {
            throw BackupUnreadable("The file is damaged or incomplete.", e)
        }
        try {
            val text = (if (archive != null) archive.text(BackupArchive.TEXT, MAX_TEXT_BYTES) else file.inputStream().use(::readCapped))
                ?: throw BackupUnreadable(NOT_A_BACKUP)
            return ReadBackup(text, of(text), archive)
        } catch (e: Exception) {
            archive?.close()
            throw when (e) {
                is BackupUnreadable -> e
                is IOException -> BackupUnreadable("The file is damaged or incomplete.", e)
                is JSONException, is IllegalArgumentException -> BackupUnreadable(NOT_A_BACKUP, e)
                else -> e
            }
        }
    }

    /**
     * The picked [source] copied to this device and read: it may come from a cloud or another app, which lets it be read only
     * for a while. Throws [BackupUnreadable].
     */
    fun take(source: BackupSource): PickedBackup {
        val file = File(System.getProperty("java.io.tmpdir").orEmpty(), COPY)
        try {
            val input = try {
                source.open()
            } catch (e: SecurityException) {
                throw BackupUnreadable(CANT_OPEN, e)
            } catch (e: IOException) {
                throw BackupUnreadable(CANT_OPEN, e)
            } ?: throw BackupUnreadable(CANT_OPEN)
            try {
                input.use { from -> file.outputStream().use { from.copyTo(it, 1 shl 16) } }
            } catch (e: IOException) {
                throw BackupUnreadable("It couldn't be copied to this device. Check the free space.", e)
            }
            return read(file).use { PickedBackup(file, it.parts) }
        } catch (e: Throwable) {
            file.delete()
            throw e
        }
    }

    private const val NOT_A_BACKUP = "The file isn't a LumenDo backup."
    private const val CANT_OPEN = "Android can't open the file. Copy it to this device and pick it again."
    private const val COPY = "lumendo-restore.backup"

    /** The text, or null when it is longer than [MAX_TEXT_BYTES]: never more than that is read into memory. */
    internal fun readCapped(input: InputStream): String? {
        val bytes = input.readNBytes(MAX_TEXT_BYTES + 1)
        return if (bytes.size > MAX_TEXT_BYTES) null else String(bytes, Charsets.UTF_8)
    }
}

/** Why a picked file can't be restored, in words for the player. */
class BackupUnreadable(val words: String, cause: Throwable? = null) : IOException(words, cause)

/** A backup's text and what it holds; [archive] is the file with its games' art (null: it has none). */
class ReadBackup(val text: String, val parts: Set<BackupPart>, val archive: BackupArchive?) : Closeable {
    override fun close() {
        archive?.close()
    }
}

/** A backup picked to restore, copied to this device: its parts are ticked on its page before anything changes. */
class PickedBackup(val file: File, val parts: Set<BackupPart>)

/** The same backup with each game under its id on this device ([ids]: the backup's to this one's). */
fun SettingsBackup.withIds(ids: Map<String, String>): SettingsBackup {
    if (ids.all { it.key == it.value }) return this
    fun here(id: String) = ids[id] ?: id
    fun here(map: Map<String, String>) = map.mapKeys { here(it.key) }
    return copy(
        favourites = favourites.mapTo(LinkedHashSet(), ::here),
        hidden = hidden.mapTo(LinkedHashSet(), ::here),
        emulators = emulators.copy(games = here(emulators.games), runners = here(emulators.runners)),
        collections = collections.withIds(ids),
        platforms = platforms.withIds(ids),
        playHistory = playHistory.map { it.copy(gameId = here(it.gameId)) },
    )
}

fun List<GameCollection>.withIds(ids: Map<String, String>): List<GameCollection> =
    map { c -> c.copy(gameIds = c.gameIds.map { ids[it] ?: it }.distinct()) }
