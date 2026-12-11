package dev.odinportal.lumen.core.romm

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import dev.odinportal.lumen.core.diagnostics.LumenLog
import dev.odinportal.lumen.core.library.DiscoveredGame
import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.core.library.GameSource
import dev.odinportal.lumen.core.library.SafLocation
import dev.odinportal.lumen.core.db.GameEntity
import dev.odinportal.lumen.core.metadata.ServerArt
import dev.odinportal.lumen.core.metadata.ServerArtSource
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.MessageDigest

/** What Settings shows of the RomM server, and the download on the way. */
data class RomMState(
    val loaded: Boolean = false,
    val address: String? = null,
    val games: Int? = null,
    val error: String? = null,
    /** The game being downloaded and how far, 0..1 (null: none). */
    val downloading: String? = null,
    val progress: Float = 0f,
)

/**
 * A RomM server's games in the Emulators tab (players on Reddit, 2026-12-07): every ROM on a platform Lumen plays shows
 * as not installed; Install downloads its file into the ROMs folder's folder for its system, where the ROMs folder's own
 * scan takes it from then on (and the RomM entry gives way to it).
 */
class RomMLibrary(
    private val context: Context,
    private val store: RomMStore,
    private val clientFor: (RomMConfig) -> RomMClient = ::RomMClient,
) : ServerArtSource {
    private val mutable = MutableStateFlow(RomMState())
    val state: StateFlow<RomMState> = mutable.asStateFlow()
    private val lock = Mutex()
    private var config: RomMConfig? = null
    private var loaded = false

    private suspend fun current(): RomMConfig? = lock.withLock {
        if (!loaded) {
            config = runCatching { store.load() }.getOrNull()
            loaded = true
            mutable.update { it.copy(loaded = true, address = config?.address) }
        }
        config
    }

    /** Checks the server with the login and keeps it; null when it worked, else why not. */
    suspend fun connect(address: String, username: String, secret: String): String? = withContext(Dispatchers.IO) {
        val candidate = RomMConfig(address.trim().trimEnd('/'), username.trim(), secret)
        val platforms = try {
            clientFor(candidate).platforms()
        } catch (e: RomMException) {
            return@withContext e.message
        } catch (e: IOException) {
            return@withContext "The server didn't answer at ${candidate.address}."
        }
        lock.withLock {
            store.save(candidate)
            config = candidate
            loaded = true
        }
        val playable = platforms.filter { RomMApi.systemFor(it) != null }.sumOf { it.romCount }
        mutable.update { it.copy(loaded = true, address = candidate.address, games = playable, error = null) }
        null
    }

    suspend fun disconnect() {
        lock.withLock {
            store.save(null)
            config = null
            loaded = true
        }
        mutable.update { RomMState(loaded = true) }
    }

    /**
     * The server's games on platforms Lumen plays, except those whose file is already in the ROMs folder ([localFiles]:
     * file names, lower case, by system id). None without a server or when it doesn't answer (its games then leave
     * until it does).
     */
    suspend fun discover(localFiles: Map<String, Set<String>>): List<DiscoveredGame> = withContext(Dispatchers.IO) {
        val cfg = current() ?: return@withContext emptyList()
        val key = serverKey(cfg.address)
        try {
            val client = clientFor(cfg)
            val seen = RomIndex()
            val games = client.platforms().flatMap { platform ->
                val system = RomMApi.systemFor(platform) ?: return@flatMap emptyList()
                if (platform.romCount == 0) return@flatMap emptyList()
                val roms = client.roms(platform.id)
                seen.add(system.id, roms)
                // on the device already, by file name or (one each side) by name without tags (LumenDo)
                val local = RomMMatch.match(roms, localFiles[system.id].orEmpty()).keys
                roms
                    .filter { it.id !in local }
                    // a game of several files comes as RomM's zip, which only some emulators open: those that list zip
                    .filter { !it.multipleFiles || "zip" in system.extensions }
                    .map { RomMApi.entry(key, it, system, cfg.address) }
            }
            indexLock.withLock { index = seen; indexFor = cfg.address }
            mutable.update { it.copy(games = games.size, error = null) }
            games
        } catch (e: IOException) {
            LumenLog.w(TAG, "RomM unreachable", e.message)
            mutable.update { it.copy(error = e.message) }
            emptyList()
        }
    }

    /**
     * Downloads [title] (RomM [romId], file [fileName], [systemId]) into the ROMs folder [romsTree]: into its folder for
     * the system (made when there is none), as a partial file renamed when complete. Null when it's there, else why not.
     */
    suspend fun download(romId: Int, fileName: String, sizeBytes: Long, systemId: String, title: String, romsTree: String?): String? =
        withContext(Dispatchers.IO) {
            val cfg = current() ?: return@withContext "Set up your RomM server in Game sources first."
            val tree = romsTree?.let(Uri::parse) ?: return@withContext "Choose a ROMs folder in Game sources first: games from RomM are saved there."
            val system = Emulation.system(systemId) ?: return@withContext "Lumen doesn't play $systemId games."
            val resolver = context.contentResolver
            val treeUri = SafLocation.grantUri(tree)
            val rootId = SafLocation.documentId(tree)
            val partialName = "$fileName.part"
            var partial: Uri? = null
            mutable.update { it.copy(downloading = title, progress = 0f) }
            try {
                val folderId = childFolder(treeUri, rootId, system.folders.first())
                    ?: return@withContext "Lumen can't save in your ROMs folder. Choose it again in Game sources."
                val folderUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, folderId)
                // a partial file left by a download that stopped goes first
                findChild(treeUri, folderId, partialName)?.let { DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(treeUri, it)) }
                val created = DocumentsContract.createDocument(resolver, folderUri, "application/octet-stream", partialName)
                    ?: return@withContext "Lumen can't save in your ROMs folder. Choose it again in Game sources."
                partial = created
                val rom = RomMRom(romId, title, fileName, sizeBytes, -1, false, null)
                clientFor(cfg).download(rom) { body, length ->
                    val total = if (length > 0) length else sizeBytes
                    resolver.openOutputStream(created, "w")?.use { out ->
                        val buffer = ByteArray(256 * 1024)
                        var done = 0L
                        var shown = -1
                        while (true) {
                            val n = body.read(buffer)
                            if (n < 0) break
                            out.write(buffer, 0, n)
                            done += n
                            if (total > 0) {
                                val percent = (done * 100 / total).toInt()
                                if (percent != shown) {
                                    shown = percent
                                    mutable.update { it.copy(progress = (done.toFloat() / total).coerceIn(0f, 1f)) }
                                }
                            }
                        }
                        if (length > 0 && done < length) throw IOException("The download stopped before the end.")
                    } ?: throw IOException("Lumen can't write in your ROMs folder.")
                }
                findChild(treeUri, folderId, fileName)?.let { DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(treeUri, it)) }
                DocumentsContract.renameDocument(resolver, created, fileName)
                partial = null
                null
            } catch (e: SecurityException) {
                "Lumen can't save in your ROMs folder. Choose it again in Game sources."
            } catch (e: IOException) {
                e.message ?: "The download stopped."
            } finally {
                partial?.let { runCatching { DocumentsContract.deleteDocument(resolver, it) } }
                mutable.update { it.copy(downloading = null, progress = 0f) }
            }
        }

    private fun childFolder(treeUri: Uri, parentId: String, name: String): String? {
        findChild(treeUri, parentId, name, folder = true)?.let { return it }
        val parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentId)
        val made = DocumentsContract.createDocument(context.contentResolver, parent, DocumentsContract.Document.MIME_TYPE_DIR, name) ?: return null
        return DocumentsContract.getDocumentId(made)
    }

    private fun findChild(treeUri: Uri, parentId: String, name: String, folder: Boolean = false): String? {
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentId)
        context.contentResolver.query(
            children,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE),
            null, null, null,
        )?.use { c ->
            while (c.moveToNext()) {
                val isFolder = c.getString(2) == DocumentsContract.Document.MIME_TYPE_DIR
                if (c.getString(1).equals(name, ignoreCase = true) && isFolder == folder) return c.getString(0)
            }
        }
        return null
    }

    // the server's ROMs by system and file name, for the art of games already in the ROMs folder (LumenDo)
    private val indexLock = Mutex()
    @Volatile private var index = RomIndex()
    @Volatile private var indexFor: String? = null

    /** The server's ROMs by system: by file name, by name without tags (when one ROM has it), and when each changed. */
    private class RomIndex {
        private val exact = HashMap<String, Int>()
        private val loose = HashMap<String, Int?>()
        private val updated = HashMap<Int, String>()

        fun add(systemId: String, roms: List<RomMRom>) {
            for (rom in roms) {
                exact["$systemId/${rom.fileName.lowercase()}"] = rom.id
                val key = "$systemId/${RomMMatch.loose(rom.fileName)}"
                loose[key] = if (key in loose) null else rom.id
                rom.updatedAt?.let { updated[rom.id] = it }
            }
        }

        fun romId(systemId: String, fileName: String): Int? =
            exact["$systemId/${fileName.lowercase()}"] ?: loose["$systemId/${RomMMatch.loose(fileName)}"]

        fun updatedAt(romId: Int): String? = updated[romId]
    }

    private suspend fun romIdFor(cfg: RomMConfig, systemId: String, fileName: String): Int? = indexLock.withLock {
        if (indexFor != cfg.address) {
            val client = clientFor(cfg)
            val seen = RomIndex()
            for (platform in client.platforms()) {
                val system = RomMApi.systemFor(platform) ?: continue
                if (platform.romCount == 0) continue
                seen.add(system.id, client.roms(platform.id))
            }
            index = seen
            indexFor = cfg.address
        }
        index.romId(systemId, fileName)
    }

    private fun knownRomId(extras: Map<String, String>): Int? =
        extras[RomMApi.EXTRA_ROM_ID]?.toIntOrNull() ?: run {
            val system = extras[Emulation.EXTRA_SYSTEM] ?: return null
            val file = RomMApi.fileNameOf(extras) ?: return null
            index.romId(system, file)
        }

    /** When the server last changed [extras]' ROM, from the last game list read; null when not known yet. */
    override fun version(source: String, extras: Map<String, String>): String? {
        if (source != GameSource.EMULATION.name || indexFor == null) return null
        return knownRomId(extras)?.let(index::updatedAt)
    }

    /**
     * A ROM's art on the server: a RomM entry by its id, a game in the ROMs folder by its system and file name. Null when
     * the server has none of it or can't be reached (Lumen's own sources then stand in).
     */
    override suspend fun art(game: GameEntity): ServerArt? = withContext(Dispatchers.IO) {
        if (game.source != GameSource.EMULATION.name) return@withContext null
        val cfg = current() ?: return@withContext null
        try {
            val extras = game.launchExtras
            val romId = extras[RomMApi.EXTRA_ROM_ID]?.toIntOrNull()
                ?: run {
                    val system = extras[Emulation.EXTRA_SYSTEM] ?: return@withContext null
                    val file = RomMApi.fileNameOf(extras) ?: return@withContext null
                    romIdFor(cfg, system, file)
                }
                ?: return@withContext null
            clientFor(cfg).art(romId).takeUnless { it.isEmpty }?.let { art ->
                fun url(path: String) = ServerArt.URL_PREFIX + path
                ServerArt(
                    coverUrls = art.coverPaths.map(::url),
                    heroUrls = art.heroPaths.map(::url),
                    logoUrls = art.logoPaths.map(::url),
                    screenshotUrls = art.screenshotPaths.map(::url),
                    videoUrl = art.videoPath?.let(::url),
                    youtubeId = art.youtubeId,
                    description = art.summary,
                )
            }
        } catch (e: IOException) {
            LumenLog.w(TAG, "RomM art unavailable", e.message)
            null
        }
    }

    override suspend fun key(): String? = current()?.address

    override suspend fun bytes(url: String, maxBytes: Int): ByteArray? {
        if (!ServerArt.isServerUrl(url)) return null
        val cfg = current() ?: throw RomMException("The RomM server isn't set up any more.")
        return withContext(Dispatchers.IO) { clientFor(cfg).bytes(url.removePrefix(ServerArt.URL_PREFIX), maxBytes) }
    }

    override suspend fun saveVideo(url: String, file: File, maxBytes: Long): Boolean {
        if (!ServerArt.isServerUrl(url)) return false
        val cfg = current() ?: return false
        return withContext(Dispatchers.IO) {
            try {
                clientFor(cfg).saveTo(url.removePrefix(ServerArt.URL_PREFIX), file, maxBytes)
            } catch (_: IOException) {
                false
            }
        }
    }

    private fun serverKey(address: String): String =
        MessageDigest.getInstance("SHA-256").digest(address.lowercase().toByteArray()).take(4).joinToString("") { "%02x".format(it) }

    private companion object {
        const val TAG = "LumenRomM"
    }
}
