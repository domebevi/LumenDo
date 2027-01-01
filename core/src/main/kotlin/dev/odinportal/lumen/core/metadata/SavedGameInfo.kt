package dev.odinportal.lumen.core.metadata

import dev.odinportal.lumen.core.db.MetadataEntity
import dev.odinportal.lumen.core.db.MetadataMatchEntity
import dev.odinportal.lumen.core.db.MetadataStatus
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * LumenDo: a game's details as a backup keeps them: the row's text and figures, with each picture or video on the device
 * named by its file (`file:cover.webp`), which goes beside it in the backup. Links to the web stay as they are.
 */
internal object SavedGameInfo {
    private const val LOCAL = "file:"
    private val SAFE_NAME = Regex("[A-Za-z0-9_-][A-Za-z0-9_.-]{0,80}")
    private val YOUTUBE_ID = Regex("[A-Za-z0-9_-]{5,20}")

    /** Whether [name] can be a file's in a backup: never a path. */
    fun isFileName(name: String): Boolean = SAFE_NAME.matches(name)

    fun isVideo(name: String): Boolean = name.endsWith(".mp4", ignoreCase = true)

    /** [row] and the files it shows, by their name in the backup; without its videos unless [videos]. */
    fun write(row: MetadataEntity, videos: Boolean): Pair<JSONObject, Map<String, File>> {
        val files = LinkedHashMap<String, File>()
        fun saved(uri: String?): String? {
            val file = MetadataMapping.localFile(uri ?: return null) ?: return uri.takeIf { it.startsWith("https://") }
            if (!isFileName(file.name) || !file.isFile) return null
            if (files.getOrPut(file.name) { file } != file) return null
            return LOCAL + file.name
        }
        fun savedAll(json: String) = JSONArray(MetadataMapping.decodeStrings(json).mapNotNull(::saved))
        val trailers = MetadataMapping.decodeTrailers(row.trailersJson)
        val kept = trailers.filter { videos || MetadataMapping.localFile(it.mp4Url.orEmpty()) == null }
        val info = JSONObject()
            .putOpt("description", row.description)
            .putOpt("developer", row.developer)
            .putOpt("publisher", row.publisher)
            .putOpt("releaseDate", row.releaseDate)
            .put("genres", JSONArray(row.genresJson))
            .putOpt("cover", saved(row.coverUri))
            .putOpt("square", saved(row.squareUri))
            .putOpt("hero", saved(row.heroUri))
            .putOpt("heroBlur", saved(row.heroBlurUri))
            .putOpt("logo", saved(row.logoUri))
            .put("screenshots", savedAll(row.screenshotsJson))
            .put("screenshotsFull", savedAll(row.screenshotsFullJson))
            .put(
                "trailers",
                JSONArray(
                    MetadataMapping.encodeTrailers(
                        kept.map { it.copy(posterUri = saved(it.posterUri), dashUrl = saved(it.dashUrl), hlsUrl = saved(it.hlsUrl), mp4Url = saved(it.mp4Url)) }
                            .filter { it.youtubeId != null || it.dashUrl != null || it.hlsUrl != null || it.mp4Url != null },
                    ),
                ),
            )
            .putOpt("dominantColor", row.dominantColor)
            .putOpt("heroBrightness", row.heroBrightness?.toDouble())
            .putOpt("source", row.source)
            .put("attempts", row.attempts)
            .put("fetchedAt", row.fetchedAtMillis)
            // a video left out: another trailer is looked for on the new device
            .put("trailerCheckedAt", if (kept.size < trailers.size) 0L else row.trailerCheckedAt)
            .putOpt("criticScore", row.criticScore)
            .putOpt("communityScore", row.communityScore)
        return info to files
    }

