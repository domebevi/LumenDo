package dev.odinportal.lumen.core.metadata

import dev.odinportal.lumen.core.diagnostics.LumenLog
import android.graphics.Bitmap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import org.json.JSONException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * What every provider's text and pictures are downloaded with. [http] already waits while ingest is paused and stops when
 * downloads are no longer allowed; [gate] does the same for the player's own server ([serverArt]).
 */
internal class MetadataFetch(
    private val http: MetadataHttp,
    private val serverArt: ServerArtSource?,
    private val gate: suspend () -> Unit,
) {
    suspend fun fetch(url: String, headers: Map<String, String> = emptyMap(), maxBytes: Int = MetadataHttp.MAX_JSON_BYTES): ByteArray {
        if (!ServerArt.isServerUrl(url)) return http.get(url, headers, maxBytes)
        gate()
        return serverArt?.bytes(url, maxBytes) ?: throw HttpNotFoundException(url, 404)
    }

    suspend fun fetchText(url: String, headers: Map<String, String> = emptyMap()): String =
        String(fetch(url, headers), Charsets.UTF_8)

    suspend fun fetchTextOrNull(url: String, headers: Map<String, String> = emptyMap()): String? = try {
        fetchText(url, headers)
    } catch (_: HttpNotFoundException) {
        null
    }

    /**
     * [block], or null when it fails for any reason but the network being down: an extra (a screenshot, a trailer poster,
     * a SteamGridDB gap fill) that fails once never costs the game its cover. The network being down still stops the
     * game, so the queue waits for it instead of storing a game without its pictures.
     */
    suspend fun <T> optional(what: String, block: suspend () -> T?): T? = try {
        block()
    } catch (e: CancellationException) {
        throw e
    } catch (e: IOException) {
        if (isOffline(e)) throw e
        LumenLog.w(METADATA_TAG, "$what failed", e.message)
        null
    } catch (e: JSONException) {
        LumenLog.w(METADATA_TAG, "$what failed", e.message)
        null
    }

    /** The first URL that downloads and decodes. A 404/403 moves on to the next; anything else is a transient failure. */
    suspend fun downloadFirst(urls: List<String>, target: Derivative): Bitmap? {
        for (url in urls) {
            val bytes = try {
                fetch(url, maxBytes = MetadataHttp.MAX_IMAGE_BYTES)
            } catch (_: HttpNotFoundException) {
                continue
            }
            val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) continue
            val size = ArtMath.decodeTarget(bounds.outWidth, bounds.outHeight, target)
            val bitmap = ArtProcessor.decode(bytes, size.width, size.height) ?: continue
            // a logo with no clear background would draw a box over the art: try the next one
            if (target == Derivative.LOGO && !ArtProcessor.isSeeThrough(bitmap)) {
                bitmap.recycle()
                continue
            }
            return bitmap
        }
        return null
    }

    /**
     * The first of [urls] that is a picture, going round from [start] (Next square art's pick), with its place in [urls];
     * at most [MAX_CANDIDATES] are tried.
     */
    suspend fun downloadFrom(urls: List<String>, start: Int, target: Derivative): IndexedValue<Bitmap>? {
        val from = start.mod(urls.size)
        for (step in 0 until minOf(urls.size, MAX_CANDIDATES)) {
            val index = (from + step) % urls.size
            downloadFirst(listOf(urls[index]), target)?.let { return IndexedValue(index, it) }
        }
        return null
    }
}

/** A failure saying the device couldn't reach the network at all, rather than one provider failing. */
internal fun isOffline(e: Throwable): Boolean {
    var cause: Throwable? = e
    while (cause != null) {
        if (cause is UnknownHostException || cause is ConnectException || cause is NoRouteToHostException) return true
        if (cause is SocketTimeoutException && cause.message?.contains("connect", ignoreCase = true) == true) return true
        cause = cause.cause
    }
    return false
}

/** How many pictures of a kind are tried before the next source. */
internal const val MAX_CANDIDATES = 3

internal const val METADATA_TAG = "LumenMetadata"
