package dev.odinportal.lumen.home.shell

import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.snapshots.SnapshotStateList

sealed interface Destination {
    data object Home : Destination
    data class Details(val gameId: String) : Destination

    /** Full-screen media of a game: its trailer (if any) first, then its screenshots. */
    data class Viewer(val gameId: String, val index: Int) : Destination
    data object Settings : Destination

    /** Entering the optional SteamGridDB key, from Settings > Artwork. */
    data object SteamGridDbKey : Destination

    /** Entering the player's own Steam Web API key, from Settings > Games under the Steam account. */
    data object SteamWebApiKey : Destination

    /** Entering the artwork server (SteamGridDB proxy) address, from Settings > Look > Art. */
    data object ArtworkServer : Destination

    /** The RetroAchievements username and Web API key, from Settings > Games. */
    data object RetroAchievementsSignIn : Destination

    /** LumenDo: the RetroAchievements password, traded for the emulators' login. */
    data object EmulatorSignIn : Destination

    /** The Steam QR sign-in, from Settings > Library or the GameNative tab. */
    data object SteamSignIn : Destination

    /** The Steam QR sign-in for the signed-in profile only; the others keep the shared account (#22). */
    data object SteamProfileSignIn : Destination

    /** PC streaming (Settings > Game sources): the Sunshine or Apollo host, its sync and adding Steam games to it. */
    data object PcStreaming : Destination

    /** Setting up a PC host: its web page's login, and the address when [address] is null (entered by hand). */
    data class PcStreamingLogin(val address: String?, val name: String?) : Destination

    /** Game sources > RomM: the server's address and login. */
    data object RomMLogin : Destination

    /** A game's options (Selene's Game options), Y on a game on the home. */
    /** [playWith]: opens on Play with (a failed launch's way out); Back still lands on the options. */
    /** [playOn]: opens on Play on, the list of the places a game in several sources can start from. */
    data class GameOptions(val gameId: String, val playWith: Boolean = false, val playOn: Boolean = false) : Destination
    data object Capabilities : Destination
    data object HiddenGames : Destination
    data object TabOrder : Destination

    /** LumenDo: which external controller plays as which player. */
    data object ControllerOrder : Destination
    data object About : Destination
    data object Onboarding : Destination

    /** Selene's Activity. */
    data object Activity : Destination

    /** Every Steam game's achievements together (Selene's AchievementsHub; opened from the profile menu). */
    data object AchievementsHub : Destination

    /** Who's playing? (Selene's WhoScreen): the profiles, Add, and editing or removing one. */
    data class Who(val atStart: Boolean = false) : Destination

    /** A profile's name and theme; null [profileId] adds a new one. */
    data class ProfileEdit(val profileId: String?) : Destination

    /** A profile's kids' settings: allowed games, daily play time and the parent's PIN (behind the PIN once set). */
    data class KidsProfile(val profileId: String) : Destination

    /** Selene's avatar step for a profile (after its name, before its look). */
    data class AvatarPicker(val profileId: String) : Destination

    /** A newer Lumen and one press to install it (Selene's UpdateScreen). */
    data object Update : Destination

    /** Selene's Surprise me. */
    data object Surprise : Destination

    /** Find a game (Selene's search), View held on the home. */
    data object Search : Destination

    /** Every app on the device, from the menu's Apps. */
    data object Apps : Destination

    /** A Steam game's achievements (Selene's trophy list), from its Game options. */
    data class Achievements(val gameId: String) : Destination

    /** Selene's setup check again, from Settings > System. */
    data object SetupCheck : Destination

    /** Folder access, GameNative, DroidDeck and ROMs set up in one place, from Settings > Games, Setup check and empty tabs. */
    data object GameSources : Destination

    /** LumenDo: the accounts and servers in the Game sources panel, opened on [start] (Settings > Connections). */
    data class Connections(val start: String? = null) : Destination

    /** LumenDo: one platform's page in Settings > Platforms (its games folder, emulator and games). */
    data class Platform(val system: String) : Destination

    /** LumenDo: the settings of the emulator that plays [system], from its platform's page. */
    data class EmulatorSettings(val system: String) : Destination

    /** LumenDo: the recommended emulators, to install and update (Settings > Games). */
    data object Emulators : Destination

    /** LumenDo: the BIOS files each system needs, and which are there (Settings > Games > Emulators). */
    data object BiosFiles : Destination

    /** LumenDo: where each emulator keeps its data (Settings > Games > Folders). */
    data object EmulatorFolders : Destination

    /** LumenDo: what goes in a backup, ticked before it is saved (Settings > System > Backups). */
    data object BackUp : Destination

    /** LumenDo: what of the picked backup is restored. */
    data object RestoreBackup : Destination

    /** LumenDo: the streaming PC's MAC address for Wake PC (Settings > Connections > PC streaming). */
    data object PcWake : Destination

    /** The player's own collections, renamed and removed (Settings > Games > Collections). */
    data object Collections : Destination

    /**
     * A collection's name on the system keyboard: a new one ([collectionId] null, holding [gameId] if given, from a game's
     * options), or a new name for one.
     */
    /** A collection's name, or with [platform] a platform's ([ShellController.platforms]). */
    data class CollectionName(val collectionId: String? = null, val gameId: String? = null, val platform: Boolean = false) : Destination

    /** A game's own name on the system keyboard (Game options > Rename). */
    data class GameName(val gameId: String) : Destination

    /** SteamGridDB's pictures of [kind] for a game, to choose one from (Game options > Artwork). */
    data class ArtworkPicker(val gameId: String, val kind: dev.odinportal.lumen.core.metadata.ArtKind) : Destination
}

@Stable
class BackStackEntry internal constructor(val id: Long, val destination: Destination) {
    /** Key of the last focused element on this destination; restored when the entry is shown again. */
    var focusKey: String? = null

    /**
     * False while another destination is on top of this one. A screen sliding out still recomposes (a layout changed in
     * Settings): focus Android moves around in it then is not the player's and must not replace [focusKey].
     */
    var onTop: Boolean = true
        internal set
}

@Stable
class ShellNavigator(root: Destination = Destination.Home) {
    private var nextId = 0L
    private val stack: SnapshotStateList<BackStackEntry> = mutableStateListOf(newEntry(root))

    val backStack: List<BackStackEntry> get() = stack
    val current: BackStackEntry get() = stack.last()
    val depth: Int get() = stack.size

    fun navigate(destination: Destination) {
        if (current.destination == destination) return
        val existing = stack.indexOfLast { it.destination == destination }
        if (existing >= 0) {
            popTo(existing)
            return
        }
        current.onTop = false
        stack.add(newEntry(destination))
    }

    /** Shows [destination] in place of the current screen (B then goes where the current one would have). */
    fun replace(destination: Destination) {
        if (current.destination == destination) return
        if (stack.size > 1) stack.removeAt(stack.lastIndex)
        navigate(destination)
    }

    fun back(): Boolean {
        if (stack.size <= 1) return false
        stack.removeAt(stack.lastIndex)
        current.onTop = true
        return true
    }

    fun popToRoot() {
        popTo(0)
    }

    fun rememberFocus(entry: BackStackEntry, key: String) {
        entry.focusKey = key
    }

    private fun popTo(index: Int) {
        while (stack.lastIndex > index) stack.removeAt(stack.lastIndex)
        current.onTop = true
    }

    private fun newEntry(destination: Destination) = BackStackEntry(nextId++, destination)
}
