package dev.odinportal.lumen.home.screens

import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import dev.odinportal.lumen.core.pchost.FoundHost
import dev.odinportal.lumen.core.pchost.PcHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalFocusManager
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.odinportal.lumen.core.library.GameCopies
import dev.odinportal.lumen.core.library.GameEntry
import dev.odinportal.lumen.core.library.Emulation
import dev.odinportal.lumen.core.library.GameSource
import dev.odinportal.lumen.core.library.steamCopyKey
import dev.odinportal.lumen.core.library.InstallState
import dev.odinportal.lumen.core.steam.SteamAccountState
import dev.odinportal.lumen.core.settings.MediaConsent
import dev.odinportal.lumen.home.input.InputAction
import dev.odinportal.lumen.home.media.SongGame
import dev.odinportal.lumen.home.shell.BackStackEntry
import dev.odinportal.lumen.home.shell.Destination
import dev.odinportal.lumen.home.shell.Hint
import dev.odinportal.lumen.home.shell.HintSet
import dev.odinportal.lumen.home.shell.NoticeKind
import dev.odinportal.lumen.home.shell.ScreenFocus
import dev.odinportal.lumen.home.shell.ShellController
import dev.odinportal.lumen.home.shell.GameCollection
import dev.odinportal.lumen.home.shell.CollectionOrder
import dev.odinportal.lumen.home.shell.lumenFocusable
import dev.odinportal.lumen.home.shell.rememberScreenFocus
import dev.odinportal.lumen.home.sound.UiSound
import dev.odinportal.lumen.home.theme.Lumen
import dev.odinportal.lumen.home.theme.LumenSpacing
import dev.odinportal.lumen.home.theme.su
import dev.odinportal.lumen.home.ui.GameView
import dev.odinportal.lumen.home.ui.GameViewCache
import dev.odinportal.lumen.home.ui.LText
import dev.odinportal.lumen.home.ui.panelBlurSource
import dev.odinportal.lumen.home.ui.TopBar
import dev.odinportal.lumen.home.ui.label
import kotlinx.coroutines.flow.first
import dev.odinportal.lumen.home.shell.askMediaDownloads
import dev.odinportal.lumen.home.shell.pickDroidDeckFolder
import dev.odinportal.lumen.home.shell.pickGameNativeFolder
import dev.odinportal.lumen.home.shell.pickRomsFolder
import dev.odinportal.lumen.home.shell.refreshMetadata

object HomeKeys {

    /** The focusable Resume / Close pills shown over the running game in the Shelf and Library grid headers. */
    const val RUN_RESUME = "run:resume"
    const val RUN_CLOSE = "run:close"
    val RUN_PILLS = listOf(RUN_RESUME, RUN_CLOSE)
    const val EMPTY_ACTION = "empty:action"
    const val EMPTY_SECONDARY = "empty:secondary"

    /** Holds focus, unseen, while the row is replaced (a new source). */
    const val HOLD = "home:hold"
    fun cover(id: String) = "cover:$id"

    /** Whether [key] is a game's. */
    fun isGame(key: String?): Boolean = key != null && key.startsWith("cover:")
    fun tab(tab: HomeTab) = "tab:${tab.name}"
}

/** Top-bar tabs: every game (in the middle of the carousel) and one per library source. */
/** A home tab: one of the sources ([SourceTab]) or one of the player's own platforms ([PlatformTab]). */
sealed interface HomeTab {
    val name: String
    val label: String
    fun matches(game: GameEntry): Boolean
}

/** One of the player's platforms ([ShellController.platforms]) as a tab: the games put in it. */
data class PlatformTab(val platform: GameCollection) : HomeTab {
    override val name: String get() = PREFIX + platform.id
    override val label: String get() = platform.name
    override fun matches(game: GameEntry): Boolean = platform.holds(game.id)

    companion object {
        const val PREFIX = "platform:"
    }
}

/**
 * The platforms that hold a game in the library, after the sources: those named like a console first, in Lumen's console
 * order (a player on Reddit, 2026-12-09: "PS1, PS2, PS3"), then PC and Android, then the rest by name.
 */
fun platformTabs(platforms: List<GameCollection>, games: List<GameEntry>): List<PlatformTab> =
    platforms.filter { p -> games.any { p.holds(it.id) } }
        .sortedWith(compareBy<GameCollection> { autoPlatformRank(it.name) }.thenBy(String.CASE_INSENSITIVE_ORDER, GameCollection::name))
        .map(::PlatformTab)

/** An automatic platform's id ([autoPlatforms]) starts with this. */
internal const val AUTO_PLATFORM = "auto:"
internal const val PC_PLATFORM = "PC"
internal const val ANDROID_PLATFORM = "Android"

private val autoPlatformNames = Emulation.systems.map { it.name } + PC_PLATFORM + ANDROID_PLATFORM

private fun autoPlatformRank(name: String): Int =
    autoPlatformNames.indexOfFirst { it.equals(name, ignoreCase = true) }.let { if (it < 0) Int.MAX_VALUE else it }

/**
 * The platforms [games] fall into by themselves (a player on Reddit, 2026-12-09: "auto-sort into platforms"; Settings >
 * Games > Platforms > Sort automatically): each console with ROMs, PC (GameNative, DroidDeck, Moonlight) and Android.
 */
fun autoPlatforms(games: List<GameEntry>): List<GameCollection> {
    val consoles = Emulation.systems.mapNotNull { system ->
        val ids = games.filter { it.source == GameSource.EMULATION && it.launchExtras[Emulation.EXTRA_SYSTEM] == system.id }.map { it.id }
        if (ids.isEmpty()) null else GameCollection(AUTO_PLATFORM + system.id, system.name, ids)
    }
    val pcSources = setOf(GameSource.GAMENATIVE, GameSource.DROIDDECK, GameSource.MOONLIGHT)
    val pc = games.filter { it.source in pcSources }.map { it.id }
    val android = games.filter { it.source == GameSource.ANDROID_NATIVE }.map { it.id }
    return consoles +
        listOfNotNull(
            pc.takeIf { it.isNotEmpty() }?.let { GameCollection(AUTO_PLATFORM + "pc", PC_PLATFORM, it) },
            android.takeIf { it.isNotEmpty() }?.let { GameCollection(AUTO_PLATFORM + "android", ANDROID_PLATFORM, it) },
        )
}

/** The player's [platforms], with [autoPlatforms] added when [auto]: one named like a player's platform joins it as one tab. */
fun withAutoPlatforms(platforms: List<GameCollection>, games: List<GameEntry>, auto: Boolean): List<GameCollection> {
    if (!auto) return platforms
    val result = platforms.toMutableList()
    autoPlatforms(games).forEach { made ->
        val same = result.indexOfFirst { it.name.equals(made.name, ignoreCase = true) }
        if (same < 0) result += made else result[same] = result[same].let { it.copy(gameIds = (it.gameIds + made.gameIds).distinct()) }
    }
    return result
}

