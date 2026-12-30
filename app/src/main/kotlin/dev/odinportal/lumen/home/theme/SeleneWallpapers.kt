package dev.odinportal.lumen.home.theme

/**
 * The pictures for the home's background, bundled under `assets/third_party/wallpapers` (1920x1080) in the folders of the
 * themes they came with. No picture (null) is LumenDo's own: its looping video.
 */
object SeleneWallpapers {
    const val ASSET_DIR = "third_party/wallpapers"

    /** Android's own wallpaper (a live one too), seen through Lumen: kept as the background in place of a path. */
    const val SYSTEM = "android-system"

    fun isSystem(path: String?): Boolean = path == SYSTEM

    /** The bundled pictures as `<folder>/<file>`. */
    val all: List<String> = listOf(
        "catppuccin-latte/1-color-fade.jpg",
        "catppuccin/1-totoro.jpg",
        "catppuccin/2-waves.jpg",
        "catppuccin/3-blue-eye.jpg",
        "ethereal/1-cosmic.jpg",
        "ethereal/2-meadow.jpg",
        "everforest/1-tree-tops.jpg",
        "flexoki-light/1-orb.jpg",
        "gruvbox/1-the-backwater.jpg",
        "gruvbox/2-flower-basket.jpg",
        "gruvbox/3-village-square.jpg",
        "gruvbox/4-idyllic-procession.jpg",
        "gruvbox/5-leaves.jpg",
        "hackerman/1-synth-scape.jpg",
        "hackerman/2-geometric.jpg",
        "kanagawa/1-kanagawa.jpg",
        "last-horizon/1-eyes-wide.jpg",
        "last-horizon/2-blink.jpg",
        "last-horizon/3-bokeh.jpg",
        "last-horizon/4-new-horizons.jpg",
        "lumon/01-united-in-severance.jpg",
        "lupine/01-cherry-blossom-bokeh.jpg",
        "lupine/02-cherry-blossom-white.jpg",
        "lupine/03-pastel-clouds.jpg",
        "lupine/04-elegant-blue-wave.jpg",
        "lupine/05-abstract-wave.jpg",
        "matte-black/0-ship-at-sea.jpg",
        "matte-black/1-dark-waters.jpg",
        "matte-black/2-dot-hands.jpg",
        "miasma/01-nature-of-fear.jpg",
        "miasma/02-crowned.jpg",
        "nord/0-black-moon.jpg",
        "nord/1-city-view.jpg",
        "nord/2-night-hawks.jpg",
        "osaka-jade/1-glowing-city.jpg",
        "osaka-jade/2-shaded-entrance.jpg",
        "osaka-jade/3-mountain-moon.jpg",
        "retro-82/1-in-the-groove.jpg",
        "retro-82/2-dusk-guardian.jpg",
        "retro-82/3-glassy-lines.jpg",
        "retro-82/4-gateway.jpg",
        "retro-82/5-zen-boat.jpg",
        "retro-82/6-abstract-pyramids.jpg",
        "retro-82/7-the-journey.jpg",
        "retro-82/8-glitter-glass.jpg",
        "ristretto/0-launch.jpg",
        "ristretto/1-color-curves.jpg",
        "ristretto/2-coffee-beans.jpg",
        "ristretto/3-industrial-moon.jpg",
        "rose-pine/1-funky-shapes.jpg",
        "rose-pine/2-dot-map.jpg",
        "solitude/1-on-pole.jpg",
        "solitude/2-wreakage.jpg",
        "solitude/3-climb.jpg",
        "solitude/4-ether.jpg",
        "solitude/5-eyed.jpg",
        "tokyo-night/0-winding-road.jpg",
        "tokyo-night/1-quattro.jpg",
        "tokyo-night/2-swirl-buck.jpg",
        "tokyo-night/3-sunset-lake.jpg",
        "vantablack/0-dot-hands.jpg",
        "vantablack/1-twisted-stairs.jpg",
        "vantablack/2-layers-deep.jpg",
        "vantablack/3-layers-stacked.jpg",
        "white/1-white.jpg",
        "white/2-white.jpg",
        "white/3-white.jpg",
    )

    /** The picture to show for a [chosen] one: itself, or LumenDo's own (null) when it isn't known any more. */
    fun resolve(chosen: String?): String? = chosen?.takeIf { it == SYSTEM || isOwn(it) || it in all }

    /** A picture's name as the player reads it: `gruvbox/1-the-backwater.jpg` is "The backwater". */
    fun name(path: String?): String = when {
        path == null -> "LumenDo"
        path == SYSTEM -> "Android wallpaper"
        isOwn(path) -> "Your picture"
        else -> path.substringAfter('/').substringBeforeLast('.').trimStart { it.isDigit() || it == '-' }.replace('-', ' ')
            .replaceFirstChar(Char::uppercaseChar)
    }

    /** One of the user's own wallpapers ("Your wallpapers"), kept as its document URI. */
    fun isOwn(path: String): Boolean = path.startsWith("content://")

    /** Coil model for a `<theme>/<file>` path, or one of the user's own as it is. */
    fun model(path: String): String = if (isOwn(path)) path else "file:///android_asset/$ASSET_DIR/$path"

    /**
     * Selene's "Shuffle my wallpapers" (`Wallpapers.Shuffled`): when [current] is one of [own] and there are others, one
     * of them at random (never the one showing now); null leaves the background as it is. A bundled
     * picture is never replaced.
     */
    fun shuffled(current: String?, own: List<String>, random: kotlin.random.Random = kotlin.random.Random.Default): String? {
        if (current == null || current !in own) return null
        val others = own.filter { it != current }
        return if (others.isEmpty()) null else others[random.nextInt(others.size)]
    }
}
