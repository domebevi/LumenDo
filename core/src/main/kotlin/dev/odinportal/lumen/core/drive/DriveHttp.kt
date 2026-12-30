package dev.odinportal.lumen.core.drive

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One request to Google Drive; the answer comes whole, whatever its status. */
fun interface DriveHttp {
    suspend fun send(request: Request): Response

    class Request(
        val method: String,
        val url: String,
        val headers: Map<String, String> = emptyMap(),
        val body: ByteArray? = null,
        val maxBytes: Int = MAX_JSON_BYTES,
    )

    class Response(val status: Int, val body: ByteArray, val location: String? = null)

    companion object {
        const val MAX_JSON_BYTES = 1024 * 1024
        const val HOST = "www.googleapis.com"
    }
}

/** HTTPS to Google's API host only: every request carries the player's access token. */
class UrlConnectionDriveHttp(
    private val openConnection: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) : DriveHttp {
    override suspend fun send(request: DriveHttp.Request): DriveHttp.Response = withContext(Dispatchers.IO) {
        val url = URL(request.url)
        require(url.protocol == "https" && url.host == DriveHttp.HOST) { "Not Google Drive: ${url.host}" }
        val connection = openConnection(url)
        try {
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.requestMethod = request.method
            request.headers.forEach { (key, value) -> connection.setRequestProperty(key, value) }
            request.body?.let { body ->
                connection.doOutput = true
                connection.setFixedLengthStreamingMode(body.size)
                connection.outputStream.use { it.write(body) }
            }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            DriveHttp.Response(status, stream?.use { readCapped(it, request.maxBytes) } ?: ByteArray(0), connection.getHeaderField("Location"))
        } finally {
            connection.disconnect()
        }
    }

    private fun readCapped(stream: java.io.InputStream, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16_384)
        while (true) {
            val n = stream.read(buffer)
            if (n < 0) break
            if (out.size() + n > maxBytes) throw IOException("Google Drive's file is too big.")
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    private companion object {
        // a game waits for its saves at most 15 seconds: an answer this late is no use
        const val CONNECT_TIMEOUT_MS = 6_000
        const val READ_TIMEOUT_MS = 12_000
    }
}
