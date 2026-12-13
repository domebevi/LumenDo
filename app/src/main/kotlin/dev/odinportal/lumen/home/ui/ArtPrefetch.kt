package dev.odinportal.lumen.home.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import coil3.SingletonImageLoader
import coil3.request.Disposable
import coil3.request.ImageRequest
import coil3.request.transformations
import coil3.size.Precision
import coil3.size.Scale
import dev.odinportal.lumen.home.shell.HomeMode
import dev.odinportal.lumen.home.theme.Lumen
import dev.odinportal.lumen.home.theme.LumenFocus
import dev.odinportal.lumen.home.theme.LumenScale
import dev.odinportal.lumen.home.theme.LumenSpacing
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.runtime.snapshotFlow

/**
 * A picture to warm: [model] decoded at [width] x [height] px, as the screen that shows it asks for it. A [logo] is asked
 * as [GameLogo] asks for it: [width] wide, its own shape, its empty border trimmed ([height] unused).
 */
internal data class ArtWarm(val model: String, val width: Int, val height: Int, val logo: Boolean = false)

/** Up to [reach] games each side of [selected] (nearest first), never [selected] itself. */
internal fun neighbourIndices(selected: Int, count: Int, reach: Int = ART_PREFETCH_REACH): List<Int> =
    (1..reach).flatMap { d -> listOf(selected + d, selected - d) }.filter { it in 0 until count && it != selected }

/**
 * What [mode] would draw for [games] when focused: the background (BackgroundStage decodes it at the home's size, here the
 * window's) and the row's picture at its own decode size (Spotlight's tile, Shelf's cover). Coil's memory cache key is the
 * model alone (no transformations), and a picture decoded at the same size or larger serves the screen's request.
 */
internal fun artToWarm(games: List<GameView>, mode: HomeMode, scale: LumenScale, windowWidth: Int, windowHeight: Int, logoPx: Int? = null): List<ArtWarm> {
    val face = faceToWarm(mode, scale)
    return games.flatMap { game ->
        listOfNotNull(
            game.heroArt?.takeIf { windowWidth > 0 && windowHeight > 0 }?.let { ArtWarm(it, windowWidth, windowHeight) },
            face(game),
            logoToWarm(game, logoPx),
        )
    }
}

/** LumenDo: the Shelf's logo for [game], at [logoPx] wide (null: logos are off). */
internal fun logoToWarm(game: GameView, logoPx: Int?): ArtWarm? =
    if (logoPx == null || logoPx <= 0) null else game.logoArt?.let { ArtWarm(it, logoPx, 0, logo = true) }

/**
 * LumenDo: what L1 / R1 would show at once from [row] (another source's row): the first game's background and logo, and
 * the covers the row opens with.
 */
internal fun rowArtToWarm(row: List<GameView>, mode: HomeMode, scale: LumenScale, windowWidth: Int, windowHeight: Int, logoPx: Int?): List<ArtWarm> {
    val face = faceToWarm(mode, scale)
    val first = row.firstOrNull() ?: return emptyList()
    return listOfNotNull(
        first.heroArt?.takeIf { windowWidth > 0 && windowHeight > 0 }?.let { ArtWarm(it, windowWidth, windowHeight) },
        logoToWarm(first, logoPx),
    ) + row.take(ROW_PREFETCH_COVERS).mapNotNull(face)
}

/** The picture [mode]'s row draws for a game. */
private fun faceToWarm(mode: HomeMode, scale: LumenScale): (GameView) -> ArtWarm? {
    val face: (GameView) -> ArtWarm? = when (mode) {
        HomeMode.SPOTLIGHT -> { game ->
            val px = decodePx(scale, LumenSpacing.SPOTLIGHT_TILE, LumenFocus.tile.scale)
            game.tileArt?.let { ArtWarm(it, px, px) }
        }
        HomeMode.SHELF -> { game ->
            game.coverArt?.let {
                ArtWarm(
                    it,
                    decodePx(scale, LumenSpacing.LIBRARY_COVER_WIDTH, LumenFocus.cover.scale),
                    decodePx(scale, LumenSpacing.LIBRARY_COVER_HEIGHT, LumenFocus.cover.scale),
                )
            }
        }
    }
    return face
}

/** The request [ArtImage] (or [GameLogo], for a logo) makes for [art], so the warmed picture lands under its key. */
internal fun warmRequest(context: android.content.Context, art: ArtWarm): ImageRequest =
    ImageRequest.Builder(context)
        .data(art.model)
        .apply {
            if (art.logo) {
                size(coil3.size.Size(coil3.size.Dimension(art.width), coil3.size.Dimension.Undefined))
                transformations(listOf(TrimTransparent(art.model)))
                scale(Scale.FIT)
            } else {
                size(art.width, art.height)
                scale(Scale.FILL)
            }
        }
        .precision(Precision.INEXACT)
        .build()