enum class SourceTab(override val label: String, val source: GameSource?) : HomeTab {
    ALL("All", null),
    GAMENATIVE("GameNative", GameSource.GAMENATIVE),
    DROIDDECK("DroidDeck", GameSource.DROIDDECK),
    ANDROID("Android", GameSource.ANDROID_NATIVE),
    MOONLIGHT("Moonlight", GameSource.MOONLIGHT),
    EMULATION("Emulators", GameSource.EMULATION);

    override fun matches(game: GameEntry): Boolean = source == null || game.source == source
}

/**
 * A game in several sources shows in each one's tab; All keeps one copy: the one installed on the device, else a stream of
 * a PC that is on, else GameNative's ([GameCopies.rank]). The Steam copies of GameNative and DroidDeck, and games of those
 * two and Moonlight with the same title, are one game. Other games pass through untouched.
 */
/** Tabs that mix sources (All, and platforms: PC holds GameNative's and DroidDeck's copies of a Steam game) show one copy of each game. */
fun oneCopyIn(tab: HomeTab): Boolean = tab == SourceTab.ALL || tab is PlatformTab

fun oneCopyPerGame(games: List<GameView>): List<GameView> {
    val keep = GameCopies.groups(games.map { it.entry }).mapTo(HashSet()) { group -> group.minWith(compareBy(GameCopies::rank).thenBy { it.source.ordinal }).id }
    return games.filter { it.entry.id in keep }
}

/**
 * Which of [shown] a play session belongs to: the game itself, or the copy shown for a Steam game played from its other
 * source; null for a game not shown (gone from the library, hidden, or not allowed). Activity figures counted this way
 * add up to the shown games' play time (QA 2026-12-05: "played this week" was more than "all play time").
 */
fun shownGameIdFor(shown: List<GameView>): (String) -> String? {
    val ids = shown.mapTo(HashSet()) { it.entry.id }
    val bySteamKey = shown.mapNotNull { game -> steamCopyKey(game.entry.id)?.let { it to game.entry.id } }.toMap()
    return { id -> if (id in ids) id else steamCopyKey(id)?.let(bySteamKey::get) }
}

/** [games] without any copy of a Steam game that has a hidden copy (one game, several sources). */
fun withoutHiddenCopies(games: List<GameEntry>, hidden: List<GameEntry>): List<GameEntry> {
    val hiddenSteam = hidden.mapNotNull { steamAppIdOf(it.id) }.toSet()
    if (hiddenSteam.isEmpty()) return games
    return games.filterNot { steamAppIdOf(it.id) in hiddenSteam }
}

/** [games] without the apps pinned to Home (Apps > Pin to home): those aren't games, and show in All only. */
fun withoutPinnedApps(games: List<GameEntry>, pinnedApps: Collection<String>): List<GameEntry> =
    if (pinnedApps.isEmpty()) games else pinnedApps.toHashSet().let { ids -> games.filterNot { it.id in ids } }

/** Whether this tab shows [game]: an app pinned to Home is in All (and a platform the player put it in), never a source's tab. */
fun HomeTab.shows(game: GameEntry, pinnedApps: Set<String>): Boolean =
    matches(game) && (this !is SourceTab || this == SourceTab.ALL || game.id !in pinnedApps)

/** The home's tabs before the player's order: the sources and platforms of the games, pinned apps left out. */
fun homeTabs(
    library: List<GameEntry>,
    installed: Set<GameSource>,
    platforms: List<GameCollection>,
    autoPlatforms: Boolean,
    pinnedApps: Collection<String>,
    collections: List<GameCollection> = emptyList(),
): List<HomeTab> {
    val games = withoutPinnedApps(library, pinnedApps)
    return visibleSourceTabs(games, installed) + platformTabs(withAutoPlatforms(platforms, games, autoPlatforms), library) +
        collectionTabs(collections, library)
}

/** LumenDo: a collection's tab id starts with this, apart from the platforms' (user, 2026-12-17: collections as tabs). */
internal const val COLLECTION_TAB = "collection-"

/**
 * LumenDo: the player's collections as tabs after the platforms, in the order they were made; one with no game in the
 * library has none. They were filters, which are gone (user, 2026-12-17).
 */
fun collectionTabs(collections: List<GameCollection>, games: List<GameEntry>): List<PlatformTab> =
    collections.filter { c -> games.any { c.holds(it.id) } }.map { PlatformTab(it.copy(id = COLLECTION_TAB + it.id)) }

/** All, then each source whose app is installed or that has games, in [SourceTab] order. */
fun visibleSourceTabs(games: List<GameEntry>, installed: Set<GameSource>): List<SourceTab> {
    val sources = SourceTab.entries.filter { tab -> tab.source != null && (tab.source in installed || games.any { it.source == tab.source }) }
    // All sits in the middle of the carousel, with sources on both sides of it
    return sources.toMutableList().apply { add(sources.size / 2, SourceTab.ALL) }
}

/** LumenDo: the sources L1 / R1 go to from [tab] (next first), each once and never [tab] itself. */
internal fun neighbourTabs(tabs: List<HomeTab>, tab: HomeTab): List<HomeTab> {
    val i = tabs.indexOf(tab)
    if (i < 0 || tabs.size < 2) return emptyList()
    return listOf(tabs[(i + 1) % tabs.size], tabs[Math.floorMod(i - 1, tabs.size)]).distinct().filter { it != tab }
}

/** The Collection in [order]; ties (and games never played, or from before Lumen kept the time) go by name. */
fun collectionSorted(games: List<GameView>, order: CollectionOrder): List<GameView> {
    val byName = compareBy<GameView, String>(String.CASE_INSENSITIVE_ORDER) { it.title }.thenBy { it.id }
    return when (order) {
        CollectionOrder.NAME -> games.sortedWith(byName)
        CollectionOrder.LAST_PLAYED -> games.sortedWith(compareByDescending<GameView> { it.entry.lastPlayedAtMillis ?: Long.MIN_VALUE }.then(byName))
        CollectionOrder.MOST_PLAYED -> games.sortedWith(compareByDescending<GameView> { it.entry.totalPlayMillis }.then(byName))
        CollectionOrder.RECENTLY_ADDED -> games.sortedWith(compareByDescending<GameView> { it.entry.addedAtMillis }.then(byName))
    }
}

