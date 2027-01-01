package dev.odinportal.lumen.core.emulators

import android.view.KeyEvent
import android.view.MotionEvent
import dev.odinportal.lumen.core.retro.ConfigText

/** LumenDo: a controller as Android shows it to an emulator: its [name] and [number], its buttons and its axes' ranges. */
data class PadDevice(val name: String, val number: Int, val buttons: Set<Int>, val axes: Map<Int, ClosedFloatingPointRange<Float>>)

/**
 * The controllers a game starts with: the built-in one, which is Player 1, every one connected, and the ones Lumen is about
 * to make for Players 2 to 4 (player to controller).
 */
data class Pads(val builtIn: PadDevice, val connected: List<PadDevice>, val players: Map<Int, PadDevice> = emptyMap()) {
    companion object {
        /**
         * The controllers Lumen makes for [players] while a game is open, each like the built-in one: Android gives every new
         * one the lowest number nobody has.
         */
        fun made(players: List<Int>, builtIn: PadDevice, connected: List<PadDevice>): Map<Int, PadDevice> {
            val free = (1..Int.MAX_VALUE).asSequence().filter { number -> connected.none { it.number == number } }.iterator()
            return players.sorted().associateWith { builtIn.copy(name = "$PLAYER_NAME$it", number = free.next()) }
        }

        /** As seat.c names them. */
        const val PLAYER_NAME = "LumenDo Player "
    }
}

/**
 * LumenDo (user, 2027-01-01): DolphinCS' controllers, set so that they work without being mapped by hand. Names of devices,
 * buttons and axes checked in its `ControllerInterface/Android/Android.cpp`, those of the keys in `GCPadEmu.h`,
 * `WiimoteEmu.cpp` and `ControllerEmu`, on 2027-01-01.
 */
internal object DolphinPads {
    private const val DEVICE = "Device"

    /** `GCPadNew.ini`: GameCube's buttons by place, as on its own controller: A below, B left, X right, Y above. */
    fun gameCube(ini: String, pads: Pads): String {
        var text = section(ini, "GCPad1", pads.builtIn, pads, mapOf("Rumble/Motor" to "`Android/0/Device Sensors:Motor 0`", "Options/Always Connected" to "True"), ::gameCubeKeys)
        for ((player, pad) in pads.players) text = section(text, "GCPad$player", pad, null, emptyMap(), ::gameCubeKeys)
        return text
    }

    /** `WiimoteNew.ini`: a Wii Remote with a Nunchuk, the right stick moving the pointer; the keys as on the user's own. */
    fun wii(ini: String, pads: Pads): String = section(ini, "Wiimote1", pads.builtIn, pads, emptyMap(), ::wiiKeys)

    /**
     * [name]'s keys for [pad], unless the player mapped it to a controller that is connected: that one keeps its mapping, and
     * only its number follows Android's, which changes with the order controllers are connected in. Without [pads], only [pad]
     * will do: Lumen takes the real controller of a player it makes one for.
     */
    private fun section(ini: String, name: String, pad: PadDevice, pads: Pads?, extra: Map<String, String>, keys: (PadDevice) -> Map<String, String>): String {
        val mapped = !ConfigText.get(ini, name, "Buttons/A").isNullOrBlank()
        val device = ConfigText.get(ini, name, DEVICE).orEmpty()
        if (mapped) {
            // mapped from several controllers, each named with its button
            if (device.isEmpty()) return ini
            // the one it is for, or a controller of the player's own; `Android/1/Name`
            val its = device.split('/', limit = 3).getOrNull(2)?.let { its -> (listOf(pad) + pads?.connected.orEmpty()).filter { bytes(it.name) == its } }.orEmpty()
            if (its.any { device == qualifier(it) }) return ini
            its.firstOrNull()?.let { return renumbered(ini, name, device, qualifier(it)) }
        }
        return ConfigText.set(ini, name, mapOf(DEVICE to qualifier(pad)) + keys(pad) + extra)
    }

    /** [name] with [old] as [new], also in the keys that name their controller (`Android/1/Name:Button A`). */
    private fun renumbered(ini: String, name: String, old: String, new: String): String {
        val header = Regex("(?m)^\\[${Regex.escape(name)}][ \\t]*\\r?$").find(ini) ?: return ini
        val end = Regex("(?m)^\\[").find(ini, header.range.last + 1)?.range?.first ?: ini.length
        val section = ini.substring(header.range.last + 1, end).replace("`$old:", "`$new:")
        return ConfigText.set(ini.replaceRange(header.range.last + 1, end, section), name, mapOf(DEVICE to new))
    }

    private fun qualifier(pad: PadDevice) = "Android/${pad.number}/${bytes(pad.name)}"

