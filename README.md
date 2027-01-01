# LumenDo

Personal fork of [**Lumen**](https://github.com/mattxslv/Lumen) by Matthew Silva, a controller-first home screen for
Android handhelds. Everything Lumen is, LumenDo is too: see the [original project](https://github.com/mattxslv/Lumen)
for its features, screenshots and documentation.

LumenDo is made for one setup (an AYN Odin 2 Portal and a self-hosted RomM server) and is not affiliated with Lumen.
For Lumen's own issues and releases, go to the original repository.

LumenDo is developed mostly by vibe coding with [Claude](https://claude.ai): changes are written by Claude, then
built by this repository's workflow and tried on the device. Expect rough edges.

## What LumenDo adds

- **ARMSX2** (stable and Nightly) as a PlayStation 2 emulator.
- **Shelf: the trailer on stage.** While a trailer plays, the selected cover glides to the left and the others slide
  away; they come back when you move on.
- **Art from your RomM server.** For ROMs on the server, its cover, screenshots, summary and the fanart, logo and
  video saved by its ScreenScraper scan come first, then IGDB's trailer on YouTube; Lumen's own sources fill in the
  rest. Videos are saved with the art, so they play offline.
- **Art from ScreenScraper, without a server.** With your own ScreenScraper account and a developer login (ScreenScraper
  gives one on its forum), ROMs get its covers, backgrounds, logos, videos and details. Settings > Connections.
- **4 GB** of room for art (Lumen: 1.5 GB).

It installs beside Lumen (`dev.odinportal.lumen.home.dev`), so both can be on the device.

## Install and update

Each build of `main` is published as a [release](../../releases). Add this repository's URL to
[Obtainium](https://github.com/ImranR98/Obtainium) to install it and get updates.

LumenDo also updates itself: once a day it looks at this repository's latest release, and Settings > Check for
updates looks at once. The Update screen downloads the APK and hands it to Android, which asks to confirm.

RomM is set up in Lumen's usual place: Settings > Game sources > RomM server.

## Building

The [Fork build](.github/workflows/fork-build.yml) workflow tests and builds every branch. It signs with the debug
keystore in the `DEBUG_KEYSTORE_B64` secret, so each build installs over the last. Locally, see
[Lumen's build notes](https://github.com/mattxslv/Lumen#building-from-source).

## License

MIT, as Lumen: see [LICENSE](LICENSE). Lumen © 2026 Matthew Silva; LumenDo's changes under the same terms.