/** Keeps the focused item [marginPx] clear of the list's edges. */
@OptIn(ExperimentalFoundationApi::class)
class MarginBringIntoViewSpec(
    private val marginPx: Float,
    private val animationSpec: AnimationSpec<Float>,
) : BringIntoViewSpec {
    @Deprecated("Kept for the scroll animation of focus moves")
    override val scrollAnimationSpec: AnimationSpec<Float> get() = animationSpec

    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = when {
        offset < marginPx -> offset - marginPx
        offset + size > containerSize - marginPx -> offset + size - (containerSize - marginPx)
        else -> 0f
    }
}

@Composable
fun HomeScreen(controller: ShellController, entry: BackStackEntry) {
    val deps = controller.deps
    val profileMenu = remember(controller) { ProfileMenu(controller) }
    // the profile lives in the menu (user, 2026-12-07: no avatar in the top bar): its item opens the profile menu
    val menu = remember(controller) { ControlCenter(controller, openProfileMenu = profileMenu::show) }
    val homePresses = controller.homePresses
    LaunchedEffect(homePresses) {
        if (homePresses > 0) {
            menu.close()
            profileMenu.close()
        }
    }
    val allGames by deps.library.games.collectAsStateWithLifecycle()
    // a kids' profile sees only the games it is allowed
    val kids = controller.profiles.activeKids
    val library = androidx.compose.runtime.remember(allGames, kids) { dev.odinportal.lumen.home.shell.KidsRules.visible(allGames, kids) }
    val metadata by deps.metadata.all.collectAsStateWithLifecycle()
    val gameNativeFolder by deps.libraryActions.gameNativeFolder.collectAsStateWithLifecycle()
    val droidDeckFolder by deps.libraryActions.droidDeckFolder.collectAsStateWithLifecycle()
    val romsFolder by deps.libraryActions.romsFolder.collectAsStateWithLifecycle()
    // an ES-DE ROMs folder on storage, offered when the ROMs have no folder yet
    val romsFound by produceState<String?>(null, romsFolder) { value = if (romsFolder == null) deps.libraryActions.suggestedRomsFolder() else null }
    val steamAccount by deps.steam.state.collectAsStateWithLifecycle()
    val downloads by deps.mediaStorage.downloads.collectAsStateWithLifecycle()
    var installed by remember { mutableStateOf(deps.sourceApps.installedSources()) }
    OnResume { installed = deps.sourceApps.installedSources() }

    // a fresh install starts with downloads allowed (no question); only an older install that never answered is asked
    val askForMedia = downloads?.consent == MediaConsent.UNASKED && library.isNotEmpty()
    LaunchedEffect(askForMedia) {
        if (askForMedia) controller.askMediaDownloads(unasked = true)
    }

    val viewCache = remember { GameViewCache() }
    // a hidden Steam game is hidden in every source: its other copy (GameNative's or DroidDeck's) used to take its place
    // in All (device check 2026-12-05)
    val hidden by deps.libraryActions.hiddenGames.collectAsStateWithLifecycle()
    // Settings > Games > Hide games not installed
    val hideNotInstalled = deps.uiSettings.collectAsStateWithLifecycle().value.hideNotInstalled
    val visibleLibrary = remember(library, hidden, hideNotInstalled) { homeLibrary(withoutHiddenCopies(library, hidden), hideNotInstalled) }
    // games left off the home in Game options: in Search and collections still
    val offHome by deps.preferences.offHomeGames.collectAsStateWithLifecycle()
    val offHomeIds = remember(offHome, visibleLibrary) { offHomeWithCopies(offHome, visibleLibrary) }
    val views = remember(visibleLibrary, metadata) { viewCache.build(visibleLibrary, metadata) }
    val platforms by controller.platforms.all.collectAsStateWithLifecycle()
    val tabOrder by deps.preferences.tabOrder.collectAsStateWithLifecycle()
    // LumenDo: platforms always sort themselves, no switch (user, 2026-12-17)
    val autoPlatforms = true
    // apps pinned to Home (Apps > Pin to home): tiles in All, but not games
    val pinnedAppList by deps.preferences.pinnedApps.collectAsStateWithLifecycle()
    val pinnedApps = remember(pinnedAppList) { pinnedAppList.toSet() }
    val hiddenTabs by deps.preferences.hiddenTabs.collectAsStateWithLifecycle()
    val homeCollections by controller.collections.all.collectAsStateWithLifecycle()
    val tabs: List<HomeTab> = remember(library, installed, platforms, tabOrder, autoPlatforms, pinnedApps, hiddenTabs, homeCollections) {
        withoutHiddenTabs(orderedTabs(homeTabs(library, installed, platforms, autoPlatforms, pinnedApps, homeCollections), tabOrder), hiddenTabs)
    }
    // LumenDo: the home opens on the first tab (Settings > Home > Tabs orders them; no Opens on, user 2026-12-17)
    var tabName by rememberSaveable { mutableStateOf(tabs.firstOrNull()?.name ?: SourceTab.ALL.name) }
    // (LumenDo: a hidden tab falls back to the first one shown)
    val tab: HomeTab = tabs.firstOrNull { it.name == tabName } ?: tabs.firstOrNull() ?: SourceTab.ALL
    val collections by controller.collections.all.collectAsStateWithLifecycle()
    val inTabCount = remember(views, tab, offHomeIds, pinnedApps) { views.count { tab.shows(it.entry, pinnedApps) && (tab != SourceTab.ALL || it.id !in offHomeIds) } }
    val collectionOrder by deps.preferences.collectionOrder.collectAsStateWithLifecycle()
    // (collections too: a collection stays the same row whatever it holds, but its games change)
    // LumenDo: no filters any more, every row is all the tab's games (user, 2026-12-17); Hide not installed (R3) stays
    fun rowFor(t: HomeTab) =
        views.filter { t.shows(it.entry, pinnedApps) && onHome(it.id, t, offHomeIds) }.let { inTab ->
            collectionSorted(if (oneCopyIn(t)) oneCopyPerGame(inTab) else inTab, collectionOrder)
        }
    val games = remember(views, tab, collections, collectionOrder, offHomeIds, pinnedApps) { rowFor(tab) }

    val uiSettings by deps.uiSettings.collectAsStateWithLifecycle()
    val focus = rememberScreenFocus(entry)
    val focusManager = LocalFocusManager.current
    val selection = rememberSaveable { mutableStateOf<String?>(null) }
    var libraryLoaded by rememberSaveable { mutableStateOf(false) }
    var userNavigated by rememberSaveable { mutableStateOf(false) }
    var contentFocusRequest by remember { mutableIntStateOf(0) }
    // the row starts again on the selected game (L1 / R1's source selects the first; a game picked in search)
    var rowStart by remember { mutableIntStateOf(0) }
    // moves made before a new row's first game has focus, played from it once it has
    val heldMoves = remember { ArrayList<InputAction>() }
    var contentFocusPending by remember { mutableStateOf(false) }

    val steamSignedIn = steamAccount is SteamAccountState.SignedIn
    val pcState by deps.pcHosts.state.collectAsStateWithLifecycle()
    val pcFound by deps.pcHosts.found.collectAsStateWithLifecycle()
    // the empty Moonlight tab with no PC set up searches the network for one while it is the screen shown
    val searchForPcs = tab == SourceTab.MOONLIGHT && inTabCount == 0 && pcState.loaded && pcState.host == null && controller.navigator.current == entry
    androidx.compose.runtime.DisposableEffect(searchForPcs) {
        if (searchForPcs) deps.pcHosts.startDiscovery()
        onDispose { if (searchForPcs) deps.pcHosts.stopDiscovery() }
    }
    val emptyAction = when (tab) {
        is SourceTab -> emptySourceAction(tab, controller, installed, SourceFolders(gameNativeFolder, droidDeckFolder, romsFolder, romsFound), steamSignedIn, pcState, pcFound)
        is PlatformTab -> EmptyAction("No games in ${tab.label} yet", "", null, null)
    }

    fun selectedGame(): GameView? = games.firstOrNull { it.id == selection.value } ?: games.firstOrNull()
    val shownGame = selectedGame()
    LaunchedEffect(shownGame) { controller.homeGame = shownGame }
    // LumenDo: on the Shelf the logos are warmed with the art, and the sources either side of this one are warmed once it
    // has rested, so L1 / R1 find their covers, background and logo ready (user 2026-12-13)
    val shelfLogoPx = if (uiSettings.library.logos) shelfLogoDecodePx() else null
    dev.odinportal.lumen.home.ui.ArtPrefetch(games, selection.value, logoPx = shelfLogoPx)
    dev.odinportal.lumen.home.ui.RowPrefetch(
        key = tab.name to tabs.size,
        rows = { neighbourTabs(tabs, tab).map { t -> rowFor(t) } },
        logoPx = shelfLogoPx,
    )

    fun contentKey(game: GameView): String = HomeKeys.cover(game.id)

    fun contentCandidates(): List<String> =
        listOfNotNull(selectedGame()?.let(::contentKey)) + games.take(3).map(::contentKey) +
            listOfNotNull(HomeKeys.EMPTY_ACTION.takeIf { emptyAction != null })

    fun topCandidates(): List<String> = listOf(HomeKeys.tab(tab))

    val hasGames = games.isNotEmpty()
    // read here, not in the effect: an older run resuming in the frame before the recomposition that restarts it must not
    // take a newer request with the old row's candidates
    val focusRequest = contentFocusRequest
    LaunchedEffect(focus, hasGames, tab, focusRequest) {
        withFrameNanos { }
        withFrameNanos { }
        if (focusRequest > 0 && contentFocusPending) {
            // the row scrolls to the game first: give it the frames it takes to compose it
            var landed = focus.focusFirst(contentCandidates())
            var frames = 0
            while (!landed && hasGames && frames++ < CONTENT_FOCUS_FRAMES) {
                withFrameNanos { }
                landed = focus.focusFirst(contentCandidates())
            }
            contentFocusPending = false
            if (!landed) focus.focusFirst(contentCandidates() + topCandidates())
            withFrameNanos { }
            val moves = heldMoves.toList()
            heldMoves.clear()
            // only into the row they were meant for (not a menu, dialog or screen opened since)
            moves.forEach { if (!menu.open && controller.dialog == null && controller.navigator.current === entry) controller.onAction(it, isRepeat = false) }
            return@LaunchedEffect
        }
        if (hasGames && !libraryLoaded) {
            libraryLoaded = true
            if (!userNavigated && focus.focusFirst(contentCandidates())) return@LaunchedEffect
        }
        // the saved game or the selected one; if neither is drawn (the row was left scrolled elsewhere, e.g. after a game
        // was hidden), the row is brought back to the selected game before focus goes anywhere else (user, 2026-12-05)
        if (!focus.ensureFocus(contentCandidates())) {
            if (hasGames) {
                // as focusNewRow (declared below): the row scrolls to the selected game and focus waits for it
                rowStart++
                focus.focus(HomeKeys.HOLD)
                entry.focusKey = null
                contentFocusPending = true
                contentFocusRequest++
            } else {
                focus.focusFirst(topCandidates())
            }
        }
    }

    /**
     * Focus waits on [HomeKeys.HOLD] while the row is replaced, then lands on the new row's selected game once the row
     * has composed it. A focused tile removed from under it would otherwise hand focus to whatever Android finds nearest
     * (a game of the old row, or the source carousel hidden under the filter strip).
     */
    fun focusNewRow(fallbackKey: String? = null) {
        focus.focus(HomeKeys.HOLD)
        entry.focusKey = fallbackKey
        contentFocusPending = true
        contentFocusRequest++
    }

    /**
     * Focus on the row's selected game, or the row scrolled back to it first when it isn't drawn: never the sources hidden
     * under the filter strip while there are games (focus stranded there left the D-pad dead). [move] is replayed from the
     * game once it has focus.
     */
    fun bringRowToFocus(move: InputAction? = null): Boolean {
        if (focus.focusFirst(contentCandidates())) {
            move?.let { controller.onAction(it, isRepeat = false) }
            return true
        }
        if (!hasGames) return focus.focusFirst(topCandidates())
        rowStart++
        focusNewRow()
        move?.let { heldMoves += it }
        return true
    }

    // A new sort (the menu's Sort): the focused game moves along the row; the row scrolls to its new place and it keeps the
    // focus. Left behind off screen, the row stayed put with nothing focused (QA 2026-12-05).
    val rowOrder = collectionOrder
    var sortedOrder by remember { mutableStateOf(rowOrder) }
    LaunchedEffect(rowOrder) {
        if (rowOrder == sortedOrder) return@LaunchedEffect
        sortedOrder = rowOrder
        val game = selectedGame() ?: return@LaunchedEffect
        val key = focus.focusedKey
        if (key != null && !HomeKeys.isGame(key)) return@LaunchedEffect
        rowStart++
        focusNewRow(contentKey(game))
    }

    // A game picked in search: shown in the row, in All if this tab doesn't hold it.
    val wanted = controller.gameToShow
    LaunchedEffect(wanted, games) {
        val id = wanted ?: return@LaunchedEffect
        val game = games.firstOrNull { it.id == id }
        if (game == null) {
            // (with All hidden, the tab shown is not All but tabName already asks for it: nothing more to try)
            if (tab != SourceTab.ALL && tabName != SourceTab.ALL.name) {
                tabName = SourceTab.ALL.name
            } else {
                controller.gameShown()
            }
            return@LaunchedEffect
        }
        // the row scrolls to it (it may be far along, not composed yet) and focus lands on it
        selection.value = game.id
        rowStart++
        focusNewRow(contentKey(game))
        controller.gameShown()
    }

    fun switchTab(target: HomeTab, keepTopFocus: Boolean) {
        // (tabName, not tab: a second quick press comes before the recomposition that would update tab)
        if (target.name == tabName) return
        controller.sounds.play(UiSound.MOVE)
        tabName = target.name
        deps.preferences.setLastHomeTab(target.name)
        selection.value = null
        rowStart++
        if (keepTopFocus) {
            focus.focus(HomeKeys.tab(target))
        } else {
            focusNewRow()
        }
    }

    fun stepTab(step: Int, keepTopFocus: Boolean) {
        // LumenDo: from the source asked for last, so R1 R1 pressed quickly moves two sources, not one (user 2026-12-13)
        val index = tabs.indexOfFirst { it.name == tabName }.takeIf { it >= 0 } ?: tabs.indexOf(tab).coerceAtLeast(0)
        switchTab(tabs[Math.floorMod(index + step, tabs.size)], keepTopFocus)
    }

    val homeShown = controller.navigator.current === entry
    // back before the screen on top had covered the home (Details opened and left fast): the home was never rebuilt, so
    // nothing restores its focus, and when the leaving screen's focused element goes Android hands focus to the first
    // tile drawn. The saved game takes it back at once instead.
    val coveredWhileShown = remember { BooleanArray(1) }
    LaunchedEffect(homeShown) {
        if (!homeShown) {
            coveredWhileShown[0] = true
            return@LaunchedEffect
        }
        if (!coveredWhileShown[0]) return@LaunchedEffect
        coveredWhileShown[0] = false
        if (!focus.hasFocus && !contentFocusPending) entry.focusKey?.let { focus.focus(it) }
    }
    val songSource = selectedGame()
    val songGame = songSource?.let { SongGame(it.id, it.title, listOfNotNull(it.meta?.developer, it.meta?.publisher)) }
    LaunchedEffect(songGame) { controller.music.select(songGame) }
    /** A drag along the row (touch): Left / Right from the row's game, taking the focus back to the row first. */
    fun rowStep(step: Int) {
        val move = if (step > 0) InputAction.RIGHT else InputAction.LEFT
        val key = focus.focusedKey
        if (HomeKeys.isGame(key)) {
            controller.onAction(move, isRepeat = false)
        } else {
            bringRowToFocus(move)
        }
    }

    ScreenInput(controller, entry) { action, isRepeat ->
        if (menu.open) return@ScreenInput menu.handle(action)
        if (profileMenu.open) return@ScreenInput profileMenu.handle(action)
        userNavigated = true
        if (contentFocusPending && action.isMove) {
            heldMoves += action
            return@ScreenInput true
        }
        val key = focus.focusedKey
        when {
            // LumenDo (user 2026-12-13): on the Shelf R3 shows or hides the games not installed. X opened the filters, which
            // are gone (user 2026-12-17): it does nothing (A opens the game's page)
            action == InputAction.INFO -> true
            action == InputAction.STICK_PRESS -> {
                if (!isRepeat) {
                    val hide = !hideNotInstalled
                    controller.updateSettings { it.copy(hideNotInstalled = hide) }
                    controller.sounds.play(UiSound.MOVE)
                    controller.showNotice("Not installed", if (hide) "Hidden" else "Shown", NoticeKind.INFO, key = NOT_INSTALLED_NOTICE_KEY)
                }
                true
            }
            // LumenDo (user 2026-12-19): R3 held fetches the focused game's metadata again (the whole library rescanned)
            action == InputAction.REFRESH_METADATA -> {
                if (!isRepeat) controller.refreshMetadata(key?.takeIf { HomeKeys.isGame(it) }?.substringAfter(':')?.let { id -> controller.deps.library.game(id) })
                true
            }
            action == InputAction.MENU -> { menu.show(); true }
            action == InputAction.SETTINGS -> { controller.navigate(Destination.Settings); true }
            // View opens Search; held, Surprise me (user, 2026-12-07: the layout lives in Settings, not on a button)
            action == InputAction.OPTIONS -> { if (!isRepeat) controller.navigate(Destination.Search); true }
            action == InputAction.SEARCH -> { if (!isRepeat) controller.navigate(Destination.Surprise); true }
            action == InputAction.PREV_TAB || action == InputAction.NEXT_TAB -> {
                if (!isRepeat) {
                    stepTab(if (action == InputAction.NEXT_TAB) 1 else -1, keepTopFocus = key?.startsWith("tab:") == true)
                }
                true
            }
            key == null -> if (action.isMove || action == InputAction.CONFIRM) bringRowToFocus() else false
            key == HomeKeys.HOLD -> bringRowToFocus()
            key.startsWith("tab:") -> when (action) {
                // sources change with L1 / R1 only, filters with L2 / R2 only: any direction or A takes the focus back down
                // to the row, so it is never stuck up here. Up stays, as from a game: an empty filter with
                // nothing to press leaves the focus here, unseen (QA 2026-12-05)
                InputAction.LEFT, InputAction.RIGHT, InputAction.DOWN, InputAction.CONFIRM, InputAction.BACK -> bringRowToFocus()
                InputAction.UP -> true
                else -> action.isMove
            }
            key == HomeKeys.EMPTY_ACTION || key == HomeKeys.EMPTY_SECONDARY -> when (action) {
                InputAction.UP -> true
                InputAction.RIGHT -> { if (key == HomeKeys.EMPTY_ACTION) focus.focus(HomeKeys.EMPTY_SECONDARY); true }
                InputAction.LEFT -> { focus.focus(HomeKeys.EMPTY_ACTION); true }
                InputAction.CONFIRM -> focus.activateFocused()
                InputAction.BACK -> true
                else -> action.isMove
            }
            key.startsWith("cover:") -> handleRowAction(action, key, games, focus, focusManager, controller) {
                when (action) {
                    // Up lands on the running game's Resume / Close pills above; otherwise the sources change with L1 / R1 only, Up stays
                    InputAction.UP -> {
                        val g = games.firstOrNull { HomeKeys.cover(it.id) == key }
                        if (g != null && controller.isRunning(g.entry)) focus.focus(HomeKeys.RUN_RESUME) else true
                    }
                    InputAction.DOWN, InputAction.BACK -> true
                    else -> false
                }
            }
            key.startsWith("run:") -> when (action) {
                InputAction.LEFT, InputAction.RIGHT -> {
                    val i = HomeKeys.RUN_PILLS.indexOf(key) + if (action == InputAction.RIGHT) 1 else -1
                    HomeKeys.RUN_PILLS.getOrNull(i)?.let(focus::focus)
                    true
                }
                InputAction.DOWN, InputAction.BACK -> focus.focusFirst(contentCandidates())
                InputAction.UP -> true
                InputAction.CONFIRM -> focus.activateFocused()
                InputAction.ALT -> { selectedGame()?.let { controller.navigate(Destination.GameOptions(it.id)) }; true }
                else -> action.isMove
            }
            else -> false
        }
    }

    HomeHints(controller, entry, focus, hasGames, emptyAction, menu, profileMenu, hideNotInstalled)

    Box(Modifier.fillMaxSize()) {
        // the view is what the profile menu and the control center frost over
        Box(Modifier.fillMaxSize().panelBlurSource(dev.odinportal.lumen.home.ui.PANEL_SOURCE_SCREEN)) {
            LibraryContent(controller, games, focus, selection, rowKey = filter.key, rowStart = rowStart, onRowStep = ::rowStep)
            if (!hasGames) {
                EmptySourceHero(
                    tab as? SourceTab ?: SourceTab.ALL,
                    emptyAction,
                    focus,
                    (tab as? SourceTab)?.source?.takeIf { it in installed }?.let(deps.sourceApps::packageName),
                    Modifier
                        .fillMaxSize()
                        .padding(
                            start = LumenSpacing.CONTENT_LEFT.su,
                            end = LumenSpacing.CONTENT_LEFT.su,
                            top = LumenSpacing.TOP_BAR_HEIGHT.su,
                            bottom = LumenSpacing.HINT_BAR_HEIGHT.su,
                        ),
                )
            }
        }
        Box(Modifier.lumenFocusable(focus, HomeKeys.HOLD))
        TopBar(
            modifier = Modifier.testTag(HOME_TOP_BAR_TAG),
            center = center@{
                Box(contentAlignment = Alignment.Center) {
                        SourceCarousel(
                            tabs = tabs,
                            selected = tab,
                            focus = focus,
                            logoPackage = { shown -> (shown as? SourceTab)?.source?.takeIf { it in installed }?.let(deps.sourceApps::packageName) },
                            // (only a tap picks here: A on a source goes back down to the row) the new row takes the focus
                            onPick = { switchTab(it, keepTopFocus = false) },
                            onFilterTap = {},
                            filterLabel = null,
                        )
                }
            },
        )
        ProfileMenuOverlay(profileMenu)
        ControlCenterOverlay(menu)
    }
}

