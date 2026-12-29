package dev.odinportal.lumen.home.shell

import dev.odinportal.lumen.core.settings.Accent
import dev.odinportal.lumen.core.settings.BaseTone
import dev.odinportal.lumen.core.settings.HomeBackground
import dev.odinportal.lumen.core.settings.Look
import org.json.JSONObject

/** A look in a profile or a backup, over this object's own fields. */
internal fun JSONObject.putLook(look: Look): JSONObject = put("accent", look.accent.name)
    .put("base", look.base.name)
    .put("homeBackground", look.background.name)
    .put("wallpaper", look.picture.orEmpty())

/** The look written by [putLook], or the one nearest to the theme an older file has under [themeKey]; [current] fills the gaps. */
internal fun JSONObject.look(themeKey: String, current: Look): Look {
    val background = HomeBackground.named(optString("homeBackground")) ?: current.background
    val picture = if (has("wallpaper")) optString("wallpaper").ifEmpty { null } else current.picture
    if (!has("accent") && has(themeKey)) return Look.fromTheme(optString(themeKey), optBoolean("oledBlack"), picture, background)
    return Look(
        accent = Accent.entries.firstOrNull { it.name == optString("accent") } ?: current.accent,
        base = BaseTone.entries.firstOrNull { it.name == optString("base") } ?: current.base,
        background = background,
        picture = picture,
    )
}
