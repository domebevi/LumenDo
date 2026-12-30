package dev.odinportal.lumen.core.settings

/** The colour of the focus, the switches and the bars; [GAME] (no [argb]) takes it from the selected game's art. */
enum class Accent(val label: String, val argb: Long?) {
    GAME("From the game", null),
    ICE("Ice", 0xFF9CCBFF),
    BLUE("Blue", 0xFF5B93FF),
    TEAL("Teal", 0xFF4FD0C0),
    GREEN("Green", 0xFF6FD483),
    YELLOW("Yellow", 0xFFF0CF5E),
    ORANGE("Orange", 0xFFFF9D57),
    RED("Red", 0xFFFF6F69),
    PINK("Pink", 0xFFFF8FC0),
    WHITE("White", 0xFFFFFFFF),
}

/** What is behind everything: pure black, a dark grey, or a dark shade of the accent. */
enum class BaseTone(val label: String) { BLACK("Black"), DARK("Dark"), TINTED("Tinted") }

/** What the home shows behind the games. The names are stored; a [PICTURE] was once kept as BACKGROUND_ONLY. */
enum class HomeBackground(val label: String) {
    GAME_ART("Game art"),
    COLOUR("Colour"),
    PICTURE("Picture"),
    ;

    companion object {
        fun named(name: String?): HomeBackground? =
            if (name == "BACKGROUND_ONLY") PICTURE else entries.firstOrNull { it.name == name }
    }
}

/** How LumenDo looks (user, 2026-12-29: three choices in place of the 23 themes). Each profile has its own. */
data class Look(
    val accent: Accent = Accent.ICE,
    val base: BaseTone = BaseTone.BLACK,
    val background: HomeBackground = HomeBackground.GAME_ART,
    /**
     * The background picture: a bundled one as `<folder>/<file>`, one of the user's own as its `content://` URI, Android's
     * wallpaper, or null for LumenDo's own.
     */
    val picture: String? = null,
) {
    companion object {
        /** The look nearest to an old theme: its closest accent, a tinted base (black with OLED), and the picture it showed. */
        fun fromTheme(themeId: String, oledBlack: Boolean, picture: String?, background: HomeBackground): Look {
            val theme = THEMES[themeId]
            return Look(
                accent = theme?.accent ?: Accent.ICE,
                base = if (oledBlack || theme == null || theme.accent == Accent.WHITE) BaseTone.BLACK else BaseTone.TINTED,
                background = background,
                picture = picture ?: theme?.let { "$themeId/${it.picture}" },
            )
        }

        private class OldTheme(val accent: Accent, val picture: String)

        /** Every theme but Lumen's own, which is the default look. */
        private val THEMES = mapOf(
            "catppuccin-latte" to OldTheme(Accent.BLUE, "1-color-fade.jpg"),
            "catppuccin" to OldTheme(Accent.ICE, "1-totoro.jpg"),
            "ethereal" to OldTheme(Accent.BLUE, "1-cosmic.jpg"),
            "everforest" to OldTheme(Accent.TEAL, "1-tree-tops.jpg"),
            "flexoki-light" to OldTheme(Accent.BLUE, "1-orb.jpg"),
            "gruvbox" to OldTheme(Accent.TEAL, "1-the-backwater.jpg"),
            "hackerman" to OldTheme(Accent.GREEN, "1-synth-scape.jpg"),
            "kanagawa" to OldTheme(Accent.WHITE, "1-kanagawa.jpg"),
            "last-horizon" to OldTheme(Accent.WHITE, "1-eyes-wide.jpg"),
            "lumon" to OldTheme(Accent.ICE, "01-united-in-severance.jpg"),
            "lupine" to OldTheme(Accent.BLUE, "01-cherry-blossom-bokeh.jpg"),
            "matte-black" to OldTheme(Accent.ORANGE, "0-ship-at-sea.jpg"),
            "miasma" to OldTheme(Accent.GREEN, "01-nature-of-fear.jpg"),
            "nord" to OldTheme(Accent.ICE, "0-black-moon.jpg"),
            "osaka-jade" to OldTheme(Accent.TEAL, "1-glowing-city.jpg"),
            "retro-82" to OldTheme(Accent.ORANGE, "1-in-the-groove.jpg"),
            "ristretto" to OldTheme(Accent.ORANGE, "0-launch.jpg"),
            "rose-pine" to OldTheme(Accent.TEAL, "1-funky-shapes.jpg"),
            "solitude" to OldTheme(Accent.WHITE, "1-on-pole.jpg"),
            "tokyo-night" to OldTheme(Accent.BLUE, "0-winding-road.jpg"),
            "vantablack" to OldTheme(Accent.WHITE, "0-dot-hands.jpg"),
            "white" to OldTheme(Accent.WHITE, "1-white.jpg"),
        )
    }
}