    /**
     * [info] as [gameId]'s row, its files in [dir]. What isn't there is left out, and a game left without any picture is due
     * to get them again.
     */
    fun read(gameId: String, info: JSONObject, dir: File): MetadataEntity {
        fun local(name: String): String? = name.takeIf(::isFileName)?.let { File(dir, it) }?.takeIf { it.isFile }?.let { android.net.Uri.fromFile(it).toString() }
        fun uri(saved: String?): String? = when {
            saved == null -> null
            saved.startsWith(LOCAL) -> local(saved.removePrefix(LOCAL))
            saved.startsWith("https://") -> saved
            else -> null
        }
        fun uris(key: String): String {
            val saved = info.optJSONArray(key) ?: JSONArray()
            return MetadataMapping.encodeStrings((0 until saved.length()).mapNotNull { uri(saved.optString(it)) })
        }
        fun int(key: String): Int? = if (info.has(key)) info.optInt(key) else null
        val savedTrailers = MetadataMapping.decodeTrailers((info.optJSONArray("trailers") ?: JSONArray()).toString())
        val trailers = savedTrailers
            .map { t ->
                t.copy(
                    posterUri = uri(t.posterUri), dashUrl = uri(t.dashUrl), hlsUrl = uri(t.hlsUrl), mp4Url = uri(t.mp4Url),
                    youtubeId = t.youtubeId?.takeIf(YOUTUBE_ID::matches),
                )
            }
            .filter { it.youtubeId != null || it.dashUrl != null || it.hlsUrl != null || it.mp4Url != null }
        val row = MetadataEntity(
            gameId = gameId,
            description = info.optStringOrNull("description"),
            developer = info.optStringOrNull("developer"),
            publisher = info.optStringOrNull("publisher"),
            releaseDate = info.optStringOrNull("releaseDate"),
            genresJson = MetadataMapping.encodeStrings((info.optJSONArray("genres") ?: JSONArray()).let { g -> (0 until g.length()).map { g.optString(it) } }),
            coverUri = uri(info.optStringOrNull("cover")),
            squareUri = uri(info.optStringOrNull("square")),
            heroUri = uri(info.optStringOrNull("hero")),
            heroBlurUri = uri(info.optStringOrNull("heroBlur")),
            logoUri = uri(info.optStringOrNull("logo")),
            screenshotsJson = uris("screenshots"),
            screenshotsFullJson = uris("screenshotsFull"),
            trailersJson = MetadataMapping.encodeTrailers(trailers),
            dominantColor = int("dominantColor"),
            heroBrightness = info.optDouble("heroBrightness").takeIf { !it.isNaN() }?.toFloat(),
            source = info.optStringOrNull("source"),
            status = MetadataStatus.OK,
            attempts = info.optInt("attempts").coerceAtLeast(0),
            artBytes = dir.listFiles()?.sumOf { it.length() } ?: 0,
            artEvicted = false,
            fetchedAtMillis = info.optLong("fetchedAt"),
            trailerCheckedAt = if (trailers.size < savedTrailers.size) 0 else info.optLong("trailerCheckedAt"),
            criticScore = int("criticScore"),
            communityScore = int("communityScore"),
        )
        return if (row.coverUri == null && row.squareUri == null && row.heroUri == null) MetadataMapping.withoutArt(row) else row
    }

    fun writeMatch(match: MetadataMatchEntity): JSONObject = JSONObject()
        .put("provider", match.provider)
        .putOpt("id", match.providerId)
        .putOpt("title", match.matchedTitle)
        .put("manual", match.manual)
        .putOpt("igdb", match.igdbId)

    fun readMatch(gameId: String, saved: JSONObject, now: Long): MetadataMatchEntity? {
        val provider = saved.optStringOrNull("provider") ?: return null
        return MetadataMatchEntity(
            gameId = gameId,
            provider = provider,
            providerId = saved.optStringOrNull("id"),
            matchedTitle = saved.optStringOrNull("title"),
            manual = saved.optBoolean("manual"),
            updatedAt = now,
            igdbId = if (saved.has("igdb")) saved.optLong("igdb") else null,
        )
    }
}
