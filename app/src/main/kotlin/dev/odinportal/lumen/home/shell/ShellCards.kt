package dev.odinportal.lumen.home.shell

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.odinportal.lumen.core.session.EndedSession
import dev.odinportal.lumen.core.metadata.IngestPolicy
import dev.odinportal.lumen.core.metadata.IngestState
import dev.odinportal.lumen.home.sound.UiSound
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** Selene's progress card (ProgressToast) for the media download: what is being fetched, how far, then "Downloaded". */
data class DownloadCard(
    val title: String,
    val line: String,
    val count: String,
    val done: Int,
    val total: Int,
    val finished: Boolean,
    /** The player paused the media download (Settings > Downloads). */
    val paused: Boolean = false,
) {
    val fraction: Float get() = if (total <= 0) 0f else (done.toFloat() / total).coerceIn(0f, 1f)
}

/** A media pass's place as "12 of 40": the game being fetched (or next), [done] of [total] being finished. */
fun mediaCount(done: Int, total: Int): String = "${(done + 1).coerceAtMost(total)} of $total"

/** The session card's game ([gameId]) and how long this session was. */
data class SessionCard(val id: Long, val gameId: String, val playedMillis: Long)

/** The cards that come up by themselves: the media download, GameNative's downloads and the session that just ended. */
@Stable
class ShellCards(private val shell: ShellController) {
    private val deps get() = shell.deps

    var downloadCard by mutableStateOf<DownloadCard?>(null)
        private set

    private var downloadCardShownAt = 0L

    private var downloadCardHide: Job? = null

    /** The media download's state (once per game, not per file) for Settings > Downloads' status row. */
    var mediaIngest by mutableStateOf<IngestState>(IngestState.Idle)
        private set

    /** A game GameNative is downloading (its notification's progress), and its finishing line for a moment after. */
    var providerDownloadCard by mutableStateOf<DownloadCard?>(null)
        private set

    private var providerCardHide: Job? = null

    /** Selene's session card after a game: up for [SESSION_CARD_MILLIS], the download card steps aside meanwhile. */
    var sessionCard by mutableStateOf<SessionCard?>(null)
        private set

    private var sessionCardJob: Job? = null

    private var nextSessionCardId = 0L

    fun showDownloadProgress(state: IngestState) {
        mediaIngest = state
        when (state) {
            is IngestState.Running -> {
                downloadCardHide?.cancel()
                val shown = downloadCard
                if (shown == null || shown.finished) downloadCardShownAt = deps.clock()
                if (shown == null) playCardSound(UiSound.OPEN_PANEL)
                val count = mediaCount(state.done, state.total)
                downloadCard = DownloadCard(
                    title = DOWNLOAD_CARD_TITLE,
                    line = listOfNotNull(state.currentTitle, count).joinToString(" · "),
                    count = count,
                    done = state.done,
                    total = state.total,
                    finished = false,
                )
            }
            IngestState.Idle -> {
                val shown = downloadCard ?: return
                if (shown.finished) return
                // stopped (or resumed with nothing left) while paused: nothing was just downloaded
                if (shown.paused) {
                    downloadCard = null
                    return
                }
                downloadCard = shown.copy(line = "Downloaded", done = shown.total, finished = true)
                val wait = maxOf(DOWNLOAD_CARD_AFTER_DONE_MILLIS, DOWNLOAD_CARD_MIN_SHOWN_MILLIS - (deps.clock() - downloadCardShownAt))
                downloadCardHide = deps.scope.launch {
                    delay(wait)
                    downloadCard = null
                }
            }
            is IngestState.Paused -> {
                downloadCardHide?.cancel()
                // paused by the player mid-pass: the card stays and says so (a game, the screen or offline: it goes)
                downloadCard = if (state.reason == IngestPolicy.PAUSE_USER && state.total > 0 && state.done < state.total) {
                    val count = mediaCount(state.done, state.total)
                    DownloadCard(DOWNLOAD_CARD_TITLE, "Paused · $count", count, state.done, state.total, finished = false, paused = true)
                } else {
                    null
                }
            }
        }
    }

    /** GameNative's download progress as a card like Game media's; a finished one says it's ready and the library rescans. */
    fun showProviderDownloads(previous: List<ProviderDownload>, now: List<ProviderDownload>) {
        val current = now.firstOrNull()
        if (current != null) {
            providerCardHide?.cancel()
            if (providerDownloadCard == null) playCardSound(UiSound.OPEN_PANEL)
            providerDownloadCard = DownloadCard(
                title = "GameNative",
                line = "Downloading ${current.title} · ${current.percent}%",
                count = "${current.percent}%",
                done = current.percent,
                total = 100,
                finished = false,
            )
            return
        }
        val last = previous.firstOrNull() ?: return
        // gone before the end (cancelled, failed, paused, or notification access went away): no "ready" for it
        if (last.percent < DOWNLOAD_DONE_PERCENT) {
            providerDownloadCard = null
            return
        }
        val finished = last
        playCardSound(UiSound.SUCCESS)
        providerDownloadCard = DownloadCard("GameNative", "${finished.title} is ready to play", "100%", 100, 100, finished = true)
        shell.refreshLibrary()
        providerCardHide = deps.scope.launch {
            delay(shell.notifications.time.of(PROVIDER_CARD_AFTER_DONE_MILLIS))
            providerDownloadCard = null
        }
    }

    /** A game was played and Lumen is back: Selene's "Session ended" card for the longest session just closed. */
    fun showSessionEnded(ended: List<EndedSession>) {
        if (!shell.notifications.sessionCard) return
        val longest = ended.maxByOrNull { it.playedMillis } ?: return
        sessionCardJob?.cancel()
        sessionCardJob = deps.scope.launch {
            // Lumen may have been started again just now: the card waits briefly for the library to load.
            val known = withTimeoutOrNull(LIBRARY_WAIT_MILLIS) {
                deps.library.games.first { games -> games.any { it.id == longest.gameId } }
            }
            if (known == null) return@launch
            shell.playNoticeSound(UiSound.NOTIFY)
            sessionCard = SessionCard(nextSessionCardId++, longest.gameId, longest.playedMillis)
            delay(shell.notifications.time.of(SESSION_CARD_MILLIS))
            sessionCard = null
        }
    }

    /** A progress card's sound: not while the cards are off, since none shows. */
    private fun playCardSound(sound: UiSound) {
        if (shell.notifications.progressCards) shell.playNoticeSound(sound)
    }
}

/** Selene's ProgressToast: a card stays up at least 3 s, and 1.1 s once its task is done. */
const val DOWNLOAD_CARD_MIN_SHOWN_MILLIS = 3_000L

const val DOWNLOAD_CARD_AFTER_DONE_MILLIS = 1_100L

const val DOWNLOAD_CARD_TITLE = "Game media"

private const val PROVIDER_CARD_AFTER_DONE_MILLIS = 6_000L

// GameNative's last progress before it goes back to "Connected" (it shows whole percents, throttled)
private const val DOWNLOAD_DONE_PERCENT = 95

private const val LIBRARY_WAIT_MILLIS = 5_000L

/** Selene holds the session card 8 s. */
const val SESSION_CARD_MILLIS = 8_000L
