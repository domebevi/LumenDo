package dev.odinportal.lumen.home.screens

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.odinportal.lumen.home.input.InputAction
import dev.odinportal.lumen.home.shell.BackStackEntry
import dev.odinportal.lumen.home.shell.Hint
import dev.odinportal.lumen.home.shell.HintSet
import dev.odinportal.lumen.home.shell.ShellController
import dev.odinportal.lumen.home.shell.rememberScreenFocus
import dev.odinportal.lumen.home.sound.UiSound
import dev.odinportal.lumen.home.theme.Lumen
import dev.odinportal.lumen.home.theme.LumenSpacing
import dev.odinportal.lumen.home.theme.su
import dev.odinportal.lumen.home.ui.ActionPill
import dev.odinportal.lumen.home.ui.LText
import dev.odinportal.lumen.home.ui.rememberTextEntry
import kotlinx.coroutines.launch

object ScreenScraperKeys {
    const val USER = "screenscraper:user"
    const val PASSWORD = "screenscraper:password"
    const val DEV_ID = "screenscraper:dev_id"
    const val DEV_PASSWORD = "screenscraper:dev_password"
    const val CONNECT = "screenscraper:connect"
}

internal const val SCREENSCRAPER_LOGIN_ABOUT = "Your ScreenScraper account, and the developer login ScreenScraper gives on its forum. Both stay on this device, encrypted."

/** LumenDo: what is missing to sign in, or null. The saved developer login ([known]) is kept when none is typed. */
internal fun screenScraperMissing(user: String, password: String, devId: String, devPassword: String, known: Boolean): String? = when {
    user.isBlank() || password.isEmpty() -> "Enter your ScreenScraper username and password."
    known && devId.isBlank() && devPassword.isEmpty() -> null
    devId.isBlank() || devPassword.isEmpty() -> "Enter the developer ID and password."
    else -> null
}

/**
 * LumenDo (user, 2027-01-01): Connections > ScreenScraper. The account on the left, the developer login on the right;
 * the D-pad moves between the fields and Connect, A on a field brings up the keyboard, B puts it away, then goes back.
 */
