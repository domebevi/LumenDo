package dev.odinportal.lumen.home.update

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageInstaller
import android.os.Build
import dev.odinportal.lumen.core.diagnostics.LumenLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** What is going on with an app being installed. */
sealed interface InstallStep {
    data object Looking : InstallStep
    data class Downloading(val progress: Float) : InstallStep

    /** Android has it, and asks the player when it has to. */
    data object HandedOver : InstallStep
}

/** How an install ended, in a few words for a notice. */
data class InstallEnd(val app: CatalogApp, val done: Boolean, val words: String, val cancelled: Boolean = false)

/** LumenDo (user, 2027-01-01): the recommended emulators downloaded from their makers and installed, one at a time. */
interface EmulatorInstalls {
    /** The app being installed, by package; none when empty. */
    val steps: StateFlow<Map<String, InstallStep>>

    /** The installed ones with a newer version, by package, as last looked up. */
    val updates: StateFlow<Set<String>> get() = NO_UPDATES

    /** Looks for newer versions once a day; [onNew] with the ones not told about before. Nothing is installed. */
    suspend fun lookForUpdates(onNew: (List<CatalogApp>) -> Unit) = Unit

    /** [packageName]'s version, or null when it isn't installed. */
    fun installedVersion(packageName: String): String?

    /** Whether the player cancelled [packageName]'s install, and hasn't asked for it since: it isn't offered with the others again. */
    fun isPassed(packageName: String): Boolean = false

    /** Installs [app], or its newest version over the one there. [onEnd] says how it went. */
    fun install(app: CatalogApp, onEnd: (InstallEnd) -> Unit)

    companion object {
        private val NO_UPDATES = MutableStateFlow(emptySet<String>())
    }
}

class AndroidEmulatorInstalls(private val context: Context, private val userAgent: String, private val scope: CoroutineScope) : EmulatorInstalls {
    private val mutableSteps = MutableStateFlow<Map<String, InstallStep>>(emptyMap())
    override val steps: StateFlow<Map<String, InstallStep>> = mutableSteps

    private val mutableUpdates = MutableStateFlow<Set<String>>(emptySet())
    override val updates: StateFlow<Set<String>> = mutableUpdates

    /** The release each app was last installed from here: an app's own version is often written another way. */
    private val prefs: SharedPreferences by lazy { context.getSharedPreferences("emulator_installs", Context.MODE_PRIVATE) }
    private var onEnd: ((InstallEnd) -> Unit)? = null
    private var release: AppRelease? = null
    private val apks = ApkInstaller(context, userAgent, "emulators") { packageName, status ->
        val app = EmulatorCatalog.of(packageName)
        if (app != null) {
            val done = status == PackageInstaller.STATUS_SUCCESS
            if (done) release?.let { prefs.edit().putString(packageName, it.version).putString(NEWEST + packageName, it.version).remove(UPDATE + packageName).apply() }
            if (done) mutableUpdates.update { it - packageName }
            end(app, done, if (done) "Installed. Open it once to set it up." else installRefusal(status), cancelled = status == PackageInstaller.STATUS_FAILURE_ABORTED)
        }
    }

    override fun installedVersion(packageName: String): String? =
        runCatching { context.packageManager.getPackageInfo(packageName, 0).versionName.orEmpty() }.getOrNull()

    override fun isPassed(packageName: String): Boolean = prefs.getBoolean(PASSED + packageName, false)

