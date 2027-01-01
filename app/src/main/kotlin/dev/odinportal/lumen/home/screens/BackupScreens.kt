package dev.odinportal.lumen.home.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.odinportal.lumen.core.backup.GameBackupSize
import dev.odinportal.lumen.home.shell.BackStackEntry
import dev.odinportal.lumen.home.shell.BackupPart
import dev.odinportal.lumen.home.shell.ShellController
import dev.odinportal.lumen.home.shell.ShellDialog
import dev.odinportal.lumen.home.shell.backUp
import dev.odinportal.lumen.home.shell.formatBytes
import dev.odinportal.lumen.home.shell.restoreBackup
import dev.odinportal.lumen.home.shell.waitingGames
import dev.odinportal.lumen.home.shell.with
import dev.odinportal.lumen.home.sound.UiSound
import dev.odinportal.lumen.home.ui.LumenIcon
import dev.odinportal.lumen.home.ui.SettingsItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

object BackupKeys {
    /** The games a restored backup waits for, in Settings > System > Backups. */
    const val WAITING = "backup_waiting"
    const val GO = "backup:go"

    fun part(part: BackupPart) = "backup:${part.name}"
}

private fun partAbout(part: BackupPart, size: GameBackupSize?): String? = when (part) {
    BackupPart.SETTINGS -> "The emulator of each platform too."
    BackupPart.ARTWORK -> "Covers, backgrounds, logos and names." + size?.let { " ${formatBytes(it.art)}." }.orEmpty()
    BackupPart.VIDEOS -> size?.let { "${formatBytes(it.videos)}." }
    else -> null
}

/** A switch per part in [offered], then [go]; [busy] says what is being done instead. */
internal fun backupItems(
    offered: Collection<BackupPart>,
    ticked: Set<BackupPart>,
    size: GameBackupSize?,
    go: String,
    goAbout: String?,
    busy: String?,
    tick: (Set<BackupPart>) -> Unit,
    onGo: () -> Unit,
): List<SettingsItem> = offered.map { part ->
    SettingsItem.Toggle(
        key = BackupKeys.part(part),
        label = part.label,
        about = partAbout(part, size),
        checked = part in ticked,
        onToggle = { tick(ticked.with(part, it)) },
    )
} + SettingsItem.Action(
    key = BackupKeys.GO,
    label = go,
    about = if (ticked.isEmpty()) "Turn on at least one." else goAbout,
    onActivate = onGo.takeIf { ticked.isNotEmpty() && busy == null },
    trailingText = busy,
)

/** LumenDo (user, 2027-01-01): Settings > System > Backups > Back up now: what goes in the file. */
@Composable
fun BackUpScreen(controller: ShellController, entry: BackStackEntry) {
    val games = controller.deps.gameBackup
    val offered = BackupPart.entries.filter { games != null || (it != BackupPart.ARTWORK && it != BackupPart.VIDEOS) }
    var names by rememberSaveable { mutableStateOf(offered.map { it.name }) }
    val ticked = partsNamed(names)
    val size by produceState<GameBackupSize?>(null) { value = games?.size() }
    PlatformPage(
        controller, entry, "Back up",
        backupItems(
            offered, ticked, size, "Back up", "Sign-ins aren't saved.",
            busy = "Saving".takeIf { controller.backups.saving },
            tick = { parts -> names = parts.map { it.name } },
            onGo = { controller.backUp(ticked) },
        ),
    )
}

/** LumenDo (user, 2027-01-01): the picked backup's parts: only the ticked ones change anything. */
@Composable
fun RestoreBackupScreen(controller: ShellController, entry: BackStackEntry) {
    val picked = controller.backups.picked
    if (picked == null) {
        // LumenDo was closed meanwhile: the file has to be picked again
        LaunchedEffect(Unit) { controller.back() }
        return
    }
    val offered = BackupPart.entries.filter { it in picked.parts }
    var names by rememberSaveable { mutableStateOf(offered.map { it.name }) }
    val ticked = partsNamed(names)
    PlatformPage(
        controller, entry, "Restore",
        backupItems(
            offered, ticked, null, "Restore", "What is off stays as it is on this device.",
            busy = "Restoring".takeIf { controller.backups.restoring },
            tick = { parts -> names = parts.map { it.name } },
            onGo = { controller.restoreBackup(picked, ticked) },
        ),
    )
}

private fun partsNamed(names: List<String>): Set<BackupPart> = BackupPart.entries.filterTo(LinkedHashSet()) { it.name in names }

/** The row of the games a restored backup waits for; null with none. */
@Composable
internal fun waitingGamesItem(controller: ShellController): SettingsItem? {
    val games = controller.deps.gameBackup
    val count by remember(games) { games?.waiting ?: MutableStateFlow(0) }.collectAsStateWithLifecycle()
    return if (count == 0) null else waitingGamesItem(count) { askForgetWaiting(controller) }
}

internal fun waitingGamesItem(count: Int, forget: () -> Unit): SettingsItem = SettingsItem.Action(
    key = BackupKeys.WAITING,
    label = "Restored games",
    about = waitingGames(count) + " What the backup has for them is kept until they are.",
    onActivate = forget,
    trailingText = "Delete",
    chevron = false,
)

private fun askForgetWaiting(controller: ShellController) {
    controller.openDialog(
        ShellDialog(
            icon = LumenIcon.HISTORY,
            title = "Delete what waits?",
            body = "The artwork of games that aren't on this device goes. The backup file stays.",
            yesLabel = "Delete",
            noLabel = "Keep it",
            warning = true,
            widthSu = ShellDialog.WIDTH,
            onYes = {
                controller.deps.scope.launch { controller.deps.gameBackup?.forgetWaiting() }
                controller.sounds.play(UiSound.SUCCESS)
            },
            onNo = { controller.sounds.play(UiSound.BACK) },
        ),
    )
}
