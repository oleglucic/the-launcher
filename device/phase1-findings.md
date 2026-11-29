# Phase 1 findings (2026-11-29, read-only, nothing changed)

Connected via network ADB: `192.168.0.32:5555`.

## Device
| | |
|---|---|
| Reports as | **Telefunken** "Android TV", manufacturer **Vestel**, board `BARTU` / device `menlo` (VOX is a Vestel-built brand; same platform) |
| OS | Android 14 (SDK 34), security patch 2026-09-01, build UKNV.260914.002 |
| Type | **Android TV** (classic `com.google.android.tvlauncher`), *not* Google TV |
| Chip | MediaTek **MT5867 (T56)**, 4× Cortex-A55, **32-bit userspace (armeabi-v7a)** |
| RAM | **~913 MB usable** (935,348 kB), `ro.config.low_ram=true` |
| Storage | /data 4.0 GB, **853 MB free (79% used)** |
| Display | **1280×720 @ 60 Hz**, density 213 (≈ 960×540 dp), HDR10/HLG |
| Features | HDMI-CEC, live_tv, leanback_only |
| Current Home | `com.google.android.tvlauncher/.MainActivity` |

## Memory at baseline
- Used 1,141 MB vs 913 MB physical → the TV is **living in swap**: ZRAM holds 476 MB compressed. Only 25 MB truly free. This is the main reason everything feels slow.
- Top users (PSS): system_server 121 MB · **stock launcher 115 MB** · Play Services 69 MB · Spotify 48 MB · **com.vestel.smartlogger 48 MB** · Play Store 28+26 MB · SystemUI 28 MB · TV center 25 MB · Chromecast (mediashell) 24 MB · Assistant (katniss) 23 MB · tvrecommendations 18 MB · retail demo (fusion.android.tv.demo) 10 MB · vestel smartcenter 10 MB · vestelreporter 6 MB.

## Apps
- User-installed: Nuvio (`com.nuvio.tv`), **Nuvio debug build** (`com.nuviodebug.com`, 1.2.0-beta.1), Spotify, `com.mtssi.supernovabih` (mts app, presumably Move), TizenTube Cobalt (`io.gh.reisxd.tizentube.cobalt`), Downloader, `de.eye_interactive.atvl…` (a shortcut-maker stub).
- Already disabled: stock YouTube, YouTube Music, Netflix, Prime Video, Play Games, TalkBack, all Freeview UK apps.

Backups: `packages-before.txt`, `packages-system.txt`, `packages-user.txt`, `packages-disabled-before.txt`, `meminfo-before.txt`, `getprop.txt`.
