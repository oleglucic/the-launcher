# Performance log (measured on the TV)

Method: `am force-stop`, then `am start -W` (TotalTime), PSS from `dumpsys meminfo <pkg>` 8 s after launch. 3 runs each; run 1 includes first-launch overhead.

## 2026-11-29: v0.1.0 (upstream UI, R8, no baseline profile) vs stock launcher

| App | Cold start (runs 1/2/3) | PSS (runs 1/2/3) |
|---|---|---|
| The Launcher 0.1.0 | 1797 / 1015 / 1020 ms | 57 / 34 / 35 MB |
| Stock `com.google.android.tvlauncher` | 1943 / 1109 / 1051 ms | 115 / 84 / 82 MB |

APK size: 1.7 MB release (debug build was 14 MB, 5.0 s cold start, 67 MB PSS).
Budget (ARCHITECTURE §10, adjusted for this 913 MB TV): cold start ≤ 1.5 s, PSS ≤ 60–70 MB.

## 2026-11-29: design catalog, signed test build 0.1.1 (R8, no baseline profile)

Catalog screen = full music-playing layout with marquee, ticking progress bar and carousel dots animating.

| Scenario | Frames | Janky (missed deadline) | GPU p50 / p90 | Note |
|---|---|---|---|---|
| D-pad navigation, 18 moves | 1070 (~60 fps) | 1 (0.09 %) | 17 / 18 ms | |
| Idle 10 s (marquee + progress + dots) | 587 (~59 fps) | 4 (0.68 %) | 16 / 18 ms | |

PSS 49 MB. Debug build for comparison: 11 % janky, 89 MB.
**Risk:** GPU time is ~16–18 ms per frame, right at the 16.7 ms budget. The full-screen radial "ambient" gradient is the likely main cost; for the real ambient (milestone 6) use a small precomputed bitmap, scaled up, and measure again.

## 2026-11-29: Home with top bar + dock, test build 0.1.2

| Metric | Result |
|---|---|
| Cold start (`am start -W`) | 1078 ms |
| PSS after dock navigation | 43 MB (34 MB right after start) |
| Dock navigation, 16 moves | 209 frames, 7 janky (3.4 %), p50 12 ms, p90 17 ms |
| GPU p50 / p90 | 2 / 9 ms (vs 16–18 ms in the catalog: confirms the full-screen gradient was the GPU cost) |

The janky frames are likely first-run JIT (no baseline profile yet, milestone 8).

## 2026-11-29: All apps + dock customisation, test build 0.2.9

| Metric | Result |
|---|---|
| Home → All apps slide (350 ms) | ~15 frames, 1–3 janky, p99 48–77 ms (first version: one 400 ms frame) |
| All apps → Home | ~15 frames, 2 janky, p99 53 ms |
| PSS with All apps built (13 banners as hardware bitmaps) | 48 MB |

Fixes that got here: All apps grid pre-built 1.5 s after Home settles (hidden), slide value read only in layer lambdas (no recomposition per frame).
**Open:** the slide runs ~43 fps, not 60. Revisit in the performance pass (milestone 8): baseline profile for this path, and check GPU cost of two full-screen layers.