    override fun install(app: CatalogApp, onEnd: (InstallEnd) -> Unit) {
        if (mutableSteps.value.isNotEmpty()) {
            // one waiting for Android's answer may never get it (its question was left): another press starts again
            if (mutableSteps.value.values.any { it != InstallStep.HandedOver }) return
            mutableSteps.value = emptyMap()
        }
        this.onEnd = onEnd
        prefs.edit().remove(PASSED + app.packageName).apply()
        step(app, InstallStep.Looking)
        scope.launch {
            try {
                val newest = withContext(Dispatchers.IO) { EmulatorCatalog.release(app, get(app.source.api), Build.VERSION.SDK_INT) }
                when {
                    newest == null -> end(app, false, "No version for this device was found.")
                    isIn(app, newest) -> end(app, true, "Up to date")
                    else -> {
                        release = newest
                        step(app, InstallStep.Downloading(0f))
                        val apk = apks.download(newest.apkUrl, "${app.packageName}.apk") { step(app, InstallStep.Downloading(it)) }
                        step(app, InstallStep.HandedOver)
                        if (!withContext(Dispatchers.IO) { apks.install(apk, app.packageName) }) {
                            end(app, false, "Android didn't take it. Allow LumenDo to install apps, then try again.")
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                LumenLog.w("LumenEmulators", "${app.name} not installed", e.message)
                end(app, false, "The download didn't finish. Try again in a moment.")
            }
        }
    }

    override suspend fun lookForUpdates(onNew: (List<CatalogApp>) -> Unit) {
        val now = System.currentTimeMillis()
        val installed = EmulatorCatalog.apps.filter { installedVersion(it.packageName) != null }
        if (now - prefs.getLong(LOOKED_AT, 0L) >= DAY_MILLIS) {
            prefs.edit().putLong(LOOKED_AT, now).apply()
            val new = installed.filter { app ->
                val newest = try {
                    withContext(Dispatchers.IO) { EmulatorCatalog.release(app, get(app.source.api), Build.VERSION.SDK_INT) }?.version ?: return@filter false
                } catch (_: IOException) {
                    return@filter false
                }
                val before = prefs.getString(NEWEST + app.packageName, null)
                val older = EmulatorCatalog.isOlder(installedVersion(app.packageName).orEmpty(), prefs.getString(app.packageName, null), before, newest)
                prefs.edit().putString(NEWEST + app.packageName, newest).putBoolean(UPDATE + app.packageName, older).apply()
                older && before != newest
            }
            if (new.isNotEmpty()) onNew(new)
        }
        mutableUpdates.value = installed.map { it.packageName }.filter { prefs.getBoolean(UPDATE + it, false) }.toSet()
    }

    private fun isIn(app: CatalogApp, release: AppRelease): Boolean {
        val version = installedVersion(app.packageName) ?: return false
        // RetroArch calls itself `1.22.2_GIT`
        return version.removePrefix("v").substringBefore('_') == release.version.removePrefix("v") || prefs.getString(app.packageName, null) == release.version
    }

    private fun step(app: CatalogApp, step: InstallStep) = mutableSteps.update { mapOf(app.packageName to step) }

    private fun end(app: CatalogApp, done: Boolean, words: String, cancelled: Boolean = false) {
        if (cancelled) prefs.edit().putBoolean(PASSED + app.packageName, true).apply()
        mutableSteps.value = emptyMap()
        // it may start the next install, which has its own
        val tell = onEnd
        onEnd = null
        tell?.invoke(InstallEnd(app, done, words, cancelled))
    }

    private fun get(url: String): String {
        val connection = URL(url).openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("User-Agent", userAgent)
            if (connection.responseCode != 200) throw IOException("HTTP ${connection.responseCode}")
            return connection.inputStream.use(::readReleaseJson)
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val PASSED = "passed:"
        const val NEWEST = "newest:"
        const val UPDATE = "update:"
        const val LOOKED_AT = "looked_at"
        const val DAY_MILLIS = 24 * 60 * 60 * 1000L
    }
}

/** Android's answer to an install it didn't do. */
internal fun installRefusal(status: Int): String = when (status) {
    PackageInstaller.STATUS_FAILURE_ABORTED -> "The install was cancelled."
    PackageInstaller.STATUS_FAILURE_CONFLICT -> "The one you have comes from elsewhere, so Android kept it."
    PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "It doesn't run on this device."
    PackageInstaller.STATUS_FAILURE_STORAGE -> "There isn't enough space for it."
    else -> "Android didn't install it."
}
