package dev.odinportal.lumen.core.screenscraper

import android.content.Context
import dev.odinportal.lumen.core.db.GameEntity
import dev.odinportal.lumen.core.diagnostics.LumenLog
import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.core.metadata.HttpNotFoundException
import dev.odinportal.lumen.core.metadata.SealedStorage
import dev.odinportal.lumen.core.metadata.SecretCipher
import dev.odinportal.lumen.core.metadata.ServerArt
import dev.odinportal.lumen.core.metadata.ServerArtSource
import dev.odinportal.lumen.core.retro.RomFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.GeneralSecurityException
import java.time.Instant
import java.time.ZoneId
import java.util.zip.CRC32

/** What Settings shows of ScreenScraper. */
data class ScreenScraperState(
    val loaded: Boolean = false,
    val user: String? = null,
    val quota: ScreenScraperQuota? = null,
    /** Why it gives nothing now; null while it answers. */
    val problem: String? = null,
)

/** The player's ScreenScraper logins, sealed like the RomM server's. */
class ScreenScraperStore(private val cipher: SecretCipher, private val storage: SealedStorage) {
    suspend fun load(): ScreenScraperLogin? {
        val sealed = storage.read(NAME) ?: return null
        return try {
            val json = JSONObject(String(cipher.decrypt(sealed), Charsets.UTF_8))
            ScreenScraperLogin(json.getString("user"), json.getString("password"), json.getString("devId"), json.getString("devPassword"))
        } catch (_: GeneralSecurityException) {
            null
        } catch (_: JSONException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    suspend fun save(login: ScreenScraperLogin?) {
        if (login == null) return storage.write(NAME, null)
        val json = JSONObject().put("user", login.user).put("password", login.password).put("devId", login.devId).put("devPassword", login.devPassword)
        storage.write(NAME, cipher.encrypt(json.toString().toByteArray(Charsets.UTF_8)))
    }

    private companion object {
        const val NAME = "screenscraper"
    }
}

/** One GET; its answer's status and body are read by the caller. */
interface ScreenScraperHttp {
    fun <T> get(url: String, read: (status: Int, body: InputStream) -> T): T
}

/** HTTPS only. The logins are in the address, as ScreenScraper wants them: no address is ever put in an error or the log. */
class ScreenScraperConnection(private val userAgent: String) : ScreenScraperHttp {
    override fun <T> get(url: String, read: (status: Int, body: InputStream) -> T): T {
        var address = URL(url)
        repeat(MAX_REDIRECTS) {
            val (next, answer) = once(address, read)
            if (next == null) {
                @Suppress("UNCHECKED_CAST")
                return answer as T
            }
            address = next
        }
        throw IOException("Too many redirects")
    }

    /** Where [address] sends on to, or what [read] made of its answer. Only ScreenScraper's own servers see the logins. */
    private fun <T> once(address: URL, read: (status: Int, body: InputStream) -> T): Pair<URL?, T?> {
        if (address.protocol != "https" || !ScreenScraperApi.isOwnHost(address.host)) throw IOException("Not ScreenScraper's address")
        val connection = address.openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = CONNECT_TIMEOUT_MS
            connection.readTimeout = READ_TIMEOUT_MS
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.setRequestProperty("User-Agent", userAgent)
            val status = connection.responseCode
            if (status in 301..308) connection.getHeaderField("Location")?.let { return URL(address, it) to null }
            val body = if (status in 200..299) connection.inputStream else connection.errorStream ?: InputStream.nullInputStream()
            return null to body.use { read(status, it) }
        } finally {
            connection.disconnect()
        }
    }

    private companion object {
        const val MAX_REDIRECTS = 4
        const val CONNECT_TIMEOUT_MS = 10_000
        const val READ_TIMEOUT_MS = 60_000
    }
}

/**
 * LumenDo (user, 2027-01-01): the ROMs' covers, backgrounds, logos, videos and details straight from ScreenScraper, with
 * the player's own account and no RomM server. A game is looked up by its file (checksum, size and name), then by its title;
 * a very big file, slow to read whole, by its title only.
 *
 * One request at a time, which is what a free account may do. When ScreenScraper can't answer (the day's requests are
 * used, it is closed or down) the other sources stand in, and the game is owed: asked about again later ([owes]).
 */
class ScreenScraper(
    context: Context,
    private val store: ScreenScraperStore,
    private val http: ScreenScraperHttp,
    private val files: RomFiles,
    private val clock: () -> Long = System::currentTimeMillis,
) : ServerArtSource {
    private val mutable = MutableStateFlow(ScreenScraperState())
    val state: StateFlow<ScreenScraperState> = mutable.asStateFlow()

    private val owed = context.getSharedPreferences(OWED_PREFS, Context.MODE_PRIVATE)
    private val loginLock = Mutex()
    private val requestLock = Mutex()
    private var login: ScreenScraperLogin? = null
    private var loaded = false

    /** Nothing is asked before this: ScreenScraper said no to everything, not to one game. */
    @Volatile private var closedUntil = 0L

    /** The game whose art was last asked for: the pictures fetched after it are its own. */
    @Volatile private var asking: String? = null

    private suspend fun current(): ScreenScraperLogin? = loginLock.withLock {
        if (!loaded) {
            login = store.load()
            loaded = true
            mutable.update { it.copy(loaded = true, user = login?.user) }
        }
        login
    }

    /**
     * Checks the logins with ScreenScraper and keeps them; null when it took them, else why not. An empty developer login
     * keeps the saved one.
     */
    suspend fun connect(user: String, password: String, devId: String, devPassword: String): String? {
        val saved = current()
        val candidate = ScreenScraperLogin(
            user.trim(), password,
            devId.trim().ifEmpty { saved?.devId.orEmpty() },
            devPassword.ifEmpty { saved?.devPassword.orEmpty() },
        )
        val text = when (val answer = ask(ScreenScraperApi.accountUrl(candidate))) {
            is Answer.Text -> answer.text
            Answer.Miss -> return NOT_TAKEN
            is Answer.Closed -> return answer.why
            Answer.Failed -> return NO_ANSWER
        }
        val quota = try {
            if (ScreenScraperApi.parseAccount(text) == null) return NOT_TAKEN
            ScreenScraperApi.parseQuota(text)
        } catch (_: JSONException) {
            return NO_ANSWER
        }
        loginLock.withLock {
            store.save(candidate)
            login = candidate
            loaded = true
        }
        closedUntil = 0L
        mutable.value = ScreenScraperState(loaded = true, user = candidate.user, quota = quota)
        return null
    }

    suspend fun disconnect() {
        loginLock.withLock {
            store.save(null)
            login = null
            loaded = true
        }
        owed.edit().clear().apply()
        closedUntil = 0L
        mutable.value = ScreenScraperState(loaded = true)
    }

    override suspend fun key(): String? = current()?.let { "screenscraper:${it.user}" }

    override fun version(source: String, extras: Map<String, String>): String? = null

    override fun owes(source: String, extras: Map<String, String>): Boolean {
        val (system, file) = ScreenScraperApi.romOf(source, extras) ?: return false
        val debt = debt("$system/$file") ?: return false
        return clock() >= maxOf(debt.again, closedUntil)
    }

    override suspend fun art(game: GameEntity): ServerArt? {
        val (system, file) = ScreenScraperApi.romOf(game.source, game.launchExtras) ?: return null
        val login = current() ?: return null
        val systemId = ScreenScraperApi.systemId(system, file) ?: return null
        val key = "$system/$file"
        asking = key
        if (clock() < closedUntil) return null.also { owe(key) }
        return try {
            val art = printOf(game)?.let { find(ScreenScraperApi.gameUrl(login, systemId, file, it)) }
                ?.let { ScreenScraperApi.parseGame(it, system, file) }
                ?: byTitle(login, systemId, system, file)
            settle(key)
            art
        } catch (_: NoAnswer) {
            owe(key)
            null
        } catch (_: JSONException) {
            LumenLog.w(TAG, "ScreenScraper's answer couldn't be read")
            owe(key)
            null
        }
    }

    /** [game]'s file read whole for its checksum; null when it is too big for that or can't be read. */
    private suspend fun printOf(game: GameEntity): RomPrint? = withContext(Dispatchers.IO) {
        val uri = game.launchExtras[Emulation.EXTRA_DOCUMENT_URI] ?: return@withContext null
        val size = files.info(uri)?.size ?: return@withContext null
        if (size !in 1..MAX_PRINT_BYTES) return@withContext null
        try {
            files.open(uri)?.use { input ->
                val crc = CRC32()
                val buffer = ByteArray(1024 * 1024)
                while (true) {
                    ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    crc.update(buffer, 0, read)
                }
                RomPrint("%08X".format(crc.value), size)
            }
        } catch (_: IOException) {
            null
        }
    }

    private suspend fun byTitle(login: ScreenScraperLogin, systemId: Int, system: String, file: String): ServerArt? {
        val title = Emulation.titleOf(file)
        val id = find(ScreenScraperApi.searchUrl(login, systemId, title))?.let { ScreenScraperApi.parseSearch(it, title) } ?: return null
        return find(ScreenScraperApi.gameByIdUrl(login, id))?.let { ScreenScraperApi.parseGame(it, system, file) }
    }

    /** The answer's text, null when ScreenScraper knows no such game. */
    private suspend fun find(url: String): String? = when (val answer = ask(url)) {
        is Answer.Text -> {
            val quota = runCatching { ScreenScraperApi.parseQuota(answer.text) }.getOrNull()
            mutable.update { it.copy(quota = quota ?: it.quota, problem = null) }
            answer.text
        }
        Answer.Miss -> null
        is Answer.Closed -> {
            closedUntil = answer.until
            mutable.update { it.copy(problem = answer.why) }
            LumenLog.w(TAG, answer.why)
            throw NoAnswer()
        }
        Answer.Failed -> {
            closedUntil = clock() + SHORT_WAIT_MS
            throw NoAnswer()
        }
    }

    override suspend fun bytes(url: String, maxBytes: Int): ByteArray? {
        if (!ScreenScraperApi.isMedia(url)) return null
        return media(url) { input -> ByteArrayOutputStream().also { copy(input, it, maxBytes.toLong()) }.toByteArray() }
            ?: throw HttpNotFoundException("ScreenScraper media", 404)
    }

    override suspend fun saveVideo(url: String, file: File, maxBytes: Long): Boolean {
        if (!ScreenScraperApi.isMedia(url)) return false
        val saved = media(url) { input -> file.outputStream().use { copy(input, it, maxBytes) } } != null && isMp4(file)
        if (!saved) file.delete()
        return saved
    }

    /** A picture or video; null when there is none. One that couldn't be fetched leaves its game owed, never without the other sources' art. */
    private suspend fun <T : Any> media(reference: String, read: (InputStream) -> T): T? {
        val url = current()?.let { ScreenScraperApi.mediaUrl(reference, it) } ?: return null
        val got = if (clock() < closedUntil) {
            null
        } else {
            try {
                request(url) { status, body ->
                    when {
                        status in 200..299 -> read(body)
                        status == 404 -> MISSING
                        else -> null.also { if (status == QUOTA_USED) closeForToday() }
                    }
                }
            } catch (e: IOException) {
                LumenLog.w(TAG, "ScreenScraper media failed", e.javaClass.simpleName)
                null
            }
        }
        if (got == null) asking?.let(::owe)
        @Suppress("UNCHECKED_CAST")
        return if (got === MISSING) null else got as T?
    }

    private fun closeForToday() {
        closedUntil = nextDay(clock())
        mutable.update { it.copy(problem = QUOTA) }
    }

    private sealed interface Answer {
        class Text(val text: String) : Answer

        /** No such game. */
        data object Miss : Answer

        /** No to any request until [until]. */
        class Closed(val why: String, val until: Long) : Answer

        /** No connection, or an error of ScreenScraper's own. */
        data object Failed : Answer
    }

    private class NoAnswer : Exception()

    /** The statuses are the ones ScreenScraper's API page lists. */
    private suspend fun ask(url: String): Answer {
        repeat(2) { attempt ->
            val (status, text) = try {
                request(url) { status, body -> status to ByteArrayOutputStream().also { copy(body, it, MAX_TEXT_BYTES) }.toString("UTF-8") }
            } catch (e: IOException) {
                LumenLog.w(TAG, "ScreenScraper didn't answer", e.javaClass.simpleName)
                return Answer.Failed
            }
            val later = clock() + LONG_WAIT_MS
            return when {
                // a refused login can come as a normal answer with this text
                status == 403 || text.contains("Erreur de login", ignoreCase = true) -> Answer.Closed(NOT_TAKEN, later)
                status in 200..299 -> Answer.Text(text)
                // 431: no such game, and too many unknown files asked about today
                status == 400 || status == 404 || status == 431 -> Answer.Miss
                status == 401 || status == 423 -> Answer.Closed("ScreenScraper is closed for now.", later)
                status == 426 -> Answer.Closed("ScreenScraper no longer accepts this version of LumenDo.", later)
                status == QUOTA_USED -> Answer.Closed(QUOTA, nextDay(clock()))
                status == 429 && attempt == 0 -> {
                    delay(TOO_FAST_WAIT_MS)
                    return@repeat
                }
                else -> Answer.Failed
            }
        }
        return Answer.Failed
    }

    private suspend fun <T> request(url: String, read: (Int, InputStream) -> T): T =
        requestLock.withLock { withContext(Dispatchers.IO) { http.get(url, read) } }

    private class Debt(val tries: Int, val again: Long)

    private fun debt(key: String): Debt? =
        owed.getString(key, null)?.split('|')?.takeIf { it.size == 2 }?.let { Debt(it[0].toIntOrNull() ?: return null, it[1].toLongOrNull() ?: return null) }

    /** [key]'s art is asked for again in an hour, then after twice as long each time, at most a week. */
    private fun owe(key: String) {
        val debt = debt(key)
        // the same visit's next picture
        if (debt != null && debt.again != Long.MAX_VALUE && debt.again > clock()) return
        val tries = debt?.tries ?: 0
        val wait = (LONG_WAIT_MS shl tries.coerceAtMost(8)).coerceAtMost(MAX_WAIT_MS)
        owed.edit().putString(key, "${tries + 1}|${clock() + wait}").apply()
    }

    /** ScreenScraper answered for [key]. The tries stay, so pictures that keep failing are asked for less and less. */
    private fun settle(key: String) {
        val debt = debt(key) ?: return
        owed.edit().putString(key, "${debt.tries}|${Long.MAX_VALUE}").apply()
    }

    private fun copy(input: InputStream, output: java.io.OutputStream, maxBytes: Long) {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) return
            total += read
            if (total > maxBytes) throw IOException("Too large")
            output.write(buffer, 0, read)
        }
    }

    /** ScreenScraper answers a missing video with a line of text. */
    private fun isMp4(file: File): Boolean {
        val head = ByteArray(8)
        val read = file.inputStream().use { it.read(head) }
        return read == 8 && String(head, 4, 4, Charsets.ISO_8859_1) == "ftyp"
    }

    internal companion object {
        private const val TAG = "LumenScreenScraper"
        private const val OWED_PREFS = "lumendo_screenscraper"
        private const val QUOTA_USED = 430
        private const val MAX_PRINT_BYTES = 2L * 1024 * 1024 * 1024
        private const val MAX_TEXT_BYTES = 8L * 1024 * 1024
        private const val SHORT_WAIT_MS = 10 * 60_000L
        private const val LONG_WAIT_MS = 60 * 60_000L
        private const val MAX_WAIT_MS = 7 * 24 * 60 * 60_000L
        private const val TOO_FAST_WAIT_MS = 30_000L
        private val MISSING = Any()

        const val NOT_TAKEN = "ScreenScraper didn't take the login. Check the account and the developer login."
        const val NO_ANSWER = "ScreenScraper didn't answer. Try again later."
        const val QUOTA = "Today's ScreenScraper requests are used up. The rest comes tomorrow."

        /** ScreenScraper counts the days in France. */
        fun nextDay(now: Long): Long {
            val zone = ZoneId.of("Europe/Paris")
            return Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        }
    }
}

