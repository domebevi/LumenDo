package dev.odinportal.lumen.home.shell

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.odinportal.lumen.core.settings.NotificationSettings
import dev.odinportal.lumen.home.sound.UiSound
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first

/** What a notice says by its mark: a problem (!), something done (a tick) or news (i). */
enum class NoticeKind { ALERT, DONE, INFO }

/** [art]: a game's tile picture, [packageName]: an app, shown in place of the kind's mark when the notice is about one. */
data class Notice(
    val id: Long,
    val title: String,
    val body: String,
    val kind: NoticeKind = NoticeKind.ALERT,
    val art: String? = null,
    val packageName: String? = null,
    /** Notices sharing a key replace each other instead of queueing. */
    val key: String? = null,
    /** Where the View button takes the player while the notice is up (PS5's "press PS to open"), or nothing. */
    val open: Destination? = null,
) {
    /** The same notice again (any id): it is not shown twice in a row. */
    fun sameAs(other: Notice): Boolean = copy(id = 0) == other.copy(id = 0)
}

/** The notices: one on screen, the rest waiting their turn. [playSound] plays a notice's sound unless Settings turned it off. */
@Stable
class ShellNotices(
    private val scope: CoroutineScope,
    private val settings: () -> NotificationSettings,
    private val playSound: (UiSound) -> Unit,
) {
    /** The one notice on screen; the rest wait in [noticeQueue] and follow it, one at a time (as on the PS5). */
    var current by mutableStateOf<Notice?>(null)
        private set

    private var noticeJob: Job? = null

    private var nextNoticeId = 0L

    private val noticeQueue = ArrayDeque<Notice>()

    // set when the notice up is withdrawn before its minimum time: its timer ends it at the minimum instead
    private var noticeWithdrawn = false

    private var noticeMinReached = false

    /** The notices waiting their turn, oldest first. */
    val queued: List<Notice> get() = noticeQueue.toList()

    /**
     * Queues a notice. Only one shows at a time: the next slides in once the one up has gone, so two never overlap. A
     * notice the same as the one up or the last waiting is dropped; at most [NOTICE_QUEUE_MAX] wait (oldest dropped).
     * [key]: a later notice with the same key takes this one's place (a check's result replacing "Checking…").
     */
    fun show(
        title: String,
        body: String,
        kind: NoticeKind = NoticeKind.ALERT,
        art: String? = null,
        packageName: String? = null,
        key: String? = null,
        open: Destination? = null,
    ) {
        val next = Notice(nextNoticeId++, title, body, kind, art, packageName, key, open)
        val up = current
        if (key != null && up?.key == key) {
            // in place: same id, so the card updates without sliding out and in again
            current = next.copy(id = up.id)
            playSound(next.sound)
            startNoticeTimer(next)
            return
        }
        if (key != null) {
            val waiting = noticeQueue.indexOfFirst { it.key == key }
            if (waiting >= 0) {
                noticeQueue[waiting] = next
                return
            }
        }
        if (up?.sameAs(next) == true || noticeQueue.lastOrNull()?.sameAs(next) == true) return
        if (up == null && noticeJob?.isActive != true) {
            present(next)
            return
        }
        noticeQueue.addLast(next)
        while (noticeQueue.size > NOTICE_QUEUE_MAX) noticeQueue.removeFirst()
    }

    private fun present(shown: Notice) {
        current = shown
        playSound(shown.sound)
        startNoticeTimer(shown)
    }

    /** Keeps [shown] up for its time, then lets it leave and, once it has, shows the next waiting. */
    private fun startNoticeTimer(shown: Notice) {
        noticeJob?.cancel()
        noticeWithdrawn = false
        noticeMinReached = false
        // never under [NOTICE_MIN_MILLIS] on screen, even with Notifications > Short or when its news is withdrawn
        // (user, 2026-12-07: some went too fast to read)
        val total = settings().time.of(if (shown.kind == NoticeKind.ALERT) NOTICE_ALERT_MILLIS else NOTICE_MILLIS)
            .coerceAtLeast(NOTICE_MIN_MILLIS)
        noticeJob = scope.launch {
            delay(NOTICE_MIN_MILLIS)
            noticeMinReached = true
            if (!noticeWithdrawn) delay(total - NOTICE_MIN_MILLIS)
            current = null
            showNextNoticeAfterGap()
        }
    }

    /** The gap holds even with nothing waiting, so a notice posted just now can't arrive over the one leaving. */
    private suspend fun showNextNoticeAfterGap() {
        delay(NOTICE_GAP_MILLIS)
        noticeQueue.removeFirstOrNull()?.let(::present)
    }

    private val Notice.sound: UiSound get() = if (kind == NoticeKind.ALERT) UiSound.ALERT else UiSound.NOTIFY

    /** Takes the notice with [key] away, whether it is up or waiting. */
    fun withdraw(key: String) {
        noticeQueue.removeAll { it.key == key }
        if (current?.key == key) {
            if (noticeJob?.isActive == true && !noticeMinReached) noticeWithdrawn = true else dismiss()
        }
    }

    /** A tap on the notice: it goes at once. */
    fun dismiss() {
        noticeJob?.cancel()
        current = null
        noticeJob = scope.launch { showNextNoticeAfterGap() }
    }

    companion object {
        /** How long a notice stays (the PS5's are brief); a problem a little longer. Scaled by Settings > Notifications. */
        const val NOTICE_MILLIS = 4_000L

        /** The shortest a notice stays up, whatever the setting or a withdrawal. */
        const val NOTICE_MIN_MILLIS = 3_500L

        const val NOTICE_ALERT_MILLIS = 5_000L

        /** After a notice leaves, before the next comes in: its slide out (260 ms) and a beat. */
        const val NOTICE_GAP_MILLIS = 400L

        /** Notices waiting behind the one up; older ones are dropped past this. */
        const val NOTICE_QUEUE_MAX = 3
    }
}
