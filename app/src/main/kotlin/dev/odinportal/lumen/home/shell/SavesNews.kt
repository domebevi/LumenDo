package dev.odinportal.lumen.home.shell

import dev.odinportal.lumen.core.saves.SaveServer
import dev.odinportal.lumen.core.saves.SaveSyncResult

/** LumenDo (user, 2027-01-01): a game's saves went or came, or couldn't: one short line, shown over the game too. */
internal data class SavesNews(val message: String, val ok: Boolean)

/** Null when nothing moved. [starting]: before a game starts, when a failure is one to look for newer saves. */
internal fun savesNewsOf(result: SaveSyncResult, place: String, starting: Boolean): SavesNews? {
    val name = SaveServer.nameOf(place)
    return when (result) {
        SaveSyncResult.SENT -> SavesNews("Saves sent to $name", ok = true)
        SaveSyncResult.FETCHED -> SavesNews("Saves from $name", ok = true)
        SaveSyncResult.KEPT_LOCAL -> SavesNews("Kept this device's saves", ok = true)
        SaveSyncResult.FAILED -> SavesNews(if (starting) "Couldn't check saves on $name" else "Saves not sent to $name", ok = false)
        SaveSyncResult.NOTHING, SaveSyncResult.OFF -> null
    }
}

/** In LumenDo a notice like the others; elsewhere on top of what is on screen. */
internal fun ShellController.tell(news: SavesNews) {
    if (!lumenInFront && deps.saveSync.sayOverGame(news.message, news.ok)) return
    showNotice(news.message, "", if (news.ok) NoticeKind.DONE else NoticeKind.ALERT)
}
