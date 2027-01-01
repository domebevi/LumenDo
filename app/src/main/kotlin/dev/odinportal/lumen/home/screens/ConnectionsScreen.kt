package dev.odinportal.lumen.home.screens

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.odinportal.lumen.core.library.GameSource
import dev.odinportal.lumen.core.metadata.CredentialState
import dev.odinportal.lumen.core.pchost.PcHostState
import dev.odinportal.lumen.core.retro.RaAccountState
import dev.odinportal.lumen.core.romm.RomMState
import dev.odinportal.lumen.core.screenscraper.ScreenScraperState
import dev.odinportal.lumen.core.steam.SteamAccountState
import dev.odinportal.lumen.core.saves.SaveServer
import dev.odinportal.lumen.home.drive.DriveState
import dev.odinportal.lumen.home.shell.BackStackEntry
import dev.odinportal.lumen.home.shell.Destination
import dev.odinportal.lumen.home.shell.ShellController
import dev.odinportal.lumen.home.shell.sendLoginToEmulators
import dev.odinportal.lumen.home.ui.SettingsItem
import kotlinx.coroutines.launch
import dev.odinportal.lumen.home.shell.connectDrive
import dev.odinportal.lumen.home.shell.disconnectDrive
import dev.odinportal.lumen.home.shell.reloadSteamGames
import dev.odinportal.lumen.home.shell.setArtServer
import dev.odinportal.lumen.home.shell.setSavesPlace
import dev.odinportal.lumen.home.shell.setSteamGridDbKey
import dev.odinportal.lumen.home.shell.signOutOfRetroAchievements
import dev.odinportal.lumen.home.shell.signOutOfSteam

/** LumenDo: Settings > Connections, each account and server in the Game sources panel (user, 2026-12-17). */
object ConnectionKeys {
    const val ROMM = GameSourcesKeys.ROMM
    const val DRIVE = "google_drive"
    const val ART_SERVER = "art_server"
    const val STEAM = "steam"
    const val RETROACHIEVEMENTS = "retroachievements"
    const val STEAMGRIDDB = "steamgriddb"
    const val SCREENSCRAPER = "screenscraper"
    const val PC = GameSourcesKeys.PC

    /** The row in Settings > Connections that opens the panel on [key]. */
    fun row(key: String) = "connections:$key"

    val ORDER = listOf(ROMM, DRIVE, ART_SERVER, STEAM, RETROACHIEVEMENTS, STEAMGRIDDB, SCREENSCRAPER, PC)

    /** LumenDo: Settings > Connections > Sync saves with (user, 2026-12-29: his approved design). */
    const val SAVES_PLACE = "connections:saves_place"
}

/** What the panel shows, read once by Settings and by the panel itself. */
internal data class ConnectionsState(
    val romm: RomMState,
    val artServer: String?,
    val artServerDefault: String?,
    val steam: SteamAccountState?,
    val steamWebApiKey: CredentialState?,
    val steamAutoSync: Boolean,
    val retro: RaAccountState?,
    val steamGridDb: CredentialState?,
    val pc: PcHostState,
    val moonlight: Boolean,
    val emulatorLogins: dev.odinportal.lumen.core.retro.EmulatorLoginsState = dev.odinportal.lumen.core.retro.EmulatorLoginsState(),
    val drive: DriveState = DriveState(),
    val screenScraper: ScreenScraperState = ScreenScraperState(),
)

/** One connection: its list item, its facts and its buttons (Disconnect when connected, Connect otherwise). */
internal class Connection(val item: SetupItem, val facts: List<Pair<String, String>>, val buttons: List<PaneButton>)

private fun connection(
    key: String,
    title: String,
    about: String,
    connected: Boolean,
    status: String,
    facts: List<Pair<String, String>> = emptyList(),
    buttons: List<PaneButton>,
    icon: SetupIcon = SetupIcon.ROMS,
) = Connection(
    SetupItem(
        key = key,
        title = title,
        icon = icon,
        about = about,
        ready = connected,
        optional = !connected,
        readyWord = status,
        missingWord = status,
        action = buttons.first().label,
        run = buttons.first().run,
    ),
    facts,
    buttons,
)

