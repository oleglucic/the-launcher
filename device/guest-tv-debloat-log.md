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

Installed: The Launcher 0.8.6 (not Home yet), TizenTube Cobalt 2.0.3 (cobalt-arm.apk from
github.com/reisxd/TizenTubeCobalt), Nuvio 1.2.0-beta.8 (armeabi-v7a APK from github.com/NuvioMedia/NuvioTV).

Settings changed:
- 2026-12-17 `sleep_timeout` 1200000 (20 min) → -1 (Android's ~4 h "still there?" limit stays). Undo:
  `adb shell settings put secure sleep_timeout 1200000`.
- 2026-12-17 The Launcher's language set to Serbian (Latin) per app (`cmd locale set-app-locales`),
  dock below the hero, PlayStation tile removed (no console here).