@Composable
private fun HomeHints(
    controller: ShellController,
    entry: BackStackEntry,
    focus: ScreenFocus,
    hasGames: Boolean,
    emptyAction: EmptyAction?,
    menu: ControlCenter,
    profileMenu: ProfileMenu,
    hideNotInstalled: Boolean,
) {
    val key = focus.focusedKey

    val right = when {
        key == null || key == HomeKeys.HOLD || HomeKeys.isGame(key) ->
            if (hasGames) {
                val focusedId = key?.substringAfter(':')
                val running = focusedId != null && (focusedId == controller.runningGameId || controller.suspendedGames.any { it.gameId == focusedId })
                // While running, Resume and Close game live on the focusable pills (press Up), so A's hint is dropped here
                // (user, 2026-12-08); Game options stays. LumenDo: A opens the game's page (user, 2026-12-12)
                listOfNotNull(Hint(InputAction.ALT, "Game options"), if (running) null else Hint(InputAction.CONFIRM, "Details"))
            } else {
                emptyList()
            }
        key.startsWith("run:") -> listOf(Hint(InputAction.ALT, "Game options"))
        key.startsWith("tab:") -> listOf(Hint(InputAction.CONFIRM, "Browse"))
        key == HomeKeys.EMPTY_ACTION && emptyAction?.label != null -> listOf(Hint(InputAction.CONFIRM, emptyAction.label))
        key == HomeKeys.EMPTY_SECONDARY && emptyAction?.secondaryLabel != null ->
            listOf(Hint(InputAction.CONFIRM, emptyAction.secondaryLabel))
        else -> listOf(Hint(InputAction.CONFIRM, "Select"))
    }
    ScreenHints(
        controller,
        entry,
        when {
            menu.open -> menu.hints()
            profileMenu.open -> profileMenu.hints()
            else -> HintSet(
                left = listOf(
                    Hint(InputAction.OPTIONS, "Search", hold = "Hold: Surprise me"),
                    Hint(InputAction.MENU, "Menu", hold = "Hold: Settings"),
                    Hint(InputAction.STICK_PRESS, if (hideNotInstalled) "Show not installed" else "Hide not installed", hold = "Hold: Refresh metadata"),
                ),
                right = right,
            )
        },
    )
}