/** The connections, in order: the servers, the accounts, then the streaming PC. */
internal fun connections(
    state: ConnectionsState,
    open: (Destination) -> Unit,
    disconnectRomM: () -> Unit,
    removeArtServer: () -> Unit,
    reloadSteam: () -> Unit,
    setSteamAutoSync: (Boolean) -> Unit,
    signOutOfSteam: () -> Unit,
    signOutOfRetro: () -> Unit,
    removeSteamGridDbKey: () -> Unit,
    setPcWake: (Boolean) -> Unit = {},
    setSendCovers: (Boolean) -> Unit = {},
    sendLogins: () -> Unit = {},
    connectDrive: () -> Unit = {},
    disconnectDrive: () -> Unit = {},
    disconnectScreenScraper: () -> Unit = {},
): List<Connection> = buildList {
    val romm = state.romm
    val rommOn = romm.address != null
    add(
        connection(
            ConnectionKeys.ROMM,
            "RomM Server",
            romm.address ?: "Your RomM library: games, art and the ROMs to download.",
            connected = rommOn && romm.error == null,
            status = rommStatus(romm),
            facts = rommFacts(romm) + listOfNotNull(if (rommOn) "Covers" to coversLabel(romm) else null),
            buttons = if (rommOn) {
                listOf(
                    PaneButton("change", "Change", { open(Destination.RomMLogin) }),
                    // LumenDo: a cover chosen in Lumen goes to RomM too, and one changed on RomM comes back (user, 2026-12-19)
                    PaneButton(
                        "covers",
                        if (romm.sendCovers) "Send covers to RomM: On" else "Send covers to RomM: Off",
                        { setSendCovers(!romm.sendCovers) },
                    ),
                    PaneButton("disconnect", "Disconnect", disconnectRomM),
                )
            } else {
                listOf(PaneButton("connect", "Connect", { open(Destination.RomMLogin) }))
            },
        ),
    )
    val drive = state.drive
    add(
        connection(
            ConnectionKeys.DRIVE,
            "Google Drive",
            drive.problem?.takeIf { drive.connected } ?: "Your saves in a LumenDo folder on your Drive.",
            connected = drive.connected && drive.problem == null,
            status = when {
                !drive.connected -> "Not connected"
                drive.problem != null -> "Needs attention"
                else -> "Connected"
            },
            facts = listOfNotNull(drive.account?.takeIf { it.isNotBlank() }?.let { "Account" to it }),
            buttons = if (drive.connected) {
                listOfNotNull(
                    PaneButton("connect", "Sign in again", connectDrive).takeIf { drive.problem != null },
                    PaneButton("disconnect", "Disconnect", disconnectDrive),
                )
            } else {
                listOf(PaneButton("connect", "Connect", connectDrive))
            },
        ),
    )
    val artLabel = artServerLabel(state.artServer, state.artServerDefault)
    add(
        connection(
            ConnectionKeys.ART_SERVER,
            "LumenGridDB Server",
            "Art for the games RomM has none for.",
            connected = state.artServer != null || state.artServerDefault != null,
            status = artLabel,
            buttons = buildList {
                add(PaneButton("change", if (state.artServer == null) "Connect" else "Change", { open(Destination.ArtworkServer) }))
                if (state.artServer != null) add(PaneButton("disconnect", "Disconnect", removeArtServer))
            },
        ),
    )
    val steam = state.steam as? SteamAccountState.SignedIn
    add(
        connection(
            ConnectionKeys.STEAM,
            "Steam",
            if (steam != null) "Your Steam games, installed or not." else "Sign in to see your Steam games.",
            connected = steam != null,
            status = steam?.let { it.accountName ?: "Signed in" } ?: "Not connected",
            facts = steam?.let {
                listOfNotNull(
                    "Account" to (it.accountName ?: it.steamId),
                    "Games" to (it.gameCount?.let(::gamesLabel) ?: "Not loaded"),
                    it.familyGames?.let { n -> "Family" to gamesLabel(n) },
                    "Web API key" to when (state.steamWebApiKey) {
                        CredentialState.PRESENT -> "Set"
                        CredentialState.NEEDS_REENTRY -> "Enter again"
                        else -> "Not set"
                    },
                )
            }.orEmpty(),
            buttons = if (steam != null) {
                listOf(
                    PaneButton("reload", "Reload games", reloadSteam),
                    PaneButton(
                        "auto",
                        if (state.steamAutoSync) "Update automatically: On" else "Update automatically: Off",
                        { setSteamAutoSync(!state.steamAutoSync) },
                    ),
                    PaneButton("key", "Steam Web API key", { open(Destination.SteamWebApiKey) }),
                    PaneButton("disconnect", "Disconnect", signOutOfSteam),
                )
            } else {
                listOf(PaneButton("connect", "Connect", { open(Destination.SteamSignIn) }))
            },
            icon = SetupIcon.STEAM,
        ),
    )
    val ra = state.retro as? RaAccountState.SignedIn
    add(
        connection(
            ConnectionKeys.RETROACHIEVEMENTS,
            "RetroAchievements",
            (state.retro as? RaAccountState.SignedOut)?.reason ?: "Achievements for your emulated games.",
            connected = ra != null,
            status = ra?.username ?: "Not connected",
            facts = if (ra != null) emulatorLoginFacts(state.emulatorLogins) else emptyList(),
            buttons = if (ra != null) {
                listOfNotNull(
                    emulatorLoginButton(state.emulatorLogins, open, sendLogins),
                    PaneButton("disconnect", "Disconnect", signOutOfRetro),
                )
            } else {
                listOf(PaneButton("connect", "Connect", { open(Destination.RetroAchievementsSignIn) }))
            },
        ),
    )
    val keySet = state.steamGridDb != null && state.steamGridDb != CredentialState.ABSENT
    add(
        connection(
            ConnectionKeys.STEAMGRIDDB,
            "SteamGridDB",
            "Covers, logos and backgrounds, with your own key. Art it already found stays.",
            connected = state.steamGridDb == CredentialState.PRESENT,
            status = when (state.steamGridDb) {
                CredentialState.PRESENT -> "Key set"
                CredentialState.NEEDS_REENTRY -> "Enter again"
                else -> "Not connected"
            },
            buttons = if (keySet) {
                listOf(PaneButton("change", "Change key", { open(Destination.SteamGridDbKey) }), PaneButton("disconnect", "Disconnect", removeSteamGridDbKey))
            } else {
                listOf(PaneButton("connect", "Connect", { open(Destination.SteamGridDbKey) }))
            },
        ),
    )
    val scraper = state.screenScraper
    add(
        connection(
            ConnectionKeys.SCREENSCRAPER,
            "ScreenScraper",
            scraper.problem?.takeIf { scraper.user != null } ?: "Covers, backgrounds, logos, videos and details for your ROMs.",
            connected = scraper.user != null && scraper.problem == null,
            status = when {
                scraper.user == null -> "Not connected"
                scraper.problem != null -> "Needs attention"
                else -> scraper.user.orEmpty()
            },
            facts = listOfNotNull(
                scraper.user?.let { "Account" to it },
                scraper.quota?.takeIf { it.usedToday != null && it.perDay != null }?.let { "Requests today" to "${it.usedToday} of ${it.perDay}" },
            ),
            buttons = if (scraper.user != null) {
                listOf(PaneButton("change", "Change", { open(Destination.ScreenScraperLogin) }), PaneButton("disconnect", "Disconnect", disconnectScreenScraper))
            } else {
                listOf(PaneButton("connect", "Connect", { open(Destination.ScreenScraperLogin) }))
            },
        ),
    )
    val host = state.pc.host
    add(
        connection(
            ConnectionKeys.PC,
            "PC streaming",
            host?.address ?: "Your PC's games through Moonlight (Sunshine or Apollo on the PC).",
            connected = host != null && state.pc.reachable != false,
            status = streamingStatus(state.pc),
            facts = pcFacts(state.pc, state.moonlight) + listOfNotNull(host?.let { "Wake PC" to wakeLabel(it.wakeMac, it.wakeWhenOff) }),
            buttons = if (host == null) {
                listOf(PaneButton("open", "Connect", { open(Destination.PcStreaming) }))
            } else {
                listOf(
                    PaneButton("open", "Open", { open(Destination.PcStreaming) }),
                    // without the MAC address the switch first asks for it (user, 2026-12-17)
                    PaneButton(
                        "wake",
                        if (host.wakeWhenOff) "Wake PC when off: On" else "Wake PC when off: Off",
                        { if (host.wakeMac == null) open(Destination.PcWake) else setPcWake(!host.wakeWhenOff) },
                    ),
                    PaneButton("mac", "PC's MAC address", { open(Destination.PcWake) }),
                )
            },
            icon = SetupIcon.PC,
        ),
    )
}

