package dev.odinportal.lumen.home.launch

import android.content.SharedPreferences
import android.view.InputDevice
import android.view.KeyEvent
import dev.odinportal.lumen.core.emulators.PadDevice
import dev.odinportal.lumen.core.emulators.Pads

/**
 * LumenDo: the order the player gives external controllers, as Steam's (user, 2026-12-30), and which have A and B swapped.
 * Settings and the menu in a game change the same one. A controller is known by its name, a second one of that name with a
 * number after it ([apart]).
 */
class ControllerOrder(private val prefs: SharedPreferences) {
    private val names: List<String> get() = prefs.getString(KEY_ORDER, null).orEmpty().lines().filter { it.isNotEmpty() }

    /** The names as the seat program reads them, the first to play first. */
    val lines: String get() = names.joinToString("\n")

    /** The built-in controls keep Player 1, and external controllers start from Player 2. */
    var builtInAlone: Boolean
        get() = prefs.getBoolean(KEY_BUILT_IN_ALONE, false)
        set(value) = prefs.edit().putBoolean(KEY_BUILT_IN_ALONE, value).apply()

    /** [connected] in the player's order; the ones never placed come last. */
    fun sorted(connected: List<String>): List<String> {
        val order = names
        return apart(connected).sortedBy { name -> order.indexOf(name).let { if (it < 0) Int.MAX_VALUE else it } }
    }

    /** [arranged] is the order now; controllers that aren't connected follow in the order they had. */
    fun arrange(arranged: List<String>) {
        prefs.edit().putString(KEY_ORDER, (arranged + (names - arranged.toSet())).take(KEPT).joinToString("\n")).apply()
    }

    /**
     * The controllers whose A and B are swapped in the app [playedIn]: those swapped in every game, but for what was chosen
     * in that app (emulators disagree on which is which: user, 2026-12-29). Null: in every game.
     */
    fun swapped(playedIn: String?): Set<String> {
        val everywhere = set(KEY_SWAPS_ALL)
        return if (playedIn == null) everywhere else everywhere + set(KEY_SWAPS + playedIn) - set(KEY_KEEPS + playedIn)
    }

    fun setSwapped(name: String, playedIn: String?, on: Boolean) {
        val edit = prefs.edit()
        fun put(key: String, has: Boolean) = edit.putStringSet(key, if (has) set(key) + name else set(key) - name)
        if (playedIn == null) {
            put(KEY_SWAPS_ALL, on)
        } else {
            put(KEY_SWAPS + playedIn, on)
            put(KEY_KEEPS + playedIn, !on)
        }
        edit.apply()
    }

    private fun set(key: String): Set<String> = prefs.getStringSet(key, null).orEmpty().toSet()

    companion object {
        private const val KEY_ORDER = "order"
        private const val KEY_BUILT_IN_ALONE = "built_in_alone"
        private const val KEY_SWAPS = "swap_ab:"
        private const val KEY_KEEPS = "keep_ab:"
        private const val KEY_SWAPS_ALL = "swap_ab"
        private const val KEPT = 16

        /** Each name once: the second Pro Controller is `Pro Controller (2)`, as seat.c names it. */
        fun apart(names: List<String>): List<String> {
            val used = LinkedHashSet<String>()
            for (name in names) {
                var unique = name
                var n = 2
                while (!used.add(unique)) unique = "$name (${n++})"
            }
            return used.toList()
        }

        /** The player the controller at [index] of the order is (from 1), or null past the last. */
        fun playerAt(index: Int, builtInAlone: Boolean): Int? =
            if (index in 0 until SeatState.PLAYERS) (index + if (builtInAlone) 1 else 0) % SeatState.PLAYERS + 1 else null
    }
}

/** LumenDo: the external controllers connected now, by name, as Android lists them. */
object ExternalControllers {
    private const val AYN = 0x2020
    private const val AYN_XBOX = 0x0112

    internal data class Pad(val name: String, val vendor: Int, val product: Int)

    fun names(): List<String> = external(
        gamepads()
            .map { Pad(it.name, it.vendorId, it.productId) },
    )

    /** [pads] without the built-in controls (AYN's ids, which its firmware gives external ones too) and the seat's own. */
    internal fun external(pads: List<Pad>): List<String> {
        val others = pads.filterNot { it.name.startsWith(SEAT_NAME) }
        val builtIn = builtInOf(others)
        return others.filterNot { it === builtIn }.map { it.name }
    }

    private fun builtInOf(pads: List<Pad>): Pad? =
        pads.firstOrNull { it.vendor == AYN && it.product == AYN_XBOX }
            ?: pads.firstOrNull { it.vendor == AYN && it.name.contains("Odin", ignoreCase = true) }
            ?: pads.firstOrNull { it.vendor == AYN }

    /**
     * LumenDo: the controllers as an emulator is about to see them; [seat]: whether external ones play as Players 1 to 4, in
     * [order]. Null when the built-in ones can't be told.
     */
    fun pads(seat: Boolean, order: ControllerOrder): Pads? {
        // the ones the seat made for the game before go with it
        val found = gamepads().filterNot { it.name.startsWith(SEAT_NAME) }
        val about = found.map { Pad(it.name, it.vendorId, it.productId) }
        val builtIn = found.getOrNull(about.indexOfFirst { it === builtInOf(about) })?.let(::deviceOf) ?: return null
        val connected = found.map(::deviceOf)
        val players = if (!seat) emptyList() else external(about).indices.mapNotNull { ControllerOrder.playerAt(it, order.builtInAlone) }.filter { it > 1 }
        return Pads(builtIn, connected, Pads.made(players, builtIn, connected))
    }

    private fun gamepads(): List<InputDevice> = InputDevice.getDeviceIds().toList().mapNotNull(InputDevice::getDevice)
        .filter { !it.isVirtual && it.supportsSource(InputDevice.SOURCE_GAMEPAD) && it.supportsSource(InputDevice.SOURCE_JOYSTICK) }

    private fun deviceOf(device: InputDevice): PadDevice {
        val dpad = intArrayOf(KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT)
        val has = device.hasKeys(*dpad)
        return PadDevice(
            name = device.name,
            number = device.controllerNumber,
            buttons = dpad.filterIndexed { i, _ -> has[i] }.toSet(),
            axes = device.motionRanges.filter { it.source and InputDevice.SOURCE_JOYSTICK == InputDevice.SOURCE_JOYSTICK }.associate { it.axis to it.min..it.max },
        )
    }

    private const val SEAT_NAME = Pads.PLAYER_NAME
}