/** Left/Right along a row of games; other actions go to [other]. A opens the game's page, Y the game options. */
private fun handleRowAction(
    action: InputAction,
    key: String,
    games: List<GameView>,
    focus: ScreenFocus,
    focusManager: FocusManager,
    controller: ShellController,
    other: () -> Boolean,
): Boolean {
    val index = games.indexOfFirst { HomeKeys.cover(it.id) == key }
    val game = games.getOrNull(index)
    return when (action) {
        InputAction.LEFT, InputAction.RIGHT -> {
            val step = if (action == InputAction.RIGHT) 1 else -1
            val target = games.getOrNull(index + step)
            if (target != null && !focus.focus(HomeKeys.cover(target.id))) {
                focusManager.moveFocus(if (step > 0) FocusDirection.Right else FocusDirection.Left)
            }
            true
        }
        InputAction.CONFIRM -> focus.activateFocused()
        InputAction.ALT -> {
            if (game != null) controller.navigate(Destination.GameOptions(game.id))
            true
        }
        else -> other()
    }
}

/** The setup steps offered by an empty source tab: a main one and an optional second one to its right. */
class EmptyAction(
    val title: String,
    val body: String,
    val label: String?,
    val run: (() -> Unit)?,
    val secondaryLabel: String? = null,
    val secondaryRun: (() -> Unit)? = null,
    /** Shown in place of the title and body: the live Steam sign-in, given the source's badge and the actions to place. */
    val panel: (@Composable (badge: @Composable () -> Unit, actions: @Composable () -> Unit) -> Unit)? = null,
    /** The Moonlight tab's PC card, when the panel shows one. */
    val pc: PcCardState? = null,
) {
    /** Two actions: both show as pills; one shows only in the bottom bar. */
    val hasSecondary: Boolean get() = secondaryLabel != null && secondaryRun != null
}