@Composable
fun ScreenScraperLoginScreen(controller: ShellController, entry: BackStackEntry) {
    val colors = Lumen.colors
    val type = Lumen.typography
    val focus = rememberScreenFocus(entry)
    val state by controller.deps.screenScraper.state.collectAsStateWithLifecycle()
    val userField = rememberTextEntry(controller.onKeyboardToggled)
    val passwordField = rememberTextEntry(controller.onKeyboardToggled)
    val devIdField = rememberTextEntry(controller.onKeyboardToggled)
    val devPasswordField = rememberTextEntry(controller.onKeyboardToggled)
    // two to a row: the account's column, the developer's column
    val fields = listOf(userField, devIdField, passwordField, devPasswordField)
    var user by remember { mutableStateOf(state.user.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var devId by remember { mutableStateOf("") }
    var devPassword by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val keyboardUp = fields.any { it.keyboardUp }
    val known = state.user != null

    fun connect() {
        if (busy) return
        error = screenScraperMissing(user, password, devId, devPassword, known)
        if (error != null) {
            controller.sounds.play(UiSound.ALERT)
            return
        }
        busy = true
        fields.forEach { it.hideKeyboard() }
        controller.deps.scope.launch {
            val failure = controller.deps.screenScraper.connect(user, password, devId, devPassword)
            busy = false
            if (failure == null) {
                controller.sounds.play(UiSound.SUCCESS)
                if (controller.navigator.current == entry) controller.navigator.back()
            } else {
                error = failure
                controller.sounds.play(UiSound.ALERT)
            }
        }
    }

    LaunchedEffect(Unit) {
        withFrameNanos { }
        if (focus.focusedKey == null) fields.first().select()
    }

    ScreenInput(controller, entry) { action, _ ->
        val selected = fields.indexOfFirst { it.selected }
        when {
            selected >= 0 -> {
                val field = fields[selected]
                when (action) {
                    InputAction.CONFIRM -> {
                        field.open()
                        true
                    }
                    InputAction.MENU -> {
                        connect()
                        true
                    }
                    InputAction.LEFT -> {
                        if (selected % 2 == 1) fields[selected - 1].select()
                        true
                    }
                    InputAction.RIGHT -> {
                        if (selected % 2 == 0) fields[selected + 1].select()
                        true
                    }
                    InputAction.UP -> {
                        fields.getOrNull(selected - 2)?.select()
                        true
                    }
                    InputAction.DOWN -> {
                        val next = fields.getOrNull(selected + 2)
                        if (next != null) next.select() else {
                            field.hideKeyboard()
                            focus.focus(ScreenScraperKeys.CONNECT)
                        }
                        true
                    }
                    InputAction.BACK -> field.putKeyboardAway().also { if (it) field.select() }
                    else -> action.isMove
                }
            }
            focus.focusedKey == ScreenScraperKeys.CONNECT -> when (action) {
                InputAction.UP -> {
                    passwordField.select()
                    true
                }
                InputAction.CONFIRM -> focus.activateFocused()
                else -> action.isMove
            }
            action.isMove || action == InputAction.CONFIRM -> {
                fields.first().select()
                true
            }
            else -> false
        }
    }
    ScreenHints(
        controller,
        entry,
        HintSet(
            left = listOf(Hint(InputAction.BACK, if (keyboardUp) "Hide keyboard" else "Back")),
            right = listOf(Hint(InputAction.CONFIRM, if (fields.any { it.selected }) "Keyboard" else "Select")),
        ),
    )

    val lift by animateFloatAsState(if (keyboardUp) 1f else 0f, Lumen.motion.tween(220), label = "screenScraperLoginLift")
    Box(Modifier.fillMaxSize().background(colors.scrimAt(0.35f)), contentAlignment = BiasAlignment(0f, -lift)) {
        Column(Modifier.padding(top = (IME_TOP * lift).su).width(980.su)) {
            LText("ScreenScraper", type.screenTitle, maxLines = 1)
            Spacer(Modifier.height(LumenSpacing.S10.su))
            LText(SCREENSCRAPER_LOGIN_ABOUT, type.bodySmall, maxLines = 3, color = colors.ink82)
            Spacer(Modifier.height(LumenSpacing.S26.su))
            Row(horizontalArrangement = Arrangement.spacedBy(LumenSpacing.S14.su)) {
                Box(Modifier.weight(1f)) {
                    EntryField(controller, userField, user, "Username", ScreenScraperKeys.USER, onBottom = {}, secret = false, imeAction = ImeAction.Next, onDone = { passwordField.open() }) {
                        user = it.take(128)
                        error = null
                    }
                }
                Box(Modifier.weight(1f)) {
                    EntryField(controller, devIdField, devId, if (known) "Developer ID (saved)" else "Developer ID", ScreenScraperKeys.DEV_ID, onBottom = {}, secret = false, imeAction = ImeAction.Next, onDone = { devPasswordField.open() }) {
                        devId = it.take(128)
                        error = null
                    }
                }
            }
            Spacer(Modifier.height(LumenSpacing.S14.su))
            Row(horizontalArrangement = Arrangement.spacedBy(LumenSpacing.S14.su)) {
                Box(Modifier.weight(1f)) {
                    EntryField(controller, passwordField, password, "Password", ScreenScraperKeys.PASSWORD, onBottom = {}, secret = true, imeAction = ImeAction.Next, onDone = { devIdField.open() }) {
                        password = it.take(256)
                        error = null
                    }
                }
                Box(Modifier.weight(1f)) {
                    EntryField(controller, devPasswordField, devPassword, if (known) "Developer password (saved)" else "Developer password", ScreenScraperKeys.DEV_PASSWORD, onBottom = {}, secret = true, imeAction = ImeAction.Done, onDone = ::connect) {
                        devPassword = it.take(256)
                        error = null
                    }
                }
            }
            error?.let {
                Spacer(Modifier.height(LumenSpacing.S10.su))
                LText(it, type.caption, Modifier.padding(start = LumenSpacing.S6.su), maxLines = 2, color = colors.warning)
            }
            Spacer(Modifier.height(LumenSpacing.S26.su))
            ActionPill(if (busy) "Connecting" else "Connect", focus, ScreenScraperKeys.CONNECT, ::connect)
        }
    }
}
