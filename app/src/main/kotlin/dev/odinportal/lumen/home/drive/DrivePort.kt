package dev.odinportal.lumen.home.drive

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.activity.result.ActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import dev.odinportal.lumen.core.drive.DriveException
import dev.odinportal.lumen.core.drive.DriveSaves
import dev.odinportal.lumen.core.drive.UrlConnectionDriveHttp
import dev.odinportal.lumen.core.settings.DataStoreUiSettingsRepository
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/** The player's Google Drive: connected or not, whose it is, and why it was last refused. */
data class DriveState(val connected: Boolean = false, val account: String? = null, val problem: String? = null)

/** LumenDo (user, 2026-12-29): Google Drive in Settings > Connections. */
interface DrivePort {
    val state: StateFlow<DriveState>

    /** Asks for the player's Google account and leave; null once connected, else what went wrong. */
    suspend fun connect(): String? = "Google Drive isn't available."
    suspend fun disconnect() {}
}

object NoDrive : DrivePort {
    override val state: StateFlow<DriveState> = MutableStateFlow(DriveState())
}

/** Opens Google's sign-in over the current activity; the answer reaches a recreated one too. */
class GoogleScreen {
    private var launcher: ActivityResultLauncher<IntentSenderRequest>? = null
    private var waiting: CompletableDeferred<Intent?>? = null

    fun attach(launcher: ActivityResultLauncher<IntentSenderRequest>) {
        this.launcher = launcher
    }

    fun detach(launcher: ActivityResultLauncher<IntentSenderRequest>) {
        if (this.launcher === launcher) this.launcher = null
    }

    fun onResult(result: ActivityResult) {
        waiting?.complete(result.data)
        waiting = null
    }

    /** What the screen gave back; null when it couldn't open or the player left it. */
    suspend fun show(screen: PendingIntent): Intent? {
        val current = launcher ?: return null
        waiting?.complete(null)
        val answer = CompletableDeferred<Intent?>()
        waiting = answer
        current.launch(IntentSenderRequest.Builder(screen.intentSender).build())
        return answer.await()
    }
}

class AndroidDrive(
    context: Context,
    private val screen: GoogleScreen,
    private val settings: DataStoreUiSettingsRepository,
    scope: CoroutineScope,
) : DrivePort {
    private val access = GoogleDriveAccess(context)
    val saves = DriveSaves(UrlConnectionDriveHttp(), access)

    override val state: StateFlow<DriveState> = combine(settings.appPreferences, saves.problem) { prefs, problem ->
        DriveState(connected = prefs.driveAccount != null, account = prefs.driveAccount, problem = problem)
    }.stateIn(scope, SharingStarted.Eagerly, DriveState())

    override suspend fun connect(): String? = try {
        val ask = access.signIn()
        if (ask != null && !access.agreed(screen.show(ask))) {
            "Not connected."
        } else {
            // a first call, so a Drive API left off or a refused account shows now and not after a game
            settings.setDriveAccount(saves.account().orEmpty())
            null
        }
    } catch (e: DriveException) {
        e.message
    } catch (_: IOException) {
        "Can't reach Google Drive."
    }

    override suspend fun disconnect() {
        val account = state.value.account
        settings.setDriveAccount(null)
        if (!account.isNullOrBlank()) access.revoke(account)
    }
}
