# Privacy

Lumen has no account of its own, no analytics, no ads and no telemetry. Nothing about you or your device is sent to
Lumen's author. Your library, play history, profiles and settings stay on your device.

Lumen goes online only to fetch things for the screens you open. Each request goes straight from your device to the
service named below, which sees your IP address as with any website.

Game art and trailers download by default, so your library has its art from the start. Turn either off, or stop
downloads altogether, in Settings > Art and Downloads.

## What goes online, and why

| What | Sent to | What they receive |
|---|---|---|
| Game artwork, details, screenshots and trailers | Steam's public store pages and CDN (`store.steampowered.com`, `api.steamcmd.net`), SteamGridDB | A game's name or Steam app ID |
| Details, backgrounds and screenshots for games that aren't on Steam | Lumen's game-info relay (a Cloudflare Worker, `lumen-game-info.mattxslv.workers.dev`), which asks Playnite's IGDB service (`api2.playnite.link`) and, if needed, [RAWG](https://rawg.io); pictures from IGDB (`images.igdb.com`) or RAWG's CDN (`media.rawg.io`) | Lumen's relay receives a game's name, or the IGDB / RAWG id it gave for it, and passes only that on (never your IP address or anything about you). The relay stores nothing about you; it only caches the answers |
| More artwork for games Steam doesn't cover | Lumen's artwork server (a Cloudflare Worker that forwards to SteamGridDB, `lumen-art.mattxslv.workers.dev`), or SteamGridDB directly with your own key | A game's name or SteamGridDB / Steam ID. The server stores nothing about you; it only caches SteamGridDB's answers |
| Trailers | Steam's CDN, YouTube (`youtube-nocookie.com`) | The video being played |
| ROM artwork, details and videos (LumenDo, only with a RomM server set up) | Your own RomM server | Your RomM login, and which of its ROMs to show. A video is saved with the game's art on the device |
| A cover you choose for a ROM (LumenDo, only with a RomM server set up and Send covers to RomM on, the default; turn it off in Settings > Connections > RomM Server) | Your own RomM server | Your RomM login, the ROM, and the picture, which becomes its cover on the server |
| Store (free games, sales, top sellers) | Steam, Epic Games, GOG, Microsoft Store, CheapShark | Nothing about you; the lists are the same for everyone (plus your chosen currency's country) |
| Achievements (only if you sign in) | Steam (`api.steampowered.com`, `steamcommunity.com`) | Your Steam sign-in, to read your achievements |
| Games installed on your PC (only with PC streaming and a Steam sign-in) | Steam (`api.steampowered.com`) | Your Steam sign-in, to list the computers signed in to your Steam account and the games installed on your PC, so only those are added to it |
| Your Steam Family's shared games (only with a Steam sign-in) | Steam (`api.steampowered.com`) | Your Steam sign-in, to list the games your Steam Family shares with you, so one you installed in GameNative shows in Lumen; kept in memory only |
| ROM achievements (only if you sign in) | RetroAchievements (`retroachievements.org`, badges from `media.retroachievements.org`) | Your RetroAchievements username and Web API key, and the RetroAchievements ids of the games you open. Your ROM files never leave the device: Lumen hashes them on the device |
| RetroAchievements login for your emulators (LumenDo, only if you type your password in Settings > Connections > RetroAchievements) | RetroAchievements (`retroachievements.org`) | Your username and password, once, in exchange for the token emulators sign in with. The password is not kept |
| Your saves (LumenDo, only with Google Drive connected and chosen in Settings > Connections > Sync saves with, for the platforms you turn it on for, one by one or all together) | Your own Google Drive (`www.googleapis.com`), signed in through Google Play services | One zip per game, named after it, in a `LumenDo Saves` folder you can see, with a folder per platform. LumenDo can only reach the files it made itself, and asks Google for your account's address to show it |
| Installing or updating an emulator (LumenDo, only when you press one in Settings > Games > Emulators) | Where its makers publish it: GitHub (`api.github.com`, `github.com`), GitLab (`gitlab.com`), `buildbot.libretro.com` (RetroArch and its cores), `www.ppsspp.org` (PPSSPP), or `git.eden-emu.dev` and `stable.eden-emu.dev` (Eden) | Nothing about you; which app is being downloaded |
| Update check (can be turned off in Settings > Notifications) | GitHub (`api.github.com`, LumenDo's own releases) | Nothing about you |
| Update check for the recommended emulators you have installed (LumenDo, once a day; turned off by the same switch) | Where its makers publish it: GitHub, GitLab, RetroArch's, PPSSPP's and Eden's own sites | Nothing about you; which apps are looked up. Nothing is downloaded until you press Update |

## On your device only

- **Steam sign-in:** optional, by QR code. The sign-in is stored encrypted with a key held by Android's Keystore.
  A profile can have its own Steam sign-in and Web API key (encrypted the same way) and its own owned-games list;
  removing the profile or signing it out of Steam deletes them.
- **Your SteamGridDB key**, if you add one: stored encrypted the same way.
- **Your PC's web-page login** (PC streaming), if you set it up: stored encrypted the same way, sent only to that PC on
  your network, and left out of backups and problem reports. Its MAC address, if you add it for Wake PC, is kept with
  it; the wake-up packet is broadcast on your local network only.
- **Your RetroAchievements username and Web API key**, if you sign in: stored encrypted the same way. Backups hold
  the username, never the key.
- **Your RetroAchievements token** (LumenDo), once you sign in the emulators: stored encrypted the same way, left out of
  backups and problem reports. LumenDo writes it, with your username, in the settings of RetroArch, PPSSPP, DolphinCS and
  ARMSX2 on this device, where each keeps its own login (most of them unencrypted), after a copy of each file beside it
  (`.lumendo.bak`). Disconnect removes it from LumenDo; the emulators stay signed in until you sign out in them.
- **Usage access** (play time and recently played): read on the device, never uploaded.
- **Layout previews**: a screenshot of each home layout, taken by Lumen itself for Settings > Home Screen > Layout, kept
  in Lumen's own app storage and never shared or uploaded. Retake there replaces one; uninstalling removes them.
- **Pictures you choose for a game** (Game options > Artwork) are copied into Lumen's own storage, cut to size, and kept
  when the art cache is cleared. Choosing "Next ... from SteamGridDB" asks SteamGridDB (or Lumen's artwork server) for
  that game's pictures as the automatic art does. The emulator (and RetroArch core) you pick for each system or game
  is kept as its package name, on the device and in your backups.
- **Folders you pick** (LumenDo: the ROMS, SYSTEMS and BIOS folders) are
  kept as Android folder permissions on the device.
- **Your Google account's address** (LumenDo), with Google Drive connected: kept to show whose Drive it is. The sign-in
  itself is held by Google Play services, not LumenDo. Disconnect removes both; the saves on your Drive stay.
- **Saves with RomM or Google Drive** (LumenDo, off until you turn it on: for a platform on its page, or for every one when LumenDo asks after you connect, or in Settings > Connections): when a game of that
  platform closes, the files in its saves folder that changed while it ran go to your own RomM server or Google Drive as one zip
  (`lumendo-saves.zip` on RomM); before it starts, newer ones from the server come back. Send saves also sends the ones already there, where the game's file name or its disc's own code (read on the device) says whose they are. What a download would replace is
  zipped first into LumenDo's own storage (`save_backups`, the last 10 per game). Which files belong to which game is
  kept on the device (`save-sync.json`).
- **Platform logos** (LumenDo, Settings > Platforms): a picture you pick, or the logo your RomM server lists for the
  platform (fetched from IGDB's image host), is copied into LumenDo's own storage.
- **Backups** you make in Settings > System > Backups are files you choose where to save, with only the parts you leave
  on: your settings (with chosen emulators and PC runners, the kids' PIN as a salted hash and your RetroAchievements
  username); each game's info, names, artwork and platform logos; its videos; your play history (each session's game,
  app, start and end time); favourites and hidden games; collections and platforms. They never hold a sign-in, key or
  token. With Auto backup on (LumenDo), all of it but the artwork and videos is also written once a day as
  `lumendo/LumenDo-backup.json` in your games folder, and stays on the device. Restoring changes only the parts you
  leave on, adds the sessions the device doesn't have and never removes any; what it has for games that aren't on the
  device yet is kept in LumenDo's own storage (`restored`) until they are, or until you delete it there. Lumen is left
  out of Android's cloud backup; a device-to-device transfer can copy its data, but never your keys or sign-ins.
- **Report a problem** (Settings > System) builds a short text report only when you choose it and puts it on the
  clipboard; nothing is sent. It holds Lumen's version, the device model, Android version and screen, the colours and
  changed settings, how many games each source has, which sign-ins and permissions are on (yes/no), and Lumen's recent
  warnings and last crash. No names, accounts, keys, IDs, addresses, file paths or game titles.

## Permissions

Lumen asks only for what a feature needs, when you first use it: Usage access (play time), notifications (download and update notices), and optionally Shizuku (to pause games completely). The
accessibility service (the "loading screen" in setup) watches which window is in front and what a launching game's
app shows, so the cover lifts when the game is ready or a dialog needs you; it handles the Home button in games; and it
takes the picture of your game that Lumen fades from when you pause.
With Shizuku allowed, Lumen turns this service on by itself (only its own, leaving other accessibility services as they
are) whenever it finds it off; turn off Loading screen over games in Lumen's Settings to stop that.
While GameNative is in front, the service also reads GameNative's own screens (its library's Installed marks, a game's page with Play or Install,
its "not installed" and "uninstalled" messages) and, once at setup or when you choose Rescan in Settings > Game
sources, opens GameNative behind a cover to read which games in its library carry its Installed mark. With notification access, Lumen also reads
GameNative's download notification to see when a download finishes. All of this only tells Lumen which of your owned
Steam games GameNative has installed: Lumen keeps just each game's Steam app number, installed or not, how it knew and
when, on the device (not in backups), and no screen or notification text. Nothing else it sees is stored, and nothing
leaves the device. For Quick settings, Lumen can also change the screen
brightness, screen timeout, touch vibration, auto-rotate and Do Not Disturb once you allow each in Android's settings, and reads
whether Wi-Fi and Bluetooth are on. With notification access, its Notifications page lists your current notifications and can
clear them; their text is only shown, never stored. On an AYN handheld whose built-in root service (PServer) Lumen can use,
Quick settings also allows those for Lumen itself, switches Wi-Fi, Bluetooth, airplane mode and battery saver, shows the
connected Wi-Fi network's name, reads and sets the device's performance mode, fan mode and vibration strength, and reads the
frame rate, CPU and GPU load, memory in use and temperatures for its Performance page and overlay. A game's own performance
profile (its performance mode, fan and refresh rate) is stored on the device for that game only, with the values to put back
when it closes. With Controllers as players on, while a game is open, that root service runs a small program of LumenDo's
that reads external controllers' buttons and sticks and plays them as Players 1 to 4; nothing of them is stored.
When Eden crashes loading a game's shader cache, it reads from Eden's folder which game that was and deletes that cache alone.
It shows your profile's picture and the battery's time left, worked out from Android's battery readings.
Nothing of this leaves the device.

## Questions

Open an issue on this repository.