/** The library's folders as an empty tab needs them: each source's (null: none yet) and an ES-DE ROMs folder found. */
private class SourceFolders(val gameNative: String?, val droidDeck: String?, val roms: String?, val romsFound: String?)

/** What the system folder picker asks, said before it opens (it is the one step outside Lumen). */
internal const val PICKER_STEPS = "choose Use this folder, then Allow."

internal fun gameNativeExportStep(folder: String) =
    "In GameNative, open Settings > Interface > Frontend Sync and choose ${treeFolderLabel(folder)}."

/** DroidDeck 0.8.0: Frontend files is the unlabelled sync icon in the Games page header, its menu opens DroidDeck's own folder picker. */
internal fun droidDeckExportStep(folder: String) =
    "In DroidDeck's Games page, press the sync icon at the top right, then Sync all game files to folder, and pick ${treeFolderLabel(folder)}."

/**
 * A source that reads an export folder (GameNative, DroidDeck), empty. Signed out of Steam: the Steam code first, with the
 * folder as its action. No folder yet: the library folder in one action (GameNative needs none: its app to open). A folder: the step in the source app that fills
 * it, with the app to open, and another folder as the second action.
 */
private fun exportSourceSetup(
    controller: ShellController,
    source: GameSource,
    folder: String?,
    steamSignedIn: Boolean,
    appInstalled: Boolean,
    exportStep: (String) -> String,
    pickAnother: () -> Unit,
): EmptyAction {
    val title = "No ${source.label()} games yet"
    if (!steamSignedIn) {
        return EmptyAction(
            title,
            "",
            if (folder == null) "Set up" else "Choose another folder",
            if (folder == null) openGameSources(controller) else pickAnother,
            panel = steamQrPanel(controller),
        )
    }
    val pkg = controller.deps.sourceApps.packageName(source)?.takeIf { appInstalled }
    if (folder == null && source == GameSource.GAMENATIVE) {
        // Lumen finds GameNative's installed games itself (no folder needed): its owned Steam games are simply none yet
        return if (pkg != null) EmptyAction(title, "", "Open ${source.label()}", { controller.openApp(pkg, source.label()) }) else EmptyAction(title, "", null, null)
    }
    if (folder == null) return EmptyAction(title, "", "Set up", openGameSources(controller))
    return if (pkg != null) {
        EmptyAction(
            title,
            exportStep(folder),
            "Open ${source.label()}",
            { controller.openApp(pkg, source.label()) },
            secondaryLabel = "Choose another folder",
            secondaryRun = pickAnother,
        )
    } else {
        EmptyAction(title, exportStep(folder), "Choose another folder", pickAnother)
    }
}

