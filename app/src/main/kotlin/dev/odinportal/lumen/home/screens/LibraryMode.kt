package dev.odinportal.lumen.home.screens

import dev.odinportal.lumen.home.shell.swipeSteps
import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.home.theme.forLogoFallback
import dev.odinportal.lumen.core.library.GameSource
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.ContentScale
import dev.odinportal.lumen.home.media.TrailerRequest
import dev.odinportal.lumen.home.media.TrailerSlot
import dev.odinportal.lumen.home.media.TrailerState
import dev.odinportal.lumen.home.shell.ScreenFocus
import dev.odinportal.lumen.home.shell.ShellController
import dev.odinportal.lumen.home.theme.Lumen
import dev.odinportal.lumen.home.theme.LumenColors
import dev.odinportal.lumen.home.theme.LumenSpacing
import dev.odinportal.lumen.home.theme.LumenEasing
import dev.odinportal.lumen.home.theme.su
import dev.odinportal.lumen.home.ui.ArtImage
import dev.odinportal.lumen.home.ui.BackgroundStage
import dev.odinportal.lumen.home.ui.shadeStrength
import dev.odinportal.lumen.home.ui.easedScrim
import dev.odinportal.lumen.home.ui.EasedScrim
import dev.odinportal.lumen.home.ui.CoverCard
import dev.odinportal.lumen.home.ui.glideHost
import dev.odinportal.lumen.home.ui.rememberGlideHighlight
import dev.odinportal.lumen.home.ui.GameView
import dev.odinportal.lumen.home.ui.LText
import dev.odinportal.lumen.home.ui.RunningGameActions
import dev.odinportal.lumen.home.ui.Stat
import dev.odinportal.lumen.home.ui.StatRow
import dev.odinportal.lumen.home.ui.label
import kotlin.math.roundToInt

/**
 * Selene's Collection grid rows (`Main.xaml:33-107`: 100 / * / Auto / 104, cover row 400, logo slot 250). At the
 * handheld's 864-su height the covers sit [LIBRARY_ROW_DROP] lower (they read as too high centred in the full row) and
 * the logo slot shrinks to [COMPACT_LOGO_SLOT] so the info block still fits above them.
 */
internal data class LibraryLayout(val rowTop: Float, val logoSlot: Float, val rowFit: Float = 1f)

internal fun libraryLayout(heightSu: Float): LibraryLayout {
    val selene = heightSu >= 1000f
    if (selene) return LibraryLayout(heightSu - LumenSpacing.HINT_BAR_HEIGHT - LIBRARY_ROW_HEIGHT, 250f)
    // a short canvas (a large UI size, a small panel) shrinks the cover row as a whole, so the name and its figures
    // keep their room between the top bar and the row (the device's 864 su leave the row its full size)
    val rowFit = ((heightSu - LumenSpacing.TOP_BAR_HEIGHT - COMPACT_INFO_ROOM - LumenSpacing.HINT_BAR_HEIGHT) / (LIBRARY_ROW_HEIGHT - LIBRARY_ROW_DROP))
        .coerceIn(MIN_ROW_FIT, 1f)
    val rowTop = heightSu - LumenSpacing.HINT_BAR_HEIGHT - (LIBRARY_ROW_HEIGHT - LIBRARY_ROW_DROP) * rowFit
    return LibraryLayout(rowTop, COMPACT_LOGO_SLOT, rowFit)
}

/** The info block at its least: the compact logo slot, the 28 under it, the stat row and the 12 at its foot. */
private const val COMPACT_INFO_ROOM = 232f
private const val MIN_ROW_FIT = 0.7f

/** The covers then end about 13 su above the hint bar, clear of it even when focused. */
private const val LIBRARY_ROW_DROP = 28f
private const val COMPACT_LOGO_SLOT = 136f

private const val LIBRARY_ROW_HEIGHT = 400f
internal const val LIBRARY_TRAILER_TAG = "library:trailer"
private const val LIBRARY_INFO_LEFT = 100f
private const val LIBRARY_INFO_WIDTH = 840f
private const val LIBRARY_LOGO_MAX_WIDTH = 600f
internal const val LIBRARY_NAME_TAG = "library:name"
private const val INFO_HOLD_MILLIS = 120f
private const val INFO_IN_MILLIS = 420f
private const val LIBRARY_LOGO_MAX_HEIGHT = 240f