/**
 * Warms the art of the [ART_PREFETCH_REACH] games either side of the selection once it has rested [ART_PREFETCH_SETTLE_MS]
 * (longer than the first held-key repeat, so a held direction never starts any), so a single step shows its background and
 * picture at once. A move cancels what is still loading. The requests match [ArtImage]'s (same size, inexact, crop), so
 * they land in the memory cache under the keys the screens look up.
 */
@Composable
fun ArtPrefetch(
    games: List<GameView>,
    selectedId: String?,
    mode: HomeMode,
    enqueue: ((ImageRequest) -> Disposable)? = null,
    /** The game whose background has come in ([BackdropProgress]): the warming waits for the selection's (a while at most). */
    backdropLoaded: () -> String? = { BackdropProgress.loaded },
    /** LumenDo: the Shelf's logo width (null: no logos), so a step shows the logo with the art. */
    logoPx: Int? = null,
) {
    val context = LocalContext.current
    val scale = Lumen.scale
    val window = LocalWindowInfo.current.containerSize
    val currentGames by rememberUpdatedState(games)
    LaunchedEffect(selectedId, mode, games.size, scale, window, logoPx) {
        delay(ART_PREFETCH_SETTLE_MS)
        // the art on screen first: the decoder takes a few pictures at a time, and four neighbours' backgrounds queued
        // ahead of the selection's held it back (it came in about when the trailer started, user 2026-12-07)
        if (mode == HomeMode.SPOTLIGHT || mode == HomeMode.SHELF) {
            withTimeoutOrNull(ART_PREFETCH_BACKDROP_WAIT_MS) { snapshotFlow { backdropLoaded() }.first { it == selectedId } }
        }
        val list = currentGames
        val selected = list.indexOfFirst { it.id == selectedId }.coerceAtLeast(0)
        val wanted = artToWarm(neighbourIndices(selected, list.size).map(list::get), mode, scale, window.width, window.height, logoPx)
        if (wanted.isEmpty()) return@LaunchedEffect
        val send = enqueue ?: SingletonImageLoader.get(context)::enqueue
        val pending = wanted.distinct().map { art -> send(warmRequest(context, art)) }
        try {
            awaitCancellation()
        } finally {
            pending.forEach(Disposable::dispose)
        }
    }
}

internal const val ART_PREFETCH_REACH = 2

/** The longest the warming waits for the selection's own background. */
internal const val ART_PREFETCH_BACKDROP_WAIT_MS = 1_500L

/** Just over [dev.odinportal.lumen.home.input.InputRouter]'s first repeat (250 ms): a held direction moves on before it. */
internal const val ART_PREFETCH_SETTLE_MS = 260L

/**
 * LumenDo: warms what L1 / R1 would show ([rowArtToWarm] of each of [rows], the sources either side) once the row has
 * rested [ROW_PREFETCH_SETTLE_MS], so a source change finds its covers, background and logo decoded (user 2026-12-13: the
 * change felt slow). [rows] is worked out off the main thread; a new [key] (another source or filter) cancels what is
 * still loading. Steps along the row leave it alone.
 */
@Composable
fun RowPrefetch(
    key: Any?,
    mode: HomeMode,
    rows: () -> List<List<GameView>>,
    logoPx: Int? = null,
    enqueue: ((ImageRequest) -> Disposable)? = null,
    settleMillis: Long = ROW_PREFETCH_SETTLE_MS,
) {
    val context = LocalContext.current
    val scale = Lumen.scale
    val window = LocalWindowInfo.current.containerSize
    val currentRows by rememberUpdatedState(rows)
    LaunchedEffect(key, mode, scale, window, logoPx) {
        delay(settleMillis)
        val read = currentRows
        val wanted = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            read().flatMap { rowArtToWarm(it, mode, scale, window.width, window.height, logoPx) }.distinct()
        }
        if (wanted.isEmpty()) return@LaunchedEffect
        val send = enqueue ?: SingletonImageLoader.get(context)::enqueue
        val pending = wanted.map { art -> send(warmRequest(context, art)) }
        try {
            awaitCancellation()
        } finally {
            pending.forEach(Disposable::dispose)
        }
    }
}

/** Covers warmed per row: about what the Shelf shows across the screen. */
internal const val ROW_PREFETCH_COVERS = 8

/** After the selection's own warming ([ART_PREFETCH_SETTLE_MS] and its background), so it never queues ahead of it. */
internal const val ROW_PREFETCH_SETTLE_MS = 900L
