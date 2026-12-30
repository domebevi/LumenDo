package dev.odinportal.lumen.home.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.odinportal.lumen.core.emulators.EmulatorDisplay
import dev.odinportal.lumen.core.emulators.EmulatorEdit
import dev.odinportal.lumen.core.emulators.EmulatorResolution
import dev.odinportal.lumen.core.emulators.EmulatorSettings
import dev.odinportal.lumen.core.emulators.EmulatorSettingsState
import dev.odinportal.lumen.core.emulators.ScreenShape
import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.home.shell.BackStackEntry
import dev.odinportal.lumen.home.shell.ShellController
import dev.odinportal.lumen.home.ui.SettingsItem
import kotlinx.coroutines.launch

/**
 * LumenDo (user, 2026-12-30): the settings of the emulator that plays a platform, written in the emulator itself. Its files
 * are the only place they are kept, so a change made in the emulator shows here too.
 */
object EmulatorSettingsKeys {
    const val RESOLUTION = "emulator:resolution"
    const val SHAPE = "emulator:shape"
}

/** Whether there is anything to choose here: the platform's page offers the settings only then. */
internal val EmulatorSettingsState.hasDisplay: Boolean get() = resolutions.isNotEmpty() || shapes.isNotEmpty()

internal fun emulatorSettingsItems(
    state: EmulatorSettingsState,
    emulator: String,
    setResolution: (EmulatorResolution) -> Unit,
    setShape: (ScreenShape) -> Unit,
): List<SettingsItem> = listOfNotNull(
    emulatorChoice(
        EmulatorSettingsKeys.RESOLUTION, "Resolution", state.resolutions, state.display.resolution,
        name = {
            when (it) {
                EmulatorResolution.ORIGINAL -> "Original"
                EmulatorResolution.P720 -> "720p"
                EmulatorResolution.P1080 -> "1080p"
            }
        },
        about = { if (it == null) "Set in $emulator." else "Lower it if games slow down." },
        select = setResolution,
    ),
    emulatorChoice(
        EmulatorSettingsKeys.SHAPE, "Screen shape", state.shapes, state.display.shape,
        name = {
            when (it) {
                ScreenShape.ORIGINAL -> "Original"
                ScreenShape.WIDESCREEN -> "Widescreen"
                ScreenShape.FILL -> "Fill"
            }
        },
        about = {
            when (it) {
                null -> "Set in $emulator."
                ScreenShape.ORIGINAL -> "As the console showed it."
                ScreenShape.WIDESCREEN -> "Shows more at the sides. Some games may look wrong."
                ScreenShape.FILL -> "Stretched to the whole screen."
            }
        },
        select = setShape,
    ),
)

/** One setting's row; a value of the player's own ([selected] null) shows first, as Custom, until another is chosen. */
private fun <T : Any> emulatorChoice(
    key: String,
    label: String,
    values: List<T>,
    selected: T?,
    name: (T) -> String,
    about: (T?) -> String,
    select: (T) -> Unit,
): SettingsItem? {
    if (values.isEmpty()) return null
    val options: List<T?> = if (selected == null) listOf<T?>(null) + values else values
    return SettingsItem.Choice(
        key = key,
        label = label,
        about = about(selected),
        options = options.map { if (it == null) "Custom" else name(it) },
        selected = options.indexOf(selected),
        onSelect = { index -> options[index]?.let(select) },
    )
}

/** What a change that wasn't made says: a title and a line; null when it was. */
internal fun emulatorEditNotice(result: EmulatorEdit, emulator: String): Pair<String, String>? = when (result) {
    EmulatorEdit.DONE -> null
    EmulatorEdit.OPEN -> "$emulator is open" to "Close it, then try again."
    EmulatorEdit.NOT_SET_UP -> "$emulator isn't ready" to "Open it once, then try again."
    EmulatorEdit.FAILED -> "Couldn't change $emulator" to "Its settings are as they were."
}

@Composable
fun EmulatorSettingsScreen(controller: ShellController, entry: BackStackEntry, system: String) {
    val deps = controller.deps
    val settings = deps.emulatorSettings ?: return
    val choices by deps.libraryActions.emulatorChoices.collectAsStateWithLifecycle()
    val packages = deps.libraryActions.installedEmulators(system)
    val emulator = platformEmulator(packages, choices.systems[system]) ?: return
    val name = Emulation.emulatorLabel(emulator, packages)
    var shown by remember(emulator) { mutableStateOf<EmulatorSettingsState?>(null) }
    var pending by remember(emulator) { mutableIntStateOf(0) }
    LaunchedEffect(emulator) { shown = settings.read(emulator, system) }

    // shown at once, written after; the files have the last word once every change is through
    fun change(display: (EmulatorDisplay) -> EmulatorDisplay, write: suspend EmulatorSettings.() -> EmulatorEdit) {
        shown = shown?.let { it.copy(display = display(it.display)) }
        pending++
        deps.scope.launch {
            val result = settings.write()
            pending--
            emulatorEditNotice(result, name)?.let { (title, body) -> controller.showNotice(title, body) }
            if (pending > 0) return@launch
            val now = settings.read(emulator, system)
            if (pending == 0 && now != null) shown = now
        }
    }

    val items = shown?.let { state ->
        emulatorSettingsItems(
            state, name,
            setResolution = { value -> change({ it.copy(resolution = value) }) { setResolution(emulator, system, value) } },
            setShape = { value -> change({ it.copy(shape = value) }) { setShape(emulator, system, value) } },
        )
    }.orEmpty()
    PlatformPage(controller, entry, name, items)
}
