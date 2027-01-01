package dev.odinportal.lumen.home.update

import android.content.Context
import android.content.SharedPreferences
import dev.odinportal.lumen.core.diagnostics.LumenLog
import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.core.retro.EmulatorFiles
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.zip.ZipInputStream

/** The core being installed, by name, and how far its download is. */
data class CoreStep(val name: String, val progress: Float)

/** How installing cores ended: how many were, and the names of those that weren't. */
data class CoresEnd(val installed: Int, val failed: List<String>)

/**
 * LumenDo (user, 2027-01-01): the RetroArch cores the player's games use, downloaded from RetroArch's own server, where its
 * own Core Downloader gets them, and put with its others. Only ones that aren't there: RetroArch updates them itself.
 */
class RetroArchCores(
    /** RetroArch's cores, each file's name to its size; null when its folder can't be read, or isn't there yet. */
    private val installed: suspend (String) -> Map<String, Long>?,
    private val files: EmulatorFiles,
    /** The emulators the library's games play in (`com.retroarch.aarch64/mgba`). */
    private val inUse: () -> Collection<String>,
    private val prefs: () -> SharedPreferences,
    /** A core's zip, by its address. */
    private val download: suspend (String, (Float) -> Unit) -> File,
) {
    private val mutableStep = MutableStateFlow<CoreStep?>(null)
    val step: StateFlow<CoreStep?> = mutableStep
    private val oneAtATime = Mutex()

    /** The cores [packageName]'s games need and it doesn't have; null when that can't be told. */
    suspend fun missing(packageName: String): List<String>? {
        if (packageName !in SUPPORTED) return null
        val there = installed(packageName) ?: return null
        val wanted = inUse().filter { it.startsWith("$packageName/") }.map { it.substringAfter('/') }.distinct().filter(NAME::matches)
        return wanted.filter { core -> there[fileOf(core)].let { size -> size == null || size != cut(packageName, core, size) } }
    }

    suspend fun install(packageName: String, cores: List<String>): CoresEnd? {
        if (!oneAtATime.tryLock()) return null
        try {
            val failed = cores.filterNot { installOne(packageName, it) }
            return CoresEnd(cores.size - failed.size, failed.map(::nameOf))
        } finally {
            mutableStep.value = null
            oneAtATime.unlock()
        }
    }

    private suspend fun installOne(packageName: String, core: String): Boolean {
        val name = nameOf(core)
        mutableStep.value = CoreStep(name, 0f)
        return try {
            val zip = download("$SERVER${fileOf(core)}.zip") { mutableStep.value = CoreStep(name, it) }
            val file = withContext(Dispatchers.IO) { unzip(zip, fileOf(core)) }
            try {
                // told apart from a whole one, should the copy be cut short
                prefs().edit().putLong(key(packageName, core), file.length()).apply()
                files.copy(listOf(file.path to "/data/user/0/$packageName/cores/${file.name}"))
                val whole = installed(packageName)?.get(file.name) == file.length()
                if (whole) prefs().edit().remove(key(packageName, core)).apply()
                whole
            } finally {
                file.delete()
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (e: Exception) {
            LumenLog.w("LumenEmulators", "$name not installed", e.message)
            false
        }
    }

    /** The whole size of a core whose copy never showed whole, or [size] for any other. */
    private fun cut(packageName: String, core: String, size: Long): Long = prefs().getLong(key(packageName, core), size)

    private fun key(packageName: String, core: String) = "core:$packageName/$core"

    companion object {
        private const val SERVER = "https://buildbot.libretro.com/nightly/android/latest/arm64-v8a/"
        private val NAME = Regex("[a-z0-9_-]+")
        private const val MAX_CORE_BYTES = 512L * 1024 * 1024

        /** The 64-bit ones, which that server folder is for. */
        private val SUPPORTED = setOf("com.retroarch.aarch64", "com.retroarch")

        internal fun fileOf(core: String) = "${core}_libretro_android.so"

        private fun nameOf(core: String) = Emulation.emulatorName("com.retroarch/$core").substringAfter("· ")

        /** The file [name] out of [zip], beside it; reading it to its end checks it against the zip's own sum. */
        internal fun unzip(zip: File, name: String): File {
            val target = File(zip.parentFile, name)
            ZipInputStream(zip.inputStream().buffered()).use { input ->
                generateSequence { input.nextEntry }.firstOrNull { it.name == name } ?: throw IOException("$name isn't in its zip")
                target.outputStream().use { output ->
                    val buffer = ByteArray(64 * 1024)
                    var total = 0L
                    while (true) {
                        val n = input.read(buffer)
                        if (n < 0) break
                        total += n
                        if (total > MAX_CORE_BYTES) throw IOException("$name is too large")
                        output.write(buffer, 0, n)
                    }
                }
            }
            zip.delete()
            return target
        }

        fun onDevice(
            context: Context,
            userAgent: String,
            installed: suspend (String) -> Map<String, Long>?,
            files: EmulatorFiles,
            inUse: () -> Collection<String>,
        ) = RetroArchCores(installed, files, inUse, { context.getSharedPreferences("emulator_installs", Context.MODE_PRIVATE) }) { url, progress ->
            downloadRelease(context, userAgent, "cores", url, "core.zip", progress)
        }
    }
}
