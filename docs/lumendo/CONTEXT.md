# LumenDo: contesto di progetto

Documento di partenza per chi (persona o Claude) lavora su LumenDo. Aggiornato al 29/12/2026.

## Cos'è

- **LumenDo** è il launcher di Domenico (Dome) per handheld Android: controller-first, in Kotlin e Jetpack Compose. È
  nato dal codice di [Lumen](https://github.com/mattxslv/Lumen) 2.1.1 di Matthew Silva.
- **Direzione dal 29/12/2026**: LumenDo va per la sua strada. Si continua dal codice attuale, senza riscriverlo, e non si
  seguono più gli aggiornamenti di Lumen. Prima la pulizia del codice, poi la configurazione degli emulatori e la sync dei
  salvataggi su Google Drive (in alternativa a RomM) come parti separate. Codice e impostazioni devono restare ordinati e
  semplici.
- Licenza MIT: il copyright originale resta in `LICENSE` e non si toglie.
- Repository: **github.com/domebevi/LumenDo**, pubblico (GitHub non permette fork privati di repo pubblici; scelta
  confermata: nessun segreto nel codice, Actions gratuite).
- Branch di default: **main**.
- Sviluppato soprattutto in vibe coding con Claude (lo dice anche il README).

## Setup di Dome

- Dispositivo: **AYN Odin 2 Portal**.
- Emulatori: **Dolphin** (percorsi di default), **ARMSX2** (memory card PS2 in una cartella custom), **Eden** (Switch).
- **RomM 5.4.1** self-hosted su SERVER-DOM, in LAN, via HTTP. Scan ScreenScraper con media `video` attivo
  (consigliato passare a `video_normalized`, più leggero; da attivare anche `fanart` e `logo` se mancano).
- Prima di LumenDo usava Argosy per la sync dei salvataggi (solo per i giochi lanciati da Argosy).

## Come si lavora (flusso)

1. Claude non può compilare nel suo ambiente (Gradle e i repository Maven di Google non sono raggiungibili).
2. Si lavora su un branch, si fa push: il workflow **Fork build** (`.github/workflows/fork-build.yml`) esegue tutti i
   test di `:core`, `:app` e `:privileged`, compila l'APK e lo carica come artifact `lumendo-debug-apk`.
3. GitHub mostra al massimo 10 annotazioni per passo: con più test rossi l'elenco intero è nel log del job.
   Attenzione: il check run risulta "success" anche quando i test falliscono; contano le annotazioni di tipo
   `failure`. I test falliti diventano annotazioni sul run. Claude legge esito, annotazioni e log da solo:
   `gh api repos/domebevi/LumenDo/commits/<sha>/check-runs`, `.../check-runs/<id>/annotations`,
   `.../actions/jobs/<id>/logs`.
4. Quando va bene, si fa fast-forward di **main**: la build di main viene pubblicata come release `build-N`.
5. Dome installa e aggiorna con **Obtainium** (URL del repo). Le build sono firmate tutte con la stessa chiave, quindi si
   aggiornano senza disinstallare.

Firma: secret `DEBUG_KEYSTORE_B64` (debug keystore standard, password `android`, alias `androiddebugkey`). Backup della
chiave: `/mnt/HDDs/games/dev/lumendo-debug.keystore` su SERVER-DOM (condivisione `\\server-dom\HDDS\games\dev`). Se si
perde, serve una disinstallazione.

App id: `dev.odinportal.lumen.home.dev` (si installa accanto a Lumen ufficiale), versione `x.y.z-dev.N` con N = numero del
run.

Un push sullo stesso branch annulla il run in corso.

Test instabili, da ignorare se sono gli unici rossi:
`SteamMetadataRepositoryTest.withInstalledGamesOnlyAGameThatIsNotInstalledGetsNothingUntilTheSwitchIsOff`,
`PcHostManagerTest.forgettingThePcTakesItsGamesOut`, `PcHostManagerTest.aPcThatIsOffIsWokenAndWaitedFor`.

Regole del codice: quelle di `AGENTS.md` (controller first, stesso stile, testi brevi, mai rischiare i dati,
migrazioni Room con test, nessun segreto nell'APK, aggiornare `PRIVACY.md`, un test per ogni modifica, modifiche piccole).
Nel codice nuovo, i commenti indicano "LumenDo" dove il comportamento differisce da Lumen.

## Già fatto

| Funzione | Dove |
|---|---|
| ARMSX2 e ARMSX2 Nightly per PS2 (`com.armsx2.Main`, URI del disco nell'extra `path`) | `core/.../library/Emulation.kt`, test `Armsx2Test` |
| **Solo Shelf**: Library, Art Book (12/12) e Spotlight (29/12) eliminati. Le chiavi salvate `spotlight_trailer_delay` e `spotlight_background_shade` tengono il vecchio nome per non perdere la scelta fatta; `BACKGROUND_SHADE` e `TRAILER_DELAY` sono in `LibrarySettingsKeys` | `HomeScreen.kt`, `LibraryMode.kt`, `ShelfAndNotificationSettings.kt` |
| Shelf minimal: art in un riquadro 16:9 in alto a destra (66% della larghezza, maschera trailer di Selene), sfumatura nera spessa in basso; niente statistiche né trailer in home | `screens/ShelfStage.kt` (`shelfFrame`, `SHELF_FRAME_WIDTH_SHARE`), `LibraryMode.kt` (`shelfShadeBottom`), test `ShelfFrameTest` |
| A sulla copertina apre i Dettagli; lì parte il trailer (stesso riquadro, dopo il Trailer delay) con la musica del gioco | `DetailsScreen.kt`, `rememberShelfTrailer`, test `ShelfDetailsTrailerTest` |
| Art, descrizione e trailer delle ROM da RomM, prima di Steam, IGDB e SteamGridDB | `core/.../metadata/ServerArt.kt`, `SteamMetadataRepository.kt` (`withServerArt`, `fetch`, `buildArt`), `core/.../romm/RomMLibrary.kt`, test `RomMArtTest` |
| Video ScreenScraper scaricato con le art (massimo 80 MB), poi il trailer YouTube di IGDB; la ricerca YouTube resta l'ultimo ripiego | come sopra |
| Abbinamento ROM locale e RomM per nome senza tag ed estensione (solo se è unico da entrambe le parti) | `RomMMatch` in `romm/RomM.kt`, test `RomMMatchTest` |
| Art riscaricate quando cambia `updated_at` della ROM su RomM | `changedOnServer`, `ServerVersions` |
| Tetto delle art portato a 4 GB | `ArtMath.STORAGE_CAP_BYTES` |
| **Menù in gioco su Indietro** (27/12): in un emulatore Indietro (o Start + Select insieme, in ogni gioco tranne gli stream, dal 29/12) apre la pagina Game del pannello rapido (Resume, Go to LumenDo, Emulator menu, Close game con seconda A). Si apre al rilascio di Indietro, a tasto già risposto: Android aspetta il servizio 500 ms e poi passa il tasto al gioco, e a Eden (`enableOnBackInvokedCallback`) basta il rilascio per aprire il suo menù. Le altre schermate dell'emulatore tengono il loro Indietro. Close game è l'Arresto forzato di Android | `launch/GameKeys.kt`, `QuickPanel.kt` (`GameMenu`), `EmulatorScreens.kt`, test `LumenDoGameMenuTest` |
| **Controllers as players** (27/12, posti 2-4 il 29/12): spento di default, si accende dal menù in gioco o dal pannello rapido (serve PServer). Con un gioco aperto ogni controller esterno viene preso in esclusiva (EVIOCGRAB) e diventa un giocatore, nell'ordine scelto (30/12, come su Steam: A prende il controller, Su/Giù lo spostano, A lo lascia) nel menù in gioco o in Settings > Controllers > Controllers' order, e ricordato per nome (due uguali: "(2)"). Ogni controller ha il suo "Swap A and B": in Settings vale in ogni gioco, nel menù in gioco solo in quell'emulatore. "Built-in controls as Player 1" fa partire gli esterni da Player 2. Dopo uno spostamento i tasti tenuti contano solo se ripremuti. Player 1 è il nodo dei controlli integrati, condiviso o da soli; Player 2-4 sono controller uinput "LumenDo Player N", con gli ID AYN perché il firmware ripresenta quelli con altri ID, e restano fino alla fine del gioco. I controlli integrati non si possono escludere: passa tutto dal loro nodo. Il firmware AYN ripresenta ogni controller esterno come gemello `2020:0111` con lo stesso nome e toglie il nodo originale; i controlli integrati sono `2020:0112` in modalità Xbox. Provato il 29/12: posto 1 funziona; col Switch Pro il gemello manda i tasti per nome (quello in basso = B) e la levetta destra su Z/RZ, corretto in `seat_build`. I grilletti del Pro sono solo tasti (ZL/ZR): tirano anche l'asse. Posti 2-4 da provare. Niente vibrazione sui controller esterni, che restano elencati (fermi) da Android | `privileged/src/main/cpp/seat.c`, `seat_map.c`, `ControllerSeatCommand.kt`, `launch/ControllerSeat.kt`, `ControllerOrder.kt`, `ControllerOrderScreen.kt`, `QuickPanel.kt`, test `seat_map_test.c`, `LumenDoControllerSeatTest`, `ControllerSeatCommandTest` |
| **Eden riparte da zero** (29/12, da provare): Eden tiene nel processo la sessione del gioco precedente e il gioco dopo si chiudeva subito. Prima di avviare un gioco Eden (`Emulation.needsFreshProcess`) LumenDo termina via PServer il processo rimasto, solo se Eden non ha più schermate aperte; se un altro gioco è aperto chiede di chiuderlo | `privileged/AppLeftover.kt`, `RunningGames.play`, test `AppLeftoverTest`, `LumenDoFreshEmulatorTest` |
| **Cache shader di Eden** (30/12; causa confermata da Domenico, correzione da provare): Eden riscrive sul posto la cache shader del gioco mentre gioca; chiuso a metà, la lascia rotta e quel gioco crasha a ogni avvio. Close game chiude Eden via PServer solo quando non ha file della cache aperti (SIGSTOP, controllo di `/proc/<pid>/fd`, force-stop), e così anche `endLeftover`. Se Eden crasha caricando la cache, LumenDo cancella solo `cache/shader/<title ID>` di quel gioco (title ID da `cache/launched.json`) e lo dice nell'avviso; mai i salvataggi | `privileged/ShaderCache.kt`, `core/emulators/EdenShaderCache.kt`, `OverlayGameCloser`, `RunningGames.reportEnded`, test `ShaderCacheTest`, `EdenShaderCacheTest`, `LumenDoFreshEmulatorTest` |
| **Giochi Switch chiusi subito** (30/12; non era la causa dei crash di Zelda e Mario Kart, vedi sopra): Eden si chiude all'istante con un file che non contiene un gioco (`GameHelper.getGame`), e aggiornamenti e DLC nella cartella Switch comparivano come giochi con lo stesso titolo. Ora non sono più in libreria: decide il title ID nel nome; senza, il nome o la cartella, solo se c'è anche il gioco. L'avviso di un gioco chiuso subito dice perché (crash, memoria, file che non è un gioco), da `dumpsys activity exit-info` via PServer | `core/library/SwitchExtras.kt`, `privileged/AppExit.kt`, `GameExit.closedEarlyHint`, test `SwitchExtrasTest`, `AppExitLookupTest`, `LaunchClosedEarlyTest` |
| **Peanuts Native** (31/12, avvio verificato sul sorgente 0.2.3, da provare): i `.nup` e i `.nutshell` della cartella Switch partono con Peanuts, gli NSP con Eden. Il `.nup` lo crea Peanuts dall'NSP, che resta al suo posto. A un `.nsp` assegnato a Peanuts si aggiunge il title ID letto dal nome (`title_id`): parte il gioco già creato, perché Peanuts non apre un NSP cifrato dal percorso; senza title ID nel nome Peanuts dà errore. Contratto: `peanuts-docs/development/android/FRONTENDS.md` e `peanuts-docs/players/LAUNCHERS.md` nel suo repository | `core/library/Emulation.kt`, `SwitchExtras.kt`, test `NativeSwitchTest`, `SwitchExtrasTest` |
| **Login RetroAchievements negli emulatori** (29/12, da provare): Connections > RetroAchievements > Sign in emulators chiede la password una volta, la scambia con il token (`dorequest.php?r=login2`, come rcheevos), tiene solo il token (cifrato) e lo scrive via PServer in RetroArch, PPSSPP, DolphinCS e ARMSX2. Solo a emulatore chiuso (`endLeftover`), con copia `.lumendo.bak` accanto a ogni file e rilettura: se non torna, ripristina. Un emulatore aperto o mai avviato riceve il login prima del suo prossimo gioco. Se gli achievement erano spenti li accende con hardcore spento (hardcore blocca i save state); se erano già accesi non tocca hardcore. Eden non supporta RetroAchievements | `core/.../retro/EmulatorProfiles.kt` (percorsi e formati), `EmulatorLogins.kt`, `privileged/EmulatorFileCopy.kt`, `EmulatorSignInScreen.kt`, test `EmulatorProfilesTest`, `EmulatorLoginsTest`, `EmulatorFileCopyTest`, `LumenDoEmulatorLoginTest` |
| **Impostazioni degli emulatori** (30/12, da provare sul dispositivo): riga "Emulator settings" nella pagina della piattaforma, solo se l'emulatore scelto ha qualcosa da impostare; Sx/Dx cambia, "Custom" è un valore del giocatore. Risoluzione (Original, 720p, 1080p), formato (Original, Widescreen, Fill) e cartella dei salvataggi letti e scritti nei file di DolphinCS, ARMSX2, PPSSPP, Eden e RetroArch (solo Mupen64Plus-Next, SwanStation, Flycast). Nessuna copia in LumenDo: vale quello che c'è nell'emulatore, e un valore senza nome (5x) resta del giocatore. Scrittura solo a emulatore chiuso, con copia `.lumendo.bak` e rilettura (`EmulatorFileEditor`, usato anche dal login RetroAchievements). DolphinCS: la risoluzione vale per GC e Wii, il formato solo per GC (`GameSettings/G.ini`). ARMSX2: vale `config.global` nelle preferenze dell'app, non `PCSX2-Android.ini`. Eden legge un valore solo con `\default=false` accanto | `core/.../emulators/`, `EmulatorSettingsScreen.kt`, test `EmulatorSettingsTest`, `LumenDoEmulatorSettingsTest` |
| **ROMS, SYSTEMS e BIOS** (30/12, struttura fissa voluta da Domenico; da provare): in Settings > Games > Folders si scelgono solo queste tre cartelle, il resto si ricava. ROMS ha una cartella per console, trovata per nome; SYSTEMS una per emulatore, con salvataggi e configurazione come li tiene l'emulatore. Niente più cartella madre, cartelle per piattaforma o interruttore dei nomi: le vecchie chiavi delle preferenze sono ignorate. Una cartella sparita si legge "Not found". I salvataggi di una piattaforma stanno dove dice il suo emulatore, e sincronizzano solo se è dentro SYSTEMS o ROMS. Emulators' folders: A imposta l'emulatore sulle cartelle nuove quando i file ci sono già, o quando in quelle sue non c'è niente da lasciare indietro (RetroArch: salvataggi, stati, config e BIOS; DolphinCS anche appena installato, portandosi dietro `Dolphin.ini`; PPSSPP e ARMSX2 solo se il percorso è scritto in chiaro e la loro configurazione è già in SYSTEMS), altrimenti lo apre. Una cartella scelta col selettore di Android può cambiarla solo l'emulatore. Crea le cartelle che mancano, non sposta né cancella file. Dolphin sta in `SYSTEMS/dolphin/dolphin-emu`. Eden escluso per ora | `core/.../emulators/SystemsFolder.kt`, `EmulatorSettings.folders`, `EmulatorFoldersScreen.kt`, `LumenDoFolders.kt`, test `SystemsFolderTest`, `EmulatorSettingsTest`, `LumenDoFoldersTest` |
| **Emulatori già pronti** (1/1/2027, da provare): prima di ogni gioco, a emulatore chiuso, `EmulatorEssentials` mette Vulkan (DolphinCS, RetroArch, PPSSPP, ARMSX2; il software di ARMSX2 resta), i tasti di GameCube e Wii in DolphinCS (`DolphinPads`: controlli integrati e "LumenDo Player N", per posizione) e le VMU per gioco di Flycast. Nessuna opzione mostrata. I tasti di un giocatore già legati a un controller collegato restano, cambia solo il numero | `EmulatorEssentials.kt`, `DolphinPads.kt`, `ControllerOrder.kt`, `RunningGames.kt` |
| **Overlay per nome** (1/1/2027, da provare): un overlay con il nome corto della console (`gba.cfg`, `snes.cfg`) nella cartella overlays di RetroArch viene usato per i giochi di quella cartella, e l'immagine del gioco va nella sua finestra, misurata dal PNG. Scritto una volta in `config/<core>/<cartella>.cfg`; un overlay scelto a mano per core, cartella o gioco resta. Serve che il core sia già partito una volta | `RetroArchOverlays.kt` |
| **Core di RetroArch** (1/1/2027, da provare): Settings > Games > Emulators > RetroArch cores scarica i core che servono ai giochi in libreria e che mancano (buildbot.libretro.com, zip con CRC), li copia in `/data/user/0/<pkg>/cores` con PServer e controlla la dimensione. RetroArch va aperto una volta prima | `RetroArchCores.kt`, `RetroArchCoreList.kt` |
| **Salvataggi di RetroArch per piattaforma** (1/1/2027; dal 2/1 sempre e senza opzione, chiesto dall'utente): aprendo Settings > Games > Emulators, o prima di un gioco, LumenDo copia salvataggi e stati in `saves/<cartella dei giochi>/`, poi imposta l'ordine per contenuto. Non cancella né sovrascrive nulla: uno più nuovo rimasto per core viene solo segnalato. Serve che salvataggi e stati siano già in SYSTEMS (ci pensa la guida) | `RetroArchSaves.kt` |
| **BIOS per sistema** (1/1/2027, da provare): una cartella per sistema in BIOS (`ps2`, `psx`, `switch`, `dc`, `segacd`, `pcengine`, `fbneo`, `nds`, `gba`, `nes`), create da LumenDo quando si sceglie BIOS. Emulators > BIOS files dice cosa c'è e cosa manca per i giochi in libreria; non scarica mai niente. A ogni avvio RetroArch riceve la cartella del sistema (`system_directory`, solo se era già in BIOS); Flycast e FBNeo cercano da soli `dc` e `fbneo` in BIOS. A Eden vengono copiati `prod.keys` e il firmware (.nca o .zip) se non li ha già. ARMSX2 chiede il BIOS nella sua prima configurazione. Nomi presi da libretro-core-info | `EmulatorBios.kt`, `EdenFirmware.kt`, `BiosFilesScreen.kt`, test `EmulatorBiosTest` |
| **Aggiornamenti degli emulatori** (1/1/2027, da provare): una volta al giorno LumenDo guarda le release dei consigliati installati e avvisa; installa solo se l'utente preme la riga "Update". Segue l'interruttore degli avvisi di aggiornamento | `EmulatorInstalls.lookForUpdates`, `EmulatorCatalog.isOlder` |
| **Artemis impostato per la console** (1/1/2027, da provare): schermo virtuale (Apollo e derivati come Vibepollo; gli altri host lo ignorano), Video frame pacing Balanced e, sui soli Snapdragon che Artemis indica, Ultra Low Latency. Artemis scrive tutti i suoi valori predefiniti al primo avvio, quindi LumenDo cambia solo ciò che è ancora al predefinito, una volta per installazione: quello che l'utente rimette resta. Avviene con Artemis già aperto una volta e chiuso, aprendo Emulators o avviando un gioco del PC | `ArtemisSettings.kt`, test `ArtemisSettingsTest` |
| **Peanuts Native predefinito per Switch** (2/1/2027, da provare): prima scelta della piattaforma per `.nup` e `.nutshell`; gli NSP, che potrebbe non aver creato, e gli altri formati vanno a Eden (`EmulatorLaunch.lastFor`), salvo scelta del giocatore. Su Automatic "Emulator settings" mostra quelle di Eden. `SYSTEMS/peanuts` ha `saves` e `builds`: Peanuts rifiuta una cartella Saves che contiene Builds, quindi chi aveva scelto `SYSTEMS/peanuts` viene guidato su `saves` (intanto la sync continua). `builds` è solo per i file di lavoro di Peanuts (deciso da Domenico): i `.nup` stanno in `ROMS/switch`, e LumenDo non cerca giochi in `builds`. Per un `.nup` già pronto Peanuts mette in `builds/<title ID>/` solo i suoi file; creandone uno da un NSP ci mette anche il `.nup`, da spostare in `ROMS/switch`. Peanuts ha anche comandi ufficiali per root (`peanuts-docs/development/CONTROL.md`: risoluzione, docked, limite fps, driver, chiusura pulita), non ancora usati; nessun comando per mappare i tasti | `Emulation.emulatorsFor`, `SystemsFolder.peanutsPlan`, test `NativeSwitchTest`, `SystemsFolderTest` |
| **Consigliati e alternativi** (1/1/2027): i consigliati (RetroArch, DolphinCS, ARMSX2, PPSSPP, Peanuts Native, Eden) vengono per primi in ogni piattaforma e LumenDo li cura; gli altri (DuckStation, melonDS, Banana Native...) restano selezionabili per piattaforma e per gioco e vengono solo avviati. Le righe lo dicono | `Emulation.isRecommended`, `emulatorCare` |
| **Installare gli emulatori** (1/1/2027, da provare): Settings > Games > Emulators. DolphinCS, ARMSX2, hakuX, Artemis (GitHub) e DroidDeck (GitLab) scaricati dalle release ufficiali; RetroArch (buildbot), PPSSPP ed Eden dai loro siti. La prima riga guida tutto, anche dalla prima configurazione (scheda Emulators): installa in fila quelli che mancano (annullarne uno lo salta), crea e imposta le cartelle in SYSTEMS, dice quale aprire una volta, a quale dare l'accesso ai file (senza, Dolphin salva in silenzio nella sua cartella; RetroArch 1.22.2 è fatto per Android 9 e chiede solo il permesso di archiviazione, letto dal suo APK: l'interruttore "tutti i file" lì non si può premere, quindi si apre la pagina dell'app; PPSSPP, fatto per Android 17, riceve la cartella solo dentro l'app e non ha niente da attivare). Un passo che aspetta l'utente si può saltare e poi mette i core. Premuta una volta, le parti che non chiedono niente vanno da sole. Senza PServer lo dice e installa soltanto. hakuX resta fuori dalla fila finché LumenDo non avvia giochi Xbox | `EmulatorSetup.kt`, `FilesPermission.kt`, `EmulatorStart.kt`, `EmulatorCatalog.kt`, `EmulatorInstalls.kt`, `EmulatorsScreen.kt` |
| **Niente scheda Emulators nella home** (2/1/2027, chiesto dall'utente): ripeteva le ROM che stanno già nella scheda della loro console e in All. La pagina Settings > Games > Emulators resta | `visibleSourceTabs`, test `SourceTabsTest` |
| **Platforms**: Settings > Games > Platforms, una pagina per piattaforma con cartella dei giochi e dei salvataggi (solo lette), emulatore, sync, logo | `PlatformScreen.kt`, `shell/ShellFolders.kt`, `shell/ShellPlatforms.kt` |
| **Impostazioni** (29/12): sei categorie sempre a sinistra (Look, Games, Controllers, Connections, Sound, System); ciò che si imposta una volta sta in pagine "Categoria › Pagina". Sx/Dx cambiano il valore, LB/RB la categoria, X mostra la home, Y cerca | `SettingsLayout.kt` (dove sta ogni voce), `SettingsRows.kt` e `SettingsMedia.kt` (le voci), `SettingsScreen.kt` (tasti), `SettingsKeys.kt`, `SettingsDefaults.kt` (reset) |
| **Colori e sfondi** (29/12): Accent (fisso o dal gioco), Base (Black, Dark, Tinted) e Background (Game art, Colour, Picture) al posto dei 23 temi. Ogni profilo ha il suo `Look`; chi aveva un tema riceve l'accento più vicino (`Look.fromTheme`). Lo sfondo si vede solo nella home, le altre schermate mostrano la base | `core/.../settings/Look.kt`, `theme/LookColors.kt`, `theme/SeleneWallpapers.kt`, `ui/SettingsTiles.kt`, `shell/LookJson.kt` |
| **Steam dentro Roms** (29/12): la cartella `steam` di Roms è quella di DroidDeck, senza una cartella PC a parte; una cartella scelta prima altrove resta valida | `AndroidLibraryRepository.kt` (`linkSteamFolder`), `PlatformScreen.kt` |
| **Salvataggi con RomM** (20/12, non ancora provati sul dispositivo): invio a fine sessione, presa prima dell'avvio se sul server sono più nuovi, backup locale prima di sovrascrivere; se sono cambiati entrambi resta quello del dispositivo. Con la cartella sparita o vuota non parte niente e i salvataggi del server tornano prima del gioco; se ne manca una parte, la copia del server va prima in `save_backups`. I file di un gioco sono quelli cambiati nella cartella dei salvataggi mentre girava. Spenta di default, si accende per piattaforma | `core/.../saves` (`SaveSync`, `SaveSyncSessions`) |
| **Salvataggi su Google Drive** (30/12; confermato sulla console con un gioco GBA l'1/1/2027, gli altri emulatori da provare): in alternativa a RomM, scelti in Connections > Sync saves with (Off, RomM, Google Drive: solo i posti collegati). `SaveServer` vale per tutti e due, e `save-sync.json` ricorda a che punto è ogni gioco con ciascuno. Drive API v3 con permesso `drive.file`, uno zip per gioco nella cartella visibile `LumenDo Saves` (`LumenDo` fino all'1/1/2027), dentro una sottocartella per piattaforma (`gba`, `ps2`); file e cartelle si trovano da una proprietà privata, quindi si possono rinominare e spostare. `DriveSaves.arrange` sistema una volta sola le cartelle di prima, dopo una sync. Il contenuto degli zip è lo stesso di RomM. Un avviso breve, anche sopra il gioco (`SavesNews`, `GameScreenService.say`), dice se i salvataggi sono arrivati, partiti o no. Accesso con `AuthorizationClient` di Play Services: Google riconosce l'app da app id e SHA-1 della chiave, nessun client ID o secret nel codice. Il progetto Google è in modalità Personal: può accedere solo l'account che l'ha creato, senza verifica né scadenza a 7 giorni. Se cambia la chiave di firma va registrato il nuovo SHA-1. Dal 1/1/2027 Send saves manda anche i salvataggi nati prima della sync, se il gioco è certo (`SaveMatch`): nome della ROM (RetroArch, melonDS) o codice letto dal disco (`DiscId`: GC e Wii da iso, rvz, wbfs, ciso; PSP e PS2 da iso e cso, non da chd). Gli altri chiedono di giocare e salvare una volta; l'avviso dice perché non è partito nulla | `core/.../drive/`, `core/.../saves/SaveSync.kt`, `app/.../drive/`, test `DriveSavesTest`, `SaveSyncTest`, `LumenDoDriveTest` |
| **Sync per tutte le piattaforme** (2/1/2027, da provare): dopo il primo accesso a Google Drive o RomM LumenDo chiede se accenderla per tutte ("Sync all" sceglie anche il posto appena collegato). Se l'altro posto è già in uso la domanda lo dice, e "Not now" non cambia niente. Vale anche per le piattaforme aggiunte dopo; una spenta nella sua pagina resta spenta. Si cambia in Connections > Sync every platform. Senza cartella dei salvataggi o senza posto collegato la sync tace | `askToSyncAll` in `ShellPlatforms.kt`, `DataStoreUiSettingsRepository.setSaveSyncAll`, test `LumenDoSyncAllTest` |
| **Salvataggi di Peanuts Native** (1/1/2027, da provare): la sync della piattaforma Switch vale solo per i `.nup` e i `.nutshell`. La cartella si sceglie in Peanuts (Settings > Library > Add folder > Saves, `SYSTEMS/peanuts/saves` dal 2/1/2027); LumenDo la legge da `save_dir` in `shared_prefs/peanuts.xml` via PServer. Parte tutto il salvataggio del gioco (title ID letto dal `.nup`), mai i file di lavoro di Peanuts, e un salvataggio lasciato a metà (`.pend1`, `.pend2`, `.restore-set`) non si tocca. Oltre 64 MB un salvataggio non parte, e l'avviso lo dice | `saves/PeanutsSaves.kt`, `DiscId.kt`, `SystemsFolder.kt`, test `SaveSyncTest`, `SaveMatchTest`, `SystemsFolderTest` |
| **Backup a voci** (1/1/2027, da provare): Settings > System > Backups. Sei voci da spuntare quando si salva e quando si ripristina (`BackupPart`): impostazioni, info e immagini dei giochi, video, ore di gioco, preferiti e nascosti, collezioni e piattaforme. Ciò che è spento resta com'è. Con le immagini il file è uno zip (`backup.json`, `games.json`, `art/`, `chosen/`, `logos/`, letto dal suo elenco con `BackupArchive`, in qualsiasi ordine e anche ricompresso; il file scelto viene prima copiato nella cache), senza è il JSON di prima; i vecchi backup si aprono ancora. L'id di una ROM contiene scheda e percorso, quindi `GameLinks` ritrova il gioco per posto nella cartella della console, poi nome del file, poi nome senza tag. Un gioco non ancora presente aspetta in `files/restored` e riceve tutto al primo rescan che lo trova. Auto backup resta il JSON senza immagini | `core/backup/`, `SavedGameInfo.kt`, `shell/BackupParts.kt`, `ShellBackup.kt`, `BackupScreens.kt`, test `GameBackupTest`, `GameLinksTest`, `LumenDoBackupTest` |
| Copertina sincronizzata nei due sensi con RomM; metadata riscaricati con R3 tenuto | `core/.../metadata/CoverSync.kt` |
| Aggiornamenti dall'app, dalle release di questo repository | `update/` |
| CI, firma stabile, release, README | `.github/workflows/fork-build.yml`, `README.md` |

## Cose verificate (da non riscoprire)

- **RomM 5.4.1** (`GET /api/roms/{id}`): `path_cover_large` e `merged_screenshots` sono percorsi interi
  (`/assets/romm/resources/...`); `path_video` e `ss_metadata.fanart_path` / `logo_path` sono relativi alla cartella
  resources. La lista `/api/roms` restituisce `fs_name`, `fs_name_no_tags`, gli hash e `updated_at`. I file in
  `/assets/romm/resources/` sono serviti da nginx senza autenticazione.
- **Rete in Lumen**: il traffico in chiaro è bloccato. `RomMClient` usa socket propri per l'HTTP in LAN; il client delle
  metadata accetta solo HTTPS verso host ammessi. Per questo i file di RomM passano dal client RomM (URL con prefisso
  `lumen-server:`).
- Le credenziali RomM si inseriscono in Impostazioni > Connections > RomM; sono salvate cifrate sul dispositivo.
- I trailer di Lumen arrivano da Steam (se il gioco è su Steam) o da una ricerca YouTube.
- Wave Launcher non è open source; Lumen originale non sincronizza i salvataggi.
- Emulatori, dai sorgenti (1/1/2027): DolphinCS `[Core] GFXBackend = Vulkan`, `Device = Android/<numero>/<nome>` in
  `GCPadNew.ini` e `WiimoteNew.ini`; RetroArch `video_driver = "vulkan"` (i core solo OpenGL passano da soli a GL) e
  `sort_savefiles_by_content_enable`; Flycast `reicast_per_content_vmus = "All VMUs"`; PPSSPP `GraphicsBackend = 3 (VULKAN)`;
  ARMSX2 `renderer` nel JSON `config.global`.

## Com'è diviso il codice

`ShellController` è il punto a cui parlano le schermate; il lavoro sta in file per argomento, tutti in `shell/`:

- `RunningGames`: avvio, gioco in corso, giochi sospesi, chiusura. `LoadingScreenService`: il servizio di accessibilità. Dopo un crash Android lo lascia "acceso" ma non lo riavvia (niente menù in gioco, 31/12): LumenDo se ne accorge all'avvio e al ritorno in primo piano e lo spegne e riaccende via PServer (`OwnAccessibilityRebind`).
- `ShellNotices` (avvisi), `ShellCards` (schede di download e fine sessione), `ParentalLock` (PIN), `GameNativeScan`.
- Funzioni di estensione di `ShellController`: `ShellFolders`, `ShellPlatforms`, `ShellLibrary`, `ShellArtwork`,
  `ShellAccounts`, `ShellBackup`, `ShellMediaDownloads`, `ShellSupport` (segnalazioni e aggiornamenti).
- `ShellDependencies` elenca ciò che l'app passa al controller; nei test ci sono i finti (`Fakes.kt`).

In `core/.../metadata`: `SteamMetadataRepository` tiene la coda e il database, `GameSources` interroga i servizi,
`ArtBuilder` prepara le immagini, `MetadataFetch` scarica.

Resti noti: `tools/qa`, `docs/qa` e la descrizione in `fastlane` parlano ancora di Spotlight e di Lumen. Store e News
sono stati tolti il 30/12 (scelta di Dome).

## Da fare

1. Provare sul dispositivo le nuove impostazioni, i colori e gli sfondi.
2. Le voci pensate ma non ancora mostrate, perché non funzionano: impostazioni dell'emulatore nella pagina della
   piattaforma, "Sync saves with" (RomM o Google Drive) e "Last sync" in Connections.
3. Emulatori: scaricare pochi overlay essenziali dalle pagine degli autori (quelli di
   Domenico vengono da mugwomp93/muOS_Customization e Jeltr0n/Retro-Overlays, senza licenza: non vanno nel repo); Vulkan in Eden (chiave
   da verificare); avvio dei giochi Xbox con hakuX.
4. Sync dei salvataggi su Google Drive, in alternativa a RomM. Quella con RomM va provata sul dispositivo.
   - PS2: le memory card a file `.ps2` non si possono dividere per gioco, servono quelle **a cartella**.
   - Eden: escluso per scelta di Domenico (1/1/2027). Se si riprende: cartella a scelta (`save_directory`), file in
     `user/save/0000000000000000/<utente>/<title ID>`, con un utente casuale a ogni installazione, da tradurre su un'altra console.

## Preferenze di Dome

- Si comunica in italiano; istruzioni pragmatiche, test incrementali, codice completo quando chiede qualcosa di intero.
- Stabilità, semplicità, privacy, buona gestione degli errori; niente complessità superflua; proteggere ciò che funziona.
- Mai chiedergli credenziali, token o chiavi in chat: i segreti li inserisce lui direttamente dove servono.
- Verificare ID, percorsi e API nel codice o nella documentazione, invece di darli per scontati.
