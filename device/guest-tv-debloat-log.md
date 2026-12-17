# Debloat log: rented-house guest TV (Tesla Smart TV, Google TV)

Tesla Smart TV (Expressluck board, "sepolia", platform merak), Android 14 Google TV (SDK 34, user build),
32-bit, 1.8 GB RAM, 55 GB data, 4K panel with a 1080p UI. For guests at the rented house: Serbian,
large dock, no personal accounts (no Simkl/Spotify/Nuvio addon of Oleg's).
adb: Wireless debugging (paired 2026-12-17); its port changes after each restart (mDNS shows it).

`scripts/restore.ps1 -Device <ip>:<port> -Log device\guest-tv-debloat-log.md` undoes the table rows.

| Date | Batch | Package | Method | Reason |
|---|---|---|---|---|
| 2026-12-17 | apps | com.google.android.youtube.tv | uninstall-user | Replaced by TizenTube (ad-free); Oleg's choice |
| 2026-12-17 | home | com.google.android.apps.tv.launcherx | disable-user | Google TV Home; The Launcher is Home (Oleg's choice) |
| 2026-12-17 | home | com.google.android.tungsten.setupwraith | disable-user | Its RecoveryActivity takes Home once launcherx is off; component can't be disabled alone. **Enable before a factory reset.** |
| 2026-12-17 | 1 | tv.anoki.acr.anokiacroptin | disable-user | ACR: on-screen content recognition for ads |
| 2026-12-17 | 1 | com.mediatek.tv.retaildemo | disable-user | Store demo mode |
| 2026-12-17 | 1 | com.audiocn.karaoke.global.micmanager | disable-user | Karaoke mic manager (ran in background) |
| 2026-12-17 | 1 | com.google.android.play.games | disable-user | Play Games |
| 2026-12-17 | 1 | com.google.android.feedback | disable-user | Feedback sender |
| 2026-12-17 | 1 | com.android.tv.feedbackconsent | disable-user | Feedback consent |
| 2026-12-17 | 1 | com.google.android.apps.tv.dreamx | disable-user | Google screensaver (ours is default) |
| 2026-12-17 | 1 | com.android.dreams.basic | disable-user | Basic screensaver |
| 2026-12-17 | 1 | com.android.printspooler | disable-user | Printing |
| 2026-12-17 | 1 | com.mediatek.tv.launcher.partner | disable-user | Partner rows for Google TV Home (off) |
| 2026-12-17 | 1 | org.obs.mhegservice | disable-user | UK MHEG interactive TV |
| 2026-12-17 | 1 | tv.mopa.ginga | disable-user | Brazil Ginga interactive TV |

Installed: The Launcher 0.8.6 (not Home yet), TizenTube Cobalt 2.0.3 (cobalt-arm.apk from
github.com/reisxd/TizenTubeCobalt), Nuvio 1.2.0-beta.8 (armeabi-v7a APK from github.com/NuvioMedia/NuvioTV).

Installs 2026-12-17 (evening): The Launcher 0.8.7-test4, Nuvio and TizenTube re-installed with
`adb install -r -i app.thelauncher.tv` so the launcher is their installer of record (silent self-
updates; later silent updates of Nuvio/TizenTube). Data kept.

Settings changed:
- 2026-12-17 Screensaver: `screensaver_components` / `screensaver_default_component` →
  app.thelauncher.tv/app.thelauncher.screensaver.LauncherDream (was null). Starts after 10 min.
- 2026-12-17 `pm grant app.thelauncher.tv android.permission.WRITE_SECURE_SETTINGS` (key remap
  switches itself on). Undo: `pm revoke …`.
- 2026-12-17 TV system language set to Serbian by Oleg; launcher follows it (per-app locale cleared).
- 2026-12-17 `sleep_timeout` 1200000 (20 min) → -1 (Android's ~4 h "still there?" limit stays). Undo:
  `adb shell settings put secure sleep_timeout 1200000`.
- 2026-12-17 The Launcher's language set to Serbian (Latin) per app (`cmd locale set-app-locales`),
  dock below the hero, PlayStation tile removed (no console here).
