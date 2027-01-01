package dev.odinportal.lumen.core.metadata

import dev.odinportal.lumen.core.diagnostics.LumenLog
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.util.Log
import dev.odinportal.lumen.core.db.GameEntity
import dev.odinportal.lumen.core.db.LumenDatabase
import dev.odinportal.lumen.core.db.MetadataEntity
import dev.odinportal.lumen.core.db.MetadataMatchEntity
import dev.odinportal.lumen.core.db.MetadataStatus
import dev.odinportal.lumen.core.library.GameEntry
import dev.odinportal.lumen.core.library.GameSource
import dev.odinportal.lumen.core.library.InstallState
import dev.odinportal.lumen.core.library.LibraryRepository
import dev.odinportal.lumen.core.library.steamSiblingId
import dev.odinportal.lumen.core.settings.MediaDownloads
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException
import java.io.File
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

object MetadataProviders {
    const val STEAM = "steam"
    const val STEAMGRIDDB = "steamgriddb"
    const val IGDB = "igdb"
    const val LOCAL = "local"
    /** The player's own game server (LumenDo: RomM). */
    const val SERVER = "server"
    const val NONE = "none"
}

/**
 * Keyless-first metadata and artwork ingest (ADR-0008, ADR-0015, ADR-0017). One low-priority background worker
 * resolves each game to a Steam app (known appid, else a title search), else to an exactly named IGDB game; a Steam
 * game missing a hero or logo gets IGDB's, SteamGridDB (the user's own key, else the artwork server) fills what is still
 * missing, and the game's own icon is the last resort. Games without a Steam trailer get a YouTube one (looked up at most every 30 days).
 * Derivatives are WebP files in `filesDir/art/<gameId>/`, the result is stored in Room, and the UI only ever reads
 * local files. New and never-fetched games are queued automatically, recently played first. A matched game left
 * without a logo looks for one again on a growing backoff ([IngestPolicy.isLogoRetryDue]), so no state is permanent.
 *
 * Nothing reaches a provider until [mediaDownloads] allows it (Selene's DownloadConsent): with Game art off no image is
 * downloaded (the game's own icon still makes its art) and the row is fetched again once art is wanted; with Trailers
 * off there is no YouTube lookup and [all] carries no trailers, so nothing plays. Withdrawn consent drops the queue and
 * stops the game in progress at its next request; what was downloaded stays.
 */
