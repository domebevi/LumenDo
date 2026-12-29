package dev.odinportal.lumen.core.retro

import dev.odinportal.lumen.core.metadata.CredentialStore
import dev.odinportal.lumen.core.metadata.HttpStatusException
import dev.odinportal.lumen.core.metadata.MetadataHttp
import dev.odinportal.lumen.core.metadata.Sealed
import dev.odinportal.lumen.core.metadata.SealedStorage
import dev.odinportal.lumen.core.metadata.SecretCipher
import dev.odinportal.lumen.privileged.LeftoverEnd
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

/** LumenDo: one RetroAchievements sign-in for every emulator, never at the cost of an emulator's settings. */
@RunWith(RobolectricTestRunner::class)
class EmulatorLoginsTest {
    @get:Rule
    val temp = TemporaryFolder()

    private val token = "AbCd1234EfGh5678"
    private val psp = "org.ppsspp.ppsspp"
    private val dolphin = "com.joeyos.dolphinemu"
    private val dolphinConfig = "/storage/emulated/0/Android/data/$dolphin/files/Config"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private class Http(var answer: () -> String) : MetadataHttp {
        val posts = mutableListOf<Pair<String, String>>()
        override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): ByteArray = throw UnsupportedOperationException()
        override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, maxBytes: Int): ByteArray {
            posts += url to String(body)
            return answer().toByteArray()
        }
    }

    private class Cipher : SecretCipher {
        override fun encrypt(plaintext: ByteArray) = Sealed(byteArrayOf(1), plaintext.reversedArray())
        override fun decrypt(sealed: Sealed) = sealed.ciphertext.reversedArray()
    }

    private class Storage : SealedStorage {
        val values = mutableMapOf<String, Sealed>()
        override suspend fun read(name: String) = values[name]
        override suspend fun write(name: String, sealed: Sealed?) {
            if (sealed == null) values.remove(name) else values[name] = sealed
        }
    }

    /** The device's files; [spoil] stands for a write that goes wrong. */
    private class Files(val disk: MutableMap<String, String>) : EmulatorFiles {
        var spoil: (String) -> Boolean = { false }
        val written = mutableListOf<String>()
        override suspend fun read(paths: List<String>) = paths.map { disk[it]?.toByteArray(Charsets.ISO_8859_1) }
        override suspend fun copy(files: List<Pair<String, String>>): Boolean {
            files.forEach { (from, to) -> disk[from]?.let { disk[to] = it } }
            return true
        }
        override suspend fun write(files: List<Pair<String, ByteArray>>): Boolean {
            files.forEach { (path, bytes) ->
                written += path
                disk[path] = if (spoil(path)) "half".also { spoil = { false } } else String(bytes, Charsets.ISO_8859_1)
            }
            return true
        }
    }

    private val http = Http { """{"Success":true,"User":"Dome","Token":"$token","Score":1}""" }
    private val credentials = CredentialStore(Cipher(), Storage())
    private val account = MutableStateFlow<RaAccountState>(RaAccountState.SignedIn("dome"))
    private val root = MutableStateFlow(true)
    private val files = Files(mutableMapOf("$dolphinConfig/Dolphin.ini" to "[Core]\n"))
    private var leftover = LeftoverEnd.ENDED
    private val ended = mutableListOf<String>()

    private fun logins() = EmulatorLoginsManager(
        RetroAchievementsApi(http), credentials, account, root, files,
        endLeftover = { ended += it; leftover },
        isInstalled = { it == psp || it == dolphin },
        sdCard = { null },
        record = File(temp.root, "logins.json"),
        scope = scope,
    )

    private suspend fun EmulatorLogins.ready() = apply { withTimeout(5_000) { state.first { it.emulators.isNotEmpty() } } }

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun thePasswordIsTradedForATokenThatReachesTheEmulators() = runBlocking {
        val logins = logins().ready()
        assertFalse(logins.state.value.hasToken)
        assertFalse("nothing to send yet", logins.waits(dolphin))
        logins.signIn("p&ss word")
        assertEquals("https://retroachievements.org/dorequest.php" to "r=login2&u=dome&p=p%26ss+word", http.posts.single())
        assertEquals("Dome" to token, credentials.retroAchievementsToken())
        assertEquals(mapOf(psp to EmulatorLogin.NOT_SET_UP, dolphin to EmulatorLogin.SIGNED_IN), logins.state.value.emulators)
        assertTrue(files.disk.getValue("$dolphinConfig/RetroAchievements.ini").contains("ApiToken = $token"))
        assertFalse("no file has the password", files.disk.values.any { "ss word" in it })
        assertEquals("only the emulator that was written to was ended", listOf(dolphin), ended)
        assertFalse(logins.state.value.working)
    }

    @Test
    fun anOpenEmulatorIsLeftAloneAndGetsItBeforeItsNextGame() = runBlocking {
        val logins = logins().ready()
        leftover = LeftoverEnd.OPEN
        logins.signIn("x")
        assertEquals(EmulatorLogin.OPEN, logins.state.value.emulators[dolphin])
        assertTrue(files.written.isEmpty())
        assertTrue(logins.waits(dolphin))
        leftover = LeftoverEnd.ENDED
        logins.beforeLaunch(dolphin)
        assertEquals(EmulatorLogin.SIGNED_IN, logins.state.value.emulators[dolphin])
        assertFalse(logins.waits(dolphin))
    }

    @Test
    fun aWriteThatGoesWrongIsUndoneAndTheCopyStays() = runBlocking {
        val login = "$dolphinConfig/RetroAchievements.ini"
        files.disk[login] = "[Achievements]\nEnabled = False\n"
        files.spoil = { it == login }
        val logins = logins().ready()
        logins.signIn("x")
        assertEquals(EmulatorLogin.FAILED, logins.state.value.emulators[dolphin])
        assertEquals("[Achievements]\nEnabled = False\n", files.disk[login])
        assertEquals("[Achievements]\nEnabled = False\n", files.disk["$login.lumendo.bak"])
        assertFalse("not tried at every game", logins.waits(dolphin))
        logins.sendAll()
        assertEquals(EmulatorLogin.SIGNED_IN, logins.state.value.emulators[dolphin])
    }

    @Test
    fun onceSentItIsNotSentAgainOnItsOwn() = runBlocking {
        logins().ready().signIn("x")
        // the player signs out in the emulator, and Lumen starts again
        files.disk["$dolphinConfig/RetroAchievements.ini"] = "[Achievements]\nEnabled = False\n"
        val again = logins()
        withTimeout(5_000) { again.state.first { it.hasToken } }
        assertEquals(EmulatorLogin.SIGNED_IN, again.state.value.emulators[dolphin])
        assertFalse(again.waits(dolphin))
        again.sendAll()
        assertTrue(files.disk.getValue("$dolphinConfig/RetroAchievements.ini").contains(token))
    }

    @Test
    fun aWrongPasswordKeepsNothing() = runBlocking {
        val logins = logins().ready()
        http.answer = { throw HttpStatusException("https://retroachievements.org/dorequest.php", 401) }
        val error = assertThrows(RaException::class.java) { runBlocking { logins.signIn("x") } }
        assertEquals(RetroAchievementsApi.WRONG_PASSWORD, error.message)
        assertNull(credentials.retroAchievementsToken())
        assertTrue(files.written.isEmpty())
    }

    @Test
    fun theTokenGoesWithTheAccount() = runBlocking {
        val logins = logins().ready()
        logins.signIn("x")
        account.value = RaAccountState.SignedIn("someone")
        withTimeout(5_000) { logins.state.first { !it.hasToken } }
        assertFalse(logins.waits(dolphin))
        credentials.setRetroAchievements(null, null)
        assertNull(credentials.retroAchievementsToken())
    }

    @Test
    fun withoutRootNoEmulatorIsOffered() = runBlocking {
        val logins = logins().ready()
        logins.signIn("x")
        root.value = false
        withTimeout(5_000) { logins.state.first { it.emulators.isEmpty() } }
        assertFalse(logins.waits(dolphin))
    }

    @Test
    fun rootCopiesThroughLumensFolderAndLeavesNothingThere() = runBlocking {
        val own = File(temp.root, "own")
        val there = File(temp.root, "there").apply { writeText("a") }
        var works = true
        val rootFiles = RootEmulatorFiles(own) {
            if (works) File(own, "list").readLines().chunked(2).forEach { (from, to) -> File(from).takeIf { it.length() > 0 }?.copyTo(File(to), overwrite = true) }
            works
        }
        val read = rootFiles.read(listOf(there.path, "${there.path}-none"))!!
        assertEquals("a", String(read[0]!!))
        assertNull(read[1])
        assertTrue(rootFiles.write(listOf(there.path to "b".toByteArray())))
        assertEquals("b", there.readText())
        assertFalse(own.exists())
        assertFalse("a line break would name another file", rootFiles.write(listOf("/a\n/b" to "b".toByteArray())))
        works = false
        assertNull(rootFiles.read(listOf(there.path)))
    }
}
