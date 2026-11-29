# Performance log (measured on the TV)

Method: `am force-stop`, then `am start -W` (TotalTime), PSS from `dumpsys meminfo <pkg>` 8 s after launch. 3 runs each; run 1 includes first-launch overhead.

## 2026-11-29: v0.1.0 (upstream UI, R8, no baseline profile) vs stock launcher

| App | Cold start (runs 1/2/3) | PSS (runs 1/2/3) |
|---|---|---|
| The Launcher 0.1.0 | 1797 / 1015 / 1020 ms | 57 / 34 / 35 MB |
| Stock `com.google.android.tvlauncher` | 1943 / 1109 / 1051 ms | 115 / 84 / 82 MB |

APK size: 1.7 MB release (debug build was 14 MB, 5.0 s cold start, 67 MB PSS).
Budget (ARCHITECTURE §10, adjusted for this 913 MB TV): cold start ≤ 1.5 s, PSS ≤ 60–70 MB.
