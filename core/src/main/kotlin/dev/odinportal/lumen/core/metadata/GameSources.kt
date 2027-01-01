package dev.odinportal.lumen.core.metadata

import dev.odinportal.lumen.core.db.GameEntity
import dev.odinportal.lumen.core.library.GameSource
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** The game a provider has for one of the library's, and how it was found. */
internal data class Match(
    val provider: String,
    val providerId: String?,
    val title: String?,
    val byTitle: Boolean,
    val igdbId: Long? = null,
)

/** What a provider knows of a game: its text, and where its pictures are, best first. */
internal data class Collected(
    val source: String,
    val description: String? = null,
    val developer: String? = null,
    val publisher: String? = null,
    val releaseDate: String? = null,
    val genres: List<String> = emptyList(),
    val coverUrls: List<String> = emptyList(),
    val heroUrls: List<String> = emptyList(),
    val logoUrls: List<String> = emptyList(),
    val squareUrls: List<String> = emptyList(),
    val headerUrl: String? = null,
    val screenshotUrls: List<String> = emptyList(),
    val trailers: List<Trailer> = emptyList(),
    val sgdbGameId: Long? = null,
    val criticScore: Int? = null,
    val communityScore: Int? = null,
    /** The Steam app the game is (or IGDB links it to), whose app info can name art the store doesn't. */
    val steamAppId: Int? = null,
) {
    /** The text and trailer streams without a single image URL: what is kept with Game art off. */
    fun withoutImages(): Collected = copy(
        coverUrls = emptyList(),
        heroUrls = emptyList(),
        logoUrls = emptyList(),
        squareUrls = emptyList(),
        headerUrl = null,
        screenshotUrls = emptyList(),
        trailers = trailers.map { it.copy(posterUri = null) },
        sgdbGameId = null,
        steamAppId = null,
    )
}

