package dev.odinportal.lumen.home.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.odinportal.lumen.home.media.TrailerRequest
import dev.odinportal.lumen.home.media.TrailerSlot
import dev.odinportal.lumen.home.media.TrailerState
import dev.odinportal.lumen.home.shell.ShellController
import dev.odinportal.lumen.home.theme.Lumen
import dev.odinportal.lumen.home.theme.su
import dev.odinportal.lumen.home.ui.GameView
import dev.odinportal.lumen.home.ui.LocalSnapshotRender
import dev.odinportal.lumen.home.ui.rememberTrailerMask
import kotlin.math.roundToInt

/*
 * LumenDo: the Shelf's stage. The game's art sits in a frame at the top right of the home, and its trailer plays in the
 * same frame on the game's page (Details), with its song, after the trailer delay (user, 2026-12-12).
 */

internal const val SHELF_TRAILER_TAG = "shelf:trailer"

/** LumenDo: the art and trailer frame's width, as a share of the screen's; 16:9, at the top right. */
internal const val SHELF_FRAME_WIDTH_SHARE = 0.66f

/** LumenDo: the frame's height never takes more than this share of the screen (a tall window), so the covers stay clear. */
internal const val SHELF_FRAME_MAX_HEIGHT_SHARE = 0.7f

/** The art and trailer frame in su ([widthShare] of the width, 16:9, capped in height). */
internal fun shelfFrameSize(
    viewWidthSu: Float,
    viewHeightSu: Float,
    widthShare: Float = SHELF_FRAME_WIDTH_SHARE,
    maxHeightShare: Float = SHELF_FRAME_MAX_HEIGHT_SHARE,
): Pair<Float, Float> {
    val width = viewWidthSu * widthShare
    val height = minOf(width * 9f / 16f, viewHeightSu * maxHeightShare)
    return width to height
}

@Composable
internal fun Modifier.shelfFrame(widthShare: Float = SHELF_FRAME_WIDTH_SHARE, maxHeightShare: Float = SHELF_FRAME_MAX_HEIGHT_SHARE): Modifier {
    val scale = Lumen.scale
    val (width, height) = shelfFrameSize(scale.viewWidthSu, scale.viewHeightSu, widthShare, maxHeightShare)
    return size(width.su, height.su)
}

/** Selene's TrailerMask.png over the content: solid at the top right, dissolving to the left and toward the foot. */
internal fun Modifier.trailerMasked(mask: ImageBitmap?): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        // (no mask yet: nothing rather than a hard-edged frame, for the moment it is read)
        val m = mask ?: return@drawWithContent
        drawContent()
        drawImage(m, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()), blendMode = BlendMode.DstIn)
    }

/**
 * LumenDo's softer edge for the game's page (user, 2026-12-12): an ellipse around the frame's top-right corner, solid
 * out to [SOFT_FADE_SOLID] of the way and dissolving after it, so the lower-left corner curves away rather than reading
 * as the corner of a rectangle.
 */
internal fun Modifier.softFrameFade(): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val w = size.width
        val h = size.height
        if (w <= 0f || h <= 0f) return@drawWithContent
        // a circle of radius h around the top-right corner, stretched sideways to w: the ellipse with the frame's radii
        withTransform({ scale(w / h, 1f, pivot = Offset(w, 0f)) }) {
            drawRect(
                Brush.radialGradient(
                    0f to Color.Black,
                    SOFT_FADE_SOLID to Color.Black,
                    // eased: slow to start, slow to end (user, 2026-12-12: the edge read as too sharp)
                    SOFT_FADE_SOLID + (1f - SOFT_FADE_SOLID) * 0.35f to Color.Black.copy(alpha = 0.78f),
                    SOFT_FADE_SOLID + (1f - SOFT_FADE_SOLID) * 0.7f to Color.Black.copy(alpha = 0.3f),
                    1f to Color.Transparent,
                    center = Offset(w, 0f),
                    radius = h,
                ),
                topLeft = Offset(w - h, 0f),
                size = Size(h, h),
                blendMode = BlendMode.DstIn,
            )
        }
    }

/** How far out from the frame's top-right corner the soft edge stays solid, as a share of the way to its edges. */
internal const val SOFT_FADE_SOLID = 0.42f

/** The game's trailer in the frame: what plays and how far it has faded in (0 to 1). */
internal class ShelfTrailer(val playing: State<TrailerState.Playing?>, val alpha: State<Float>)

/**
 * Asks for [game]'s trailer while [active] (the page is on top: the viewer's own trailer takes over above it and hands
 * back when it closes). Off with Settings' Play trailers or the Shelf's Trailers switch.
 */
@Composable
internal fun rememberShelfTrailer(controller: ShellController, game: GameView?, active: Boolean): ShelfTrailer {
    val motion = Lumen.motion
    val owner = remember { Any() }
    val offstage = LocalSnapshotRender.current
    val ui = controller.deps.uiSettings.collectAsStateWithLifecycle().value
    val trailersOn = ui.playTrailers && ui.library.trailers
    val gameId = game?.id
    val source = game?.trailer
    LaunchedEffect(controller, gameId, source, trailersOn, active) {
        if (offstage) return@LaunchedEffect
        val wanted = if (trailersOn && active && gameId != null && source != null) TrailerRequest(TrailerSlot.LIBRARY_BOX, gameId, source) else null
        controller.trailers.request(owner, wanted)
    }
    DisposableEffect(controller, owner) { onDispose { controller.trailers.clear(owner) } }
    val currentId = rememberUpdatedState(gameId)
    val playing = remember(controller) {
        derivedStateOf {
            (controller.trailers.state as? TrailerState.Playing)?.takeIf { it.request.slot == TrailerSlot.LIBRARY_BOX && it.request.gameId == currentId.value }
        }
    }
    val showing = playing.value?.showingFrames == true
    val alpha = animateFloatAsState(
        if (showing) 1f else 0f,
        motion.fade(if (showing) motion.libraryTrailerIn else motion.libraryTrailerOut),
        label = "shelfTrailer",
    )
    return remember(playing, alpha) { ShelfTrailer(playing, alpha) }
}

/** The trailer's frame at the top right, masked like the Shelf's art; it stays while the video fades out (Selene's 250 ms). */
@Composable
internal fun BoxScope.ShelfTrailerFrame(
    controller: ShellController,
    trailer: ShelfTrailer,
    widthShare: Float = SHELF_FRAME_WIDTH_SHARE,
    maxHeightShare: Float = SHELF_FRAME_MAX_HEIGHT_SHARE,
    /** The softer edge ([softFrameFade]) instead of Selene's mask. */
    soft: Boolean = false,
) {
    // the state first: the player is a plain field, made with the first trailer, so reading it alone would never recompose
    val shown by remember(trailer) { derivedStateOf { trailer.playing.value != null || trailer.alpha.value > 0f } }
    if (!shown) return
    val player = controller.trailers.player ?: return
    val mask = rememberTrailerMask()
    Box(
        Modifier
            .align(Alignment.TopEnd)
            .shelfFrame(widthShare, maxHeightShare)
            .graphicsLayer { alpha = trailer.alpha.value }
            .let { if (soft) it.softFrameFade() else it.trailerMasked(mask) }
            .background(Color.Black)
            .testTag(SHELF_TRAILER_TAG),
    ) {
        player.Surface(Modifier.fillMaxSize())
    }
}