/**
 * The empty Moonlight tab: Lumen adds the PC's games itself. No PC yet: the PC found on the network (A signs in to it)
 * or, none found yet, PC streaming (searching, or an address). A PC set up with no games yet: what it is doing (adding
 * games, offline, an error) and Sync now. The PC stands beside the words as the Steam code does on the GameNative tab.
 */
internal fun moonlightSetup(controller: ShellController, pc: PcHostState, found: List<FoundHost>, steamSignedIn: Boolean = true): EmptyAction {
    val openPcStreaming = { controller.navigate(Destination.PcStreaming) }
    val host = pc.host
    if (host == null) {
        val first = found.firstOrNull()
        if (first == null) {
            return pcHeroAction(
                "Play your PC games here", "LumenDo finds your PC running Sunshine or Apollo and adds its games.",
                "Set up", openPcStreaming, card = PcCardState(null, "Sunshine or Apollo", lit = false),
            )
        }
        return pcHeroAction(
            "Found ${first.name}", "Sign in with its Sunshine or Apollo login.",
            "Sign in", { controller.navigate(Destination.PcStreamingLogin(first.address.text, first.name)) },
            secondaryLabel = if (found.size > 1) "Other PC" else "Enter address",
            secondaryRun = if (found.size > 1) openPcStreaming else { { controller.navigate(Destination.PcStreamingLogin(null, null)) } },
            card = PcCardState(first.name, first.address.text, lit = true),
        )
    }
    val syncNow = { controller.deps.pcHosts.syncNow() }
    val steam = pc.steam
    return when {
        pc.syncing -> pcHeroAction(
            "Adding games from ${host.name}", "", "PC streaming", openPcStreaming,
            card = PcCardState(host.name, "Syncing…", lit = true, accent = true),
        )
        pc.reachable == false -> pcHeroAction(
            "${host.name} is offline", "Turn it on, then sync.", "Sync now", syncNow,
            secondaryLabel = "PC streaming", secondaryRun = openPcStreaming,
            card = PcCardState(host.name, PC_OFFLINE, lit = false, warning = true),
        )
        pc.error != null -> pcHeroAction(
            "No games from ${host.name}", pc.error.orEmpty(), "Sync now", syncNow,
            secondaryLabel = "PC streaming", secondaryRun = openPcStreaming,
            card = PcCardState(host.name, host.address, lit = true, warning = true),
        )
        // the PC lists only utilities (Desktop, Sleep…): Lumen adds the player's Steam games to it itself (user,
        // 2026-12-06: "Sync now" alone did nothing they could see)
        steam?.running == true -> pcHeroAction(
            "Adding installed games to ${host.name}", "${steam.done} of ${steam.total}", "PC streaming", openPcStreaming,
            card = PcCardState(host.name, "Adding games…", lit = true, accent = true),
        )
        host.autoAddSteam && steam != null && steam.error == null -> pcHeroAction(
            "No games on ${host.name} yet", "No installed Steam games to add. Add apps in Sunshine or Apollo, then sync.", "Sync now", syncNow,
            secondaryLabel = "PC streaming", secondaryRun = openPcStreaming,
            card = PcCardState(host.name, host.address, lit = true),
        )
        // Lumen not signed in to Steam (user, 2026-12-06: the button did nothing): A goes to the sign-in, and the games
        // are added once Steam has sent them (AppGraph)
        !steamSignedIn -> pcHeroAction(
            "No games on ${host.name} yet", "Sign in to Steam and LumenDo adds the games installed on ${host.name}.",
            "Sign in to Steam", {
                if (!host.autoAddSteam) controller.deps.pcHosts.setAutoAddSteam(true)
                controller.navigate(Destination.SteamSignIn)
            },
            secondaryLabel = "Sync now", secondaryRun = syncNow,
            card = PcCardState(host.name, host.address, lit = true),
        )
        else -> pcHeroAction(
            "No games on ${host.name} yet",
            steam?.error ?: "LumenDo can add the Steam games installed on ${host.name}.",
            "Add installed games", { controller.deps.pcHosts.setAutoAddSteam(true) },
            secondaryLabel = "Sync now", secondaryRun = syncNow,
            card = PcCardState(host.name, host.address, lit = true),
        )
    }
}

