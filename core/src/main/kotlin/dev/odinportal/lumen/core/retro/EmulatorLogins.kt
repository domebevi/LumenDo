package dev.odinportal.lumen.core.retro

import dev.odinportal.lumen.core.metadata.CredentialStore
import dev.odinportal.lumen.privileged.LeftoverEnd
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.MessageDigest

/** LumenDo: how the RetroAchievements login of one emulator went. */
enum class EmulatorLogin {
    SIGNED_IN,

    /** Not sent yet, or for an account before this one. */
    WAITING,

    /** The emulator is open: it would write its own settings over the login when it closes. */
    OPEN,

    /** It was never opened, or hasn't chosen its folder: there are no settings to write in. */
    NOT_SET_UP,

    /** It couldn't be read or written; its settings are as they were. */
    FAILED,
}

data class EmulatorLoginsState(
    /** The installed emulators Lumen can sign in, by package; empty without root (PServer). */
    val emulators: Map<String, EmulatorLogin> = emptyMap(),
    /** The password was given once: the token for the account signed in now is kept. */
    val hasToken: Boolean = false,
    val working: Boolean = false,
)

/** LumenDo: RetroAchievements signed in once in Lumen and carried to the emulators (user, 2026-12-29). */
interface EmulatorLogins {
    val state: StateFlow<EmulatorLoginsState>

    /** Looks again at which emulators are installed. */
    fun refresh()

    /** Trades [password] for the emulators' token, keeps the token alone and sends it. Throws [RaException] or [GeneralSecurityException]. */
    suspend fun signIn(password: String)

    /** Sends the login again to every emulator. */
    suspend fun sendAll()

    /** Whether [packageName] still waits for the login. */
    fun waits(packageName: String): Boolean

    /** Sends the login to [packageName], about to start; an open one is left alone. */
    suspend fun beforeLaunch(packageName: String)
}

object NoEmulatorLogins : EmulatorLogins {
    override val state: StateFlow<EmulatorLoginsState> = MutableStateFlow(EmulatorLoginsState())
    override fun refresh() = Unit
    override suspend fun signIn(password: String) = throw RaException(RetroAchievementsApi.UNREACHABLE)
    override suspend fun sendAll() = Unit
    override fun waits(packageName: String): Boolean = false
    override suspend fun beforeLaunch(packageName: String) = Unit
}

/** The emulators' files, read and written as root. */
interface EmulatorFiles {
    /** Each of [paths]' bytes, null for a missing or empty file; null when nothing can be read as root. */
    suspend fun read(paths: List<String>): List<ByteArray?>?

    /** Copies each source to its target; true when root went through them. What was copied shows in [read]. */
    suspend fun copy(files: List<Pair<String, String>>): Boolean

    /** Writes each file; as [copy], read them to know. */
    suspend fun write(files: List<Pair<String, ByteArray>>): Boolean
}

/**
 * [EmulatorFiles] through [folder], Lumen's own, where root copies to and from ([copyListed], `PrivilegedGateway.copyEmulatorFiles`).
 * The files there hold logins: they go as soon as each call is over.
 */
class RootEmulatorFiles(private val folder: File, private val copyListed: suspend () -> Boolean) : EmulatorFiles {
    override suspend fun read(paths: List<String>): List<ByteArray?>? = inFolder {
        val copies = paths.indices.map { File(folder, "$it") }
        // made here, so they are Lumen's to read whoever fills them
        copies.forEach { it.writeBytes(ByteArray(0)) }
        if (!run(paths.zip(copies) { path, copy -> path to copy.path })) return@inFolder null
        copies.map { copy -> copy.readBytes().takeIf { it.isNotEmpty() } }
    }

    override suspend fun copy(files: List<Pair<String, String>>): Boolean = inFolder { run(files) } == true

    override suspend fun write(files: List<Pair<String, ByteArray>>): Boolean = inFolder {
        run(files.mapIndexed { i, (path, bytes) -> File(folder, "$i").apply { writeBytes(bytes) }.path to path })
    } == true

