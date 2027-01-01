package dev.odinportal.lumen.core.emulators

import android.graphics.BitmapFactory
import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.core.library.EmulatorLaunch
import dev.odinportal.lumen.core.library.GameEntry
import dev.odinportal.lumen.core.retro.ConfigText
import dev.odinportal.lumen.core.retro.EmulatorProfile
import kotlin.math.roundToInt

/** An overlay's picture: its size, and how opaque (0 to 255) each pixel is, row by row. */
internal class OverlayPicture(val width: Int, val height: Int, private val alpha: (Int) -> Int) {
    /** Where the game shows through, as left, top, right and bottom; null when it shows nowhere. */
    fun window(): List<Int>? {
        var left = width
        var top = height
        var right = 0
        var bottom = 0
        for (y in 0 until height) for (x in 0 until width) {
            // a grid, scanlines or a shadow over the game are part of its window
            if (alpha(y * width + x) > SOLID) continue
            left = minOf(left, x)
            right = maxOf(right, x + 1)
            top = minOf(top, y)
            bottom = y + 1
        }
        return if (right > left && bottom > top) listOf(left, top, right, bottom) else null
    }

    companion object {
        private const val SOLID = 200

        fun decode(bytes: ByteArray): OverlayPicture? {
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            val pixels = IntArray(bitmap.width * bitmap.height)
            bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
            return OverlayPicture(bitmap.width, bitmap.height) { pixels[it] ushr 24 }.also { bitmap.recycle() }
        }
    }
}

/**
 * LumenDo (user, 2027-01-01): an overlay named as its console (`gba.cfg`, `snes.cfg`) in RetroArch's overlays folder is used
 * for that console's games, with the game's picture set in its window. It goes in RetroArch's own settings for the games'
 * folder (`config/mGBA/gba.cfg`), once: an overlay chosen by hand, for the core, the folder or the game, stays.
 * Names of keys and how the places are counted checked in RetroArch 1.22.2 on 2027-01-01.
 */
class RetroArchOverlays internal constructor(
    private val editor: EmulatorFileEditor,
    /** The screen's width and height, the long side first. */
    private val screen: () -> Pair<Int, Int>,
    private val decode: (ByteArray) -> OverlayPicture?,
) {
    constructor(editor: EmulatorFileEditor, screen: () -> Pair<Int, Int>) : this(editor, screen, OverlayPicture::decode)

    suspend fun beforeLaunch(game: GameEntry) {
        val system = game.launchExtras[Emulation.EXTRA_SYSTEM]?.let(Emulation::system) ?: return
        val choice = game.launchExtras[Emulation.EXTRA_EMULATOR] ?: return
        val emulator = system.emulators.firstOrNull { it.isChoice(choice) } as? EmulatorLaunch.RetroArch ?: return
        val place = game.launchExtras[Emulation.EXTRA_DOCUMENT_ID].orEmpty().substringAfter(':').split('/')
        if (place.size < 2) return
        val folder = place[place.size - 2]
        val app = EmulatorProfile.appFolder(emulator.packageName)
        val cfg = editor.read(listOf("$app/retroarch.cfg"))?.single()?.let(::utf8) ?: return

        val core = Emulation.emulatorName(emulator.id).substringAfter("· ")
        for (config in RetroArchOptions.configFolders(cfg, app)) {
            val own = "$config/$core/$folder.cfg"
            val set = listOf(own, "$config/$core/$core.cfg", "$config/$core/${place.last().substringBeforeLast('.')}.cfg", "$config/$core/$core.opt")
            val texts = editor.read(set) ?: return
            // the core's folder isn't there until it has run once, and can't be made from here
            if (texts.all { it == null }) continue
            if (texts.any { it != null && ConfigText.get(it, null, OVERLAY) != null }) return
            val (path, image) = find(cfg, app, listOf(folder.lowercase(), system.id) + system.folders) ?: return
            val keys = keys(path, decode(image) ?: return) ?: return
            // the first file must be there: RetroArch's settings are
            editor.edit(emulator.packageName, listOf("$app/retroarch.cfg", own)) { now -> mapOf(own to ConfigText.set(now[own].orEmpty(), null, keys, quoted = true)) }
            return
        }
    }

    /** The first overlay of [names] that is there, and its picture. */
    private suspend fun find(cfg: String, app: String, names: List<String>): Pair<String, ByteArray>? {
        val folders = listOfNotNull(RetroArchOptions.folderIn(cfg, "overlay_directory"), "${EmulatorProfile.INTERNAL}/RetroArch/overlays", "$app/overlays").distinct()
        val paths = folders.flatMap { folder -> names.distinct().map { "$folder/$it.cfg" } }
        val found = editor.read(paths)?.zip(paths)?.firstOrNull { it.first != null } ?: return null
        val picture = ConfigText.get(found.first.orEmpty(), null, "overlay0_overlay")?.takeIf { it.isNotBlank() }?.let(::utf8) ?: return null
        val image = editor.read(listOf("${found.second.substringBeforeLast('/')}/$picture"))?.single() ?: return null
        return found.second to image.toByteArray(Charsets.ISO_8859_1)
    }

    private fun keys(path: String, picture: OverlayPicture): Map<String, String>? {
        val (left, top, right, bottom) = picture.window() ?: return null
        val (width, height) = screen()
        // the picture at the screen's height, in the middle; one wider than the screen is drawn over all of it
        val shown = minOf(width.toFloat(), height.toFloat() * picture.width / picture.height)
        val across = shown / picture.width
        val down = height.toFloat() / picture.height
        return mapOf(
            "input_overlay_enable" to "true",
            // the files are written byte by byte
            OVERLAY to String(path.toByteArray(), Charsets.ISO_8859_1),
            "input_overlay_opacity" to "1.000000",
            "input_overlay_hide_in_menu" to "false",
            "input_overlay_behind_menu" to "true",
            "input_overlay_hide_when_gamepad_connected" to "false",
            "input_overlay_auto_scale" to "false",
            // drawn over the whole screen, then made narrower by 1 / (1 - this)
            "input_overlay_aspect_adjust_landscape" to "%.6f".format(java.util.Locale.ROOT, 1f - width / shown),
            // 23 is the custom one
            "aspect_ratio_index" to "23",
            "video_scale_integer" to "false",
            "custom_viewport_width" to ((right - left) * across).roundToInt().toString(),
            "custom_viewport_height" to ((bottom - top) * down).roundToInt().toString(),
            "custom_viewport_x" to ((width - shown) / 2 + left * across).roundToInt().toString(),
            "custom_viewport_y" to (top * down).roundToInt().toString(),
            // counted from the top left corner, not from the middle
            "video_viewport_bias_x" to "0.000000",
            "video_viewport_bias_y" to "0.000000",
        )
    }

    private companion object {
        const val OVERLAY = "input_overlay"
    }
}