/** The providers: which game each has for a title, and what it knows of it (Steam, IGDB, SteamGridDB). */
internal class GameSources(
    private val net: MetadataFetch,
    private val igdb: IgdbProvider,
    private val steamAppInfo: SteamAppInfoSource,
) {
    suspend fun collect(match: Match, title: String, sgdb: SgdbAccess?): Collected? = when (match.provider) {
        MetadataProviders.STEAM -> collectSteam(match.providerId!!.toInt(), sgdb, match.byTitle)
        MetadataProviders.IGDB -> collectIgdb(match.providerId!!.toLong(), title, sgdb)
        MetadataProviders.STEAMGRIDDB -> sgdb?.let { collectSgdb(match.providerId!!.toLong(), it) }
        else -> null
    }

    suspend fun searchSteam(title: String): Match? {
        val names = listOf(title, TitleMatcher.plainer(title)).filter { it.isNotBlank() }.distinct()
        for (name in names) {
            val candidates = SteamStore.parseSearch(net.fetchText(SteamStore.searchUrl(name)))
            val id = TitleMatcher.select(name, candidates) ?: continue
            return Match(MetadataProviders.STEAM, id, candidates.first { it.id == id }.name, byTitle = true)
        }
        return null
    }

    /** The exactly named IGDB game (Selene's normalisation), trying the name without tags or marks second. */
    suspend fun searchIgdb(title: String, platforms: Set<String>? = null): Match? {
        for (name in listOf(title, TitleMatcher.plainer(title)).filter { it.isNotBlank() }.distinct()) {
            val id = igdb.findExact(name, platforms) ?: continue
            return Match(MetadataProviders.IGDB, id.toString(), name, byTitle = true, igdbId = id)
        }
        return null
    }

    /**
     * [searchIgdb], then for an Android app the IGDB game that links to its package on Google Play, so a launcher label
     * that differs from IGDB's name still finds the game (and only that game).
     */
    suspend fun searchIgdbFor(game: GameEntity, title: String): Match? {
        searchIgdb(title)?.let { return it }
        if (game.source != GameSource.ANDROID_NATIVE.name || game.packageName.isBlank()) return null
        for (name in listOf(title, TitleMatcher.plainer(title)).filter { it.isNotBlank() }.distinct()) {
            val id = igdb.findByPackage(name, game.packageName) ?: continue
            return Match(MetadataProviders.IGDB, id.toString(), name, byTitle = true, igdbId = id)
        }
        return null
    }

    suspend fun searchSgdb(title: String, sgdb: SgdbAccess): Match? {
        for (name in listOf(title, TitleMatcher.plainer(title)).filter { it.isNotBlank() }.distinct()) {
            val json = net.fetchTextOrNull(SteamGridDb.searchUrl(name, sgdb.apiBase), sgdb.headers) ?: continue
            val id = SteamGridDb.parseSearchExact(json, name) ?: continue
            return Match(MetadataProviders.STEAMGRIDDB, id.toString(), name, byTitle = true)
        }
        return null
    }

    private suspend fun collectSteam(appId: Int, sgdb: SgdbAccess?, byTitle: Boolean): Collected? {
        val details = net.fetchTextOrNull(SteamStore.appDetailsUrl(appId))?.let { SteamStore.parseAppDetails(appId, it) }
        if (byTitle && (details == null || (details.type != null && details.type != "game"))) return null
        val assets = net.fetchTextOrNull(SteamStore.getItemsUrl(appId))?.let(SteamStore::parseAssets)
        val sgdbGameId = sgdb?.let {
            net.optional("SteamGridDB lookup") { net.fetchTextOrNull(SteamGridDb.steamGameUrl(appId, it.apiBase), it.headers)?.let(SteamGridDb::parseGameId) }
        }
        val squares = if (sgdb != null && sgdbGameId != null) sgdbExtras(SteamGridDb.gridsUrl(sgdbGameId, square = true, sgdb.apiBase), sgdb) else emptyList()
        return Collected(
            source = MetadataProviders.STEAM,
            description = details?.description,
            developer = details?.developer,
            publisher = details?.publisher,
            releaseDate = details?.releaseDate,
            genres = details?.genres.orEmpty(),
            coverUrls = SteamStore.assetCandidates(
                appId, assets, listOf("library_capsule_2x", "library_capsule"), listOf("library_600x900_2x.jpg", "library_600x900.jpg"),
            ),
            heroUrls = SteamStore.assetCandidates(
                appId, assets, listOf("library_hero_2x", "library_hero"), listOf("library_hero_2x.jpg", "library_hero.jpg"),
            ),
            logoUrls = SteamStore.assetCandidates(appId, assets, listOf("library_logo_2x", "library_logo"), STEAM_LOGO_FILES),
            squareUrls = squares.map { it.url }.take(MAX_ART_CHOICES),
            headerUrl = details?.headerUrl ?: SteamStore.assetCandidates(appId, assets, listOf("header"), listOf("header.jpg")).first(),
            screenshotUrls = details?.screenshots.orEmpty(),
            trailers = details?.trailers.orEmpty(),
            sgdbGameId = sgdbGameId,
            criticScore = details?.metacritic,
            steamAppId = appId,
        )
    }

    private suspend fun collectSgdb(sgdbGameId: Long, sgdb: SgdbAccess): Collected {
        val grids = sgdbImages(SteamGridDb.gridsUrl(sgdbGameId, square = false, sgdb.apiBase), sgdb)
        val squares = sgdbImages(SteamGridDb.gridsUrl(sgdbGameId, square = true, sgdb.apiBase), sgdb)
        val heroes = SteamGridDb.sharpestHeroesFirst(sgdbImages(SteamGridDb.heroesUrl(sgdbGameId, sgdb.apiBase), sgdb))
        val logos = sgdbImages(SteamGridDb.logosUrl(sgdbGameId, sgdb.apiBase), sgdb).filter { it.mime != "image/jpeg" }
        return Collected(
            source = MetadataProviders.STEAMGRIDDB,
            coverUrls = grids.map { it.url }.take(MAX_CANDIDATES),
            heroUrls = heroes.map { it.url }.take(MAX_CANDIDATES),
            logoUrls = logos.map { it.url }.take(MAX_CANDIDATES),
            squareUrls = squares.map { it.url }.take(MAX_ART_CHOICES),
            sgdbGameId = sgdbGameId,
        )
    }

    private suspend fun collectIgdb(igdbId: Long, title: String, sgdb: SgdbAccess?): Collected? {
        val game = igdb.game(igdbId) ?: return null
        val sgdbGameId = sgdb?.let { net.optional("SteamGridDB search") { searchSgdb(title, it)?.providerId?.toLong() } }
        val squares = if (sgdb != null && sgdbGameId != null) sgdbExtras(SteamGridDb.gridsUrl(sgdbGameId, square = true, sgdb.apiBase), sgdb) else emptyList()
        // the background as a console shows it: the game's key art (IGDB's artworks, then SteamGridDB's heroes, made from
        // the official art), a screenshot only when neither has one (user, 2026-12-07: BotW's was a screenshot)
        val keyArt = game.keyArtUrls.take(MAX_IGDB_HEROES)
        val sgdbHeroes = if (keyArt.isEmpty() && sgdb != null && sgdbGameId != null) {
            SteamGridDb.sharpestHeroesFirst(sgdbExtras(SteamGridDb.heroesUrl(sgdbGameId, sgdb.apiBase), sgdb)).map { it.url }.take(MAX_CANDIDATES)
        } else {
            emptyList()
        }
        val screenshotHeroes = game.heroUrls.filter { it !in game.keyArtUrls }
        // the cover as a console store shows it: the official one, the Steam store's library capsule when IGDB links the
        // game to Steam, then IGDB's; SteamGridDB's community grids only when neither has one, as its most voted are often
        // fan-made console cases and Steam templates (user, 2026-12-07: Forza Horizon 6 got a Nintendo DS case)
        val steamCovers = game.steamAppId?.let { appId ->
            val assets = net.optional("Steam assets") { net.fetchTextOrNull(SteamStore.getItemsUrl(appId))?.let(SteamStore::parseAssets) }
            SteamStore.assetCandidates(appId, assets, listOf("library_capsule_2x", "library_capsule"), listOf("library_600x900_2x.jpg", "library_600x900.jpg"))
        }.orEmpty()
        val englishCovers = if (sgdb != null && sgdbGameId != null) {
            sgdbExtras(SteamGridDb.gridsUrl(sgdbGameId, square = false, sgdb.apiBase), sgdb).filter { it.english }.map { it.url }.take(MAX_CANDIDATES)
        } else {
            emptyList()
        }
        val igdbCover = listOfNotNull(game.coverUrl)
        return Collected(
            source = MetadataProviders.IGDB,
            description = game.summary,
            developer = game.developer,
            publisher = game.publisher,
            releaseDate = game.releaseDate,
            genres = game.genres,
            coverUrls = steamCovers + igdbCover + englishCovers,
            heroUrls = (keyArt + sgdbHeroes + screenshotHeroes).take(MAX_IGDB_HEROES + MAX_CANDIDATES),
            // IGDB's logos, then the unhashed logo of the Steam app IGDB links the game to (an Android port of a Steam game)
            logoUrls = game.logoUrls + game.steamAppId?.let { SteamStore.assetCandidates(it, null, emptyList(), STEAM_LOGO_FILES) }.orEmpty(),
            squareUrls = squares.map { it.url }.take(MAX_ART_CHOICES),
            screenshotUrls = game.screenshotUrls,
            sgdbGameId = sgdbGameId,
            criticScore = game.criticScore,
            communityScore = game.communityScore,
            steamAppId = game.steamAppId,
        )
    }

    suspend fun sgdbImages(url: String, sgdb: SgdbAccess): List<SgdbImage> =
        net.fetchTextOrNull(url, sgdb.headers)?.let(SteamGridDb::parseImages).orEmpty()

    /** [sgdbImages] filling a gap another provider left: SteamGridDB (or the artwork server) failing costs nothing. */
    suspend fun sgdbExtras(url: String, sgdb: SgdbAccess): List<SgdbImage> =
        net.optional("SteamGridDB images") { sgdbImages(url, sgdb) }.orEmpty()

    /**
     * The [pick]ed art Steam's app info lists for [c]'s Steam app, minus the URLs already [tried]; empty when the game
     * has no Steam app or the mirror has nothing (it never fails the ingest).
     */
    suspend fun appInfoUrls(c: Collected, pick: (SteamLibraryArt) -> List<String>, tried: List<String>): List<String> {
        val appId = c.steamAppId ?: return emptyList()
        val art = steamAppInfo.art(appId) ?: return emptyList()
        val seen = tried.map { it.substringBefore('?') }.toSet()
        return SteamAppInfo.urls(appId, pick(art)).filterNot { it in seen }
    }

    fun withServerArt(collected: Collected?, server: ServerArt, title: String, trailers: Boolean): Collected {
        val base = collected ?: Collected(source = MetadataProviders.SERVER)
        return base.copy(
            description = base.description ?: server.description,
            developer = base.developer ?: server.developer,
            publisher = base.publisher ?: server.publisher,
            releaseDate = base.releaseDate ?: server.releaseDate,
            genres = base.genres.ifEmpty { server.genres },
            communityScore = base.communityScore ?: server.communityScore,
            coverUrls = server.coverUrls + base.coverUrls + server.spareCoverUrls,
            heroUrls = server.heroUrls + base.heroUrls,
            logoUrls = server.logoUrls + base.logoUrls,
            screenshotUrls = server.screenshotUrls.ifEmpty { base.screenshotUrls }.ifEmpty { server.spareScreenshotUrls },
            trailers = if (trailers) server.trailers(title) + base.trailers else base.trailers,
        )
    }
}

/** SteamGridDB's pictures of a kind that Next art goes through (and Choose shows), best first. */
internal const val MAX_ART_CHOICES = 50
internal const val MAX_IGDB_HEROES = 4
private val STEAM_LOGO_FILES = listOf("logo_2x.png", "logo.png")