/** What the PC card beside the Moonlight tab's words shows. */
class PcCardState(val name: String?, val detail: String, val lit: Boolean, val accent: Boolean = false, val warning: Boolean = false)

private fun pcHeroAction(
    title: String,
    body: String,
    label: String,
    run: () -> Unit,
    secondaryLabel: String? = null,
    secondaryRun: (() -> Unit)? = null,
    card: PcCardState,
): EmptyAction = EmptyAction(
    title,
    body,
    label,
    run,
    secondaryLabel = secondaryLabel,
    secondaryRun = secondaryRun,
    pc = card,
    panel = { _, actions ->
        val colors = Lumen.colors
        val type = Lumen.typography
        HeroWithCard(
            card = { sizeSu ->
                val tone = when {
                    card.warning -> colors.warning
                    card.accent -> colors.accentInk
                    else -> colors.ink60
                }
                PcHeroCard(sizeSu, card.name, card.detail, tone, card.lit)
            },
            badge = null, // no Moonlight logo above the words (user, 2026-12-06)
            title = title,
            lines = { if (body.isNotEmpty()) LText(body, type.bodyLarge, maxLines = 2, color = colors.ink70) },
            status = null,
            actions = actions,
            hasActions = secondaryLabel != null && secondaryRun != null,
        )
    },
)

/** The one way to set up the library's folders: the Game sources screen. */
private fun openGameSources(controller: ShellController): () -> Unit = { controller.navigate(Destination.GameSources) }

private fun steamQrPanel(controller: ShellController): @Composable (@Composable () -> Unit, @Composable () -> Unit) -> Unit =
    { _, actions -> SteamQrInline(controller, actions = actions, hasActions = false) }

private fun emptySourceAction(
    tab: SourceTab,
    controller: ShellController,
    installed: Set<GameSource>,
    folders: SourceFolders,
    steamSignedIn: Boolean,
    pc: PcHostState,
    pcFound: List<FoundHost>,
): EmptyAction? {
    return when (tab) {
        SourceTab.ALL -> EmptyAction("No games yet", "", null, null)
        SourceTab.ANDROID -> EmptyAction("No Android games yet", "", null, null)
        SourceTab.GAMENATIVE -> exportSourceSetup(
            controller, GameSource.GAMENATIVE, folders.gameNative, steamSignedIn, GameSource.GAMENATIVE in installed,
            ::gameNativeExportStep, controller::pickGameNativeFolder,
        )
        SourceTab.DROIDDECK -> exportSourceSetup(
            controller, GameSource.DROIDDECK, folders.droidDeck, steamSignedIn, GameSource.DROIDDECK in installed,
            ::droidDeckExportStep, controller::pickDroidDeckFolder,
        )
        SourceTab.MOONLIGHT -> moonlightSetup(controller, pc, pcFound, steamSignedIn)
        SourceTab.EMULATION -> when {
            folders.roms != null -> EmptyAction(
                "No emulator games yet",
                "Put games in a folder per system in ${treeFolderLabel(folders.roms)} (nes, snes, gba, psx, psp...).",
                "Choose another folder",
                controller::pickRomsFolder,
            )
            folders.romsFound != null -> EmptyAction(
                "No emulator games yet",
                "Found ${treeFolderLabel(folders.romsFound)} on this device: $PICKER_STEPS",
                "Use ROMs folder",
                controller::pickRomsFolder,
            )
            else -> EmptyAction("No emulator games yet", "", "Set up", openGameSources(controller))
        }
    }
}

/** The selected game id, kept across trips to details. */
typealias Selection = MutableState<String?>

/** What an empty filter says (the tab has games, none of them this filter's). */
private const val NOT_INSTALLED_NOTICE_KEY = "home:not-installed"

internal const val HOME_TOP_BAR_TAG = "home:topBar"

/**
 * How many frames a new row gets to compose its first game before focus falls back to the sources: about half a second
 * at 120 Hz. Ten frames was too short on the device for Collection's covers (focus fell back to the hidden sources).
 */
private const val CONTENT_FOCUS_FRAMES = 60

/** [games] for the home: without those not installed when [hideNotInstalled] (Settings > Games). */
internal fun homeLibrary(games: List<GameEntry>, hideNotInstalled: Boolean): List<GameEntry> =
    if (hideNotInstalled) games.filter { it.installState != InstallState.NOT_INSTALLED } else games

/**
 * [offHome] with the other copies of those games: a game in several sources is one tile in All, and left off the home its
 * other copy no longer takes its place there.
 */
internal fun offHomeWithCopies(offHome: Collection<String>, games: List<GameEntry>): Set<String> {
    if (offHome.isEmpty()) return emptySet()
    val off = offHome.toSet()
    val ids = HashSet(off)
    for (group in GameCopies.groups(games)) {
        if (group.any { it.id in off }) group.mapTo(ids) { it.id }
    }
    return ids
}

/**
 * Whether [id] is in the home's row: a game left off the home (Game options > Show on home) is out of the All tab, but stays
 * in its own source tab and platform, in collections, and in Search.
 */
internal fun onHome(id: String, tab: HomeTab, offHome: Set<String>): Boolean =
    tab != SourceTab.ALL || id !in offHome

/**
 * [shown] in the order the player set ([saved], tab names; Settings > Home > Tab order). A tab not in [saved] (a new platform, a
 * source just installed) goes after the tab it follows as shipped.
 */
/** LumenDo: [tabs] without those the player hid; never none (all hidden: All stays, else the first). */
fun withoutHiddenTabs(tabs: List<HomeTab>, hidden: Collection<String>): List<HomeTab> {
    if (hidden.isEmpty()) return tabs
    val shown = tabs.filter { it.name !in hidden }
    return shown.ifEmpty { listOfNotNull(tabs.firstOrNull { it == SourceTab.ALL } ?: tabs.firstOrNull()) }
}

fun orderedTabs(shown: List<HomeTab>, saved: List<String>): List<HomeTab> {
    if (saved.isEmpty()) return shown
    val result = saved.distinct().mapNotNull { name -> shown.firstOrNull { it.name == name } }.toMutableList()
    shown.forEachIndexed { i, tab ->
        if (result.any { it.name == tab.name }) return@forEachIndexed
        val after = shown.subList(0, i).lastOrNull { prev -> result.any { it.name == prev.name } }
        result.add(if (after == null) 0 else result.indexOfFirst { it.name == after.name } + 1, tab)
    }
    return result
}
