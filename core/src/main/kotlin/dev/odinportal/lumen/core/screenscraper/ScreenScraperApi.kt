package dev.odinportal.lumen.core.screenscraper

import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.core.library.GameSource
import dev.odinportal.lumen.core.metadata.ServerArt
import dev.odinportal.lumen.core.metadata.TitleMatcher
import dev.odinportal.lumen.core.romm.RomMApi
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.net.URI
import java.net.URISyntaxException
import java.net.URLEncoder
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * The player's ScreenScraper account, and the developer login every request needs beside it. ScreenScraper gives the
 * second to a person who asks on its forum; LumenDo's code and APK are public, so it is typed on the device, never built in.
 */
data class ScreenScraperLogin(val user: String, val password: String, val devId: String, val devPassword: String) {
    override fun toString(): String = "ScreenScraperLogin"
}

/** What tells a ROM file apart: its CRC-32 (eight capital hex digits) and its size. */
data class RomPrint(val crc: String, val size: Long)

/** What the account may still ask today; null when ScreenScraper didn't say. */
data class ScreenScraperQuota(val usedToday: Int?, val perDay: Int?)

/**
 * ScreenScraper's API v2 (`https://api.screenscraper.fr/webapi2.php`, read on 2027-01-01; for apps that are free and
 * public), its JSON as RomM 5.4.1 reads it
 * (`adapters/services/screenscraper.py`, `handler/metadata/ss_handler.py`).
 */
object ScreenScraperApi {
    private const val BASE = "https://api.screenscraper.fr/api2/"
    private const val SOFTWARE = "LumenDo"

    /** A picture or video of ScreenScraper's in a [ServerArt]: its address without the logins, which are added when it is fetched. */
    const val MEDIA_PREFIX = ServerArt.URL_PREFIX + "screenscraper:"

    private val LOGIN_PARAMETERS = setOf("devid", "devpassword", "softname", "ssid", "sspassword")

    /** ScreenScraper's numbers for the systems LumenDo plays. */
    private val SYSTEMS = mapOf(
        "nes" to 3, "snes" to 4, "n64" to 14, "gb" to 9, "gbc" to 10, "gba" to 12, "nds" to 15, "switch" to 225, "n3ds" to 17,
        "gc" to 13, "wii" to 16, "psx" to 57, "ps2" to 58, "psp" to 61, "megadrive" to 1, "mastersystem" to 2, "gamegear" to 21,
        "segacd" to 20, "dreamcast" to 23, "pcengine" to 31, "atari2600" to 26, "arcade" to 75, "ngp" to 25, "wonderswan" to 45,
    )

    /** One of LumenDo's systems that is two of ScreenScraper's, told apart by the file's type. */
    private val SYSTEMS_BY_TYPE = mapOf(
        "nes/fds" to 106, "pcengine/chd" to 114, "pcengine/cue" to 114, "ngp/ngc" to 82, "wonderswan/wsc" to 46,
    )

    /**
     * The systems whose boxes stand upright like LumenDo's covers. The others' (a square CD case, a wide cartridge box)
     * would lose their sides, so they only stand in when no other source has a cover.
     */
    private val UPRIGHT_BOXES = setOf("nes", "switch", "gc", "wii", "ps2", "psp", "megadrive", "mastersystem", "gamegear", "segacd", "atari2600")

    private val DISC_TYPES = setOf("iso", "cue", "chd", "gdi", "cdi")

    fun systemId(system: String, fileName: String): Int? = SYSTEMS_BY_TYPE["$system/${typeOf(fileName)}"] ?: SYSTEMS[system]

