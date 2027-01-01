package dev.odinportal.lumen.core.saves

import dev.odinportal.lumen.core.library.GameEntry
import dev.odinportal.lumen.core.session.EndedSession
import dev.odinportal.lumen.core.session.OpenSession
import dev.odinportal.lumen.core.session.SessionTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * LumenDo (user, 2026-12-20): the play sessions, with [sync] told when a game starts and when it ends, so its saves go
 * to the server as it closes. Everything else is [inner]'s.
 */
class SaveSyncSessions(
    private val inner: SessionTracker,
    private val sync: SaveSync,
    private val scope: CoroutineScope,
    private val gameOf: (String) -> GameEntry?,
    /** How a closed game's saves went, to tell the player. */
    private val onEnded: suspend (SaveSyncResult) -> Unit = {},
) : SessionTracker {
    override suspend fun onGameLaunched(game: GameEntry, atMillis: Long) {
        inner.onGameLaunched(game, atMillis)
        sync.launched(game, atMillis)
    }

    override suspend fun onGameResumed(game: GameEntry, atMillis: Long) = inner.onGameResumed(game, atMillis)

    override suspend fun onGameInFront(packageName: String, atMillis: Long) = inner.onGameInFront(packageName, atMillis)

    override suspend fun onGameHidden(atMillis: Long) = inner.onGameHidden(atMillis)

    override suspend fun onLumenResumed(atMillis: Long, runningGameId: String?): List<EndedSession> =
        inner.onLumenResumed(atMillis, runningGameId).also { ended -> ended.forEach { send(it.gameId, atMillis) } }

    override suspend fun onGameEnded(gameId: String, atMillis: Long): EndedSession? =
        inner.onGameEnded(gameId, atMillis).also { if (it != null) send(gameId, atMillis) }

    override suspend fun onLaunchFailed(gameId: String, launchedAtMillis: Long) = inner.onLaunchFailed(gameId, launchedAtMillis)

    override suspend fun openSession(): OpenSession? = inner.openSession()

    private fun send(gameId: String, at: Long) {
        val game = gameOf(gameId) ?: return
        scope.launch { onEnded(sync.ended(game, at)) }
    }
}
