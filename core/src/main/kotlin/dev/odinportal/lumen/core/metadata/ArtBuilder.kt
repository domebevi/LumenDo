package dev.odinportal.lumen.core.metadata

import android.graphics.Bitmap
import android.net.Uri
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.File

/** A game's art as saved on the device: file URIs, and the bytes they take. */
internal class BuiltArt(
    val cover: String?,
    val square: String?,
    val hero: String?,
    val heroBlur: String?,
    val logo: String?,
    val screenshots: List<String>,
    val screenshotsFull: List<String>,
    val trailers: List<Trailer>,
    val dominantColor: Int?,
    val heroBrightness: Float?,
    val bytes: Long,
    /** Which of SteamGridDB's squares the tile is, when it is one. */
    val squarePick: Int?,
)

/** Downloads a game's pictures from where its providers say and makes the ones Lumen shows: cover, tile, background, logo... */
internal class ArtBuilder(
    private val net: MetadataFetch,
    private val sources: GameSources,
    private val serverArt: ServerArtSource?,
) {
    suspend fun build(
        dir: File,
        collected: Collected?,
        local: LocalArt?,
        sgdb: SgdbAccess?,
        igdbGap: (suspend () -> IgdbGame?)?,
        /** Which of SteamGridDB's squares (Game options > Next square art), counted from the best voted. */
        squarePick: Int = 0,
    ): BuiltArt {
        var bytes = 0L
        fun write(bitmap: Bitmap, name: String, alpha: Boolean = false): String {
            val file = File(dir, name)
            bytes += ArtProcessor.writeWebp(bitmap, file, alpha)
            return Uri.fromFile(file).toString()
        }

        val c = collected
        val sgdbGameId = c?.sgdbGameId?.takeIf { sgdb != null && c.source != MetadataProviders.STEAMGRIDDB }
        var coverSource = c?.let { officialFirst(it, it.coverUrls, SteamLibraryArt::capsule, Derivative.COVER) }
        if (coverSource == null && sgdbGameId != null) {
            val grids = sources.sgdbExtras(SteamGridDb.gridsUrl(sgdbGameId, square = false, sgdb!!.apiBase), sgdb)
            coverSource = net.optional("SteamGridDB cover") { net.downloadFirst(grids.map { it.url }.take(MAX_CANDIDATES), Derivative.COVER) }
        }
        if (coverSource == null) coverSource = local?.takeIf { it.isCover }?.bitmap
        val screenshotUrls = c?.screenshotUrls.orEmpty().take(MAX_SCREENSHOTS)
        var firstScreenshot: Bitmap? = null
        var heroSource = c?.let { officialFirst(it, it.heroUrls, SteamLibraryArt::hero, Derivative.HERO) }
        if (heroSource == null && igdbGap != null) {
            heroSource = igdbGap()?.let { net.downloadFirst(it.heroUrls.take(MAX_IGDB_HEROES), Derivative.HERO) }
        }
        if (heroSource == null && sgdbGameId != null) {
            val heroes = SteamGridDb.sharpestHeroesFirst(sources.sgdbExtras(SteamGridDb.heroesUrl(sgdbGameId, sgdb!!.apiBase), sgdb))
            heroSource = net.optional("SteamGridDB hero") { net.downloadFirst(heroes.map { it.url }.take(MAX_CANDIDATES), Derivative.HERO) }
        }
        if (heroSource == null && screenshotUrls.isNotEmpty()) {
            firstScreenshot = net.optional("Screenshot") { net.downloadFirst(listOf(screenshotUrls.first()), Derivative.SCREENSHOT_FULL) }
            heroSource = firstScreenshot
        }
        // the tile as Selene's (SquareFetch, user 2026-12-07): SteamGridDB's square picture whole, the best voted (a JPEG on a
        // tie: a PNG is often the app's icon), or the one Next square art moved on to; never a cut
        val squareChoice = c?.squareUrls?.takeIf { it.isNotEmpty() }?.let { urls ->
            net.optional("Square art") { net.downloadFrom(urls, squarePick, Derivative.SQUARE) }
        }
        val squareSource = squareChoice?.value
        val logoSource = findLogo(c, igdbGap, sgdb)
        val header = if (coverSource == null || heroSource == null) c?.headerUrl?.let { net.optional("Header") { net.downloadFirst(listOf(it), Derivative.SQUARE) } } else null
        val icon = local?.takeIf { !it.isCover }?.bitmap

        val tintSource = coverSource ?: heroSource ?: squareSource ?: icon ?: header
        val tint = tintSource?.let { ArtMath.dominantColor(ArtProcessor.samplePixels(it, 32, 32)) }

        val coverOut = when {
            coverSource != null -> ArtProcessor.centerCropTo(coverSource, Derivative.COVER.width, Derivative.COVER.height)
            icon != null -> ArtProcessor.composed(icon, Derivative.COVER.width, Derivative.COVER.height, tint, ICON_FRACTION)
            header != null -> ArtProcessor.composed(header, Derivative.COVER.width, Derivative.COVER.height, tint, WIDE_FRACTION)
            squareSource != null -> ArtProcessor.composed(squareSource, Derivative.COVER.width, Derivative.COVER.height, tint, WIDE_FRACTION)
            else -> null
        }
        // a console store's tile: the key art with the game's logo; else the whole cover; a community square only without both
        val keyArt = heroSource?.takeIf { it !== firstScreenshot }
        val squareOut = when {
            // exactly Selene's (GameFacts.SquarePath, else "the cover filling the square", UniformToFill): SteamGridDB's square,
            // else the cover filling the square from its middle
            squareSource != null -> ArtProcessor.centerCropTo(squareSource, Derivative.SQUARE.width, Derivative.SQUARE.height)
            coverSource != null -> ArtProcessor.centerCropTo(coverSource, Derivative.SQUARE.width, Derivative.SQUARE.height)
            keyArt != null && logoSource != null -> ArtProcessor.keyArtTile(keyArt, logoSource, Derivative.SQUARE.width)
            icon != null -> ArtProcessor.centerCropTo(icon, Derivative.SQUARE.width, Derivative.SQUARE.height)
            header != null -> ArtProcessor.composed(header, Derivative.SQUARE.width, Derivative.SQUARE.height, tint, WIDE_FRACTION)
            else -> null
        }
        val heroOut = when {
            heroSource != null -> ArtProcessor.centerCropTo(heroSource, Derivative.HERO.width, Derivative.HERO.height)
            else -> (icon ?: coverSource ?: header ?: squareSource)
                ?.let { ArtProcessor.backdrop(it, Derivative.HERO.width, Derivative.HERO.height, tint) }
        }

        val cover = coverOut?.let { write(it, "cover.webp") }
        val square = squareOut?.let { write(it, "square.webp") }
        val hero = heroOut?.let { write(it, "hero.webp") }
        val heroBlur = heroOut?.let {
            write(ArtProcessor.blurred(it, Derivative.HERO_BLUR.width, Derivative.HERO_BLUR.height, HERO_BLUR_RADIUS), "hero_blur.webp")
        }
        val heroBrightness = heroOut?.let { ArtMath.brightness(ArtProcessor.samplePixels(it, 64, 36)) }
        val logo = logoSource?.let { write(ArtProcessor.fitTo(it, Derivative.LOGO.width, Derivative.LOGO.height), "logo.webp", alpha = true) }
        if (heroSource !== firstScreenshot) heroSource?.recycle()

        val thumbs = mutableListOf<String>()
        val fulls = mutableListOf<String>()
        screenshotUrls.forEachIndexed { index, url ->
            val shot = (if (index == 0) firstScreenshot?.takeUnless { it.isRecycled } else null)
                ?: net.optional("Screenshot") { net.downloadFirst(listOf(url), Derivative.SCREENSHOT_FULL) }
                ?: return@forEachIndexed
            thumbs += write(
                ArtProcessor.centerCropTo(shot, Derivative.SCREENSHOT_THUMB.width, Derivative.SCREENSHOT_THUMB.height),
                "shot_$index.webp",
            )
            if (index < MAX_FULL_SCREENSHOTS) {
                fulls += write(
                    ArtProcessor.centerCropTo(shot, Derivative.SCREENSHOT_FULL.width, Derivative.SCREENSHOT_FULL.height),
                    "shot_${index}_full.webp",
                )
            }
            shot.recycle()
        }

        val trailers = c?.trailers.orEmpty().mapIndexedNotNull { index, trailer ->
            // the server's video, saved with the art so it plays from the device (LumenDo); left out when it can't be
            val saved = if (ServerArt.isServerUrl(trailer.mp4Url)) {
                dir.mkdirs()
                val file = File(dir, "trailer_$index.mp4")
                if (!(serverArt?.saveVideo(trailer.mp4Url!!, file, MAX_SERVER_VIDEO_BYTES) ?: false)) return@mapIndexedNotNull null
                bytes += file.length()
                trailer.copy(mp4Url = Uri.fromFile(file).toString())
            } else {
                trailer
            }
            val poster = trailer.posterUri
                ?.takeIf { index < MAX_TRAILER_POSTERS }
                ?.let { net.optional("Trailer poster") { net.downloadFirst(listOf(it), Derivative.TRAILER_POSTER) } }
                ?.let { write(ArtProcessor.centerCropTo(it, Derivative.TRAILER_POSTER.width, Derivative.TRAILER_POSTER.height), "trailer_$index.webp") }
            saved.copy(posterUri = poster)
        }

        return BuiltArt(
            cover = cover,
            square = square,
            hero = hero,
            heroBlur = heroBlur,
            logo = logo,
            screenshots = thumbs,
            screenshotsFull = fulls,
            trailers = trailers,
            dominantColor = tint,
            heroBrightness = heroBrightness,
            bytes = bytes,
            squarePick = squareChoice?.index,
        )
    }

    /**
     * The first see-through logo: the provider's own, then the one Steam's app info names (hashed folders), then IGDB's
     * for a Steam game ([igdbGap]), then SteamGridDB's with the user's key.
     */
    suspend fun findLogo(c: Collected?, igdbGap: (suspend () -> IgdbGame?)?, sgdb: SgdbAccess?): Bitmap? {
        var logo = c?.let { officialFirst(it, it.logoUrls, SteamLibraryArt::logo, Derivative.LOGO) }
        if (logo == null && igdbGap != null) {
            logo = igdbGap()?.let { net.downloadFirst(it.logoUrls, Derivative.LOGO) }
        }
        val sgdbGameId = c?.sgdbGameId?.takeIf { sgdb != null && c.source != MetadataProviders.STEAMGRIDDB }
        if (logo == null && sgdbGameId != null) {
            val logos = sources.sgdbExtras(SteamGridDb.logosUrl(sgdbGameId, sgdb!!.apiBase), sgdb).filter { it.mime != "image/jpeg" }
            logo = net.optional("SteamGridDB logo") { net.downloadFirst(logos.map { it.url }.take(MAX_CANDIDATES), Derivative.LOGO) }
        }
        return logo
    }

    /**
     * The first of [urls] that downloads, the current official art first: the providers' named files, then the hashed
     * ones Steam's app info names, and only then Steam's unhashed files (an app's first upload, which Steam keeps serving
     * after the art changed: Hades II's still says Early Access) and SteamGridDB's community art.
     */
    private suspend fun officialFirst(c: Collected, urls: List<String>, pick: (SteamLibraryArt) -> List<String>, target: Derivative): Bitmap? {
        val community = urls.filter { SteamGridDb.isCommunityArt(it) }
        val plain = c.steamAppId?.let { appId -> urls.filter { SteamStore.isUnhashedAsset(it, appId) } }.orEmpty()
        val official = urls.filter { it !in community && it !in plain }
        net.downloadFirst(official, target)?.let { return it }
        net.downloadFirst(sources.appInfoUrls(c, pick, official), target)?.let { return it }
        return net.downloadFirst(plain + community, target)
    }
}

private const val MAX_SCREENSHOTS = 8
private const val MAX_FULL_SCREENSHOTS = 8
private const val MAX_TRAILER_POSTERS = 3

// ScreenScraper's normalized videos are a few MB; a bigger one stays on the server (its YouTube trailer plays)
private const val MAX_SERVER_VIDEO_BYTES = 80L * 1024 * 1024
internal const val HERO_BLUR_RADIUS = 6
private const val ICON_FRACTION = 0.55f
private const val WIDE_FRACTION = 0.9f
