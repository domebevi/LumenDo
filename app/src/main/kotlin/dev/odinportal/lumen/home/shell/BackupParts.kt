package dev.odinportal.lumen.home.shell

import org.json.JSONException
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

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
    /** The first entry of a backup with art: [SettingsBackup]'s text, on its own in one without. */
    const val TEXT_ENTRY = "backup.json"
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

    /**
     * [input]'s text: the whole file, or the first entry of one with art, [input] then being read on from there in
     * [ReadBackup.rest]. Null when it isn't a backup.
     */
    fun read(input: InputStream): ReadBackup? {
        val start = BufferedInputStream(input)
        start.mark(2)
        val zipped = start.read() == 'P'.code && start.read() == 'K'.code
        start.reset()
        val zip = if (zipped) ZipInputStream(start) else null
        if (zip != null && zip.nextEntry?.name != TEXT_ENTRY) return null
        val text = readCapped(zip ?: start) ?: return null
        return try {
            ReadBackup(text, of(text), zip)
        } catch (_: JSONException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    /** The text, or null when it is longer than [MAX_TEXT_BYTES]: never more than that is read into memory. */
    internal fun readCapped(input: InputStream): String? {
        val bytes = input.readNBytes(MAX_TEXT_BYTES + 1)
        return if (bytes.size > MAX_TEXT_BYTES) null else String(bytes, Charsets.UTF_8)
    }
}

/** A backup's text and what it holds; [rest] is the file from its games on (null: it has none). */
class ReadBackup(val text: String, val parts: Set<BackupPart>, val rest: ZipInputStream?)

/** A backup picked to restore: its parts are ticked on its page before anything changes. */
class PickedBackup(val source: BackupSource, val parts: Set<BackupPart>)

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
