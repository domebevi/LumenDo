package dev.odinportal.lumen.home.ui

import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.animation.core.animateFloat
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import dev.odinportal.lumen.home.theme.Lumen
import dev.odinportal.lumen.home.theme.su
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser

/** Selene's mark (the crescent with the ringed full moon above it), 72 units, even-odd. */
private const val SELENE_MARK = "M 9.109,20.577 A 31,31 0 1 0 62.891,20.577 A 27,27 0 1 1 9.109,20.577 Z " +
    "M 46.6,18 A 10.6,10.6 0 1 0 25.4,18 A 10.6,10.6 0 1 0 46.6,18 Z " +
    "M 43.4,18 A 7.4,7.4 0 1 0 28.6,18 A 7.4,7.4 0 1 0 43.4,18 Z " +
    "M 39.2,18 A 3.2,3.2 0 1 0 32.8,18 A 3.2,3.2 0 1 0 39.2,18 Z"

/**
 * Selene's loading mark (`Brand.Mark(size, breathe: true)`, `Ui.Mark`), as Lumen's logo: Selene's crescent flipped, the
 * arch on top and the ringed moon below, in solid [color], with the accent's soft halo round the moon breathing from 0.45
 * to 1 over 2.2 s and back (SineInOut). The one loading animation everywhere; with reduced motion the halo stays lit.
 */
@Composable
fun SeleneLoadingMark(color: Color, modifier: Modifier = Modifier, halo: Color = Lumen.colors.accent) {
    val path = remember {
        PathParser().parsePathString(SELENE_MARK).toPath().apply { fillType = androidx.compose.ui.graphics.PathFillType.EvenOdd }
    }
    val glow: State<Float> = if (Lumen.motion.reduced) {
        remember { mutableFloatStateOf(1f) }
    } else {
        androidx.compose.animation.core.rememberInfiniteTransition(label = "seleneMark").animateFloat(
            LOADING_HALO_LOW,
            1f,
            androidx.compose.animation.core.infiniteRepeatable(
                androidx.compose.animation.core.tween(LOADING_BREATH_MILLIS, easing = dev.odinportal.lumen.home.theme.LumenEasing.SineInOut),
                androidx.compose.animation.core.RepeatMode.Reverse,
            ),
            label = "seleneMarkHalo",
        )
    }
    val haloBrush = remember(halo) {
        // (Selene's stops, centred on the moon: 36, 18 in the mark's 72 units, flipped to 36, 54; radius 32)
        Brush.radialGradient(
            0f to halo.copy(alpha = 0.7f),
            0.3f to halo.copy(alpha = 0.38f),
            0.65f to halo.copy(alpha = 0.12f),
            1f to halo.copy(alpha = 0f),
            center = Offset(36f, 54f),
            radius = 32f,
        )
    }
    Canvas(modifier) {
        val unit = minOf(size.width, size.height) / 72f
        scale(unit, unit, pivot = Offset.Zero) {
            // the halo is only drawn, never recomposed: its breath is read here
            drawCircle(haloBrush, radius = 32f, center = Offset(36f, 54f), alpha = glow.value)
        }
        // (flipped: Lumen's logo is Selene's mark upside down)
        translate(top = 72f * unit) {
            scale(unit, -unit, pivot = Offset.Zero) { drawPath(path, color) }
        }
    }
}

/** Selene's loading card: the breathing mark (96) and one line under it (26), centred in a page. */
@Composable
fun LoadingCard(text: String, modifier: Modifier = Modifier) {
    androidx.compose.foundation.layout.Column(modifier.then(Modifier.testTag(LOADING_CARD_TAG)), horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally) {
        SeleneLoadingMark(Lumen.colors.ink, Modifier.size(96.su))
        LText(text, Lumen.typography.headlineQuiet.copy(fontSize = Lumen.scale.sp(26f)), Modifier.padding(top = 22.su))
    }
}

const val LOADING_CARD_TAG = "loadingCard"

private const val LOADING_HALO_LOW = 0.45f
private const val LOADING_BREATH_MILLIS = 2200