class SteamMetadataRepository(
    private val context: Context,
    private val database: LumenDatabase,
    private val library: LibraryRepository,
    private val scope: CoroutineScope,
    /** The user's download choices; null until they have been read, which counts as no consent. */
    private val mediaDownloads: StateFlow<MediaDownloads?>,
    /** The build's artwork server ([ArtServer], D-6), used while the user has set none; null or blank for none. */
    private val artServerDefault: String? = null,
    private val artServerHosts: ArtServerHosts = ArtServerHosts(),
    /** The build's game-info relay ([GameInfoRelay], `server/game-info`); null or blank for none (no game info outside Steam). */
    gameInfoServer: String? = null,
    private val http: MetadataHttp = ArtServer.normalize(gameInfoServer)?.let(ArtServer::host).let { relayHost ->
        UrlConnectionHttp(userAgent(context), extraHosts = { artServerHosts.hosts + setOfNotNull(relayHost) })
    },
    private val credentials: CredentialStore = CredentialStore(AndroidKeystoreCipher(), DataStoreSealedStorage(context)),
    private val localArt: LocalArtLoader = AndroidLocalArtLoader(context),
    private val artRoot: File = File(context.filesDir, "art"),
    private val storageCapBytes: Long = ArtMath.STORAGE_CAP_BYTES,
    private val clock: () -> Long = System::currentTimeMillis,
    private val ingestDispatcher: CoroutineDispatcher = lowPriorityDispatcher(),
    private val autoIngest: Boolean = true,
    igdbProvider: (MetadataHttp) -> IgdbProvider = { GameInfoRelay(it, ArtServer.normalize(gameInfoServer), clock = clock) },
    trailerSearchProvider: (MetadataHttp) -> TrailerSearch = { YouTubeTrailerSearch(it) },
    /** The player's own server's art for ROMs (LumenDo: RomM), first; null for none. */
    private val serverArt: ServerArtSource? = null,
) : MetadataRepository {
    private val gameDao = database.gameDao()
    private val metadataDao = database.metadataDao()

    private val userFiles = UserArtFiles(File(context.filesDir, "user_art"))

    /** LumenDo: the chosen covers kept in step with the player's server (RomM), both ways ([CoverSync]). */
    private val coverSync = CoverSyncState(File(File(context.filesDir, "user_art"), "cover-sync.json"))
    private val coverLock = Mutex()

    /** When covers that couldn't be sent are tried again by themselves, and the wait before the next try. */
    @Volatile private var nextCoverTryAt = 0L
    @Volatile private var coverRetryMillis = COVER_RETRY_FIRST_MS

    /** The pictures the player chose, by game and kind, as file URIs: laid over the downloaded art in [all]. */
    private val userUris = MutableStateFlow<Map<String, Map<ArtKind, String>>>(emptyMap())

    override val userArt: StateFlow<Map<String, Set<ArtKind>>> = userUris
        .map { all -> all.mapValues { it.value.keys } }
        .stateIn(scope, SharingStarted.Eagerly, emptyMap())

    init {
        scope.launch(Dispatchers.IO) {
            userUris.value = userFiles.scan().keys.associateWith(userFiles::uris)
        }
    }

    override val all: StateFlow<Map<String, GameMetadata>> = combine(
        metadataDao.observeAll(),
        mediaDownloads.map { it?.trailersAllowed == true }.distinctUntilChanged(),
        metadataDao.observeSteamMatches(),
        userUris,
    ) { rows, trailers, steamMatches, chosen ->
        val steamApps = steamMatches.mapNotNull { m -> m.providerId.toIntOrNull()?.takeIf { it > 0 }?.let { m.gameId to it } }.toMap()
        val downloaded = rows.filter { it.status == MetadataStatus.OK }.associate { row ->
            val metadata = MetadataMapping.toMetadata(row).copy(steamAppId = steamApps[row.gameId])
            row.gameId to if (trailers) metadata else metadata.copy(trailers = emptyList())
        }
        if (chosen.isEmpty()) {
            downloaded
        } else {
            // the player's pictures win, a game with none of the downloaded art too
            val merged = downloaded.toMutableMap()
            for ((gameId, uris) in chosen) {
                val blur = uris[ArtKind.BACKGROUND]?.let { UserArtFiles.blurUri(userFiles.dir(gameId), it) }
                merged[gameId] = (downloaded[gameId] ?: GameMetadata(gameId)).withUserArt(uris, blur)
            }
            merged
        }
    }.stateIn(scope, SharingStarted.Eagerly, emptyMap())

    private val ingest = MutableStateFlow<IngestState>(IngestState.Idle)
    override val ingestState: StateFlow<IngestState> = ingest.asStateFlow()

    private val failure = MutableStateFlow<String?>(null)

    /** The last game that failed to ingest and why; it is retried with backoff. */
    val lastFailure: StateFlow<String?> = failure.asStateFlow()

    private val queue = ArrayDeque<String>()
    private val forced = mutableSetOf<String>()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private val pauseReason = MutableStateFlow<String?>(null)
    @Volatile private var completed = 0

    /** The game being fetched's progress, shown again when a pause in the middle of it ends. */
    @Volatile private var lastRunning: IngestState.Running? = null

    /** The game being fetched; a pass that sees it without a row yet must not queue it a second time. */
    @Volatile private var inFlight: String? = null

    private val pending = MutableStateFlow<Set<String>>(emptySet())
    override val artPending: StateFlow<Set<String>> = pending.asStateFlow()

    /**
     * Failed fetches of rows that keep their details while waiting for art (after Clear downloaded media, lost files or
     * Game art turned on): such a row stays OK, so its backoff is kept here rather than in Room.
     */
    private val pendingFailures = ConcurrentHashMap<String, IngestPolicy.PendingFailure>()

    /** The network was unreachable: the queue waits (nothing is marked failed) until [retryDue]. */
    @Volatile private var offline = false
    private var offlineRetries = 0

    /** One look for due games when the earliest backoff ends; only while ingest isn't paused. Guarded by [queue]. */
    private var retryJob: Job? = null
    private var retryAt = Long.MAX_VALUE

    /** Every provider request waits while ingest is paused and stops when downloads are no longer allowed. */
    private val pausingHttp = object : MetadataHttp {
        override suspend fun get(url: String, headers: Map<String, String>, maxBytes: Int): ByteArray {
            awaitRunnable()
            checkAllowed()
            return http.get(url, headers, maxBytes)
        }

        override suspend fun post(url: String, body: ByteArray, contentType: String, headers: Map<String, String>, maxBytes: Int): ByteArray {
            awaitRunnable()
            checkAllowed()
            return http.post(url, body, contentType, headers, maxBytes)
        }
    }
    private val igdb: IgdbProvider = igdbProvider(pausingHttp)
    private val trailerSearch: TrailerSearch = trailerSearchProvider(pausingHttp)
    private val net = MetadataFetch(pausingHttp, serverArt) {
        awaitRunnable()
        checkAllowed()
    }
    private val sources = GameSources(net, igdb, SteamAppInfoSource(pausingHttp, clock))
    private val artBuilder = ArtBuilder(net, sources, serverArt)

    /** Which server version ([ServerArtSource.version]) each game's art was fetched at (LumenDo), kept in the art folder. */
    private val serverVersions = ServerVersions(File(artRoot, ".server-versions.json"))

    init {
        scope.launch(ingestDispatcher) {
            runCatching { refreshArtForNewRules() }.onFailure { if (it is CancellationException) throw it else LumenLog.w(TAG, "Art rules refresh failed", it.message) }
            runCatching { refreshForServerArt() }.onFailure { if (it is CancellationException) throw it else LumenLog.w(TAG, "Server art refresh failed", it.message) }
            scope.launch(Dispatchers.IO) { sendChosenCovers(now = true) }
            for (signal in wake) if (!offline) drain()
        }
        if (autoIngest) {
            scope.launch {
                val kinds = mediaDownloads.map { it?.takeIf(MediaDownloads::allowed)?.let { d -> Triple(d.gameArt, d.trailers, d.installedOnly) } }.distinctUntilChanged()
                combine(library.games, kinds) { games, wanted -> games to wanted }
                    .collect { (games, wanted) -> if (wanted != null) enqueueDue(games) }
            }
        }
        scope.launch {
            mediaDownloads.collect { if (it?.allowed != true) dropQueue() }
        }
        // LumenDo: covers that couldn't be sent go again when the library is read again (the server may be back)
        if (serverArt != null) {
            scope.launch(Dispatchers.IO) { library.games.collect { sendChosenCovers(now = false) } }
        }
        // the player's Pause in Settings > Downloads: the queue holds where it is and carries on from there
        scope.launch {
            mediaDownloads.map { it?.allowed == true && it.paused }.distinctUntilChanged().collect { paused ->
                if (paused) {
                    cancelRetry()
                    if (!offline) ingest.value = pausedState() ?: return@collect
                } else {
                    val shown = ingest.value
                    if (shown is IngestState.Paused && shown.reason == IngestPolicy.PAUSE_USER) {
                        // a game paused mid-fetch shows its progress again; with games queued the next one shows in a moment
                        val next = pausedState()
                            ?: lastRunning?.takeIf { inFlight != null }
                            ?: IngestState.Paused(IngestPolicy.PAUSE_OFFLINE).takeIf { offline }
                            ?: IngestState.Idle.takeIf { synchronized(queue) { queue.isEmpty() && inFlight == null } }
                        if (next != null) ingest.compareAndSet(shown, next)
                    }
                    wake.trySend(Unit)
                    if (pauseReason.value == null) retryDue()
                }
            }
        }
    }

    override fun metadata(gameId: String): Flow<GameMetadata?> = all.map { it[gameId] }.distinctUntilChanged()

    /**
     * Queues games ahead of the automatic backlog; ignored while downloads are not allowed. Without [force] only games
     * with work to do are queued, so the progress counts real downloads. [force] refetches even when metadata exists
     * (manual matches still win).
     */
    override fun requestIngest(gameIds: Collection<String>, force: Boolean) {
        if (gameIds.isEmpty() || wanted() == null) return
        if (force) {
            enqueueFront(gameIds.distinct(), force = true)
            return
        }
        scope.launch(ingestDispatcher) {
            val rows = metadataDao.getAll().associateBy { it.gameId }
            val now = clock()
            val wanted = wanted() ?: return@launch
            val room = roomForEvicted()
            val known = library.games.value.associateBy { it.id }
            enqueueFront(
                gameIds.distinct().filter { it != inFlight && known[it]?.let { g -> wanted.covers(g) } != false && isDueFor(rows[it], now, wanted, room) },
                force = false,
            )
        }
    }

    /** With "Installed games only", a game that isn't installed gets no downloads (only a forced refresh fetches it). */
    private fun MediaDownloads.covers(game: GameEntry): Boolean = !installedOnly || game.installState == InstallState.INSTALLED

    private fun enqueueFront(front: List<String>, force: Boolean) {
        if (front.isEmpty()) return
        synchronized(queue) {
            queue.removeAll(front.toSet())
            front.asReversed().forEach { queue.addFirst(it) }
            if (force) forced += front
            publishPending()
        }
        wake.trySend(Unit)
    }

    private fun dropQueue() = synchronized(queue) {
        queue.clear()
        forced.clear()
        publishPending()
    }

    /** Publishes [artPending]; call while holding the queue's lock. */
    private fun publishPending() {
        val ids = inFlight?.let { queue.toSet() + it } ?: queue.toSet()
        if (ids != pending.value) pending.value = ids
    }

    /** The current download choices while downloads are allowed, else null. */
    private fun wanted(): MediaDownloads? = mediaDownloads.value?.takeIf { it.allowed }

    private fun checkAllowed() {
        if (wanted() == null) throw DownloadsStopped()
    }

    /** Downloads were withdrawn while a game was being fetched: it stops there without recording a failure. */
    private class DownloadsStopped : Exception("Downloads are off")

    /** The player paused background downloads (Settings > Downloads > Pause downloads). */
    private fun userPaused(): Boolean = mediaDownloads.value?.let { it.allowed && it.paused } == true

    private fun paused(): Boolean = pauseReason.value != null || userPaused()

    /**
     * Why ingest waits now, or null when it may run. The player's pause comes first (it outlasts a game or the screen
     * going off) and keeps the pass's count so Settings and the card can say how far it got.
     */
    private fun pausedState(): IngestState.Paused? = when {
        userPaused() -> {
            val left = synchronized(queue) { queue.size + if (inFlight != null) 1 else 0 }
            IngestState.Paused(IngestPolicy.PAUSE_USER, completed, completed + left)
        }
        else -> pauseReason.value?.let { IngestState.Paused(it) }
    }

    /** Bytes of downloaded and generated art on disk. */
    suspend fun artBytesOnDisk(): Long = withContext(Dispatchers.IO) {
        artRoot.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    /**
     * Deletes every art file and forgets it in Room; details stay. While Game art is on the art is downloaded again,
     * otherwise each game is fetched again once art is turned back on.
     */
    suspend fun clearArt() {
        withContext(ingestDispatcher) {
            artRoot.listFiles()?.forEach { it.deleteRecursively() }
            pendingFailures.clear()
            for (row in metadataDao.getAll()) {
                if (row.status != MetadataStatus.OK) continue
                // evicted art comes back too: the cache is empty now
                metadataDao.upsert(MetadataMapping.withoutArt(row).copy(artEvicted = false))
            }
        }
        offline = false
        if (autoIngest) enqueueDue(library.games.value)
    }

    /**
     * Forgets the art of games whose files are gone (app data restored without `files/art`, or files lost), so the
     * library shows the source's own art instead of empty files, and queues those games to be fetched again. One pass
     * of file checks on the ingest thread; run it after a library refresh. Returns the games that lost their art.
     */
    override suspend fun recoverMissingArt(): List<String> {
        val recovered = withContext(ingestDispatcher) {
            metadataDao.getAll()
                .filter { it.status == MetadataStatus.OK && !it.artEvicted && MetadataMapping.hasMissingArt(it) }
                .mapNotNull { stale ->
                    // Re-read: the worker may have rewritten this game since the scan.
                    val row = metadataDao.get(stale.gameId)?.takeIf { it == stale && it.gameId != inFlight } ?: return@mapNotNull null
                    gameDir(row.gameId).deleteRecursively()
                    metadataDao.upsert(MetadataMapping.withoutArt(row))
                    row.gameId
                }
        }
        if (recovered.isNotEmpty()) {
            Log.i(TAG, "Art files missing for ${recovered.size} games; fetching again")
            requestIngest(recovered)
        }
        return recovered
    }

    override fun setPaused(paused: Boolean, reason: String) {
        if (paused) {
            val why = reason.ifBlank { "Paused" }
            pauseReason.value = why
            ingest.value = pausedState() ?: IngestState.Paused(why)
            cancelRetry()
        } else {
            val wasPaused = pauseReason.value != null
            pauseReason.value = null
            if (ingest.value is IngestState.Paused && !offline) ingest.value = pausedState() ?: IngestState.Idle
            // back from a game or the screen: look again for games whose retry came due meanwhile
            if (wasPaused) retryDue() else wake.trySend(Unit)
        }
    }

    /**
     * Queues every game that is due now and restarts a queue that stopped offline. Event-driven (Lumen back in front,
     * a failure's backoff ending while Lumen stays open); nothing is fetched while ingest is paused.
     */
    override fun checkServerChanges() {
        if (serverArt == null) return
        // LumenDo: covers that couldn't be sent go again after a refresh too (the server may be back)
        scope.launch(Dispatchers.IO) { sendChosenCovers(now = false) }
        if (!autoIngest) return
        scope.launch(ingestDispatcher) { if (wanted() != null) enqueueDue(library.games.value) }
    }

    override fun retryDue() {
        if (!autoIngest) return
        offline = false
        if (ingest.value == IngestState.Paused(IngestPolicy.PAUSE_OFFLINE) && pauseReason.value == null) {
            ingest.value = pausedState() ?: IngestState.Idle
        }
        scope.launch(ingestDispatcher) { enqueueDue(library.games.value) }
        wake.trySend(Unit)
    }

    /** Looks for due games again at [at], unless a look is already set for no later. */
    private fun scheduleRetry(at: Long) {
        if (!autoIngest || paused()) return
        synchronized(queue) {
            if (retryJob?.isActive == true && retryAt <= at) return
            retryJob?.cancel()
            retryAt = at
            retryJob = scope.launch {
                delay((at - clock()).coerceAtLeast(0))
                synchronized(queue) { retryAt = Long.MAX_VALUE }
                if (!paused()) retryDue()
            }
        }
    }

    private fun cancelRetry() = synchronized(queue) {
        retryJob?.cancel()
        retryJob = null
        retryAt = Long.MAX_VALUE
    }

    /** Stores the user's SteamGridDB key (or removes it with null) and refetches games Steam could not match. */
    suspend fun setSteamGridDbKey(key: String?) {
        credentials.setSteamGridDbKey(key)
        if (key.isNullOrBlank()) return
        val retry = metadataDao.getAll()
            .filter { it.status != MetadataStatus.OK || it.source == MetadataProviders.LOCAL }
            .map { it.gameId }
        requestIngest(retry, force = true)
    }

    /**
     * Stores the user's artwork server address (or removes it with null, leaving the build's default if any) and refetches
     * games Steam could not match. Throws [IllegalArgumentException] for an address that isn't https.
     */
    suspend fun setArtServerUrl(url: String?) {
        credentials.setArtServerUrl(url)
        if (url.isNullOrBlank()) return
        val retry = metadataDao.getAll()
            .filter { it.status != MetadataStatus.OK || it.source == MetadataProviders.LOCAL }
            .map { it.gameId }
        requestIngest(retry, force = true)
    }

    /** The address the user set; null when none (the build's default may still be in use, see [artServerDefault]). */
    suspend fun artServerUrl(): String? = credentials.artServerUrl()

    /** The user's key, else the artwork server (theirs, else the build's), else null: SteamGridDB is not asked. */
    private suspend fun sgdbAccess(): SgdbAccess? {
        val server = credentials.artServerUrl() ?: ArtServer.normalize(artServerDefault)
        artServerHosts.hosts = setOfNotNull(server?.let(ArtServer::host))
        return SgdbAccess.resolve(credentials.steamGridDbKey(), server)
    }

    /** [CredentialState.NEEDS_REENTRY] when a stored key can no longer be decrypted (e.g. after a device restore). */
    suspend fun steamGridDbKeyState(): CredentialState = credentials.steamGridDbState()

    /** Pins a game to a Steam app, or to "no match" with null, and refetches it. */
    suspend fun setManualMatch(gameId: String, steamAppId: Int?) {
        require(steamAppId == null || steamAppId > 0) { "Steam app ids are positive" }
        metadataDao.upsertMatch(
            MetadataMatchEntity(
                gameId = gameId,
                provider = if (steamAppId == null) MetadataProviders.NONE else MetadataProviders.STEAM,
                providerId = steamAppId?.toString(),
                matchedTitle = null,
                manual = true,
                updatedAt = clock(),
            ),
        )
        requestIngest(listOf(gameId), force = true)
    }

    override fun markTrailerUnplayable(gameId: String, youtubeId: String) {
        scope.launch(ingestDispatcher) {
            val row = metadataDao.get(gameId) ?: return@launch
            val trailers = MetadataMapping.decodeTrailers(row.trailersJson)
            if (trailers.none { it.youtubeId == youtubeId }) return@launch
            LumenLog.w(TAG, "YouTube trailer cannot be embedded; dropped", "$youtubeId of $gameId")
            metadataDao.upsert(
                row.copy(
                    trailersJson = MetadataMapping.encodeTrailers(trailers.filterNot { it.youtubeId == youtubeId }),
                    trailerCheckedAt = clock(),
                ),
            )
        }
    }

    /**
     * Once per [ART_RULES] change, the games' art is fetched again under the new rules (2: official covers, logos and
     * tiles before SteamGridDB's community art and Steam's stale unhashed files, every game; 3: IGDB's narrower key art as
     * the background, IGDB's games). The art on screen stays until its
     * replacement is written; the queue takes the games as usual (Downloads' choices, pause and progress).
     */
    private suspend fun refreshArtForNewRules() {
        val marker = File(artRoot, ART_RULES_FILE)
        val done = runCatching { marker.readText().trim().toInt() }.getOrDefault(0)
        if (done >= ART_RULES) return
        // 4: tiles as a console store's (key art and logo), made again from the art already on the device
        val tiles = File(artRoot, ".tiles")
        if (done < 4 || tiles.takeIf { it.isFile }?.readText()?.trim() != TILES_VERSION) {
            rebuildTilesLocally()
            artRoot.mkdirs()
            tiles.writeText(TILES_VERSION)
            if (done in 3 until 4) marker.writeText("4")
        }
        // 5: SteamGridDB's squares whole, as Selene's; kept at 4 until SteamGridDB answers
        if (done >= 3) {
            if (fetchSquaresFromSgdb()) {
                artRoot.mkdirs()
                marker.writeText(ART_RULES.toString())
            }
            return
        }
        // 3 changed only IGDB's backgrounds (its key art less wide than a screen counts): after 2, only IGDB's games again
        val sources = if (done >= 2) setOf(MetadataProviders.IGDB) else null
        val stale = metadataDao.getAll().filter { row ->
            row.status == MetadataStatus.OK && !row.artEvicted && row.artBytes > 0 &&
                row.source != null && row.source != MetadataProviders.LOCAL && row.fetchedAtMillis != IngestPolicy.ART_PENDING_FETCHED_AT &&
                (sources == null || row.source in sources)
        }
        stale.forEach { metadataDao.upsert(it.copy(fetchedAtMillis = IngestPolicy.ART_PENDING_FETCHED_AT)) }
        artRoot.mkdirs()
        marker.writeText(ART_RULES.toString())
        if (stale.isNotEmpty() && wanted() != null) enqueueDue(library.games.value)
    }

    /**
     * When the player's server is set up or changed (LumenDo), the ROMs' art is fetched again once, from it first: what
     * was downloaded before the server stays until each game's turn comes.
     */
    private suspend fun refreshForServerArt() {
        val key = serverArt?.key() ?: return
        val marker = File(artRoot, SERVER_ART_FILE)
        if (runCatching { marker.readText().trim() }.getOrNull() == key) return
        val stale = metadataDao.getAll().filter { row ->
            row.status != MetadataStatus.ERROR && !row.artEvicted && row.fetchedAtMillis != IngestPolicy.ART_PENDING_FETCHED_AT &&
                gameDao.get(row.gameId)?.source == dev.odinportal.lumen.core.library.GameSource.EMULATION.name
        }
        stale.forEach { metadataDao.upsert(it.copy(fetchedAtMillis = IngestPolicy.ART_PENDING_FETCHED_AT)) }
        artRoot.mkdirs()
        marker.writeText(key)
        if (stale.isNotEmpty() && wanted() != null) enqueueDue(library.games.value)
    }

    /**
     * A ROM whose art the player's server changed since it was fetched (LumenDo: RomM's `updated_at` moved), its row
     * set to fetch again. Only from what the server last said; a game fetched before this was kept is fetched once.
     */
    private suspend fun changedOnServer(game: GameEntry, row: MetadataEntity?): Boolean {
        val source = serverArt ?: return false
        if (row == null || row.status == MetadataStatus.ERROR || row.artEvicted || row.fetchedAtMillis == IngestPolicy.ART_PENDING_FETCHED_AT) return false
        val version = source.version(game.source.name, game.launchExtras) ?: return false
        if (serverVersions.get(game.id) == version) return false
        metadataDao.upsert(row.copy(fetchedAtMillis = IngestPolicy.ART_PENDING_FETCHED_AT))
        return true
    }

    private val squarePicksFile get() = File(artRoot, "square-picks.json")

    /** Which SteamGridDB square [gameId] shows (0: the best voted), moved on by [nextSquareArt]. */
    private fun squarePick(gameId: String): Int =
        runCatching { org.json.JSONObject(squarePicksFile.readText()).optInt(gameId, 0) }.getOrDefault(0)

    /**
     * The square [gameId] shows now: when the one picked couldn't be used and a later one was, the next Next square art
     * goes on from that one (it went on from the one picked, landing on the square already shown).
     */
    private fun saveSquarePick(gameId: String, pick: Int) {
        val picks = runCatching { org.json.JSONObject(squarePicksFile.readText()) }.getOrDefault(org.json.JSONObject())
        if (picks.optInt(gameId, 0) == pick) return
        picks.put(gameId, pick)
        artRoot.mkdirs()
        squarePicksFile.writeText(picks.toString())
    }

    /** Which SteamGridDB picture of each kind a game is on (Game options > Artwork > Next ...), by `gameId|kind`. */
    private val userPicksFile get() = File(File(context.filesDir, "user_art"), "picks.json")

    private fun userPick(gameId: String, kind: ArtKind): Int =
        runCatching { org.json.JSONObject(userPicksFile.readText()).optInt("$gameId|${kind.name}", 0) }.getOrDefault(0)

    private fun savePick(gameId: String, kind: ArtKind, pick: Int) {
        val picks = runCatching { org.json.JSONObject(userPicksFile.readText()) }.getOrDefault(org.json.JSONObject())
        picks.put("$gameId|${kind.name}", pick)
        userPicksFile.parentFile?.mkdirs()
        userPicksFile.writeText(picks.toString())
    }

    private fun publishUserArt(gameId: String) {
        val uris = userFiles.uris(gameId)
        userUris.value = if (uris.isEmpty()) userUris.value - gameId else userUris.value + (gameId to uris)
    }

    override suspend fun setUserArt(gameId: String, kind: ArtKind, uri: String): Boolean = withContext(Dispatchers.IO) {
        val bytes = try {
            context.contentResolver.openInputStream(Uri.parse(uri))?.use { it.readNBytes(MetadataHttp.MAX_IMAGE_BYTES) }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
        bytes != null && keepUserArt(gameId, kind, bytes)
    }

    /** [bytes] as [kind]'s picture for [gameId], cut to size as the downloaded art is; false when they aren't a picture. */
    private fun keepUserArt(gameId: String, kind: ArtKind, bytes: ByteArray): Boolean {
        val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return false
        val size = ArtMath.decodeTarget(bounds.outWidth, bounds.outHeight, kind.derivative)
        val source = ArtProcessor.decode(bytes, size.width, size.height) ?: return false
        val d = kind.derivative
        val out = if (d.fit) ArtProcessor.fitTo(source, d.width, d.height) else ArtProcessor.centerCropTo(source, d.width, d.height)
        userFiles.dir(gameId).mkdirs()
        ArtProcessor.writeWebp(out, userFiles.file(gameId, kind), alpha = kind == ArtKind.LOGO)
        if (kind == ArtKind.BACKGROUND) {
            val blur = ArtProcessor.blurred(out, Derivative.HERO_BLUR.width, Derivative.HERO_BLUR.height, HERO_BLUR_RADIUS)
            ArtProcessor.writeWebp(blur, File(userFiles.dir(gameId), UserArtFiles.BLUR))
        }
        publishUserArt(gameId)
        // LumenDo: a cover goes to the player's server too (the background stays on the device: RomM has no field for it)
        if (kind == ArtKind.COVER && serverArt != null) {
            coverSync.chosen(gameId, clock())
            scope.launch(Dispatchers.IO) { sendChosenCovers(now = true) }
        }
        return true
    }

    /**
     * LumenDo: the covers chosen in Lumen that the server doesn't have yet, sent one by one. [now] for a cover just
     * chosen (or at start); otherwise only once the wait after a failure is over, doubling up to an hour.
     */
    private suspend fun sendChosenCovers(now: Boolean) {
        val source = serverArt ?: return
        if (coverSync.pending().isEmpty()) return
        if (!now && clock() < nextCoverTryAt) return
        coverLock.withLock {
            for ((gameId, at) in coverSync.pending()) {
                val game = gameDao.get(gameId)
                val file = userFiles.file(gameId, ArtKind.COVER)
                if (game == null || !file.isFile) {
                    coverSync.dropPending(gameId, at)
                    continue
                }
                val bytes = try {
                    file.readBytes()
                } catch (_: IOException) {
                    continue
                }
                when (val sent = source.sendCover(game, bytes)) {
                    is CoverSend.Sent -> {
                        sent.version?.let { serverVersions.put(gameId, it) }
                        val baseline = sent.coverUrl?.let { url ->
                            try {
                                source.bytes(url, MetadataHttp.MAX_IMAGE_BYTES)?.let(CoverSync::hash)
                            } catch (_: IOException) {
                                null
                            }
                        }
                        coverSync.sent(gameId, at, baseline)
                        coverRetryMillis = COVER_RETRY_FIRST_MS
                        nextCoverTryAt = 0L
                    }
                    CoverSend.NotOnServer, CoverSend.Off -> coverSync.dropPending(gameId, at)
                    CoverSend.Refused -> {
                        nextCoverTryAt = clock() + COVER_RETRY_MAX_MS
                        return
                    }
                    CoverSend.Failed -> {
                        nextCoverTryAt = clock() + coverRetryMillis
                        coverRetryMillis = (coverRetryMillis * 2).coerceAtMost(COVER_RETRY_MAX_MS)
                        return
                    }
                }
            }
        }
    }

    /**
     * LumenDo: [gameId]'s cover on the server read again ([server]'s first, changed there at [version]) against the one
     * the player chose in Lumen ([CoverSync.decide]): a cover changed on the server after the choice replaces it.
     */
    private suspend fun syncCoverFromServer(gameId: String, server: ServerArt, version: String?) {
        val source = serverArt ?: return
        val url = server.coverUrls.firstOrNull() ?: return
        if (!userFiles.file(gameId, ArtKind.COVER).isFile) return
        val bytes = try {
            source.bytes(url, MetadataHttp.MAX_IMAGE_BYTES)
        } catch (_: IOException) {
            null
        } ?: return
        val hash = CoverSync.hash(bytes)
        coverLock.withLock {
            val hasLocal = userFiles.file(gameId, ArtKind.COVER).isFile
            when (CoverSync.decide(coverSync.get(gameId), hasLocal, hash, CoverSync.parseTime(version))) {
                CoverOutcome.NOTHING, CoverOutcome.KEEP_LOCAL -> Unit
                CoverOutcome.ADOPT -> coverSync.inStep(gameId, hash)
                CoverOutcome.TAKE_SERVER -> {
                    userFiles.clear(gameId, ArtKind.COVER)
                    coverSync.inStep(gameId, hash)
                    publishUserArt(gameId)
                }
            }
        }
    }

    /** One Next art at a time: two presses close together both went on from the same pick, landing on the same picture. */
    private val providerArtLock = Mutex()

    override suspend fun nextProviderArt(gameId: String, kind: ArtKind): Boolean = providerArtLock.withLock { nextProviderArtNow(gameId, kind) }

    /**
     * SteamGridDB's pictures of [kind] for [gameId], best first (Next art's order); empty with the downloads off, no access to
     * SteamGridDB or no game there. Throws [IOException], [JSONException] or [DownloadsStopped].
     */
    private suspend fun providerImages(gameId: String, kind: ArtKind): List<SgdbImage> {
        // the downloads are off (or paused for good): nothing to fetch
        if (wanted()?.gameArt != true) return emptyList()
        val sgdb = sgdbAccess() ?: return emptyList()
        val game = gameDao.get(gameId) ?: return emptyList()
        val title = game.customTitle?.takeIf { it.isNotBlank() } ?: game.title
        val sgdbGameId = metadataDao.match(gameId)?.takeIf { it.provider == MetadataProviders.STEAMGRIDDB }?.providerId?.toLongOrNull()
            ?: sources.searchSgdb(title, sgdb)?.providerId?.toLongOrNull()
            ?: return emptyList()
        return when (kind) {
            ArtKind.COVER -> sources.sgdbImages(SteamGridDb.gridsUrl(sgdbGameId, square = false, sgdb.apiBase), sgdb)
            ArtKind.TILE -> sources.sgdbImages(SteamGridDb.gridsUrl(sgdbGameId, square = true, sgdb.apiBase), sgdb)
            ArtKind.BACKGROUND -> SteamGridDb.sharpestHeroesFirst(sources.sgdbImages(SteamGridDb.heroesUrl(sgdbGameId, sgdb.apiBase), sgdb))
            ArtKind.LOGO -> sources.sgdbImages(SteamGridDb.logosUrl(sgdbGameId, sgdb.apiBase), sgdb)
        }.take(MAX_ART_CHOICES)
    }

    override suspend fun providerArtChoices(gameId: String, kind: ArtKind): List<ArtChoice> = withContext(Dispatchers.IO) {
        try {
            providerImages(gameId, kind).mapIndexed { index, image ->
                ArtChoice(index, image.url, image.thumb ?: image.url, image.width, image.height)
            }
        } catch (_: DownloadsStopped) {
            emptyList()
        } catch (e: JSONException) {
            throw IOException("SteamGridDB sent something Lumen can't read", e)
        }
    }

    override suspend fun useProviderArt(gameId: String, kind: ArtKind, choice: ArtChoice): Boolean = providerArtLock.withLock {
        withContext(ingestDispatcher) {
            if (wanted()?.gameArt != true) return@withContext false
            try {
                val bytes = net.fetch(choice.url, maxBytes = MetadataHttp.MAX_IMAGE_BYTES)
                keepUserArt(gameId, kind, bytes).also { kept -> if (kept) savePick(gameId, kind, choice.index) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: DownloadsStopped) {
                false
            } catch (e: IOException) {
                LumenLog.w(TAG, "Provider art failed", e.message)
                false
            }
        }
    }

    private suspend fun nextProviderArtNow(gameId: String, kind: ArtKind): Boolean = withContext(ingestDispatcher) {
        try {
            val images = providerImages(gameId, kind).map { it.url }
            if (images.isEmpty()) return@withContext false
            // the next one after the last chosen; a picture that can't be had or read is passed over
            val start = (userPick(gameId, kind) + 1).mod(images.size)
            for (step in images.indices) {
                val index = (start + step) % images.size
                val bytes = try {
                    net.fetch(images[index], maxBytes = MetadataHttp.MAX_IMAGE_BYTES)
                } catch (e: IOException) {
                    if (isOffline(e) || (e as? HttpStatusException)?.code == 429) throw e
                    LumenLog.w(TAG, "Provider art passed over", e.message)
                    continue
                }
                if (keepUserArt(gameId, kind, bytes)) {
                    savePick(gameId, kind, index)
                    return@withContext true
                }
            }
            false
        } catch (e: CancellationException) {
            throw e
        } catch (_: DownloadsStopped) {
            false
        } catch (e: IOException) {
            LumenLog.w(TAG, "Provider art failed", e.message)
            false
        } catch (e: JSONException) {
            LumenLog.w(TAG, "Provider art failed", e.message)
            false
        }
    }

    override suspend fun clearUserArt(gameId: String, kind: ArtKind?) {
        withContext(Dispatchers.IO) {
            userFiles.clear(gameId, kind)
            // LumenDo: a cover taken back isn't sent; the server keeps the one it has
            if (kind == null || kind == ArtKind.COVER) coverSync.dropPending(gameId)
            if (kind == null) {
                val picks = runCatching { org.json.JSONObject(userPicksFile.readText()) }.getOrNull()
                if (picks != null) {
                    ArtKind.entries.forEach { picks.remove("$gameId|${it.name}") }
                    userPicksFile.writeText(picks.toString())
                }
            }
            publishUserArt(gameId)
        }
    }

    /** Game options > Next square art (Selene's): the next of SteamGridDB's squares for [gameId], fetched now. */
    override fun nextSquareArt(gameId: String) {
        scope.launch(ingestDispatcher) {
            val picks = runCatching { org.json.JSONObject(squarePicksFile.readText()) }.getOrDefault(org.json.JSONObject())
            picks.put(gameId, picks.optInt(gameId, 0) + 1)
            artRoot.mkdirs()
            squarePicksFile.writeText(picks.toString())
            requestIngest(listOf(gameId), force = true)
        }
    }

    /**
     * Every game's SteamGridDB square, fetched once SteamGridDB answers (rules 5: the tile as Selene's, whole). False while
     * it doesn't (the artwork server's key refused, offline): tried again at the next start. A game it has none for keeps
     * its tile.
     */
    private suspend fun fetchSquaresFromSgdb(): Boolean {
        // (at Lumen's start the download choices are still being read: wait for them, or this never ran, 2026-12-07)
        val downloads = withTimeoutOrNull(30_000) { mediaDownloads.filterNotNull().first() } ?: return false
        if (!downloads.allowed || !downloads.gameArt) return false
        val sgdb = sgdbAccess() ?: return true
        val answers = try {
            net.fetchTextOrNull(SteamGridDb.searchUrl("Portal", sgdb.apiBase), sgdb.headers) != null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            false
        }
        if (!answers) return false
        for (row in metadataDao.getAll()) {
            if (row.status != MetadataStatus.OK || row.artEvicted) continue
            val game = gameDao.get(row.gameId) ?: continue
            val title = game.customTitle?.takeIf { it.isNotBlank() } ?: game.title
            val dir = (row.heroUri ?: row.coverUri)?.let { Uri.parse(it).path }?.let(::File)?.parentFile?.takeIf { it.isDirectory } ?: continue
            val bitmap = try {
                val appId = IngestPolicy.steamAppIdOf(game) ?: metadataDao.match(row.gameId)?.takeIf { it.provider == MetadataProviders.STEAM }?.providerId?.toIntOrNull()
                val sgdbId = appId?.let { net.fetchTextOrNull(SteamGridDb.steamGameUrl(it, sgdb.apiBase), sgdb.headers)?.let(SteamGridDb::parseGameId) }
                    ?: sources.searchSgdb(title, sgdb)?.providerId?.toLongOrNull()
                    ?: continue
                val urls = sources.sgdbExtras(SteamGridDb.gridsUrl(sgdbId, square = true, sgdb.apiBase), sgdb).map { it.url }.take(MAX_ART_CHOICES)
                if (urls.isEmpty()) continue
                net.downloadFrom(urls, squarePick(row.gameId), Derivative.SQUARE)?.let { (index, square) ->
                    saveSquarePick(row.gameId, index)
                    square
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                LumenLog.w(TAG, "Square art failed", e.message)
                null
            } ?: continue
            val target = File(dir, "square_sgdb.webp")
            val bytes = ArtProcessor.writeWebp(ArtProcessor.centerCropTo(bitmap, Derivative.SQUARE.width, Derivative.SQUARE.height), target, false)
            val old = row.squareUri?.let { Uri.parse(it).path }?.let(::File)?.takeIf { it.isFile && it != target }
            val freed = old?.length() ?: 0L
            old?.delete()
            val current = metadataDao.get(row.gameId) ?: continue
            metadataDao.upsert(current.copy(squareUri = Uri.fromFile(target).toString(), artBytes = (current.artBytes - freed + bytes).coerceAtLeast(0)))
        }
        return true
    }

    /** Every game's square tile again from its key art and logo files (else its cover), no download ([ArtProcessor.keyArtTile]). */
    private suspend fun rebuildTilesLocally() {
        for (row in metadataDao.getAll()) {
            if (row.status != MetadataStatus.OK || row.artEvicted) continue
            fun file(uri: String?) = uri?.let { Uri.parse(it).path }?.let(::File)?.takeIf { it.isFile }
            val hero = file(row.heroUri)
            val logo = file(row.logoUri)
            val cover = file(row.coverUri)
            val dir = (hero ?: cover)?.parentFile ?: continue
            val tile = try {
                val heroBitmap = hero?.let { android.graphics.BitmapFactory.decodeFile(it.path) }
                val logoBitmap = logo?.let { android.graphics.BitmapFactory.decodeFile(it.path) }
                val coverBitmap = cover?.let { android.graphics.BitmapFactory.decodeFile(it.path) }
                when {
                    coverBitmap != null -> ArtProcessor.centerCropTo(coverBitmap, Derivative.SQUARE.width, Derivative.SQUARE.height)
                    heroBitmap != null && logoBitmap != null -> ArtProcessor.keyArtTile(heroBitmap, logoBitmap, Derivative.SQUARE.width)
                    else -> null
                }
            } catch (e: OutOfMemoryError) {
                null
            } ?: continue
            // a new name, so a picture already on screen from the old file isn't kept from its cache
            val target = File(dir, "tile.webp")
            val bytes = ArtProcessor.writeWebp(tile, target, false)
            val old = file(row.squareUri)?.takeIf { it != target }
            val freed = old?.length() ?: 0L
            old?.delete()
            val current = metadataDao.get(row.gameId) ?: continue
            metadataDao.upsert(current.copy(squareUri = Uri.fromFile(target).toString(), artBytes = (current.artBytes - freed + bytes).coerceAtLeast(0)))
        }
    }

    /** LumenDo: where the player's pictures for [gameId] are, for a backup. */
    internal fun chosenArt(gameId: String): List<File> = userFiles.dir(gameId).listFiles()?.filter { it.isFile }.orEmpty()

    /**
     * LumenDo: what a backup holds of [gameId] ([dev.odinportal.lumen.core.backup.GameBackup]): its details ([info], with
     * the files in [art]), its [match] and the pictures the player chose ([chosen]; [replaceChosen] false keeps one chosen
     * here since). The files are moved in. The game leaves the download queue: it has what it was queued for.
     */
    internal suspend fun restoreGame(gameId: String, info: org.json.JSONObject?, match: org.json.JSONObject?, art: File, chosen: File, replaceChosen: Boolean) {
        withContext(ingestDispatcher) {
            if (info != null) {
                synchronized(queue) {
                    queue.remove(gameId)
                    forced.remove(gameId)
                    publishPending()
                }
                // being fetched right now: that finishes first, or its art would replace the backup's
                withTimeoutOrNull(RESTORE_WAIT_MS) { while (inFlight == gameId) delay(100) }
                val gameDir = gameDir(gameId)
                val dir = File(gameDir, "b" + clock().toString(36))
                moveFolder(art, dir)
                val row = SavedGameInfo.read(gameId, info, dir)
                evictFor(gameId, row.artBytes)
                metadataDao.upsert(row)
                match?.let { SavedGameInfo.readMatch(gameId, it, clock()) }?.let { metadataDao.upsertMatch(it) }
                gameDir.listFiles()?.filter { it != dir }?.forEach { it.deleteRecursively() }
            }
            val pictures = ArtKind.entries.filter { File(chosen, it.file).isFile && (replaceChosen || !userFiles.file(gameId, it).isFile) }
            if (pictures.isNotEmpty()) {
                userFiles.dir(gameId).mkdirs()
                for (kind in pictures) {
                    File(chosen, kind.file).copyTo(userFiles.file(gameId, kind), overwrite = true)
                    if (kind == ArtKind.BACKGROUND) {
                        File(chosen, UserArtFiles.BLUR).takeIf { it.isFile }?.copyTo(File(userFiles.dir(gameId), UserArtFiles.BLUR), overwrite = true)
                    }
                }
                publishUserArt(gameId)
            }
        }
    }

    private fun moveFolder(from: File, to: File) {
        if (!from.isDirectory) return
        to.parentFile?.mkdirs()
        if (!from.renameTo(to)) from.copyRecursively(to, overwrite = true)
    }

    private suspend fun enqueueDue(games: List<GameEntry>) {
        if (games.isEmpty()) return
        val rows = metadataDao.getAll().associateBy { it.gameId }
        val now = clock()
        val wanted = wanted() ?: return
        val room = roomForEvicted()
        val due = games
            .filter { wanted.covers(it) }
            .filter {
                isDueFor(rows[it.id], now, wanted, room) || IngestPolicy.isStaleStreamHostApp(it.source.name, it.title, rows[it.id]) ||
                    changedOnServer(it, rows[it.id])
            }
            .sortedWith(compareByDescending<GameEntry> { it.lastPlayedAtMillis ?: Long.MIN_VALUE })
            .map { it.id }
        // a failure still in its backoff: look again when it ends (only while Lumen stays open)
        val ids = games.mapTo(HashSet()) { it.id }
        nextRetryAt(rows.values.filter { it.gameId in ids }, now)?.let(::scheduleRetry)
        if (due.isEmpty()) return
        synchronized(queue) {
            due.filterNot { it in queue || it == inFlight }.forEach { queue.addLast(it) }
            publishPending()
        }
        wake.trySend(Unit)
    }

    /** The earliest time a failed game of [rows] is due again, or null when none is waiting. */
    private fun nextRetryAt(rows: Collection<MetadataEntity>, now: Long): Long? {
        val errors = rows.filter { it.status == MetadataStatus.ERROR }.map(IngestPolicy::errorRetryAt)
        val pendingArt = rows.mapNotNull { row ->
            pendingFailures[row.gameId]
                ?.takeIf { row.status == MetadataStatus.OK && row.fetchedAtMillis == IngestPolicy.ART_PENDING_FETCHED_AT }
                ?.let { it.atMillis + IngestPolicy.errorBackoff(it.attempts) }
        }
        return (errors + pendingArt).filter { it > now }.minOrNull()
    }

    /** Whether evicted art may come back: the art on disk is well under the cap ([IngestPolicy.EVICTED_REFETCH_SHARE]). */
    private suspend fun roomForEvicted(): Boolean =
        metadataDao.artUsage().sumOf { it.artBytes } < storageCapBytes * IngestPolicy.EVICTED_REFETCH_SHARE

    private fun poll(): Pair<String, Boolean>? = synchronized(queue) {
        val id = queue.removeFirstOrNull() ?: return null
        inFlight = id
        publishPending()
        id to forced.remove(id)
    }

    private fun finishInFlight() = synchronized(queue) {
        inFlight = null
        lastRunning = null
        publishPending()
    }

    /** Puts [gameId] back at the front of the queue: it wasn't fetched (the network was down). */
    private fun requeue(gameId: String, force: Boolean) = synchronized(queue) {
        queue.remove(gameId)
        queue.addFirst(gameId)
        if (force) forced += gameId
        publishPending()
    }

    private fun queued(): Int = synchronized(queue) { queue.size }

    private suspend fun drain() {
        while (true) {
            awaitRunnable()
            val wanted = wanted()
            if (wanted == null) {
                dropQueue()
                break
            }
            val (gameId, force) = poll() ?: break
            var wentOffline = false
            try {
                val row = metadataDao.get(gameId)
                val game = gameDao.get(gameId)
                val title = game?.let { it.customTitle ?: it.title }
                val staleHostApp = game != null &&
                    IngestPolicy.isStaleStreamHostApp(game.source, game.customTitle?.takeIf { it.isNotBlank() } ?: game.title, row)
                if (!force && !staleHostApp && !isDueFor(row, clock(), wanted, roomForEvicted())) continue
                val running = IngestState.Running(completed, completed + queued() + 1, title)
                lastRunning = running
                ingest.value = running
                try {
                    ingestOne(gameId, force)
                    pendingFailures.remove(gameId)
                    offlineRetries = 0
                } catch (e: CancellationException) {
                    throw e
                } catch (_: DownloadsStopped) {
                    dropQueue()
                    break
                } catch (e: Exception) {
                    if (isOffline(e)) {
                        // every game would fail the same way: keep the queue for later instead of marking them all failed
                        Log.i(TAG, "Network unreachable; media downloads wait")
                        wentOffline = true
                    } else {
                        failure.value = "${title ?: gameId}: ${e.message ?: e.javaClass.simpleName}"
                        recordError(gameId)
                    }
                }
            } finally {
                finishInFlight()
            }
            if (wentOffline) {
                requeue(gameId, force)
                offline = true
                completed = 0
                ingest.value = IngestState.Paused(IngestPolicy.PAUSE_OFFLINE)
                scheduleRetry(clock() + IngestPolicy.offlineRetryDelay(offlineRetries++))
                return
            }
            completed++
        }
        completed = 0
        if (pauseReason.value == null) ingest.value = pausedState() ?: IngestState.Idle
    }

    /**
     * Waits while ingest is paused (a game, the screen, or the player's Pause). Also returns when downloads are
     * withdrawn, so the caller's consent check stops a game that was in flight instead of leaving it in [artPending]
     * until the pause ends. A game paused between two requests just waits: its files go to a new folder and its row is
     * written only once all of them are in, so nothing half-fetched counts as done, and it carries on where it was.
     */
    private suspend fun awaitRunnable() {
        ingest.value = pausedState() ?: return
        combine(pauseReason, mediaDownloads) { paused, downloads ->
            downloads?.allowed != true || (paused == null && !downloads.paused)
        }.first { it }
        val running = lastRunning
        if (inFlight != null && running != null) ingest.update { if (it is IngestState.Paused || it == IngestState.Idle) running else it }
    }

    private fun isTrailerLookupDue(row: MetadataEntity?, now: Long): Boolean =
        row != null && IngestPolicy.isTrailerLookupDue(row, MetadataMapping.decodeTrailers(row.trailersJson), now)

    private fun isDueFor(row: MetadataEntity?, now: Long, wanted: MediaDownloads, roomForEvicted: Boolean): Boolean =
        IngestPolicy.isDue(row, now, wanted.gameArt, roomForEvicted, row?.let { pendingFailures[it.gameId] }) ||
            (wanted.gameArt && row != null && IngestPolicy.isLogoRetryDue(row, now)) ||
            (wanted.trailers && isTrailerLookupDue(row, now))

    private suspend fun recordError(gameId: String) {
        val existing = metadataDao.get(gameId)
        if (existing?.status == MetadataStatus.OK) {
            // the row keeps its details; one still waiting for its art backs off in memory instead
            if (existing.fetchedAtMillis == IngestPolicy.ART_PENDING_FETCHED_AT || existing.artEvicted) {
                val attempts = (pendingFailures[gameId]?.attempts ?: 0) + 1
                val at = clock()
                pendingFailures[gameId] = IngestPolicy.PendingFailure(attempts, at)
                scheduleRetry(at + IngestPolicy.errorBackoff(attempts))
            }
            return
        }
        scheduleRetry(clock() + IngestPolicy.errorBackoff((existing?.attempts ?: 0) + 1))
        metadataDao.upsert(MetadataMapping.statusRow(gameId, MetadataStatus.ERROR, (existing?.attempts ?: 0) + 1, clock()))
    }

    private suspend fun ingestOne(gameId: String, force: Boolean) {
        val wanted = wanted() ?: throw DownloadsStopped()
        val game = gameDao.get(gameId) ?: return
        val existing = metadataDao.get(gameId)
        val title = game.customTitle?.takeIf { it.isNotBlank() } ?: game.title
        val staleHostApp = IngestPolicy.isStaleStreamHostApp(game.source, title, existing) && metadataDao.match(gameId)?.manual != true
        if (!force && !staleHostApp && !IngestPolicy.isDue(existing, clock(), wanted.gameArt, roomForEvicted())) {
            if (wanted.gameArt && existing != null && IngestPolicy.isLogoRetryDue(existing, clock())) {
                refreshLogo(existing, game, title, sgdbAccess())
            }
            val current = metadataDao.get(gameId)
            if (wanted.trailers && current != null && isTrailerLookupDue(current, clock())) {
                // the server's trailer (IGDB's, on YouTube) stands: no search replaces it (LumenDo)
                if (serverArt?.art(game)?.trailers(title)?.isNotEmpty() == true) {
                    metadataDao.upsert(current.copy(trailerCheckedAt = clock()))
                } else {
                    refreshYoutubeTrailer(current, title, posters = wanted.gameArt)
                }
            }
            return
        }
        if (!force && copySiblingArt(game, wanted)) return
        val sgdb = if (wanted.gameArt) sgdbAccess() else null

        var match = resolveMatch(game, title, sgdb, force)
        var collected = sources.collect(match, title, sgdb)
        if (collected == null && match.provider == MetadataProviders.STEAM && match.byTitle) {
            match = sources.searchIgdbFor(game, title)
                ?: sgdb?.let { sources.searchSgdb(title, it) }
                ?: Match(MetadataProviders.NONE, null, null, byTitle = true)
            saveMatch(gameId, match)
            collected = sources.collect(match, title, sgdb)
        }
        // the player's server's art and trailers for a ROM go first, Lumen's own sources fill what it lacks (LumenDo)
        val fromServer = if (wanted.gameArt || wanted.trailers) serverArt?.art(game) else null
        val serverVersion = serverArt?.version(game.source, game.launchExtras)
        if (fromServer != null && wanted.gameArt) syncCoverFromServer(gameId, fromServer, serverVersion)
        serverVersion?.let { serverVersions.put(game.id, it) }
        if (fromServer != null) collected = sources.withServerArt(collected, fromServer, title, wanted.trailers)
        if (!wanted.gameArt) collected = collected?.withoutImages()
        var trailerCheckedAt = if (wanted.trailers && fromServer?.trailers(title)?.isNotEmpty() == true) clock() else 0L
        if (collected != null && collected.trailers.isEmpty() && wanted.trailers) {
            val lookup = youtubeTrailers(title, existing)
            trailerCheckedAt = lookup.checkedAt
            val found = if (wanted.gameArt) lookup.trailers else lookup.trailers.map { it.copy(posterUri = null) }
            collected = collected.copy(trailers = found)
        }
        val igdbGap = if (wanted.gameArt && collected?.source == MetadataProviders.STEAM) steamGapFiller(gameId, title, match.igdbId) else null

        val local = localArt.load(game)
        if (collected == null && local == null) {
            // a host app's old store data goes even with no box art to replace it
            if (existing?.status != MetadataStatus.OK || staleHostApp) {
                metadataDao.upsert(MetadataMapping.statusRow(gameId, MetadataStatus.NOT_FOUND, 0, clock()))
            }
            return
        }

        val now = clock()
        val stamp = now.toString(36)
        val gameDir = gameDir(gameId)
        val dir = File(gameDir, stamp)
        val built = try {
            artBuilder.build(dir, collected, local, sgdb, igdbGap, squarePick(gameId))
        } catch (e: Exception) {
            dir.deleteRecursively()
            throw e
        }
        built.squarePick?.let { saveSquarePick(gameId, it) }
        evictFor(gameId, built.bytes)
        val metadata = GameMetadata(
            gameId = gameId,
            description = collected?.description,
            developer = collected?.developer,
            publisher = collected?.publisher,
            releaseDate = collected?.releaseDate,
            genres = collected?.genres.orEmpty(),
            coverUri = built.cover,
            squareUri = built.square,
            heroUri = built.hero,
            heroBlurUri = built.heroBlur,
            logoUri = built.logo,
            screenshotUris = built.screenshots,
            screenshotFullUris = built.screenshotsFull,
            trailers = built.trailers,
            dominantColor = built.dominantColor,
            heroBrightness = built.heroBrightness,
            source = collected?.source ?: MetadataProviders.LOCAL,
            fetchedAtMillis = if (wanted.gameArt) now else IngestPolicy.ART_PENDING_FETCHED_AT,
            criticScore = collected?.criticScore,
            communityScore = collected?.communityScore,
        )
        metadataDao.upsert(MetadataMapping.toEntity(metadata, built.bytes, trailerCheckedAt = trailerCheckedAt))
        gameDir.listFiles()?.filter { it.name != stamp }?.forEach { it.deleteRecursively() }
    }

    /**
     * GameNative's and DroidDeck's copies of a Steam game (a player on Reddit, 2026-12-09: a big library in both fetched
     * every game's art twice): when the other copy has fresh Steam art, and neither was renamed, matched by hand or moved
     * to another square, that art is copied over on the device instead of fetched again. Both copies need art: the tile
     * shows whichever copy [dev.odinportal.lumen.core.library.GameCopies.rank] puts first. False when it can't be copied.
     */
    private suspend fun copySiblingArt(game: GameEntity, wanted: MediaDownloads): Boolean {
        val siblingId = steamSiblingId(game.id) ?: return false
        if (!wanted.gameArt || !game.customTitle.isNullOrBlank()) return false
        val sibling = gameDao.get(siblingId) ?: return false
        if (!sibling.customTitle.isNullOrBlank()) return false
        val row = metadataDao.get(siblingId) ?: return false
        if (row.status != MetadataStatus.OK || row.source != MetadataProviders.STEAM || row.artEvicted) return false
        if (IngestPolicy.isDue(row, clock(), artWanted = true)) return false
        if (metadataDao.match(game.id)?.manual == true || metadataDao.match(siblingId)?.manual == true) return false
        if (squarePick(game.id) != squarePick(siblingId)) return false
        val files = MetadataMapping.artFiles(row)
        val from = files.firstOrNull()?.parentFile ?: return false
        if (files.any { it.parentFile != from || !it.isFile }) return false
        val stamp = clock().toString(36)
        val gameDir = gameDir(game.id)
        val dir = File(gameDir, stamp)
        val copied = withContext(Dispatchers.IO) {
            try {
                dir.mkdirs()
                files.distinct().forEach { it.copyTo(File(dir, it.name), overwrite = true) }
                true
            } catch (e: IOException) {
                dir.deleteRecursively()
                false
            }
        }
        if (!copied) return false
        fun moved(uri: String?): String? = uri?.let { u ->
            MetadataMapping.localFile(u)?.let { Uri.fromFile(File(dir, it.name)).toString() } ?: u
        }
        fun movedList(json: String) = MetadataMapping.encodeStrings(MetadataMapping.decodeStrings(json).map { moved(it) ?: it })
        val trailers = MetadataMapping.decodeTrailers(row.trailersJson).map { it.copy(posterUri = moved(it.posterUri)) }
        evictFor(game.id, row.artBytes)
        metadataDao.upsert(
            row.copy(
                gameId = game.id,
                coverUri = moved(row.coverUri),
                squareUri = moved(row.squareUri),
                heroUri = moved(row.heroUri),
                heroBlurUri = moved(row.heroBlurUri),
                logoUri = moved(row.logoUri),
                screenshotsJson = movedList(row.screenshotsJson),
                screenshotsFullJson = movedList(row.screenshotsFullJson),
                trailersJson = MetadataMapping.encodeTrailers(trailers),
            ),
        )
        metadataDao.match(siblingId)?.let { metadataDao.upsertMatch(it.copy(gameId = game.id, updatedAt = clock())) }
        gameDir.listFiles()?.filter { it.name != stamp }?.forEach { it.deleteRecursively() }
        return true
    }

    private suspend fun resolveMatch(game: GameEntity, title: String, sgdb: SgdbAccess?, force: Boolean): Match {
        val knownAppId = IngestPolicy.steamAppIdOf(game)
        val stored = metadataDao.match(game.id)
        // a streaming host's own app (Desktop...): Moonlight's box art only, never a game of the same name
        if (stored?.manual != true && IngestPolicy.isStreamHostApp(game.source, title)) {
            return Match(MetadataProviders.NONE, null, null, byTitle = true).also { saveMatch(game.id, it) }
        }
        if (stored != null && (stored.manual || (!force && stored.provider != MetadataProviders.NONE))) {
            return Match(
                stored.provider,
                stored.providerId,
                stored.matchedTitle,
                byTitle = !stored.manual && knownAppId == null,
                igdbId = stored.igdbId,
            )
        }
        // a ROM's art comes only from games on its console (Steam's store and SteamGridDB don't know consoles)
        val romPlatforms = dev.odinportal.lumen.core.library.Emulation.igdbPlatformsFor(game.source, game.launchExtras)
        val match = when {
            knownAppId != null -> Match(MetadataProviders.STEAM, knownAppId.toString(), title, byTitle = false)
            romPlatforms != null -> sources.searchIgdb(title, romPlatforms) ?: Match(MetadataProviders.NONE, null, null, byTitle = true)
            else -> sources.searchSteam(title)
                ?: sources.searchIgdbFor(game, title)
                ?: sgdb?.let { sources.searchSgdb(title, it) }
                ?: Match(MetadataProviders.NONE, null, null, byTitle = true)
        }
        saveMatch(game.id, match)
        return match
    }

    private suspend fun saveMatch(gameId: String, match: Match) {
        val stored = metadataDao.match(gameId)
        if (stored?.manual == true) return
        metadataDao.upsertMatch(
            MetadataMatchEntity(gameId, match.provider, match.providerId, match.title, manual = false, updatedAt = clock(), igdbId = match.igdbId),
        )
    }

    /**
     * IGDB's hero and logo for a Steam game whose own are missing, fetched only when a gap shows up and at most once.
     * IGDB failing here must not lose the Steam metadata, so it is reported and treated as no fill.
     */
    private fun steamGapFiller(gameId: String, title: String, knownIgdbId: Long?): suspend () -> IgdbGame? {
        var fetched = false
        var result: IgdbGame? = null
        return gap@{
            if (fetched) return@gap result
            fetched = true
            val game = try {
                val id = knownIgdbId ?: sources.searchIgdb(title)?.igdbId
                id?.let { igdb.game(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                reportSideFailure("IGDB gap fill for $title", e)
                null
            }
            if (game != null && game.id != knownIgdbId) metadataDao.setIgdbId(gameId, game.id)
            result = game
            game
        }
    }

    private class TrailerLookup(val trailers: List<Trailer>, val checkedAt: Long)

    /** The stored YouTube trailer while its lookup is under 30 days old, else a new lookup. */
    private suspend fun youtubeTrailers(title: String, existing: MetadataEntity?): TrailerLookup {
        val now = clock()
        if (existing != null && now - existing.trailerCheckedAt < IngestPolicy.TRAILER_LOOKUP_MS) {
            val kept = MetadataMapping.decodeTrailers(existing.trailersJson)
                .mapNotNull { trailer -> trailer.youtubeId?.let { trailer.copy(posterUri = YouTubeTrailers.posterUrl(it)) } }
            return TrailerLookup(kept, existing.trailerCheckedAt)
        }
        return try {
            TrailerLookup(listOfNotNull(trailerSearch.find(title)), now)
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            reportSideFailure("YouTube trailer for $title", e)
            TrailerLookup(emptyList(), IngestPolicy.failedTrailerLookupStamp(now))
        } catch (e: JSONException) {
            reportSideFailure("YouTube trailer for $title", e)
            TrailerLookup(emptyList(), IngestPolicy.failedTrailerLookupStamp(now))
        }
    }

    /**
     * A trailer-only pass for a game whose metadata is current: the art stays, the trailer is replaced, and its poster
     * too when [posters] (Game art on).
     */
    private suspend fun refreshYoutubeTrailer(row: MetadataEntity, title: String, posters: Boolean) {
        val lookup = youtubeTrailers(title, row.copy(trailerCheckedAt = 0))
        val artDir = (row.heroUri ?: row.coverUri)?.takeIf { posters }
            ?.let { Uri.parse(it).path }?.let { File(it).parentFile }?.takeIf { it.isDirectory }
        var bytes = row.artBytes
        val trailers = lookup.trailers.mapIndexed { index, trailer ->
            val bitmap = if (artDir != null) trailer.posterUri?.let { net.downloadFirst(listOf(it), Derivative.TRAILER_POSTER) } else null
            val poster = bitmap?.let {
                val file = File(artDir, "trailer_yt_$index.webp")
                bytes -= file.length()
                bytes += ArtProcessor.writeWebp(
                    ArtProcessor.centerCropTo(it, Derivative.TRAILER_POSTER.width, Derivative.TRAILER_POSTER.height),
                    file,
                    false,
                )
                Uri.fromFile(file).toString()
            }
            trailer.copy(posterUri = poster)
        }
        val current = metadataDao.get(row.gameId) ?: return
        metadataDao.upsert(
            current.copy(
                trailersJson = MetadataMapping.encodeTrailers(trailers),
                trailerCheckedAt = lookup.checkedAt,
                artBytes = bytes,
            ),
        )
    }

    private fun reportSideFailure(what: String, e: Exception) {
        LumenLog.w(TAG, "Side lookup failed", what, e)
        failure.value = "$what: ${e.message ?: e.javaClass.simpleName}"
    }

    /**
     * A logo-only look for a matched game whose art has none ([IngestPolicy.isLogoRetryDue]). It asks the same sources
     * as a full fetch (text and image lists only, no other picture is downloaded) and writes the logo beside the game's
     * art. A look that finds nothing, or fails, is counted in [MetadataEntity.attempts] so the next one waits longer.
     */
    private suspend fun refreshLogo(row: MetadataEntity, game: GameEntity, title: String, sgdb: SgdbAccess?) {
        val logo = try {
            val match = resolveMatch(game, title, sgdb, force = false)
            val collected = sources.collect(match, title, sgdb)
            val gap = if (collected?.source == MetadataProviders.STEAM) steamGapFiller(game.id, title, match.igdbId) else null
            collected?.let { artBuilder.findLogo(it, gap, sgdb) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: DownloadsStopped) {
            throw e
        } catch (e: Exception) {
            countLogoLook(row.gameId)
            throw e
        }
        if (logo == null) {
            countLogoLook(row.gameId)
            return
        }
        val current = metadataDao.get(row.gameId)
            ?.takeIf { it.status == MetadataStatus.OK && it.logoUri == null && !it.artEvicted }
        if (current == null) {
            logo.recycle()
            return
        }
        val dir = MetadataMapping.artFiles(current).firstOrNull()?.parentFile?.takeIf { it.isDirectory }
            ?: File(gameDir(row.gameId), clock().toString(36))
        dir.mkdirs()
        val file = File(dir, "logo.webp")
        val bytes = ArtProcessor.writeWebp(ArtProcessor.fitTo(logo, Derivative.LOGO.width, Derivative.LOGO.height), file, true)
        logo.recycle()
        evictFor(row.gameId, bytes)
        metadataDao.upsert(current.copy(logoUri = Uri.fromFile(file).toString(), artBytes = current.artBytes + bytes, attempts = 0))
    }

    private suspend fun countLogoLook(gameId: String) {
        val current = metadataDao.get(gameId)?.takeIf { it.status == MetadataStatus.OK } ?: return
        metadataDao.upsert(current.copy(attempts = current.attempts + 1))
    }

    private suspend fun evictFor(gameId: String, incomingBytes: Long) {
        val usage = metadataDao.artUsage().filter { it.gameId != gameId }
        val victims = ArtMath.evictionOrder(usage, storageCapBytes, incomingBytes, keep = setOf(gameId))
        for (victim in victims) {
            gameDir(victim).deleteRecursively()
            metadataDao.markArtEvicted(victim)
        }
    }

    private fun gameDir(gameId: String): File = File(artRoot, URLEncoder.encode(gameId, Charsets.UTF_8))

    companion object {
        private const val COVER_RETRY_FIRST_MS = 60_000L
        private const val COVER_RETRY_MAX_MS = 60 * 60_000L
        private const val TAG = METADATA_TAG
        private const val RESTORE_WAIT_MS = 60_000L

        /** The art rules' version: a higher one fetches every game's art again once ([refreshArtForNewRules]). */
        private const val ART_RULES = 5

        /** The tiles made on the device from art already there ([rebuildTilesLocally]): 3, Selene's (the cover filling the square). */
        private const val TILES_VERSION = "3"
        private const val ART_RULES_FILE = ".art-rules"
        private const val SERVER_ART_FILE = ".server-art"

        fun userAgent(context: Context): String {
            val version = try {
                context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0)).versionName
            } catch (_: PackageManager.NameNotFoundException) {
                null
            }
            return "Lumen/${version ?: "dev"} (Android launcher)"
        }

        private fun lowPriorityDispatcher(): CoroutineDispatcher =
            Executors.newSingleThreadExecutor { task ->
                Thread({
                    Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
                    task.run()
                }, "lumen-ingest").apply { isDaemon = true }
            }.asCoroutineDispatcher()
    }
}
