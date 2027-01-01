package dev.odinportal.lumen.home

import dev.odinportal.lumen.core.diagnostics.LumenLog
import android.content.ActivityNotFoundException
import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.result.ActivityResultLauncher
import dev.odinportal.lumen.home.shell.BackupFiles
import dev.odinportal.lumen.home.shell.BackupSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.OutputStream

/**
 * Backup files through the current MainActivity's document pickers (create and open). The pending work lives here so a
 * result delivered to a recreated activity still finishes it.
 */
class ActivityBackupFiles(private val context: Context, private val scope: CoroutineScope) : BackupFiles {
    private var createLauncher: ActivityResultLauncher<String>? = null
    private var openLauncher: ActivityResultLauncher<Array<String>>? = null
    private var pendingSave: Pair<suspend (OutputStream) -> Unit, (Boolean) -> Unit>? = null
    private var pendingOpen: ((BackupSource?) -> Unit)? = null

    fun attach(create: ActivityResultLauncher<String>, open: ActivityResultLauncher<Array<String>>) {
        createLauncher = create
        openLauncher = open
    }

    fun detach(create: ActivityResultLauncher<String>) {
        if (createLauncher === create) {
            createLauncher = null
            openLauncher = null
        }
    }

    fun onCreated(uri: Uri?) {
        val (write, done) = pendingSave ?: return
        pendingSave = null
        if (uri == null) {
            done(false)
            return
        }
        scope.launch {
            val written = withContext(Dispatchers.IO) {
                val complete = try {
                    context.contentResolver.openOutputStream(uri, "wt")?.use { write(it) } != null
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // no space left, the card taken out, art that can't be read...
                    LumenLog.w(TAG, "Backup not written", e.message)
                    false
                }
                // half a backup is never left to be taken for a whole one
                if (!complete) runCatching { DocumentsContract.deleteDocument(context.contentResolver, uri) }
                complete
            }
            done(written)
        }
    }

    fun onOpened(uri: Uri?) {
        val done = pendingOpen ?: return
        pendingOpen = null
        done(uri?.let { BackupSource { context.contentResolver.openInputStream(it) } })
    }

    override fun save(name: String, write: suspend (OutputStream) -> Unit, done: (Boolean) -> Unit): Boolean {
        val launcher = createLauncher ?: return false
        pendingSave = write to done
        return try {
            launcher.launch(name)
            true
        } catch (_: ActivityNotFoundException) {
            pendingSave = null
            false
        }
    }

    override fun open(done: (BackupSource?) -> Unit): Boolean {
        val launcher = openLauncher ?: return false
        pendingOpen = done
        return try {
            launcher.launch(arrayOf("application/json", "text/plain", "application/octet-stream", "application/zip", "application/x-zip-compressed"))
            true
        } catch (_: ActivityNotFoundException) {
            pendingOpen = null
            false
        }
    }

    companion object {
        private const val TAG = "LumenBackup"
    }
}
