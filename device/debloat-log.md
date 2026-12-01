# Debloat log

Every change made to the TV. `scripts/restore.ps1` reads this table and undoes all `disable-user` and `uninstall-user` rows.

Methods: `disable-user` = `pm disable-user --user 0` (undo: `pm enable`) · `uninstall-user` = `pm uninstall -k --user 0` (undo: `cmd package install-existing`) · `uninstall` = full uninstall of a user-installed app (not restorable by script).

| Date | Batch | Package | Method | Reason |
|---|---|---|---|---|
| 2026-11-29 | – | com.nuviodebug.com | uninstall | Duplicate Nuvio debug build (1.2.0-beta.1), Oleg asked to delete |
| 2026-11-29 | 1 | com.vestel.smartlogger | uninstall-user | Vestel usage logger (Firebase; tracks channels/apps/USB), persistent, 48 MB |
| 2026-11-29 | 1 | com.vestel.vestelreporter | uninstall-user | Vestel reporter, runs after every boot, 6 MB |
| 2026-11-29 | 1 | com.vestel.smartcenter | uninstall-user | Vestel phone companion/remote app, persistent, 10 MB |
| 2026-11-29 | 1 | fusion.android.tv.demo | uninstall-user | Retail store demo mode, 10 MB |
| 2026-11-29 | 1 | com.google.android.tvrecommendations | uninstall-user | Stock launcher recommendation rows, 18 MB |
| 2026-11-29 | 1 | com.google.android.feedback | uninstall-user | Google feedback/bug reports |
| 2026-11-29 | 1 | com.android.tv.feedbackconsent | uninstall-user | Feedback consent prompt |
| 2026-11-29 | 1 | com.cltv.fast | uninstall-user | Preinstalled FAST free ad-supported channels app |
| 2026-11-29 | 2 | com.google.android.katniss | uninstall-user | Google Assistant / voice search, always running, 31 MB (mic button no longer works) |
| 2026-11-29 | 2 | com.google.android.tts | uninstall-user | Google speech engine + voice typing, 22 MB |
| 2026-11-29 | 2 | com.vestel.tv.speedup | uninstall-user | Vestel "System Speed Up" cleaner app, clutter |
| 2026-11-29 | 2 | com.vestel.tv.eib | uninstall-user | Vestel eIB (e-manual), clutter |
| 2026-11-29 | home | com.google.android.tvlauncher | uninstall-user | Stock launcher removed after The Launcher became Home (Oleg's choice: uninstall, not disable). Undo: see THE-LAUNCHER.md → Recovery |
| 2026-12-01 | screensaver | com.google.android.backdrop | uninstall-user | Google's screensaver replaced by The Launcher's (set as active and default screensaver) |

Note (batch 1): first disabled, then switched to `uninstall-user` the same day after Oleg confirmed everything worked. Reason: on this Vestel ROM, disabled *persistent* apps (smartlogger, smartcenter) were still started at boot, and `com.cltv.fast` re-enabled itself on boot.

Settings changed: 2026-11-29 `animator_duration_scale` 0.6 → 1.0 (Android default) so animations run at their designed speed. Undo: `adb shell settings put global animator_duration_scale 0.6`.

Settings changed: 2026-12-01 enabled The Launcher's key remapper (accessibility service, key filter only) so the remote's YouTube button (key 247) opens TizenTube. Undo: `adb shell settings delete secure enabled_accessibility_services` and `adb shell settings put secure accessibility_enabled 0`.

Settings changed: 2026-12-01 screensaver set to The Launcher (`screensaver_components` and `screensaver_default_component` = app.thelauncher.tv/app.thelauncher.screensaver.LauncherDream). Undo: `cmd package install-existing com.google.android.backdrop`, then set both back to `com.google.android.backdrop/.Backdrop`. Also: coarse location granted to The Launcher for weather (`pm revoke ... ACCESS_COARSE_LOCATION` to undo).