/** Covers kept this far from the row's edges as focus walks along it (Selene's item-unit scroll). */
private const val LIBRARY_EDGE_MARGIN = 2.5f * LumenSpacing.LIBRARY_COVER_PITCH

/** Covers left of a game the row opens on (clear of [LIBRARY_EDGE_MARGIN], so focusing it doesn't scroll). */
private const val LIBRARY_EDGE_COVERS = 3

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun LibraryContent(
    controller: ShellController,
    games: List<GameView>,
    focus: ScreenFocus,
    selection: Selection,
    rowKey: Any? = null,
    rowStart: Int = 0,
    /** A drag or fling along the row (touch): +1 the next game, -1 the previous one, as Right / Left. */
    onRowStep: (Int) -> Unit = {},
) {
    val scale = Lumen.scale
    val motion = Lumen.motion
    val layout = remember(scale.viewHeightSu) { libraryLayout(scale.viewHeightSu) }
    // the row as a state: the derived states below are made once and always read the current row
    val currentGames = rememberUpdatedState(games)
    val selectedGame = remember {
        derivedStateOf { currentGames.value.let { row -> row.firstOrNull { it.id == selection.value } ?: row.firstOrNull() } }
    }
    val settledGame = rememberSettledState(selectedGame) { it?.id }
    val coverGame = remember {
        derivedStateOf {
            val key = focus.focusedKey
            if (key == null || !key.startsWith("cover:")) null else currentGames.value.firstOrNull { HomeKeys.cover(it.id) == key }
        }
    }

    // Settings > Library
    val uiSettings = controller.deps.uiSettings.collectAsStateWithLifecycle().value
    val library = uiSettings.library
    // the global Play trailers switch gates every layout (user, 2026-12-08), on top of the Shelf's own Trailers toggle
    val trailersOn = uiSettings.playTrailers && library.trailers
    val owner = remember { Any() }
    // (drawn out of sight for Settings > Layout's preview: no trailer)
    val offstage = dev.odinportal.lumen.home.ui.LocalSnapshotRender.current
    // a new row (L2 / R2's filter) closes the playing trailer; with Trailers off none plays
    LaunchedEffect(controller, coverGame, rowKey, trailersOn) {
        if (offstage) return@LaunchedEffect
        controller.trailers.request(owner, null)
        if (!trailersOn) return@LaunchedEffect
        snapshotFlow { coverGame.value }.collect { game ->
            val source = game?.trailer
            controller.trailers.request(owner, if (game != null && source != null) TrailerRequest(TrailerSlot.LIBRARY_BOX, game.id, source) else null)
        }
    }
    DisposableEffect(controller, owner) { onDispose { controller.trailers.clear(owner) } }
    val boxState = remember(controller) {
        derivedStateOf {
            val state = controller.trailers.state as? TrailerState.Playing
            state?.takeIf { it.request.slot == TrailerSlot.LIBRARY_BOX && it.request.gameId == coverGame.value?.id }
        }
    }
    val trailerShowing = boxState.value?.showingFrames == true
    val videoAlpha = animateFloatAsState(
        if (trailerShowing) 1f else 0f,
        motion.fade(if (trailerShowing) motion.libraryTrailerIn else motion.libraryTrailerOut),
        label = "libraryTrailer",
    )

    // the cover whose trailer is on stage: it glides to the row's start while the others slide out (user, 2026-12-11),
    // and is kept through the fade back, so it glides home as the row returns
    val stagedId = remember { mutableStateOf<String?>(null) }
    LaunchedEffect(boxState) { snapshotFlow { boxState.value?.request?.gameId }.collect { if (it != null) stagedId.value = it } }

    Box(Modifier.fillMaxSize()) {
        val backgroundOnly = controller.deps.uiSettings.collectAsStateWithLifecycle().value.homeBackground == dev.odinportal.lumen.core.settings.HomeBackground.BACKGROUND_ONLY
        val artGame = remember(backgroundOnly) { derivedStateOf { if (backgroundOnly) null else settledGame.value } }
        LaunchedEffect(artGame) { if (!offstage) androidx.compose.runtime.snapshotFlow { artGame.value != null }.collect { controller.homeArtShown = it } }
        LibraryBackdrop(artGame, controller, boxState, videoAlpha)

        Box(
            Modifier
                .padding(start = LIBRARY_INFO_LEFT.su, top = LumenSpacing.TOP_BAR_HEIGHT.su)
                .width(LIBRARY_INFO_WIDTH.su)
                .height((layout.rowTop - LumenSpacing.TOP_BAR_HEIGHT).su),
        ) {
            LibraryInfo(
                settledGame,
                layout.logoSlot,
                controller.deps.sourceApps::packageName,
                { controller.isRunning(it.entry) },
                { controller.launch(it.entry) },
                { settledGame.value?.let { controller.closeGame(it.entry) } },
                controller.deps.gameNativeCompat,
                focus,
                Modifier.align(Alignment.BottomStart),
                showGenres = library.genres,
                showStats = library.stats,
                showLogo = library.logos,
            )
        }
        Box(
            Modifier
                .padding(top = LumenSpacing.TOP_BAR_HEIGHT.su)
                .fillMaxWidth()
                .height((layout.rowTop - LumenSpacing.TOP_BAR_HEIGHT).su),
        ) {
            if (library.achievements) LibraryAchievements(controller, settledGame, Modifier.align(Alignment.BottomEnd).padding(end = 64.su, bottom = 28.su))
        }

        Box(
            Modifier
                .fillMaxWidth()
                .padding(top = layout.rowTop.su)
                .height((LIBRARY_ROW_HEIGHT * layout.rowFit).su)
                // touch: a drag steps the focus a cover at a time, so the row glides as for Left / Right
                .testTag(LIBRARY_ROW_TAG)
                .swipeSteps(horizontal = true, stepPx = scale.px(LumenSpacing.LIBRARY_COVER_PITCH * layout.rowFit), onStep = onRowStep),
            contentAlignment = Alignment.CenterStart,
        ) {
            // an empty tab or filter: the home's empty hero takes the whole space instead
            if (games.isNotEmpty()) dev.odinportal.lumen.home.theme.LumenScaled(layout.rowFit) {
                val scale = Lumen.scale
                // the selected game composed in the row (a mode switch, a new row), so focus can land on it
                fun selectedSlot(): Int = maxOf(0, games.indexOf(selectedGame.value) - LIBRARY_EDGE_COVERS)
                val listState = rememberLazyListState(initialFirstVisibleItemIndex = selectedSlot())
                LaunchedEffect(rowStart) { if (rowStart > 0) listState.scrollToItem(selectedSlot()) }
                val glide = remember(motion) { motion.glideSpec() }
                val marginPx = scale.px(LIBRARY_EDGE_MARGIN)
                val bringIntoViewSpec = remember(marginPx, glide) { MarginBringIntoViewSpec(marginPx, glide) }
                // the PS5's focus: one outline gliding from cover to cover, growing with the focused one (drawn over the
                // row, outside the list and its edge fade, so its outline isn't cut)
                val focusGlide = rememberGlideHighlight()
                CompositionLocalProvider(LocalBringIntoViewSpec provides bringIntoViewSpec) {
                    LazyRow(
                        state = listState,
                        userScrollEnabled = false,
                        modifier = Modifier.fillMaxSize().glideHost(focusGlide, fill = false).libraryEdgeFade(listState, hold = { videoAlpha.value }),
                        contentPadding = PaddingValues(
                            start = LumenSpacing.LIBRARY_FIRST_COVER_X.su,
                            end = LumenSpacing.LIBRARY_FIRST_COVER_X.su,
                        ),
                        horizontalArrangement = Arrangement.spacedBy((LumenSpacing.LIBRARY_COVER_PITCH - LumenSpacing.LIBRARY_COVER_WIDTH).su),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        items(games, key = { it.id }) { game ->
                            val slidePx = scale.px(STAGE_SLIDE_SU)
                            CoverCard(
                                modifier = Modifier.graphicsLayer {
                                    val t = videoAlpha.value
                                    if (t == 0f) return@graphicsLayer
                                    val offset = listState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == game.id }?.offset ?: 0
                                    val stage = coverStage(game.id == stagedId.value, offset.toFloat(), slidePx, t)
                                    translationX = stage.translationX
                                    alpha = stage.alpha
                                },
                                game = game,
                                focus = focus,
                                focusKey = HomeKeys.cover(game.id),
                                onActivate = { controller.launch(game.entry) },
                                onFocusChanged = { focused -> if (focused) selection.value = game.id },
                                glide = focusGlide,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** How far the covers beside the staged one slide left as they fade out. */
private const val STAGE_SLIDE_SU = 160f

internal data class CoverStage(val translationX: Float, val alpha: Float)

/**
 * A cover while a trailer is on stage, [t] from 0 (the row) to 1 (the trailer shown): the staged cover glides from its
 * place ([offsetPx] from the row's first slot) to that first slot and stays solid; the others slide [slidePx] left and fade.
 */
internal fun coverStage(staged: Boolean, offsetPx: Float, slidePx: Float, t: Float): CoverStage {
    val k = t.coerceIn(0f, 1f)
    // 0f - x, not -x: at rest the shift is +0, not -0
    return if (staged) CoverStage(0f - offsetPx * k, 1f) else CoverStage(0f - slidePx * k, 1f - k)
}

/**
 * Collection background (`Main.xaml:41-74`). LumenDo: the settled game's art and its trailer share one frame at the top
 * right ([shelfFrame]), under Selene's trailer mask, so neither runs under the logo or the covers; a deep shade at the foot
 * keeps the covers on black and hides the frame's lower edge.
 */
@Composable
private fun LibraryBackdrop(
    settledGame: State<GameView?>,
    controller: ShellController,
    boxState: State<TrailerState.Playing?>,
    videoAlpha: State<Float>,
) {
    val motion = Lumen.motion
    val game = settledGame.value
    // The art steps aside to black while the trailer plays (`LibraryStage.Fade`), in the same frame
    val showing = boxState.value?.showingFrames == true
    val artAlpha by animateFloatAsState(
        if (showing) 0f else 1f,
        motion.fade(if (showing) motion.libraryTrailerIn else motion.libraryArtBack),
        label = "libraryArt",
    )
    Box(Modifier.fillMaxSize()) {
        val mask = dev.odinportal.lumen.home.ui.rememberTrailerMask()
        Box(Modifier.align(Alignment.TopEnd).shelfFrame().trailerMasked(mask)) {
            BackgroundStage(game, motion.artCrossfadeLibrary, artAlpha = { artAlpha })
        }
        val player = controller.trailers.player
        // Selene's LibraryStage.Stop: a move fades the video out over 250 ms (its box stays until then) while the art comes
        // back; the box is never cut to black at once
        val boxShown by remember { derivedStateOf { boxState.value != null || videoAlpha.value > 0f } }
        if (player != null && boxShown) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .shelfFrame()
                    .graphicsLayer { alpha = videoAlpha.value }
                    .trailerMasked(mask)
                    .background(Color.Black)
                    .testTag(LIBRARY_TRAILER_TAG),
            ) {
                player.Surface(Modifier.fillMaxSize())
            }
        }
        val scrim = Lumen.colors.scrim
        val shadeBottom = Lumen.colors.let { colors -> remember(colors) { shelfShadeBottom(colors) } }
        // Selene's Background shade setting takes the shades down with it (`Contrast.Apply`)
        val shadePercent = controller.deps.uiSettings.collectAsStateWithLifecycle().value.spotlight.backgroundShade
        val shade by animateFloatAsState(Lumen.colors.artShadeShare(shadePercent.coerceIn(0, 100) / 100f), motion.fade(motion.shade), label = "libraryShade")
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = shade }.background(shadeBottom))
        // Spotlight's top vignette (user, 2026-12-05): the top bar sits on the same eased shade in both modes, deeper over
        // brighter art, and following the Background shade setting like the others
        val topShade by animateFloatAsState(shadeStrength(game?.heroBrightness), motion.fade(motion.shade), label = "libraryTopShade")
        Box(
            Modifier
                .fillMaxSize()
                .easedScrim(EasedScrim(scrim, topAlpha = 0xCC / 255f, bottomAlpha = 0f, end = 0.28f)) { (topShade - 0.1f).coerceAtLeast(0f) * shade },
        )
    }
}

/** LumenDo: the art and trailer frame's width, as a share of the screen's; 16:9, at the top right. */
internal const val SHELF_FRAME_WIDTH_SHARE = 0.66f

/** LumenDo: the frame's height never takes more than this share of the screen (a tall window), so the covers stay clear. */
internal const val SHELF_FRAME_MAX_HEIGHT_SHARE = 0.7f

/** The art and trailer frame in su ([SHELF_FRAME_WIDTH_SHARE] of the width, 16:9, capped in height). */
internal fun shelfFrameSize(viewWidthSu: Float, viewHeightSu: Float): Pair<Float, Float> {
    val width = viewWidthSu * SHELF_FRAME_WIDTH_SHARE
    val height = minOf(width * 9f / 16f, viewHeightSu * SHELF_FRAME_MAX_HEIGHT_SHARE)
    return width to height
}

@Composable
internal fun Modifier.shelfFrame(): Modifier {
    val scale = Lumen.scale
    val (width, height) = shelfFrameSize(scale.viewWidthSu, scale.viewHeightSu)
    return size(width.su, height.su)
}

/** Selene's TrailerMask.png over the content: solid at the top right, dissolving to the left and toward the foot. */
internal fun Modifier.trailerMasked(mask: androidx.compose.ui.graphics.ImageBitmap?): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        // (no mask yet: nothing rather than a hard-edged frame, for the moment it is read)
        val m = mask ?: return@drawWithContent
        drawContent()
        drawImage(m, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), blendMode = BlendMode.DstIn)
    }

/** LumenDo's foot shade: clear over the upper part, then deepening to black behind the covers, solid at the foot. */
private fun shelfShadeBottom(colors: LumenColors): Brush = Brush.verticalGradient(
    0f to colors.scrimAt(0f),
    SHELF_SHADE_CLEAR_UNTIL to colors.scrimAt(0f),
    0.52f to colors.scrimAt(0x80 / 255f),
    0.62f to colors.scrimAt(0xD8 / 255f),
    0.72f to colors.scrimAt(0xF8 / 255f),
    1f to colors.scrimAt(1f),
)

private const val SHELF_SHADE_CLEAR_UNTIL = 0.38f

/**
 * Collection info block (`Main.xaml:78-188`): on the left (the user's choice over Selene's centring), the logo (or name), the stat row 28 under it and
 * the genres. Each game brings it in again: hidden 120 ms, then in over 300 while it slides from -24.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LibraryInfo(
    game: State<GameView?>,
    logoSlot: Float,
    sourcePackage: (GameSource) -> String?,
    isRunning: (GameView) -> Boolean,
    onResume: (GameView) -> Unit,
    onClose: () -> Unit,
    compat: dev.odinportal.lumen.core.library.GameNativeCompatibility,
    focus: ScreenFocus,
    modifier: Modifier,
    showGenres: Boolean = true,
    showStats: Boolean = true,
    /** Off (Settings > Home Screen > Shelf > Game logos): the name in the logo's place. */
    showLogo: Boolean = true,
) {
    val motion = Lumen.motion
    val scale = Lumen.scale
    val type = Lumen.typography
    // in place (the stats' unchanged words aren't laid out again); the whole block comes in again for each game
    val shown = game.value
    val clock = remember { Animatable(INFO_IN_MILLIS) }
    LaunchedEffect(shown?.id) {
        if (shown == null || motion.reduced) return@LaunchedEffect clock.snapTo(INFO_IN_MILLIS)
        clock.snapTo(0f)
        clock.animateTo(INFO_IN_MILLIS, tween(INFO_IN_MILLIS.toInt(), easing = LinearEasing))
    }
    Box(
        modifier.fillMaxWidth().graphicsLayer {
            val t = ((clock.value - INFO_HOLD_MILLIS) / (INFO_IN_MILLIS - INFO_HOLD_MILLIS)).coerceIn(0f, 1f)
            alpha = t
            translationX = -scale.px(24f) * (1f - LumenEasing.CubicOut.transform(t))
        },
        contentAlignment = Alignment.BottomStart,
    ) {
        if (shown == null) return@Box
        Column(Modifier.fillMaxWidth().padding(bottom = LumenSpacing.S12.su), horizontalAlignment = Alignment.Start) {
            val logo = shown.logoArt?.takeIf { showLogo }
            // the logo up to 600 wide; the name in its place across the block (Selene's 840), two lines even in the compact
            // slot: a second line rises above it rather than the name being cut to one. The slot gives way first when the
            // block is short of room (larger text: Android's font size or Text size), so the figures below stay whole
            Box(Modifier.weight(1f, fill = false).height(logoSlot.su), contentAlignment = Alignment.BottomStart) {
                val title = @Composable {
                    LText(shown.title, type.heroName.forLogoFallback(shown.entry.source), Modifier.testTag(LIBRARY_NAME_TAG).wrapContentHeight(Alignment.Bottom, unbounded = true), maxLines = 2)
                }
                if (logo != null) {
                    dev.odinportal.lumen.home.ui.GameLogo(
                        logo,
                        Modifier.height(minOf(logoSlot, LIBRARY_LOGO_MAX_HEIGHT).su).width(LIBRARY_LOGO_MAX_WIDTH.su),
                        alignment = Alignment.BottomStart,
                        fallback = title,
                    )
                } else {
                    title()
                }
            }
            Spacer(Modifier.height(28.su))
            Column {
                if (showStats) StatRow(libraryStats(shown, sourcePackage(shown.entry.source), rememberGameNativeVerdict(compat, shown.id)), Modifier.testTag(LIBRARY_STATS_TAG))
                // while the game runs, the Now Playing chip and Resume / Close pills take the genre row's place, so they
                // no longer squeeze the logo above (user, 2026-12-08)
                if (isRunning(shown)) {
                    Spacer(Modifier.height(16.su))
                    RunningGameActions(
                        onResume = { onResume(shown) },
                        onClose = onClose,
                        horizontal = true,
                        focus = focus,
                        resumeKey = HomeKeys.RUN_RESUME,
                        closeKey = HomeKeys.RUN_CLOSE,
                    )
                } else {
                    val genres = if (showGenres) shown.meta?.genres.orEmpty() else emptyList()
                    if (genres.isNotEmpty()) {
                        // Selene's genres: quieter, each on its own, wrapping, lined up with the stats
                        FlowRow(Modifier.padding(top = if (showStats) 16.su else 0.su), horizontalArrangement = Arrangement.spacedBy(20.su)) {
                            genres.forEach { LText(it, type.meta) }
                        }
                    }
                }
            }
        }
    }
}

