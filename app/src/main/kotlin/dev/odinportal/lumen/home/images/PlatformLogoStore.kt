package dev.odinportal.lumen.home.images

import android.content.Context
import android.graphics.BitmapFactory
import android.net.Uri
import dev.odinportal.lumen.core.metadata.ArtProcessor
import dev.odinportal.lumen.core.metadata.MetadataHttp
import dev.odinportal.lumen.home.shell.PlatformLogos
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/**
 * LumenDo (user, 2026-12-20): the platforms' logos as `platform_logos/<system>.webp` in LumenDo's own storage, fitted
 * into [MAX_WIDTH] x [MAX_HEIGHT] with their transparency kept. From a picture the player picks, or the logo the RomM
 * server has (an IGDB picture, fetched through [http], which only reaches the art hosts LumenDo allows).
 */
class PlatformLogoStore(
    private val context: Context,
    private val dir: File,
    private val http: MetadataHttp,
    private val romMLogoUrl: suspend (String) -> String?,
) : PlatformLogos {
    private val state = MutableStateFlow(read())
    override val logos: StateFlow<Map<String, String>> = state

    override suspend fun fromPicture(system: String, picture: String): Boolean = withContext(Dispatchers.IO) {
        val bytes = try {
            context.contentResolver.openInputStream(Uri.parse(picture))?.use { it.readNBytes(MAX_BYTES) }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
        bytes != null && keep(system, bytes)
    }

    override suspend fun fromRomM(system: String): Boolean = withContext(Dispatchers.IO) {
        try {
            val url = romMLogoUrl(system) ?: return@withContext false
            keep(system, http.get(url, maxBytes = MAX_BYTES))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
    }

    override suspend fun remove(system: String) = withContext(Dispatchers.IO) {
        fileOf(system)?.delete()
        state.value = read()
    }

    private fun keep(system: String, bytes: ByteArray): Boolean {
        val target = fileOf(system) ?: return false
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false
        val source = ArtProcessor.decode(bytes, MAX_WIDTH, MAX_HEIGHT) ?: return false
        dir.mkdirs()
        ArtProcessor.writeWebp(ArtProcessor.fitTo(source, MAX_WIDTH, MAX_HEIGHT), target, alpha = true)
        state.value = read()
        return true
    }

    /** Only a system id names a file: letters, digits and `_`. */
    private fun fileOf(system: String): File? = system.takeIf { platformLogoNameOk(it) }?.let { File(dir, "$it.webp") }

    private fun read(): Map<String, String> = dir.listFiles().orEmpty()
        .filter { it.isFile && it.name.endsWith(".webp") }
        .associate { it.name.removeSuffix(".webp") to "${Uri.fromFile(it)}?v=${it.lastModified()}" }

    companion object {
        const val MAX_WIDTH = 512
        const val MAX_HEIGHT = 256
        private const val MAX_BYTES = 8 * 1024 * 1024
    }
}

internal fun platformLogoNameOk(system: String): Boolean = system.isNotEmpty() && system.all { it.isLetterOrDigit() || it == '_' }
