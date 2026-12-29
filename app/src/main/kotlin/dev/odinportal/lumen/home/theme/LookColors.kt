package dev.odinportal.lumen.home.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import dev.odinportal.lumen.core.settings.Accent
import dev.odinportal.lumen.core.settings.BaseTone
import dev.odinportal.lumen.core.settings.Look

/** An accent's colour; [gameColour] (ARGB) is the selected game's, Ice without one. */
fun accentColour(accent: Accent, gameColour: Int? = null): Color {
    accent.argb?.let { return Color(it) }
    return gameColour?.let(::readableAccent) ?: Color(checkNotNull(Accent.ICE.argb))
}

/** A base's colour under [accent]. */
fun baseColour(base: BaseTone, accent: Color): Color = when (base) {
    BaseTone.BLACK -> Color.Black
    BaseTone.DARK -> Color(0xFF141518)
    BaseTone.TINTED -> lerp(Color(0xFF08080A), accent, 0.17f)
}

/** Every colour of the app from a look: the accent, the base, and the panels and controls a step lighter than the base. */
fun lumenColors(look: Look, gameColour: Int? = null): LumenColors {
    val accent = accentColour(look.accent, gameColour)
    val base = baseColour(look.base, accent)
    val light = lerp(Color.White, accent, 0.25f)
    return LumenColors(
        accent = accent,
        accentLight = lerp(Color.White, accent, 0.15f),
        accentInk = accent,
        focus = accent,
        onFocus = Color(0xFF0B0C0F),
        ink = Color.White,
        scrim = base,
        glass = lerp(base, light, 0.08f),
        success = Color(0xFF3DDC84),
        warning = Color(0xFFFF6B6B),
        overlay = base.copy(alpha = 0.8f),
        controlTrack = lerp(base, light, 0.18f),
        controlDark = lerp(base, light, 0.06f),
        base = base,
    )
}

/** Art's main colour at full strength, and light enough that dark text on it reads; null for black. */
internal fun readableAccent(argb: Int): Color? {
    val raw = Color(argb).copy(alpha = 1f)
    val peak = maxOf(raw.red, raw.green, raw.blue)
    if (peak < 0.04f) return null
    var colour = Color(raw.red / peak, raw.green / peak, raw.blue / peak)
    while (colour.luminance() < MIN_LUMINANCE) colour = lerp(colour, Color.White, 0.1f)
    return colour
}

private const val MIN_LUMINANCE = 0.28f