    private suspend fun run(files: List<Pair<String, String>>): Boolean {
        if (files.any { (from, to) -> !isPlain(from) || !isPlain(to) }) return false
        File(folder, LIST).writeText(files.joinToString("") { (from, to) -> "$from\n$to\n" })
        return copyListed()
    }

    private suspend fun <T> inFolder(block: suspend () -> T?): T? = withContext(Dispatchers.IO) {
        try {
            folder.deleteRecursively()
            folder.mkdirs()
            block()
        } catch (_: IOException) {
            null
        } finally {
            folder.deleteRecursively()
        }
    }

    private fun isPlain(path: String) = path.startsWith("/") && "/../" !in path && path.none { it < ' ' } && path == path.trim()

    private companion object {
        /** `EmulatorFileCopy.LIST`. */
        const val LIST = "list"
    }
}

/**
 * [EmulatorLogins] on the device. The token is kept encrypted in [credentials]; [record] holds only a hash per emulator of
 * the login it was given, so one the player signs out of by hand stays signed out. An emulator's files are written only
 * with the emulator closed ([endLeftover]), after a copy of each beside it (`.lumendo.bak`), then read back: files that
 * don't read as written go back to what they were.
 */
class EmulatorLoginsManager(
    private val api: RetroAchievementsApi,
    private val credentials: CredentialStore,
    private val account: StateFlow<RaAccountState>,
    private val root: StateFlow<Boolean>,
    private val files: EmulatorFiles,
    private val endLeftover: suspend (String) -> LeftoverEnd,
    private val isInstalled: (String) -> Boolean,
    private val sdCard: () -> String?,
    private val record: File,
    private val scope: CoroutineScope,
) : EmulatorLogins {
    private val mutableState = MutableStateFlow(EmulatorLoginsState())
    override val state: StateFlow<EmulatorLoginsState> = mutableState.asStateFlow()
    private val lock = Mutex()

    /** The account's username and token, once read. */
    @Volatile private var login: Pair<String, String>? = null

    init {
        scope.launch { combine(account, root) { _, _ -> }.collect { lock.withLock { look() } } }
    }

    override fun refresh() {
        scope.launch { lock.withLock { look() } }
    }

    override suspend fun signIn(password: String) {
        val user = (account.value as? RaAccountState.SignedIn)?.username ?: throw RaException("Sign in to RetroAchievements first.")
        val (name, token) = api.connectToken(user, password)
        lock.withLock {
            credentials.setRetroAchievementsToken(name, token)
            look()
        }
        sendAll()
    }

    override suspend fun sendAll() = lock.withLock {
        val (user, token) = login ?: return@withLock
        mutableState.update { it.copy(working = true) }
        try {
            for (packageName in mutableState.value.emulators.keys) send(packageName, user, token)
        } finally {
            mutableState.update { it.copy(working = false) }
        }
    }

    override fun waits(packageName: String): Boolean =
        login != null && mutableState.value.emulators[packageName].let {
            it == EmulatorLogin.WAITING || it == EmulatorLogin.OPEN || it == EmulatorLogin.NOT_SET_UP
        }

    override suspend fun beforeLaunch(packageName: String) = lock.withLock {
        val (user, token) = login ?: return@withLock
        if (waits(packageName)) send(packageName, user, token)
    }

    private suspend fun look() {
        val user = (account.value as? RaAccountState.SignedIn)?.username
        val kept = credentials.retroAchievementsToken()
        val now = kept?.takeIf { it.first.equals(user, ignoreCase = true) }
        login = now
        val sent = withContext(Dispatchers.IO) { readRecord() }
        val installed = if (root.value) EmulatorProfile.PACKAGES.filter(isInstalled) else emptyList()
        mutableState.update { before ->
            before.copy(
                hasToken = now != null,
                emulators = installed.associateWith { name ->
                    when {
                        now != null && sent[name] == mark(now) -> EmulatorLogin.SIGNED_IN
                        // what went wrong stays said until it is sent again
                        else -> before.emulators[name]?.takeIf { now != null && it != EmulatorLogin.SIGNED_IN } ?: EmulatorLogin.WAITING
                    }
                },
            )
        }
    }

    private suspend fun send(packageName: String, user: String, token: String) {
        // never left half done by a screen that closes
        val result = withContext(NonCancellable) {
            put(packageName, user, token).also { if (it == EmulatorLogin.SIGNED_IN) keepRecord(packageName, mark(user to token)) }
        }
        mutableState.update { it.copy(emulators = it.emulators + (packageName to result)) }
    }

    private suspend fun put(packageName: String, user: String, token: String): EmulatorLogin {
        val profile = EmulatorProfile.of(packageName) ?: return EmulatorLogin.FAILED
        val settings = profile.settingsPath(packageName)?.let { path -> (files.read(listOf(path)) ?: return EmulatorLogin.FAILED).single() }
        val folder = profile.folder(packageName, settings?.toString(Charsets.UTF_8), sdCard()) ?: return EmulatorLogin.NOT_SET_UP
        val paths = profile.files.map { "$folder/$it" }
        val seen = files.read(paths) ?: return EmulatorLogin.FAILED
        if (seen.first() == null) return EmulatorLogin.NOT_SET_UP
        if (changes(profile, seen, user, token).isEmpty()) return EmulatorLogin.SIGNED_IN
        when (endLeftover(packageName)) {
            LeftoverEnd.ENDED -> Unit
            LeftoverEnd.OPEN -> return EmulatorLogin.OPEN
            LeftoverEnd.UNKNOWN -> return EmulatorLogin.FAILED
        }
        // again, now that it can't write them any more
        val before = files.read(paths) ?: return EmulatorLogin.FAILED
        if (before.first() == null) return EmulatorLogin.FAILED
        val changes = changes(profile, before, user, token)
        val originals = changes.keys.mapNotNull { name -> before[profile.files.indexOf(name)]?.let { "$folder/$name" to it } }
        if (!backUp(originals)) return EmulatorLogin.FAILED
        val wanted = changes.map { (name, text) -> "$folder/$name" to text.toByteArray(Charsets.ISO_8859_1) }
        files.write(wanted)
        if (reads(wanted)) return EmulatorLogin.SIGNED_IN
        if (originals.isNotEmpty()) files.write(originals)
        return EmulatorLogin.FAILED
    }

    private fun changes(profile: EmulatorProfile, bytes: List<ByteArray?>, user: String, token: String): Map<String, String> {
        // byte by byte, so whatever else the files hold comes back as it was
        val texts = profile.files.zip(bytes.map { it?.toString(Charsets.ISO_8859_1) }).toMap()
        return profile.signedIn(texts, user, token).filter { (name, text) -> texts[name] != text }
    }

    private suspend fun backUp(originals: List<Pair<String, ByteArray>>): Boolean {
        if (originals.isEmpty()) return true
        return files.copy(originals.map { (path, _) -> path to path + BACKUP }) && reads(originals.map { (path, bytes) -> path + BACKUP to bytes })
    }

    private suspend fun reads(wanted: List<Pair<String, ByteArray>>): Boolean {
        val found = files.read(wanted.map { it.first }) ?: return false
        return wanted.indices.all { wanted[it].second.contentEquals(found[it]) }
    }

    private fun mark(login: Pair<String, String>): String =
        MessageDigest.getInstance("SHA-256").digest("${login.first} ${login.second}".toByteArray()).joinToString("") { "%02x".format(it) }.take(16)

    private fun readRecord(): Map<String, String> = try {
        if (!record.exists()) emptyMap() else JSONObject(record.readText()).let { json -> json.keys().asSequence().associateWith(json::getString) }
    } catch (_: JSONException) {
        emptyMap()
    } catch (_: IOException) {
        emptyMap()
    }

    private suspend fun keepRecord(packageName: String, mark: String) = withContext(Dispatchers.IO) {
        try {
            record.writeText(JSONObject(readRecord() + (packageName to mark)).toString())
        } catch (_: IOException) {
            // sent once more at the next start
        }
    }

    private companion object {
        const val BACKUP = ".lumendo.bak"
    }
}
