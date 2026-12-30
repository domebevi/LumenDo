package dev.odinportal.lumen.home.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import dev.odinportal.lumen.home.theme.Lumen
import dev.odinportal.lumen.home.theme.LumenShapes
import dev.odinportal.lumen.home.theme.LumenSpacing
import dev.odinportal.lumen.home.theme.su

/** What an option of a [SettingsItem.Choice] looks like, drawn under its name: every option in sight, no list to open. */
@Immutable
sealed interface ChoiceTile {
    /** A round colour; null is every colour (the one that follows the game). */
    data class Swatch(val colour: Color?) : ChoiceTile

    /** A small screen filled with a picture ([image], a Coil model) or a brush; [low] is a strip, for a plain colour. */
    data class Screen(val image: String? = null, val brush: Brush? = null, val low: Boolean = false) : ChoiceTile
}

/** One picture of a [SettingsItem.Pictures] row; no [image] is Android's own wallpaper. */
@Immutable
data class PictureTile(val path: String?, val name: String, val image: String?)

internal fun choiceTileTag(key: String, index: Int) = "choice_tile:$key:$index"

/** A tap that keeps to its own tile, instead of the row's. */
@Composable
private fun Modifier.onTileTap(onTap: () -> Unit): Modifier {
    val tap by rememberUpdatedState(onTap)
    return pointerInput(Unit) { detectTapGestures { tap() } }
}

/** A choice's tiles in a row, the chosen one ringed; a tap picks one. */
@Composable
internal fun ChoiceTiles(item: SettingsItem.Choice, onPick: (Int) -> Unit) {
    val colors = Lumen.colors
    Row(Modifier.padding(top = LumenSpacing.S12.su), horizontalArrangement = Arrangement.spacedBy(LumenSpacing.S14.su)) {
        item.tiles.orEmpty().forEachIndexed { i, tile ->
            val chosen = i == item.selected
            val ring = if (chosen) colors.ink else Color.Transparent
            val tap = Modifier
                .testTag(choiceTileTag(item.key, i))
                .semantics { contentDescription = item.options.getOrElse(i) { "" } }
                .onTileTap { onPick(i) }
            when (tile) {
                is ChoiceTile.Swatch -> Box(
                    tap.weight(1f, fill = false).widthIn(max = SWATCH_SU.su).aspectRatio(1f)
                        .border(Lumen.strokes.focusRing, ring, CircleShape)
                        .padding(SWATCH_GAP_SU.su)
                        .background(tile.colour?.let { Brush.linearGradient(listOf(it, it)) } ?: EVERY_COLOUR, CircleShape),
                )
                is ChoiceTile.Screen -> Column(tap.weight(1f, fill = false).width(SCREEN_SU.su)) {
                    ScreenTile(ring, ratio = if (tile.low) LOW_RATIO else SCREEN_RATIO) {
                        tile.brush?.let { Box(Modifier.fillMaxSize().background(it)) }
                        tile.image?.let { ArtImage(it, Modifier.fillMaxSize(), decodeWidth = 320, decodeHeight = 180) }
                    }
                    LText(
                        item.options.getOrElse(i) { "" },
                        Lumen.typography.caption,
                        Modifier.padding(top = LumenSpacing.S4.su),
                        color = if (chosen) colors.ink else colors.ink60,
                    )
                }
            }
        }
    }
}

/** A row of the pictures' grid: the one the focus is on is outlined, the one in use has a check. */
@Composable
internal fun PictureTiles(item: SettingsItem.Pictures, focused: Boolean, onPick: (Int) -> Unit) {
    val colors = Lumen.colors
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(LumenSpacing.S14.su)) {
        repeat(PICTURE_COLUMNS) { i ->
            val picture = item.pictures.getOrNull(i)
            if (picture == null) {
                Box(Modifier.weight(1f))
                return@repeat
            }
            Box(
                Modifier.weight(1f)
                    .testTag(choiceTileTag(item.key, i))
                    .semantics { contentDescription = picture.name }
                    .onTileTap { onPick(i) },
            ) {
                ScreenTile(if (focused && i == item.focusedIndex) colors.focus else Color.Transparent, SCREEN_RATIO) {
                    if (picture.image != null) {
                        ArtImage(picture.image, Modifier.fillMaxSize(), decodeWidth = 320, decodeHeight = 180)
                    } else {
                        Box(Modifier.fillMaxSize().background(colors.controlTrack), contentAlignment = Alignment.Center) {
                            LText(picture.name, Lumen.typography.caption, color = colors.ink)
                        }
                    }
                    if (picture.path == item.chosen) {
                        Box(
                            Modifier.align(Alignment.BottomEnd).padding(LumenSpacing.S8.su).size(28.su).background(colors.accent, CircleShape),
                            contentAlignment = Alignment.Center,
                        ) { TickGlyph(colors.onFocus) }
                    }
                }
            }
        }
    }
}

/** A small screen in a [ring], with a faint edge of its own. */
@Composable
private fun ScreenTile(ring: Color, ratio: Float, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    val shape = RoundedCornerShape(LumenShapes.SHARP_SU.su)
    Box(
        Modifier.fillMaxWidth()
            .border(Lumen.strokes.focusRing, ring, shape)
            .padding(SCREEN_GAP_SU.su)
            .aspectRatio(ratio)
            .clip(shape)
            .border(Lumen.strokes.hairline, Lumen.colors.ink25, shape),
        content = content,
    )
}

/** How many pictures a [SettingsItem.Pictures] row holds. */
const val PICTURE_COLUMNS = 4

private const val SWATCH_SU = 50f
private const val SWATCH_GAP_SU = 6f
private const val SCREEN_SU = 220f
private const val SCREEN_GAP_SU = 6f
private const val SCREEN_RATIO = 16f / 9f
private const val LOW_RATIO = 7f / 2f

private val EVERY_COLOUR = Brush.sweepGradient(
    listOf(Color(0xFFF2716B), Color(0xFFF0CF5E), Color(0xFF6FD483), Color(0xFF5B93FF), Color(0xFFFF8FC0), Color(0xFFF2716B)),
)