    /** The files are read and written byte by byte. */
    private fun bytes(text: String) = String(text.toByteArray(), Charsets.ISO_8859_1)

    private fun gameCubeKeys(pad: PadDevice): Map<String, String> = buildMap {
        put("Buttons/A", "`Button A`")
        put("Buttons/B", "`Button X`")
        put("Buttons/X", "`Button B`")
        put("Buttons/Y", "`Button Y`")
        put("Buttons/Z", "`Button R1`")
        put("Buttons/Start", "`Start`")
        putAll(stick("Main Stick", MotionEvent.AXIS_X, MotionEvent.AXIS_Y))
        putAll(rightStick("C-Stick", pad))
        // the click, at the end of the way
        put("Triggers/L", "(${left(pad)}) > 0.9")
        put("Triggers/R", "(${right(pad)}) > 0.9")
        put("Triggers/L-Analog", left(pad))
        put("Triggers/R-Analog", right(pad))
        putAll(dpad(pad))
    }

    private fun wiiKeys(pad: PadDevice): Map<String, String> = buildMap {
        put("Buttons/A", "`Button A`")
        put("Buttons/B", right(pad))
        put("Buttons/1", "`Button X`")
        put("Buttons/2", "`Button Y`")
        put("Buttons/-", "`Select`")
        put("Buttons/+", "`Start`")
        put("Buttons/Home", "`Mode` | (`Button L3` & `Button R3`)")
        putAll(dpad(pad))
        putAll(rightStick("IR", pad) - "IR/Calibration")
        put("IR/Recenter", "`Button R3`")
        put("IR/Auto-Hide", "True")
        // the pointer is the stick's alone: the device's own tilt would move it too
        put("IMUIR/Enabled", "False")
        for (way in listOf("X", "Y", "Z")) {
            put("Shake/$way", "`Button B`")
            put("Nunchuk/Shake/$way", "`Button R1`")
        }
        put("Extension", "Nunchuk")
        put("Nunchuk/Buttons/C", "`Button L1`")
        put("Nunchuk/Buttons/Z", left(pad))
        putAll(stick("Nunchuk/Stick", MotionEvent.AXIS_X, MotionEvent.AXIS_Y))
    }

    private fun axis(axis: Int, sign: Char) = "`Axis $axis$sign`"

    private fun stick(group: String, x: Int, y: Int) = mapOf(
        "$group/Up" to axis(y, '-'),
        "$group/Down" to axis(y, '+'),
        "$group/Left" to axis(x, '-'),
        "$group/Right" to axis(x, '+'),
        "$group/Calibration" to "100.00",
    )

    /** Z and RZ, or RX and RY where those two are the triggers. */
    private fun rightStick(group: String, pad: PadDevice): Map<String, String> =
        if (isStick(pad, MotionEvent.AXIS_Z) && isStick(pad, MotionEvent.AXIS_RZ)) {
            stick(group, MotionEvent.AXIS_Z, MotionEvent.AXIS_RZ)
        } else {
            stick(group, MotionEvent.AXIS_RX, MotionEvent.AXIS_RY)
        }

    private fun isStick(pad: PadDevice, axis: Int) = pad.axes[axis]?.let { it.start < 0f } == true

    private fun left(pad: PadDevice) = trigger(pad, MotionEvent.AXIS_LTRIGGER, MotionEvent.AXIS_BRAKE, "`Button L2`")
    private fun right(pad: PadDevice) = trigger(pad, MotionEvent.AXIS_RTRIGGER, MotionEvent.AXIS_GAS, "`Button R2`")

    private fun trigger(pad: PadDevice, first: Int, second: Int, button: String): String =
        listOf(first, second).firstOrNull { it in pad.axes }?.let { axis(it, '+') } ?: button

    private fun dpad(pad: PadDevice): Map<String, String> {
        val hat = MotionEvent.AXIS_HAT_X in pad.axes && MotionEvent.AXIS_HAT_Y in pad.axes
        fun way(name: String, axis: Int, sign: Char, key: Int) =
            "D-Pad/$name" to if (hat && key !in pad.buttons) axis(axis, sign) else if (hat) "${axis(axis, sign)} | `$name`" else "`$name`"
        return mapOf(
            way("Up", MotionEvent.AXIS_HAT_Y, '-', KeyEvent.KEYCODE_DPAD_UP),
            way("Down", MotionEvent.AXIS_HAT_Y, '+', KeyEvent.KEYCODE_DPAD_DOWN),
            way("Left", MotionEvent.AXIS_HAT_X, '-', KeyEvent.KEYCODE_DPAD_LEFT),
            way("Right", MotionEvent.AXIS_HAT_X, '+', KeyEvent.KEYCODE_DPAD_RIGHT),
        )
    }
}