    private fun typeOf(fileName: String) = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)

    fun accountUrl(login: ScreenScraperLogin): String = url("ssuserInfos.php", login)

    /** The game [fileName] is, by its checksum or its name. ScreenScraper's rules want a checksum and the size with every file. */
    fun gameUrl(login: ScreenScraperLogin, systemId: Int, fileName: String, print: RomPrint): String = url(
        "jeuInfos.php", login,
        "systemeid" to systemId.toString(),
        "romtype" to if (typeOf(fileName) in DISC_TYPES) "iso" else "rom",
        "romnom" to fileName,
        "crc" to print.crc,
        "romtaille" to print.size.toString(),
    )

    fun gameByIdUrl(login: ScreenScraperLogin, gameId: String): String = url("jeuInfos.php", login, "gameid" to gameId)

    fun searchUrl(login: ScreenScraperLogin, systemId: Int, title: String): String =
        url("jeuRecherche.php", login, "systemeid" to systemId.toString(), "recherche" to title)

    private fun url(page: String, login: ScreenScraperLogin, vararg parameters: Pair<String, String>): String =
        "$BASE$page?" + query(loginParameters(login) + ("output" to "json") + parameters)

    private fun loginParameters(login: ScreenScraperLogin): List<Pair<String, String>> = listOf(
        "devid" to login.devId, "devpassword" to login.devPassword, "softname" to SOFTWARE,
        "ssid" to login.user, "sspassword" to login.password,
    )

    private fun query(parameters: List<Pair<String, String>>): String =
        parameters.joinToString("&") { (name, value) -> "$name=${URLEncoder.encode(value, "UTF-8")}" }

    /** Whether the logins may go to [host]. */
    fun isOwnHost(host: String?): Boolean =
        host != null && host.lowercase(Locale.ROOT).let { it == "screenscraper.fr" || it.endsWith(".screenscraper.fr") }

    /** [url] (from a game's media list, which repeats the logins in it) as kept in a [ServerArt]; null when it isn't ScreenScraper's. */
    fun mediaReference(url: String): String? {
        val parsed = parse(url) ?: return null
        if (!isOwnHost(parsed.host)) return null
        val kept = parsed.rawQuery.orEmpty().split('&').filter { it.isNotEmpty() && it.substringBefore('=').lowercase(Locale.ROOT) !in LOGIN_PARAMETERS }
        return MEDIA_PREFIX + "https://" + parsed.host + parsed.rawPath.orEmpty() + "?" + kept.joinToString("&")
    }

    fun isMedia(url: String): Boolean = url.startsWith(MEDIA_PREFIX)

    /** The address [reference] is fetched from, with the logins; null when it isn't ScreenScraper's. */
    fun mediaUrl(reference: String, login: ScreenScraperLogin): String? {
        if (!isMedia(reference)) return null
        val plain = reference.removePrefix(MEDIA_PREFIX)
        val parsed = parse(plain) ?: return null
        if (parsed.scheme != "https" || !isOwnHost(parsed.host)) return null
        return plain + (if (parsed.rawQuery.isNullOrEmpty()) "" else "&") + query(loginParameters(login))
    }

    /** The address, its spaces and brackets encoded: ScreenScraper writes `media=box-2D(wor)` and names as they are. */
    private fun parse(url: String): URI? = try {
        URI(url.replace(" ", "%20").replace("[", "%5B").replace("]", "%5D").replace("|", "%7C"))
    } catch (_: URISyntaxException) {
        null
    }

    /** ScreenScraper sometimes leaves a backslash bare in a description, which no JSON reader takes: doubled, then read again. */
    private fun read(text: String): JSONObject = try {
        JSONObject(text)
    } catch (_: JSONException) {
        JSONObject(text.replace(BARE_BACKSLASH, """\\\\"""))
    }

    private val BARE_BACKSLASH = Regex("""\\(?!["\\/bfnrt]|u[0-9a-fA-F]{4})""")

    /** The account's name, or null when the answer names none (the login wasn't taken). */
    fun parseAccount(text: String): String? =
        read(text).optJSONObject("response")?.optJSONObject("ssuser")?.text("id")

    /** Every answer says how much of the day's requests is used. */
    fun parseQuota(text: String): ScreenScraperQuota? {
        val user = read(text).optJSONObject("response")?.optJSONObject("ssuser") ?: return null
        return ScreenScraperQuota(user.text("requeststoday")?.toIntOrNull(), user.text("maxrequestsperday")?.toIntOrNull())
    }

    /** The game of a `jeuInfos` answer as [system]'s [fileName]'s art; null when it names none, or a file that isn't a game. */
    fun parseGame(text: String, system: String, fileName: String): ServerArt? {
        val game = read(text).optJSONObject("response")?.optJSONObject("jeu") ?: return null
        if (game.text("id") == null || isNotGame(game)) return null
        val regions = regionsFor(fileName)
        val medias = game.optJSONArray("medias").objects().filter { it.text("parent") == "jeu" }
        fun media(vararg types: String): List<String> = types.mapNotNull { type ->
            byRegion(medias.filter { it.text("type") == type }, regions)?.text("url")?.let(::mediaReference)
        }
        val box = media("box-2D")
        val upright = system in UPRIGHT_BOXES
        return ServerArt(
            coverUrls = if (upright) box else emptyList(),
            spareCoverUrls = if (upright) emptyList() else box,
            heroUrls = media("fanart"),
            logoUrls = media("wheel-hd", "wheel"),
            spareScreenshotUrls = media("ss", "sstitle"),
            videoUrl = media("video-normalized", "video").firstOrNull(),
            description = inEnglish(game.optJSONArray("synopsis").objects())?.text("text")?.trim(),
            developer = game.optJSONObject("developpeur")?.text("text"),
            publisher = game.optJSONObject("editeur")?.text("text"),
            releaseDate = byRegion(game.optJSONArray("dates").objects(), regions)?.text("text")?.let(::releaseDate),
            genres = game.optJSONArray("genres").objects().mapNotNull { inEnglish(it.optJSONArray("noms").objects())?.text("text") }.distinct(),
            // out of 20
            communityScore = game.optJSONObject("note")?.text("text")?.toIntOrNull()?.takeIf { it in 1..20 }?.times(5),
        )
    }

    /** The id of the one game of a `jeuRecherche` answer that [title] is, or null (none, or not clear which). */
    fun parseSearch(text: String, title: String): String? {
        val games = read(text).optJSONObject("response")?.optJSONArray("jeux").objects().filterNot(::isNotGame)
        val names = games.flatMap { game ->
            val id = game.text("id") ?: return@flatMap emptyList()
            game.optJSONArray("noms").objects().mapNotNull { name -> name.text("text")?.let { TitleMatcher.Candidate(id, it) } }
        }
        return TitleMatcher.select(title, names)
    }

    /** ScreenScraper's entries for BIOS files, tools and the like. */
    private fun isNotGame(game: JSONObject): Boolean =
        game.text("notgame") == "true" || game.optJSONArray("noms").objects().any { it.text("text").orEmpty().startsWith("ZZZ(NOTGAME)", ignoreCase = true) }

    private val REGION_TAGS = mapOf(
        "usa" to "us", "europe" to "eu", "japan" to "jp", "world" to "wor", "italy" to "it", "france" to "fr", "germany" to "de",
        "spain" to "sp", "uk" to "uk", "australia" to "au", "brazil" to "br", "korea" to "kr", "china" to "cn",
    )
    private val TAG = Regex("""\(([^)]*)\)""")

    /** The regions [fileName] says it is from (`(USA, Europe)`), then the ones whose art reads best. */
    internal fun regionsFor(fileName: String): List<String> {
        val own = TAG.findAll(fileName).flatMap { it.groupValues[1].split(',') }.mapNotNull { REGION_TAGS[it.trim().lowercase(Locale.ROOT)] }
        return (own + sequenceOf("wor", "us", "eu", "uk", "ss", "jp")).distinct().toList()
    }

    private fun byRegion(items: List<JSONObject>, regions: List<String>): JSONObject? =
        regions.firstNotNullOfOrNull { region -> items.firstOrNull { it.text("region") == region } } ?: items.firstOrNull()

    private fun inEnglish(items: List<JSONObject>): JSONObject? = items.firstOrNull { it.text("langue") == "en" } ?: items.firstOrNull()

    private val DAY = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.US)

    /** `1991-08-23` as the other sources write a date (Aug 23, 1991); a year alone stays one. */
    private fun releaseDate(text: String): String? = when {
        Regex("""\d{4}-\d{2}-\d{2}""").matches(text) -> runCatching { DAY.format(LocalDate.parse(text)) }.getOrNull()
        Regex("""\d{4}.*""").matches(text) -> text.take(4)
        else -> null
    }

    private fun JSONObject.text(name: String): String? = if (isNull(name)) null else optString(name).takeIf { it.isNotBlank() }

    private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull(::optJSONObject)

    /** A ROM's system and file name, or null for any other game. */
    internal fun romOf(source: String, extras: Map<String, String>): Pair<String, String>? {
        if (source != GameSource.EMULATION.name) return null
        val system = extras[Emulation.EXTRA_SYSTEM] ?: return null
        return RomMApi.fileNameOf(extras)?.let { system to it }
    }
}