/**
 * PLAYTIME | LAST PLAYED | PLATFORM | RELEASED ("-" with no date), as in Selene's Collection, and GameNative's
 * COMPATIBILITY when its list knows the game.
 */
internal fun libraryStats(game: GameView, sourcePackage: String?, compat: dev.odinportal.lumen.core.library.GameNativeVerdict? = null): List<Stat> = listOfNotNull(
    Stat("Playtime", formatPlaytime(game.entry.totalPlayMillis)),
    Stat("Last played", formatLastPlayed(game.entry.lastPlayedAtMillis)),
    sourceStat("Platform", game.entry.source, sourcePackage, game.entry.launchExtras[Emulation.EXTRA_SYSTEM], game.entry.id),
    Stat("Released", game.meta?.releaseDate?.takeIf { it.isNotBlank() }?.let(::releaseYear) ?: "-"),
    compatibilityStat(compat),
)

/** Selene shows the release year on the home views: `2025-03-14` becomes `2025`; anything else shows as given. */
/**
 * A release date as Lumen writes it, day first with no comma: Steam's "23 Oct, 2013" and IGDB's "Oct 23, 2013" both read
 * "23 Oct 2013" (QA 2026-12-05). Anything else is shown as it came.
 */
internal fun releaseDay(date: String): String {
    val text = date.trim()
    DAY_FIRST.matchEntire(text)?.let { m -> return "${m.groupValues[1]} ${m.groupValues[2]} ${m.groupValues[3]}" }
    MONTH_FIRST.matchEntire(text)?.let { m -> return "${m.groupValues[2]} ${m.groupValues[1]} ${m.groupValues[3]}" }
    return text
}

private val DAY_FIRST = Regex("""(\d{1,2}) (\p{L}{3,9})\.?,? (\d{4})""")
private val MONTH_FIRST = Regex("""(\p{L}{3,9})\.? (\d{1,2}),? (\d{4})""")

internal fun releaseYear(date: String): String {
    val year = Regex("\\b(19|20)\\d{2}\\b").find(date)?.value
    return year ?: date
}

internal const val LIBRARY_ROW_TAG = "library:row"
internal const val LIBRARY_STATS_TAG = "library:stats"
