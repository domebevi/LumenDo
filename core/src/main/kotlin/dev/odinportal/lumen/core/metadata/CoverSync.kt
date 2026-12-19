package dev.odinportal.lumen.core.metadata

import java.io.File
import java.security.MessageDigest
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeParseException

/**
 * LumenDo (user, 2026-12-19): the cover the player chooses, kept in step with their RomM server both ways. A cover chosen
 * in Lumen waits here ([pendingSince]) until the server has it; [baseline] is the server's cover as last seen in step
 * (a hash of its bytes, as the server keeps it). A server cover unlike the baseline was changed on the server.
 */
data class CoverSyncEntry(val pendingSince: Long? = null, val baseline: String? = null)

/** What to do when the server's cover is read again ([CoverSync.decide]). */
enum class CoverOutcome {
    /** Nothing changed. */
    NOTHING,

    /** The player's cover predates keeping covers in step: the server's is taken as the baseline, both stay. */
    ADOPT,

    /** The cover chosen in Lumen is newer: it stays, and goes to the server. */
    KEEP_LOCAL,

    /** The server's cover is newer: the one chosen in Lumen gives way to it. */
    TAKE_SERVER,
}

object CoverSync {
    /**
     * [entry] (null: never in step) against the server's cover now ([serverHash]), changed on the server at
     * [serverChangedAt] (epoch ms, null when not known). With both sides changed the later wins; an unknown server time
     * leaves the player's choice in place.
     */
    fun decide(entry: CoverSyncEntry?, hasLocalCover: Boolean, serverHash: String, serverChangedAt: Long?): CoverOutcome {
        if (!hasLocalCover) return CoverOutcome.NOTHING
        val pending = entry?.pendingSince
        val baseline = entry?.baseline
        if (baseline == null) return if (pending == null) CoverOutcome.ADOPT else CoverOutcome.KEEP_LOCAL
        if (serverHash == baseline) return if (pending == null) CoverOutcome.NOTHING else CoverOutcome.KEEP_LOCAL
        if (pending == null) return CoverOutcome.TAKE_SERVER
        return if (serverChangedAt != null && serverChangedAt > pending) CoverOutcome.TAKE_SERVER else CoverOutcome.KEEP_LOCAL
    }

    /** RomM's `updated_at` (`2026-12-19T21:55:05.123456+00:00`, or with no offset: UTC) as epoch ms; null when unreadable. */
    fun parseTime(text: String?): Long? {
        val t = text?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return try {
            OffsetDateTime.parse(t).toInstant().toEpochMilli()
        } catch (_: DateTimeParseException) {
            try {
                LocalDateTime.parse(t).toInstant(ZoneOffset.UTC).toEpochMilli()
            } catch (_: DateTimeParseException) {
                null
            }
        }
    }

    fun hash(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).take(16).joinToString("") { "%02x".format(it) }
}

/** The [CoverSyncEntry]s by game id, in a small JSON file written whole on each change. */
class CoverSyncState(private val file: File) {
    private val map: MutableMap<String, CoverSyncEntry> by lazy {
        runCatching {
            val o = org.json.JSONObject(file.readText())
            o.keys().asSequence().associateWith { id ->
                val e = o.getJSONObject(id)
                CoverSyncEntry(
                    pendingSince = if (e.has(PENDING)) e.getLong(PENDING) else null,
                    baseline = e.optString(BASELINE).takeIf { it.isNotBlank() },
                )
            }.toMutableMap()
        }.getOrDefault(mutableMapOf())
    }

    @Synchronized
    fun get(gameId: String): CoverSyncEntry? = map[gameId]

    /** The games whose chosen cover the server doesn't have yet, and since when. */
    @Synchronized
    fun pending(): Map<String, Long> = map.mapNotNull { (id, e) -> e.pendingSince?.let { id to it } }.toMap()

    /** A cover chosen in Lumen at [at]: it waits to be sent. */
    @Synchronized
    fun chosen(gameId: String, at: Long) = store(gameId, (map[gameId] ?: CoverSyncEntry()).copy(pendingSince = at))

    /**
     * The cover chosen at [at] is on the server, which keeps it as [baseline] (null: not read back). A cover chosen again
     * meanwhile still waits.
     */
    @Synchronized
    fun sent(gameId: String, at: Long, baseline: String?) {
        val e = map[gameId] ?: CoverSyncEntry()
        store(gameId, CoverSyncEntry(pendingSince = e.pendingSince?.takeIf { it != at }, baseline = baseline))
    }

    /** The cover chosen at [at] (any when null) won't be sent: it was taken back, or the game isn't on the server. */
    @Synchronized
    fun dropPending(gameId: String, at: Long? = null) {
        val e = map[gameId] ?: return
        if (at != null && e.pendingSince != at) return
        store(gameId, e.copy(pendingSince = null))
    }

    /** The server's cover, now as [baseline], is the one in step; nothing waits. */
    @Synchronized
    fun inStep(gameId: String, baseline: String) = store(gameId, CoverSyncEntry(pendingSince = null, baseline = baseline))

    private fun store(gameId: String, entry: CoverSyncEntry) {
        if (map[gameId] == entry) return
        if (entry.pendingSince == null && entry.baseline == null) map.remove(gameId) else map[gameId] = entry
        // kept in memory if the file can't be written: the next change writes it again
        try {
            val o = org.json.JSONObject()
            for ((id, e) in map) {
                o.put(id, org.json.JSONObject().apply {
                    e.pendingSince?.let { put(PENDING, it) }
                    e.baseline?.let { put(BASELINE, it) }
                })
            }
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(o.toString())
            tmp.renameTo(file)
        } catch (_: java.io.IOException) {
        } catch (_: org.json.JSONException) {
        }
    }

    private companion object {
        const val PENDING = "p"
        const val BASELINE = "b"
    }
}
