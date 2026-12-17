package dev.odinportal.lumen.home.screens

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import dev.odinportal.lumen.core.pchost.WakeOnLan
import dev.odinportal.lumen.home.input.InputAction
import dev.odinportal.lumen.home.shell.BackStackEntry
import dev.odinportal.lumen.home.shell.Hint
import dev.odinportal.lumen.home.shell.HintSet
import dev.odinportal.lumen.home.shell.ShellController
import dev.odinportal.lumen.home.theme.Lumen
import dev.odinportal.lumen.home.theme.su
import dev.odinportal.lumen.home.ui.LText
import dev.odinportal.lumen.home.ui.TextEntryField
import dev.odinportal.lumen.home.ui.rememberTextEntry

/**
 * LumenDo (user, 2026-12-17): the streaming PC's MAC address for Wake PC, typed as a game's name is. Sunshine doesn't
 * give it to Lumen; it is in Moonlight's PC details or the PC's network settings. Saved valid, Wake PC turns on; saved
 * empty, it turns off.
 */
@Composable
fun PcWakeScreen(controller: ShellController, entry: BackStackEntry) {
    val host = controller.deps.pcHosts.state.value.host
    var mac by rememberSaveable { mutableStateOf(host?.wakeMac.orEmpty()) }
    val field = rememberTextEntry(controller.onKeyboardToggled)
    val valid = mac.isBlank() || WakeOnLan.normalize(mac) != null

    LaunchedEffect(field) {
        withFrameNanos { }
        field.open()
    }

    fun save() {
        if (!valid) return
        field.hideKeyboard()
        val normalized = WakeOnLan.normalize(mac)
        controller.deps.pcHosts.setWake(normalized, wakeWhenOff = normalized != null)
        controller.back()
    }

    ScreenInput(controller, entry) { action, _ ->
        when (action) {
            InputAction.MENU -> save()
            InputAction.CONFIRM -> field.open()
            InputAction.BACK -> {
                if (field.putKeyboardAway()) return@ScreenInput true
                return@ScreenInput false
            }
            else -> Unit
        }
        true
    }
    ScreenHints(
        controller,
        entry,
        if (field.keyboardUp) {
            HintSet(left = listOf(Hint(InputAction.BACK, "Hide keyboard")), right = listOf(Hint(InputAction.MENU, "Save")))
        } else {
            HintSet(left = listOf(Hint(InputAction.BACK, "Back")), right = listOf(Hint(InputAction.MENU, "Save"), Hint(InputAction.CONFIRM, "Keyboard")))
        },
    )

    val type = Lumen.typography
    val scale = Lumen.scale
    val k = minOf(1f, (scale.viewHeightSu - 104f) / (1080f - 140f))
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.align(Alignment.TopCenter).padding(top = (60f * k).su), horizontalAlignment = Alignment.CenterHorizontally) {
            LText("Wake PC", type.screenTitle.copy(fontSize = scale.sp(40f * k)), Modifier.padding(bottom = (20f * k).su))
            TextEntryField(
                value = mac,
                onValueChange = { typed ->
                    mac = typed.take(17)
                    controller.deps.idle.onInput()
                },
                entry = field,
                k = k,
                placeholder = "PC's MAC address, e.g. A1:B2:C3:D4:E5:F6",
                keyboardOptions = PC_MAC_KEYBOARD,
                keyboardActions = KeyboardActions(onDone = { save() }),
                searchIcon = false,
                tag = PC_MAC_FIELD,
            )
            LText(
                if (valid) PC_MAC_WHERE else "Not a MAC address",
                type.body,
                Modifier.padding(top = (18f * k).su),
                maxLines = 2,
                color = if (valid) Lumen.colors.ink70 else Lumen.colors.warning,
            )
        }
    }
}

internal const val PC_MAC_FIELD = "pc:mac"
internal const val PC_MAC_WHERE = "In Moonlight, hold the PC and open View details. Leave empty to turn Wake PC off."

private val PC_MAC_KEYBOARD = KeyboardOptions(
    capitalization = KeyboardCapitalization.Characters,
    autoCorrectEnabled = false,
    keyboardType = KeyboardType.Ascii,
    imeAction = ImeAction.Done,
)
