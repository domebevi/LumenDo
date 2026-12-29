package dev.odinportal.lumen.home.screens

import dev.odinportal.lumen.home.shell.signInEmulators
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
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
 * LumenDo (user, 2026-12-29): the RetroAchievements password, typed once for every emulator. It is traded for the token
 * the emulators sign in with and kept only in memory here (never saved with the screen).
 */
@Composable
fun EmulatorSignInScreen(controller: ShellController, entry: BackStackEntry) {
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var working by remember { mutableStateOf(false) }
    val field = rememberTextEntry(controller.onKeyboardToggled)

    LaunchedEffect(field) {
        withFrameNanos { }
        field.open()
    }

    fun save() {
        if (working || password.isEmpty()) return
        working = true
        error = null
        field.hideKeyboard()
        controller.signInEmulators(password) { failure ->
            working = false
            if (failure == null) {
                password = ""
                // the player may have left while it worked
                if (controller.navigator.current.id == entry.id) controller.navigator.back()
            } else {
                error = failure
            }
        }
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
            HintSet(left = listOf(Hint(InputAction.BACK, "Hide keyboard")), right = listOf(Hint(InputAction.MENU, "Sign in")))
        } else {
            HintSet(left = listOf(Hint(InputAction.BACK, "Back")), right = listOf(Hint(InputAction.MENU, "Sign in"), Hint(InputAction.CONFIRM, "Keyboard")))
        },
    )

    val type = Lumen.typography
    val scale = Lumen.scale
    val k = minOf(1f, (scale.viewHeightSu - 104f) / (1080f - 140f))
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.align(Alignment.TopCenter).padding(top = (60f * k).su), horizontalAlignment = Alignment.CenterHorizontally) {
            LText("Sign in emulators", type.screenTitle.copy(fontSize = scale.sp(40f * k)), Modifier.padding(bottom = (20f * k).su))
            TextEntryField(
                value = password,
                onValueChange = { typed ->
                    password = typed.take(MAX_PASSWORD_CHARS)
                    error = null
                    controller.deps.idle.onInput()
                },
                entry = field,
                k = k,
                placeholder = "RetroAchievements password",
                keyboardOptions = PASSWORD_KEYBOARD,
                keyboardActions = KeyboardActions(onDone = { save() }),
                searchIcon = false,
                tag = EMULATOR_PASSWORD_FIELD,
                secret = true,
            )
            LText(
                error ?: if (working) "Signing in" else EMULATOR_PASSWORD_ABOUT,
                type.body,
                Modifier.padding(top = (18f * k).su),
                maxLines = 2,
                color = if (error == null) Lumen.colors.ink70 else Lumen.colors.warning,
            )
        }
    }
}

internal const val EMULATOR_PASSWORD_FIELD = "emulators:password"
internal const val EMULATOR_PASSWORD_ABOUT = "Used once and not kept. Close your emulators first."
private const val MAX_PASSWORD_CHARS = 128

private val PASSWORD_KEYBOARD = KeyboardOptions(
    capitalization = KeyboardCapitalization.None,
    autoCorrectEnabled = false,
    keyboardType = KeyboardType.Password,
    imeAction = ImeAction.Done,
)
