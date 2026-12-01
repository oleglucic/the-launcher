# Debloat log: family TV (Tesla 2K Android TV)

Tesla 2K Android TV (Expressluck/CVTE board, MediaTek m5621), Android 11 (SDK 30, user build), 32-bit,
~900 MB RAM, 4.5 GB data. Family TV; Move runs on a set-top box on HDMI 1. adb over Wi-Fi; its DHCP
address changes on reboot (was .31, now .21).

`scripts/restore.ps1 -Device <ip>:5555 -Log device\tesla-debloat-log.md` undoes the table rows.

| Date | Batch | Package | Method | Reason |
|---|---|---|---|---|
| 2026-12-01 | 1 | fusion.android.tv.demo | disable-user | Retail store demo mode |
| 2026-12-01 | 1 | com.google.android.feedback | disable-user | Google feedback/bug reports |
| 2026-12-01 | 1 | com.cvte.tv.cvte_help | disable-user | TV maker help manual |
| 2026-12-01 | 1 | com.google.android.tvrecommendations | disable-user | Stock launcher recommendation rows |
| 2026-12-01 | 1 | com.google.android.syncadapters.calendar | disable-user | Calendar sync, unused on a TV |
| 2026-12-01 | home | com.google.android.tvlauncher | disable-user | Stock launcher disabled so The Launcher is Home (kept installed; undo: `pm enable`) |

Found already disabled (before us): Amazon Prime Video, TalkBack, Play Games, Google TV (videos),
stock YouTube, YouTube Music, Netflix.

Settings changed:
- 2026-12-01 `sleep_timeout` 1800000 (30 min) → -1 (never), because the TV went to standby during
  Spotify (music isn't "activity"). Android's own ~4 h "are you still there?" limit
  (`attentive_timeout` 14100000) still applies. Undo: `adb shell settings put secure sleep_timeout 1800000`.
- 2026-12-01 restarted after 29 days up (system process flagged hung); `pm trim-caches` freed ~500 MB
  (app caches only, no logins lost).
- 2026-12-01 The Launcher installed and made Home (`cmd role add-role-holder android.app.role.HOME app.thelauncher.tv`,
  `cmd package set-home-activity …`), set as screensaver, notification listener + coarse location granted,
  REQUEST_INSTALL_PACKAGES allowed for self-updates. Undo Home: `pm enable com.google.android.tvlauncher`,
  then `cmd package set-home-activity com.google.android.tvlauncher/.MainActivity`.
- 2026-12-01 Launcher config on this TV: `dock_position=below` (large wordmark tiles below the hero),
  `move_input=com.mediatek.tvinput/.hdmi.HDMIInputService/HW4` (HDMI 1 shown as MOVE, added to the dock).
  Android 11 here doesn't share other apps' Continue watching with non-system launchers, so that row
  stays hidden until Simkl is connected.
