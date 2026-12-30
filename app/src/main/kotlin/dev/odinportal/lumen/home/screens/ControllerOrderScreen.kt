package dev.odinportal.lumen.home.screens

import android.hardware.input.InputManager
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import dev.odinportal.lumen.home.input.InputAction
import dev.odinportal.lumen.home.launch.ControllerOrder
import dev.odinportal.lumen.home.launch.ControllerPlayers
import dev.odinportal.lumen.home.shell.BackStackEntry
import dev.odinportal.lumen.home.shell.Hint
import dev.odinportal.lumen.home.shell.HintSet
import dev.odinportal.lumen.home.shell.ShellController
import dev.odinportal.lumen.home.shell.rememberScreenFocus
import dev.odinportal.lumen.home.theme.Lumen
import dev.odinportal.lumen.home.ui.SettingsItem
import dev.odinportal.lumen.home.ui.SettingsScreenFrame
import dev.odinportal.lumen.home.ui.rememberSettingsRowSteps

object ControllerOrderKeys {
    const val BUILT_IN = "controllerorder_built_in"
    const val NONE = "controllerorder_none"
    fun row(name: String) = "controllerorder:$name"
    fun swap(name: String) = "controllerorder_ab:$name"
}

/** The external controllers connected now, as they come and go. */
@Composable
private fun rememberConnected(players: ControllerPlayers): List<String> {
    val context = LocalContext.current
    var names by remember { mutableStateOf(players.connected()) }
    DisposableEffect(players) {
        val input = context.getSystemService(InputManager::class.java)
        val listener = object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(deviceId: Int) = look()
            override fun onInputDeviceRemoved(deviceId: Int) = look()
            override fun onInputDeviceChanged(deviceId: Int) = look()
            private fun look() {
                names = players.connected()
            }
        }
        input?.registerInputDeviceListener(listener, null)
        onDispose { input?.unregisterInputDeviceListener(listener) }
    }
    return names
}

/**
 * LumenDo: Settings > Controllers > Order: the external controllers from Player 1 on, as Steam's (user, 2026-12-30). A picks
 * one up, Up / Down move it, A puts it down; under each, whether its A and B are swapped. Games opened from then on follow.
 */
@Composable
fun ControllerOrderScreen(controller: ShellController, entry: BackStackEntry) {
    val players = controller.deps.controllerPlayers ?: return
    val order = players.order
    val connected = rememberConnected(players)
    // the order is read again after each change
    var changes by remember { mutableIntStateOf(0) }
    val names = remember(connected, changes) { order.sorted(connected) }
    val swapped = remember(changes) { order.swapped(null) }
    val builtInAlone = remember(changes) { order.builtInAlone }
    val focus = rememberScreenFocus(entry)
    var picked by remember { mutableStateOf<String?>(null) }
    val moving = picked?.takeIf { it in names }
    val colors = Lumen.colors

    val items = buildList {
        names.forEachIndexed { i, name ->
            val player = ControllerOrder.playerAt(i, builtInAlone)
            add(
                SettingsItem.Action(
                    key = ControllerOrderKeys.row(name),
                    label = name,
                    onActivate = { picked = if (moving == name) null else name },
                    trailingText = if (moving == name) "Moving" else player?.let { "Player $it" } ?: "Doesn't play",
                    trailingColor = if (moving == name) colors.accentInk else colors.ink60,
                    chevron = false,
                ),
            )
            add(
                SettingsItem.Toggle(
                    key = ControllerOrderKeys.swap(name),
                    label = "Swap A and B",
                    about = "For $name, in every game. The game's menu can change it for one emulator.",
                    checked = name in swapped,
                    onToggle = { on ->
                        order.setSwapped(name, null, on)
                        changes++
                    },
                ),
            )
        }
        if (names.isEmpty()) {
            add(SettingsItem.Text(ControllerOrderKeys.NONE, "No external controller connected. Connect one to choose its place and its buttons."))
        }
        add(
            SettingsItem.Toggle(
                key = ControllerOrderKeys.BUILT_IN,
                label = "Built-in controls as Player 1",
                about = "On, external controllers start from Player 2. Off, the first one shares Player 1 with them.",
                checked = builtInAlone,
                onToggle = { on ->
                    order.builtInAlone = on
                    changes++
                },
            ),
        )
    }
    val keys = items.filter { it !is SettingsItem.Text }.map { it.key }
    InitialFocus(focus, names.size) { keys.take(1) }

    val listState = rememberLazyListState()
    val rowSteps = rememberSettingsRowSteps(items, focus, listState)
    ScreenInput(controller, entry) { action, _ ->
        when (action) {
            InputAction.UP, InputAction.DOWN -> if (moving != null) {
                val next = movedTab(names, moving, if (action == InputAction.DOWN) 1 else -1)
                if (next != names) {
                    order.arrange(next)
                    changes++
                }
                focus.focus(ControllerOrderKeys.row(moving))
                true
            } else {
                rowSteps.move(action, keys.take(1))
            }
            InputAction.CONFIRM -> if (moving != null) {
                picked = null
                true
            } else {
                focus.activateFocused()
            }
            InputAction.BACK -> if (moving != null) {
                picked = null
                true
            } else {
                false
            }
            InputAction.LEFT, InputAction.RIGHT -> true
            else -> false
        }
    }
    val onController = focus.focusedKey?.startsWith(ControllerOrderKeys.row("")) == true
    ScreenHints(
        controller,
        entry,
        HintSet(
            left = listOf(Hint(InputAction.BACK, if (moving != null) "Done" else "Back")),
            right = listOf(Hint(InputAction.CONFIRM, if (moving != null) "Drop" else if (onController) "Move" else "Change")),
        ),
    )

    SettingsScreenFrame(title = "Controllers' order", items = items, focus = focus, listState = listState)
}