/** LumenDo: the player's RomM server first, then ScreenScraper for what it lacks. Covers go back to the server only. */
class RomArtSources(private val server: ServerArtSource, private val scraper: ServerArtSource) : ServerArtSource {
    override suspend fun key(): String? = listOfNotNull(server.key(), scraper.key()).joinToString("\n").ifEmpty { null }

    override fun version(source: String, extras: Map<String, String>): String? = server.version(source, extras)

    override fun owes(source: String, extras: Map<String, String>): Boolean = scraper.owes(source, extras)

    override suspend fun art(game: GameEntity): ServerArt? {
        val own = server.art(game)
        // a game the server has whole costs no ScreenScraper request
        if (own != null && own.coverUrls.isNotEmpty() && own.heroUrls.isNotEmpty() && own.logoUrls.isNotEmpty() && own.videoUrl != null) return own
        val scraped = scraper.art(game) ?: return own
        return own?.over(scraped) ?: scraped
    }

    private fun of(url: String) = if (ScreenScraperApi.isMedia(url)) scraper else server

    override suspend fun bytes(url: String, maxBytes: Int): ByteArray? = of(url).bytes(url, maxBytes)

    override suspend fun saveVideo(url: String, file: File, maxBytes: Long): Boolean = of(url).saveVideo(url, file, maxBytes)

    override suspend fun sendCover(game: GameEntity, webp: ByteArray) = server.sendCover(game, webp)
}
