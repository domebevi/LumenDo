package dev.odinportal.lumen.home.launch

/** LumenDo: whether an emulator shows its game or another of its screens (settings), where Back is its own. */
internal object EmulatorScreens {
    /**
     * [playScreen] is where the game was when Back first opened the Game page, [front] the activity in front now (both
     * `package/class`). Unknown, or of another package, counts as playing: the first Back is always the Game page's.
     */
    fun isPlaying(packageName: String, playScreen: String?, front: String?): Boolean {
        val own = "$packageName/"
        if (playScreen?.startsWith(own) != true || front?.startsWith(own) != true) return true
        return front == playScreen
    }
}