/** The places saves can be kept in now: those connected. */
internal fun savesPlaces(romM: Boolean, drive: Boolean): List<String> =
    listOfNotNull(SaveServer.ROMM.takeIf { romM }, SaveServer.DRIVE.takeIf { drive })

/** Settings > Connections > Sync saves with: off, or one of the connected [places]; no row with none connected. */
internal fun savesPlaceRows(places: List<String>, place: String, set: (String) -> Unit): List<SettingsItem> {
    if (places.isEmpty()) return emptyList()
    val options = listOf(SaveServer.NOWHERE) + places
    return listOf(
        SettingsItem.Choice(
            key = ConnectionKeys.SAVES_PLACE,
            label = "Sync saves with",
            about = "Turn it on for each platform in Games.",
            options = options.map { if (it == SaveServer.NOWHERE) "Off" else SaveServer.nameOf(it) },
            selected = options.indexOf(place).coerceAtLeast(0),
            onSelect = { i -> set(options[i]) },
        ),
    )
}

@Composable
internal fun savesPlaceItems(controller: ShellController): List<SettingsItem> {
    val romm by controller.deps.romm.state.collectAsStateWithLifecycle()
    val drive by controller.deps.drive.state.collectAsStateWithLifecycle()
    val place by controller.deps.saveSync.place.collectAsStateWithLifecycle()
    return savesPlaceRows(savesPlaces(romM = romm.address != null, drive = drive.connected), place, controller::setSavesPlace)
}

