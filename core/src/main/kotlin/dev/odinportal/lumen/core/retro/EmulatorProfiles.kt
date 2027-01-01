package dev.odinportal.lumen.core.retro

import java.net.URLDecoder

/** LumenDo: a username and token in one emulator's own files: where they are and what each holds once signed in. */
internal interface EmulatorProfile {
    /** The app's private file that says where its data folder is; null when the folder is always the same. */
    fun settingsPath(packageName: String): String?

    /** The emulator's data folder; null when it hasn't chosen one. [settings] is [settingsPath]'s text, null when missing. */
    fun folder(packageName: String, settings: String?, sdCard: String?): String?

    /** The files read, in the data folder. The first is there once the emulator has been opened: without it nothing is written. */
    val files: List<String>

    /** The files of [texts] (as [files], null when missing) signed in as [user]; the ones not to touch are left out. */
    fun signedIn(texts: Map<String, String?>, user: String, token: String): Map<String, String>

    companion object {
        /** Each supported app. Checked in the emulators' code on 2026-12-29. */
        private val PROFILES: Map<String, EmulatorProfile> = mapOf(
            "com.retroarch.aarch64" to RetroArchProfile,
            "com.retroarch" to RetroArchProfile,
            "com.retroarch.ra32" to RetroArchProfile,
            "org.ppsspp.ppsspp" to PpssppProfile,
            "org.ppsspp.ppssppgold" to PpssppProfile,
            "com.joeyos.dolphinemu" to DolphinCsProfile,
            "com.armsx2" to Armsx2Profile,
            "com.armsx2.nightly" to Armsx2Profile,
        )

        val PACKAGES: List<String> = PROFILES.keys.toList()

        fun of(packageName: String): EmulatorProfile? = PROFILES[packageName]

        internal const val INTERNAL = "/storage/emulated/0"

        internal fun appFolder(packageName: String) = "$INTERNAL/Android/data/$packageName/files"

        /** The path of a folder picked with Android's picker (`…/tree/primary%3APSP`), or [text] itself when it is a path. */
        internal fun pathOf(text: String): String? {
            if (text.startsWith("/")) return text.trimEnd('/')
            if (!text.startsWith("content://com.android.externalstorage.documents/tree/")) return null
            // the picked folder, or a folder inside it (`/tree/…/document/…`)
            val id = (if ("/document/" in text) text.substringAfter("/document/") else text.substringAfter("/tree/")).substringBefore('/')
            val decoded = runCatching { URLDecoder.decode(id.replace("+", "%2B"), "UTF-8") }.getOrNull() ?: return null
            val volume = decoded.substringBefore(':', "").ifEmpty { return null }
            val root = if (volume == "primary") INTERNAL else "/storage/$volume"
            return "$root/${decoded.substringAfter(':')}".trimEnd('/')
        }
    }
}

/**
 * `retroarch.cfg` in the folder Lumen starts RetroArch with. Newer builds keep the login in `retroarch-keychain.cfg` beside
 * it, encrypted with a key of their own, and read a plain one there or in `retroarch.cfg` just as well, encrypting it at the next save.
 */
internal object RetroArchProfile : EmulatorProfile {
    private const val MAIN = "retroarch.cfg"
    private const val KEYCHAIN = "retroarch-keychain.cfg"

    override val files = listOf(MAIN, KEYCHAIN)
    override fun settingsPath(packageName: String): String? = null
    override fun folder(packageName: String, settings: String?, sdCard: String?) = EmulatorProfile.appFolder(packageName)

    override fun signedIn(texts: Map<String, String?>, user: String, token: String): Map<String, String> {
        val main = texts[MAIN].orEmpty()
        val keychain = texts[KEYCHAIN]
        val login = mapOf("cheevos_username" to user, "cheevos_token" to token)
        val on = ConfigText.get(main, null, "cheevos_enable") == "true"
        val switches = mapOf("cheevos_enable" to "true") + if (on) emptyMap() else mapOf("cheevos_hardcore_mode_enable" to "false")
        // the keychain's login wins over the main file's, so it is the one to change where there is one
        val inMain = if (keychain == null) login else login.filterKeys { ConfigText.get(main, null, it) != null }
        return buildMap {
            put(MAIN, ConfigText.set(main, null, switches + inMain, quoted = true))
            if (keychain != null) put(KEYCHAIN, ConfigText.set(keychain, null, login, quoted = true))
        }
    }
}

/** `PSP/SYSTEM/ppsspp.ini` for the username, and the token alone in a file beside it (NativeSaveSecret). */
internal object PpssppProfile : EmulatorProfile {
    private const val INI = "ppsspp.ini"
    private const val TOKEN = "ppsspp_retroachievements.dat"

