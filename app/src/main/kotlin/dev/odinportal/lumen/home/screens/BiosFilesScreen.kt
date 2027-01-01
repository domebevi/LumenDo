package dev.odinportal.lumen.home.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.odinportal.lumen.core.emulators.BiosState
import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.core.library.GameEntry
import dev.odinportal.lumen.home.shell.BackStackEntry
import dev.odinportal.lumen.home.shell.ShellController
import dev.odinportal.lumen.home.ui.SettingsItem

object BiosKeys {
    /** The row in the Emulators page. */
    const val OPEN = "emulators:bios"
    const val ABOUT = "bios:about"

    fun row(label: String) = "bios:$label"
}

/** The systems the library has games for. */
internal fun systemsIn(games: List<GameEntry>): Set<String> = games.mapNotNull { it.launchExtras[Emulation.EXTRA_SYSTEM] }.toSet()

/** How many files the player's own games can't do without. */
internal fun biosMissing(states: List<BiosState>, systems: Set<String>): Int = states.count { !it.found && it.file.required && it.file.system in systems }

/** [missing]: null while it isn't known, or BIOS can't be read. */
internal fun biosItem(missing: Int?, open: () -> Unit): SettingsItem = SettingsItem.Action(
    key = BiosKeys.OPEN,
    label = "BIOS files",
    about = "What each system needs, and what is there.",
    onActivate = open,
    trailingText = when (missing) {
        null -> null
        0 -> "Ready"
        else -> "$missing missing"
    },
)

/** A row per file: where it goes, and whether it is there. The ones of the player's games first. */
internal fun biosItems(states: List<BiosState>, systems: Set<String>): List<SettingsItem> =
    listOf(SettingsItem.Text(BiosKeys.ABOUT, "LumenDo never downloads these files: copy the ones from your own consoles into BIOS.")) +
        states.sortedByDescending { it.file.system in systems }.map { state ->
            val file = state.file
            SettingsItem.Action(
                key = BiosKeys.row(file.label),
                label = file.label,
                about = "${file.what}, in BIOS/${file.folder}.",
                onActivate = null,
                trailingText = when {
                    state.found -> "Found"
                    !file.required -> "Optional"
                    file.system in systems -> "Missing"
                    else -> "Not there"
                },
                trailingCheck = state.found,
            )
        }

/** LumenDo (user, 2027-01-01): Settings > Games > Emulators > BIOS files: a folder per system, and what is missing. */
@Composable
fun BiosFilesScreen(controller: ShellController, entry: BackStackEntry) {
    val bios = controller.deps.emulatorBios
    val folder by controller.deps.libraryActions.biosFolder.collectAsStateWithLifecycle()
    val games by controller.deps.library.games.collectAsStateWithLifecycle()
    var visits by remember { mutableIntStateOf(0) }
    // back from a file manager
    OnResume { visits++ }
    val states by produceState<List<BiosState>?>(null, visits, folder) {
        bios?.makeFolders()
        value = bios?.scan().orEmpty()
    }
    PlatformPage(controller, entry, "BIOS files", states?.let { biosItems(it, systemsIn(games)) }.orEmpty())
}