/** Settings > Connections: a row per connection with its status, A opens the panel on it. */
internal fun connectionRows(list: List<Connection>, open: (String) -> Unit): List<SettingsItem> = list.map { c ->
    SettingsItem.Action(
        key = ConnectionKeys.row(c.item.key),
        label = c.item.title,
        onActivate = { open(c.item.key) },
        trailingText = c.item.readyWord,
        trailingCheck = c.item.ready,
    )
}

@Composable
private fun connectionsState(controller: ShellController): ConnectionsState {
    val deps = controller.deps
    val romm by deps.romm.state.collectAsStateWithLifecycle()
    val artServer by deps.artworkKeys.artServer.collectAsStateWithLifecycle()
    val steam by deps.steam.state.collectAsStateWithLifecycle()
    val steamWebApiKey by deps.steam.webApiKey.collectAsStateWithLifecycle()
    val retro by deps.retro.state.collectAsStateWithLifecycle()
    val steamGridDb by deps.artworkKeys.steamGridDbKey.collectAsStateWithLifecycle()
    val pc by deps.pcHosts.state.collectAsStateWithLifecycle()
    val settings by deps.uiSettings.collectAsStateWithLifecycle()
    val emulatorLogins by deps.emulatorLogins.state.collectAsStateWithLifecycle()
    val drive by deps.drive.state.collectAsStateWithLifecycle()
    val screenScraper by deps.screenScraper.state.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(Unit) { deps.emulatorLogins.refresh() }
    return ConnectionsState(
        romm = romm,
        artServer = artServer,
        artServerDefault = deps.artworkKeys.artServerDefault,
        steam = steam,
        steamWebApiKey = steamWebApiKey,
        steamAutoSync = settings.steamAutoSync,
        retro = retro,
        steamGridDb = steamGridDb,
        pc = pc,
        moonlight = GameSource.MOONLIGHT in deps.sourceApps.installedSources(),
        emulatorLogins = emulatorLogins,
        drive = drive,
        screenScraper = screenScraper,
    )
}

@Composable
internal fun rememberConnections(controller: ShellController): List<Connection> = connections(
    connectionsState(controller),
    open = { controller.navigate(it) },
    disconnectRomM = { controller.deps.scope.launch { controller.deps.romm.disconnect() } },
    removeArtServer = { controller.setArtServer(null) },
    reloadSteam = controller::reloadSteamGames,
    setSteamAutoSync = { on -> controller.updateSettings { it.copy(steamAutoSync = on) } },
    signOutOfSteam = controller::signOutOfSteam,
    signOutOfRetro = controller::signOutOfRetroAchievements,
    removeSteamGridDbKey = { controller.setSteamGridDbKey(null) },
    setPcWake = { on -> controller.deps.pcHosts.setWake(controller.deps.pcHosts.state.value.host?.wakeMac, on) },
    setSendCovers = controller.deps.romm::setSendCovers,
    sendLogins = controller::sendLoginToEmulators,
    connectDrive = controller::connectDrive,
    disconnectDrive = controller::disconnectDrive,
    disconnectScreenScraper = { controller.deps.scope.launch { controller.deps.screenScraper.disconnect() } },
)

/** What the RomM panel says of the covers chosen in Lumen: sent to RomM, kept on the device, or why they wait. */
internal fun coversLabel(romm: RomMState): String =
    if (!romm.sendCovers) "Kept on this device" else romm.coverProblem ?: "Sent to RomM"

/** What the PC's panel says of Wake PC: Off, On, or that the MAC address is still missing. */
internal fun wakeLabel(mac: String?, on: Boolean): String = when {
    mac == null -> "No MAC address"
    on -> "On"
    else -> "Off"
}

/** The panel itself: servers, accounts, streaming. */
@Composable
fun ConnectionsScreen(controller: ShellController, entry: BackStackEntry, start: String?) {
    val list = rememberConnections(controller)
    val byKey = list.associateBy { it.item.key }
    val groups = listOf(
        "Servers" to listOf(ConnectionKeys.ROMM, ConnectionKeys.DRIVE, ConnectionKeys.ART_SERVER),
        "Accounts" to listOf(ConnectionKeys.STEAM, ConnectionKeys.RETROACHIEVEMENTS, ConnectionKeys.STEAMGRIDDB, ConnectionKeys.SCREENSCRAPER),
        "Streaming" to listOf(ConnectionKeys.PC),
    ).map { (title, keys) -> title to keys.mapNotNull { byKey[it]?.item } }
    SourcesPanel(controller, entry, "Connections", groups, list.associate { it.item.key to it.facts }, startKey = start) { card ->
        byKey.getValue(card.key).buttons to null
    }
}
