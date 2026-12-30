package dev.odinportal.lumen.home.shell

import dev.odinportal.lumen.home.sound.UiSound
import dev.odinportal.lumen.home.ui.LumenIcon
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import dev.odinportal.lumen.home.update.UpdateStatus
import dev.odinportal.lumen.home.update.updateNotice

/**
 * Settings > Report a problem: a short plain-text report (build, device, settings changed, game counts, what's connected,
 * the recent log) on the clipboard, then the offer to open GitHub's issues. Built only now; nothing is sent.
 */
fun ShellController.reportProblem(changedSettings: Set<String>) {
    val source = deps.problemReport
    val signedIn = deps.steam.state.value as? dev.odinportal.lumen.core.steam.SteamAccountState.SignedIn
    val state = dev.odinportal.lumen.home.report.ProblemReportState(
        settings = deps.uiSettings.value,
        changedSettings = changedSettings,
        games = deps.library.games.value,
        hiddenGames = deps.libraryActions.hiddenGames.value.size,
        steam = deps.steam.state.value,
        retro = deps.retro.state.value,
        steamGridDbKey = deps.artworkKeys.steamGridDbKey.value,
        steamWebApiKey = deps.steam.webApiKey.value,
        customArtServer = deps.artworkKeys.artServer.value != null,
        downloadAlerts = deps.gameDownloads.hasAccess(),
        shizuku = deps.privileged.state.value,
        loadingScreenService = deps.launchCover.isTurnedOn(),
        usageAccess = deps.systemActions.hasUsageAccess(),
        lumenIsHome = deps.homeAlias.isHome(),
        privateValues = profiles.book.profiles.map { it.name } +
            deps.libraryActions.hiddenGames.value.map { it.title } +
            listOfNotNull(signedIn?.accountName, signedIn?.steamId),
    )
    val report = dev.odinportal.lumen.home.report.ProblemReport.build(source.environment(), state, source.recentLog(), source.lastCrash())
    deps.systemActions.copyToClipboard("LumenDo problem report", report)
    openDialog(
        ShellDialog(
            icon = LumenIcon.INFO,
            title = "Report copied",
            body = "Paste it into a new issue at ${dev.odinportal.lumen.home.report.ISSUES_LABEL}.",
            yesLabel = "Open GitHub",
            noLabel = "Close",
            warning = false,
            widthSu = ShellDialog.WIDTH,
            onYes = {
                if (!deps.systemActions.openUrl(dev.odinportal.lumen.home.report.ISSUES_URL)) {
                    showNotice("No browser installed", "")
                }
            },
            onNo = { sounds.play(UiSound.BACK) },
        ),
    )
}

/** Settings' and the menu's Check for updates: the Update screen when there's one, else a notice. */
fun ShellController.checkForUpdates() {
    val updates = deps.updates ?: return
    if (updates.available.value != null) {
        navigate(Destination.Update)
        return
    }
    // (a check after Android's installer: the version may be the one just installed)
    showNotice("Checking for updates…", "", NoticeKind.INFO, key = UPDATE_CHECK_NOTICE)
    deps.scope.launch {
        val status = updates.checkNow()
        val result = updateNotice(status, deps.versionName)
        when {
            result == null -> {
                notices.withdraw(UPDATE_CHECK_NOTICE)
                navigate(Destination.Update)
            }
            status == UpdateStatus.UpToDate -> showNotice(result.title, result.body, NoticeKind.DONE, key = UPDATE_CHECK_NOTICE)
            else -> showNotice(result.title, result.body, if (result.error) NoticeKind.ALERT else NoticeKind.INFO, key = UPDATE_CHECK_NOTICE)
        }
    }
}

private const val UPDATE_CHECK_NOTICE = "update-check"