    override val files = listOf(INI, TOKEN)
    override fun settingsPath(packageName: String) = "/data/user/0/$packageName/files/memstick_dir.txt"

    override fun folder(packageName: String, settings: String?, sdCard: String?): String? {
        val chosen = settings?.trim()?.takeIf { it.isNotEmpty() }
        val memoryStick = if (chosen == null) EmulatorProfile.INTERNAL else EmulatorProfile.pathOf(chosen) ?: return null
        // a folder itself named PSP is the PSP folder (GetPSPFolderOf)
        return (if (memoryStick.substringAfterLast('/').equals("PSP", ignoreCase = true)) memoryStick else "$memoryStick/PSP") + "/SYSTEM"
    }

    override fun signedIn(texts: Map<String, String?>, user: String, token: String): Map<String, String> {
        val ini = texts[INI].orEmpty()
        val on = ConfigText.isOn(ConfigText.get(ini, "Achievements", "AchievementsEnable"))
        val values = mapOf("AchievementsEnable" to "True", "AchievementsUserName" to user) +
            if (on) emptyMap() else mapOf("AchievementsChallengeMode" to "False")
        return mapOf(INI to ConfigText.set(ini, "Achievements", values), TOKEN to token)
    }
}

/** `Config/RetroAchievements.ini` in the user folder DolphinCS's own settings name (DirectoryInitialization.kt). */
internal object DolphinCsProfile : EmulatorProfile {
    private const val DOLPHIN = "Config/Dolphin.ini"
    private const val LOGIN = "Config/RetroAchievements.ini"

    override val files = listOf(DOLPHIN, LOGIN)
    override fun settingsPath(packageName: String) = "/data/user/0/$packageName/shared_prefs/${packageName}_preferences.xml"

    override fun folder(packageName: String, settings: String?, sdCard: String?): String? =
        when (settings?.let { ConfigText.preference(it, "userDirectoryMode") } ?: "0") {
            "0" -> EmulatorProfile.appFolder(packageName)
            "1" -> "${EmulatorProfile.INTERNAL}/dolphin-emu"
            "2" -> sdCard?.let { "$it/dolphin-emu" }
            "3" -> settings?.let { ConfigText.preference(it, "customUserDirPath") }?.let(EmulatorProfile::pathOf)
            else -> null
        }

    override fun signedIn(texts: Map<String, String?>, user: String, token: String): Map<String, String> {
        val ini = texts[LOGIN].orEmpty()
        val on = ConfigText.isOn(ConfigText.get(ini, "Achievements", "Enabled"))
        val values = mapOf("Enabled" to "True", "Username" to user, "ApiToken" to token) +
            if (on) emptyMap() else mapOf("HardcoreEnabled" to "False")
        return mapOf(LOGIN to ConfigText.set(ini, "Achievements", values))
    }
}

/**
 * `achievements.ini` in ARMSX2's data folder, which it copies the username from at each start. Achievements and hardcore are
 * settings of the app itself (on and off by default), so only the login is written.
 */
internal object Armsx2Profile : EmulatorProfile {
    private const val MAIN = "PCSX2-Android.ini"
    private const val LOGIN = "achievements.ini"

    override val files = listOf(MAIN, LOGIN)
    override fun settingsPath(packageName: String) = "/data/user/0/$packageName/shared_prefs/ARMSX2.xml"

    override fun folder(packageName: String, settings: String?, sdCard: String?): String? {
        val chosen = settings?.let { ConfigText.preference(it, "systemDir") } ?: return EmulatorProfile.appFolder(packageName)
        return EmulatorProfile.pathOf(chosen)
    }

    override fun signedIn(texts: Map<String, String?>, user: String, token: String): Map<String, String> =
        mapOf(LOGIN to ConfigText.set(texts[LOGIN].orEmpty(), "Achievements", mapOf("Username" to user, "Token" to token)))
}

/** Reads and changes single settings in an emulator's settings file; every other line stays as it was. */
internal object ConfigText {
    private const val BOM = "\u00EF\u00BB\u00BF" // UTF-8's, in a text read byte by byte

    fun isOn(value: String?): Boolean = value.equals("true", ignoreCase = true) || value == "1"

    /** [key]'s value in [section] (null: a file without sections), without quotes; null when it isn't there. */
    fun get(text: String, section: String?, key: String): String? {
        val lines = text.split('\n')
        val range = sectionRange(lines, section) ?: return null
        return range.firstOrNull { keyOf(lines[it]).equals(key, ignoreCase = true) }
            ?.let { lines[it].substringAfter('=').trim().removeSurrounding("\"") }
    }

