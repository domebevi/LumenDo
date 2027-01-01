package dev.odinportal.lumen.core.metadata

import dev.odinportal.lumen.core.db.GameEntity
import java.io.File

/**
 * The player's own game server's art for a ROM (their RomM server, LumenDo): tried before Steam, IGDB and SteamGridDB,
 * which stay the fallback for whatever it doesn't have. Its pictures and video are named by [ServerArt.URL_PREFIX] URLs
 * that only this source fetches, with the server's own login and its plain-HTTP rule for a home server.
 */
interface ServerArtSource {
    /** Which server is set up (its address), null for none: when it changes, the ROMs' art is fetched again. */
    suspend fun key(): String?

    /**
     * When the server last changed a game's art (source and launch extras as [GameEntity]'s), from what it last said,
     * without asking it; null when not known. When this moves, the game's art is fetched again.
     */
    fun version(source: String, extras: Map<String, String>): String?

    /** LumenDo: whether the source couldn't answer for a game when asked, and may now: its art is fetched again. */
    fun owes(source: String, extras: Map<String, String>): Boolean = false

    /** [game]'s art on the server; null when it isn't one of the server's games, or the server can't be reached. */
    suspend fun art(game: GameEntity): ServerArt?

    /** The bytes of [url] when it is one of this source's ([ServerArt.URL_PREFIX]), else null. */
    suspend fun bytes(url: String, maxBytes: Int): ByteArray?

    /** [url]'s video saved to [file]; false when it isn't this source's or can't be saved. */
    suspend fun saveVideo(url: String, file: File, maxBytes: Long): Boolean

    /** LumenDo: [webp], the cover the player chose, as [game]'s cover on the server ([CoverSync]). */
    suspend fun sendCover(game: GameEntity, webp: ByteArray): CoverSend = CoverSend.NotOnServer
}

/** LumenDo: how sending a chosen cover to the server went. */
sealed interface CoverSend {
    /** The server has it: when it says it changed the game ([version]), and where its copy of the cover is. */
    data class Sent(val version: String?, val coverUrl: String?) : CoverSend

    /** Not one of the server's games, or no server: nothing to send. */
    data object NotOnServer : CoverSend

    /** The player turned sending covers off. */
    data object Off : CoverSend

    /** The server won't let this account change games. */
    data object Refused : CoverSend

    /** The server didn't answer: tried again later. */
    data object Failed : CoverSend
}

/** A game's art on the player's server, as [URL_PREFIX] URLs, and IGDB's trailer on YouTube. */
data class ServerArt(
    val coverUrls: List<String> = emptyList(),
    val heroUrls: List<String> = emptyList(),
    val logoUrls: List<String> = emptyList(),
    val screenshotUrls: List<String> = emptyList(),
    val videoUrl: String? = null,
    val youtubeId: String? = null,
    val description: String? = null,
    /** LumenDo: covers and screenshots that only stand in when no other source has one. */
    val spareCoverUrls: List<String> = emptyList(),
    val spareScreenshotUrls: List<String> = emptyList(),
    val developer: String? = null,
    val publisher: String? = null,
    val releaseDate: String? = null,
    val genres: List<String> = emptyList(),
    val communityScore: Int? = null,
) {
    /** LumenDo: [other]'s art behind this one's, its text where this one has none. */
    fun over(other: ServerArt): ServerArt = ServerArt(
        coverUrls = coverUrls + other.coverUrls,
        heroUrls = heroUrls + other.heroUrls,
        logoUrls = logoUrls + other.logoUrls,
        screenshotUrls = screenshotUrls.ifEmpty { other.screenshotUrls },
        videoUrl = videoUrl ?: other.videoUrl,
        youtubeId = youtubeId ?: other.youtubeId,
        description = description ?: other.description,
        spareCoverUrls = spareCoverUrls + other.spareCoverUrls,
        spareScreenshotUrls = spareScreenshotUrls.ifEmpty { other.spareScreenshotUrls },
        developer = developer ?: other.developer,
        publisher = publisher ?: other.publisher,
        releaseDate = releaseDate ?: other.releaseDate,
        genres = genres.ifEmpty { other.genres },
        communityScore = communityScore ?: other.communityScore,
    )

    /**
     * [title]'s trailers from the server, best first: its own video (ScreenScraper's, played from the device once saved),
     * then IGDB's trailer on YouTube. With either, Lumen's own YouTube search isn't needed.
     */
    fun trailers(title: String): List<Trailer> = listOfNotNull(
        videoUrl?.let { Trailer(title = title, posterUri = null, dashUrl = null, hlsUrl = null, mp4Url = it) },
        youtubeId?.let { Trailer(title = title, posterUri = null, dashUrl = null, hlsUrl = null, mp4Url = null, youtubeId = it) },
    )

    companion object {
        const val URL_PREFIX = "lumen-server:"

        fun isServerUrl(url: String?): Boolean = url?.startsWith(URL_PREFIX) == true
    }
}

/** Game id to the server version its art was fetched at, in a small JSON file; read once, written on each change. */
internal class ServerVersions(private val file: File) {
    private val map: MutableMap<String, String> by lazy {
        runCatching {
            val o = org.json.JSONObject(file.readText())
            o.keys().asSequence().associateWith { o.getString(it) }.toMutableMap()
        }.getOrDefault(mutableMapOf())
    }

    @Synchronized
    fun get(gameId: String): String? = map[gameId]

    @Synchronized
    fun put(gameId: String, version: String) {
        if (map[gameId] == version) return
        map[gameId] = version
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(org.json.JSONObject(map as Map<*, *>).toString())
            tmp.renameTo(file)
        }
    }
}
