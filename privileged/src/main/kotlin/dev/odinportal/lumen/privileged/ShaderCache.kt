package dev.odinportal.lumen.privileged

/**
 * LumenDo: keeps Eden's shader caches whole, through PServer. Eden rewrites a game's cache in place while it plays, and
 * ended halfway it leaves one that crashes that game at every start until it is deleted (Zelda and Mario Kart, user,
 * 2026-12-30). Package names are checked against [AppFreezePolicy]'s strict pattern, and a title ID is a number, so nothing
 * a shell reads as anything else gets there.
 */
internal object ShaderCache {
    private fun checked(packageName: String): String {
        require(AppFreezePolicy.isValidPackageName(packageName)) { "invalid package name" }
        return packageName
    }

    /**
     * Force stops the app while no cache file is open in it: stopped first (SIGSTOP), so none can be opened after the look,
     * and let go on for a moment when one is. After about a second and a half it ends anyway (a call to PServer lasts three at most).
     */
    fun endCommand(packageName: String): String {
        return "{ n=${checked(packageName)};p=\$(pidof -s \$n);for i in 1 2 3 4 5 6 7;do kill -19 \$p;ls -l /proc/\$p/fd|grep -q 'shader/.*bin'||break;" +
            "kill -18 \$p;sleep .2;done;am force-stop \$n>&2&&echo ended;} 2>/dev/null"
    }

    /** Waits, up to a second and a half, until the app has no cache file open. */
    fun waitCommand(packageName: String): String =
        "for i in 1 2 3 4 5 6 7;do ls -l /proc/\$(pidof -s ${checked(packageName)})/fd 2>/dev/null|grep -q 'shader/.*bin'||break;sleep .2;done;echo quiet"

    /**
     * Deletes the cache of one game, and nothing else, if the game never got past loading it: Eden writes `launched.json`
     * just before it loads the cache, and the cache again just after.
     */
    fun clearCommand(packageName: String, titleId: Long): String =
        "cd /storage/emulated/0/Android/data/${checked(packageName)}/files/cache&&d=shader/${"%016x".format(java.util.Locale.ROOT, titleId)}&&" +
            "[ ! \$d/vulkan_pipelines.bin -nt launched.json ]&&rm -r \$d&&echo cleared"

    fun ended(reply: String?): Boolean = reply?.trim() == "ended"
    fun cleared(reply: String?): Boolean = reply?.trim() == "cleared"
}