    /** [text] with [values] set in [section], each once; a missing section or key is added. */
    fun set(text: String, section: String?, values: Map<String, String>, quoted: Boolean = false): String {
        val end = if ("\r\n" in text) "\r" else ""
        fun line(key: String, value: String) = (if (quoted) "$key = \"$value\"" else "$key = $value") + end
        val lines = text.split('\n').toMutableList()
        if (section != null && sectionRange(lines, section) == null) {
            if (lines.last().isBlank()) lines.removeAt(lines.lastIndex) else lines[lines.lastIndex] = lines.last().removeSuffix("\r") + end
            lines += "[$section]$end"
            lines += ""
        }
        val range = sectionRange(lines, section)!!
        val left = values.toMutableMap()
        val body = mutableListOf<String>()
        for (i in range) {
            val key = values.keys.firstOrNull { keyOf(lines[i]).equals(it, ignoreCase = true) }
            if (key == null) body += lines[i] else left.remove(key)?.let { body += line(key, it) }
        }
        val added = left.map { (key, value) -> line(key, value) }
        when {
            section != null -> body.addAll(0, added)
            body.isNotEmpty() && body.last().isBlank() -> body.addAll(body.lastIndex, added)
            else -> body.addAll(added)
        }
        return (lines.subList(0, range.first) + body + lines.subList(range.last + 1, lines.size)).joinToString("\n")
    }

    /** A value of an Android preferences file: `<string name="x">v</string>` or `<int name="x" value="v" />`. */
    fun preference(xml: String, name: String): String? {
        val escaped = Regex.escape(name)
        val raw = Regex("<string name=\"$escaped\">([^<]*)</string>").find(xml)
            ?: Regex("<[a-z]+ name=\"$escaped\" value=\"([^\"]*)\"").find(xml)
        return raw?.groupValues?.get(1)?.replace("&lt;", "<")?.replace("&gt;", ">")?.replace("&quot;", "\"")
            ?.replace("&apos;", "'")?.replace("&amp;", "&")?.takeIf { it.isNotEmpty() }
    }

    /** [xml], an Android preferences file, with the text [name] already in it set to [value]; as it was when it isn't there. */
    fun setPreference(xml: String, name: String, value: String): String {
        val found = Regex("(<string name=\"${Regex.escape(name)}\">)[^<]*(</string>)").find(xml) ?: return xml
        return xml.replaceRange(found.range, found.groupValues[1] + escaped(value) + found.groupValues[2])
    }

    /** As [setPreference], with [name] added when it isn't there; [isNumber]: kept as a whole number, or the app would fail on it. */
    fun putPreference(xml: String, name: String, value: String, isNumber: Boolean = false): String =
        putEntry(xml, name, if (isNumber) "<int name=\"$name\" value=\"$value\" />" else "<string name=\"$name\">${escaped(value)}</string>")

    /** As [putPreference], for a switch: [name] turned on. */
    fun putOn(xml: String, name: String): String = putEntry(xml, name, "<boolean name=\"$name\" value=\"true\" />")

    private fun putEntry(xml: String, name: String, entry: String): String {
        val quoted = Regex.escape(name)
        val found = Regex("<string name=\"$quoted\">[^<]*</string>|<[a-z]+ name=\"$quoted\"[^>]*/>").find(xml)
        if (found != null) return xml.replaceRange(found.range, entry)
        val end = xml.lastIndexOf("</map>")
        if (end >= 0) return xml.substring(0, end) + "    $entry\n" + xml.substring(end)
        // one with nothing in it yet
        return Regex("<map\\s*/>").find(xml)?.let { xml.replaceRange(it.range, "<map>\n    $entry\n</map>") } ?: xml
    }

    private fun escaped(value: String) = value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun keyOf(line: String): String? {
        val text = line.trim()
        return if ('=' !in text || text[0] == '#' || text[0] == ';') null else text.substringBefore('=').trim()
    }

    /** The lines of [section], its heading left out (empty right after it when it has none); null when it isn't there. */
    private fun sectionRange(lines: List<String>, section: String?): IntRange? {
        if (section == null) return lines.indices
        val heading = lines.indexOfFirst { it.removePrefix(BOM).trim().equals("[$section]", ignoreCase = true) }
        if (heading < 0) return null
        val next = (heading + 1 until lines.size).firstOrNull { lines[it].trimStart().startsWith("[") } ?: lines.size
        return heading + 1 until next
    }
}
