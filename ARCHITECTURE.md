# Architecture: The Launcher (custom Android TV launcher)

Companion to `tv-launcher-brief.md`. The brief says **what** to build and how it should look. This file says **how it's put together**, from the repo layout to automatic updates. Where this file and the brief disagree, ask Oleg.

Target device: VOX 32" Android TV, Android 14, low-end chip, little RAM. Everything is designed around that.

---

## 1. Principles

1. **Home never waits.** Every screen renders from local cache first. Network work happens in the background and updates the screen when it lands.
2. **Nothing runs unless it must.** Event-driven updates (media sessions, input state) instead of polling. Background work is batched and scheduled.
3. **Small, replaceable parts.** Each data source (Stremio addon, TMDB, Simkl, media sessions, weather, HDMI inputs) sits behind its own interface, so one breaking never takes Home down.
4. **Stay close to upstream.** Our code lives in our own modules. Upstream files are touched as little as possible, so merges stay easy.
5. **Private by default.** No analytics, no third-party trackers, tokens encrypted, HTTPS only.
6. **Nothing heavy on the laptop.** All builds and tests run in GitHub Actions. The laptop only runs git, GitHub CLI and adb.

---

## 2. Big picture

```
                 ┌──────────────────────── TV (Android 14) ────────────────────────┐
                 │                                                                  │
  Remote (D-pad) │   UI layer (Jetpack Compose for TV)                              │
  ─────────────► │   TopBar+Dock · Hero (Idle / Music / VideoPaused) · Rows         │
                 │        ▲ StateFlow<HomeUiState>                                  │
                 │   HomeViewModel  ── combines ──┐                                 │
                 │                                │                                 │
                 │   Repositories (single source of truth = local DB/cache)         │
                 │   Catalog · Metadata · Progress · NowPlaying · Weather · Inputs  │
                 │        ▲ read cache            ▲ live events                     │
                 │   Room + DataStore + Coil disk cache                             │
                 │        ▲ refreshed by WorkManager jobs                           │
                 │   Integrations: Stremio addon · TMDB · Simkl · Open-Meteo        │
                 │                 MediaSession listener · TvInputManager/CEC        │
                 │                 Watch Next provider · Icon database              │
                 │   Updater (GitHub Releases → PackageInstaller)                   │
                 └──────────────────────────────────────────────────────────────────┘
                          ▲ APK + update manifest
  GitHub: repo ── Actions (CI, release, upstream sync, Renovate) ── Releases
```

---

## 3. Repo and modules

Fork of `nielsvanvelzen/tv-launcher` (GPL-3.0, Kotlin + Compose). Upstream is a single `app/` module and already plans a top toolbar with clock and TV input switcher, which matches our top bar dock. We add modules next to it:

```
app/                      upstream app module (kept; minimal edits: wire our Home in)
core/
  designsystem/           colors (pitch black), type (Instrument Sans/Serif), glass,
                          focus styles, motion tokens, marquee, components
  common/                 dispatchers, Result types, logging, time/format helpers
  database/               Room DB, DAOs, entities
  datastore/              settings + encrypted tokens (DataStore + Android Keystore)
  network/                one OkHttp client, kotlinx.serialization, HTTP cache
feature/
  home/                   HomeScreen, HomeViewModel, hero states, rows
  dock/                   top bar dock, wordmark pill, focus behaviour, reorder mode
  apps/                   All apps screen (the dock on its line, everything else as names, long-press menu)
  nowplaying/             music + video-paused hero, Up next panel
  ambient/                optional idle ambient mode
  settings/               launcher settings (addon URL, Simkl, TMDB, toggles, about)
integration/
  stremio/                addon client: manifest + catalog JSON
  tmdb/                   backdrops, title logos, metadata, recommendations
  simkl/                  PIN auth, playback progress, next episodes
  media/                  NotificationListenerService + MediaSessionManager
  tvinput/                HDMI input list, PlayStation input, CEC/on state
  watchnext/              Android Watch Next provider reader (if allowed)
  weather/                Open-Meteo (free, no key) for Čačak
icons/                    package name → monochrome icon + wordmark vectors (+ SOURCES.md)
update/                   self-updater
baselineprofile/          baseline/startup profile generator (runs in CI on a TV emulator)
scripts/                  setup.ps1, update.ps1, debloat lists
.github/workflows/        ci.yml, release.yml, upstream-sync.yml
```

Dependency rule: `feature → core + integration interfaces`, `integration → core`. Features never talk to each other directly.

**DI:** use whatever upstream uses. If it has none, use **Koin** (light, no annotation processing, fast builds).

---

## 4. Data layer

**Single source of truth:** the UI only ever reads from local storage (Room/DataStore) or live in-memory flows. Integrations write into storage. That's what makes Home instant and offline-tolerant.

| Data | Source | Stored in | Refresh |
|---|---|---|---|
| "Top picks for you" catalog | Stremio addon (`/catalog/{type}/{id}.json`) | Room `catalog_item` | every 6 h + on app start if older than 6 h |
| Backdrops, title logos, metadata | TMDB (by TMDB/IMDb ID from the catalog) | Room `metadata` + Coil disk cache | when new items arrive; metadata kept 30 days |
| Continue watching / next episodes | 1st: Simkl API (hears from every device). 2nd: Watch Next provider (Nuvio) | Room `progress` | Simkl every 30 min while TV is on; Watch Next on change |
| Now playing (music/video) | MediaSession of Spotify / Nuvio | in memory (StateFlow) | live callbacks, no polling |
| Up next queue | `MediaController.getQueue()` (fallback: Spotify Web API, opt-in) | in memory | live |
| Weather | Open-Meteo | DataStore | every 60 min |
| PlayStation on/off | TvInputManager input state / CEC | in memory | live callbacks |
| Settings, tokens | user | DataStore (tokens encrypted with Keystore) | on change |
| Installed apps | `LauncherApps` / PackageManager | in memory | live callbacks on install/remove/update |
| Dock contents and order | user | DataStore | on change |

**Images:** Coil with a size-limited disk cache (about 150 MB) and memory cache (about 15% of the app's memory class). Always request the display size (TMDB `w780` backdrops for the hero at 720p/1080p, `w300` for cards). Precompute blurred versions of backdrops and album art once, at small size, and cache them.

**Secrets:** TMDB API key and Simkl client ID go into GitHub Actions secrets and are injected into `BuildConfig` at build time. Never commit them. (They still end up inside the APK; that's acceptable for these read-only keys.) The Simkl user token is obtained on the TV through Simkl's PIN flow and stored encrypted.

---

## 5. UI layer

- **One `HomeUiState`**, built in `HomeViewModel` by combining repository flows:
  ```
  HomeUiState(
    topBar: TimeDate + Weather,
    dock: List<DockApp>(focused, wordmark, isOn),
    hero: Hero.Idle(carousel) | Hero.Music(track, queue, palette) | Hero.VideoPaused(item, nextEpisodes, palette),
    continueWatching: List<ProgressItem>
  )
  ```
- **Hero priority:** VideoPaused (Nuvio paused) > Music (Spotify playing) > Idle carousel. Switching between them crossfades.
- **Focus:** Compose for TV focus APIs. Home opens with focus on the hero's main button. Up goes to the dock, Down goes back. Focus position is restored when returning from an app.
- **Motion:** all durations and easings live in `core/designsystem` as tokens (see the brief's "Motion and transitions"), so they can be tuned in one place.
- **Accessibility:** content descriptions on every icon button (dock, controls), respect the system animation scale and font scale.

---

## 6. Background work

WorkManager, all jobs with `NetworkType.CONNECTED`, unique names (no duplicates), exponential backoff:

| Job | Interval | Notes |
|---|---|---|
| `CatalogRefresh` | 6 h | then enqueue `MetadataEnrich` for new items |
| `MetadataEnrich` | on demand | TMDB images + logos, prefetch hero images to disk |
| `SimklSync` | 30 min | skipped if Watch Next already provides progress |
| `WeatherRefresh` | 60 min | |
| `UpdateCheck` | 24 h | see section 8 |
| `CachePrune` | 7 days | drop old metadata/images |

Jobs avoid running while video is playing (check active media session state), so they never steal CPU from playback.

---

## 7. System integration on the TV

Done once by `scripts/setup.ps1` over ADB (each step printed and confirmed):

1. Install the launcher APK.
2. Grant notification-listener access (for media sessions): `cmd notification allow_listener <pkg>/<ListenerService>`.
3. Grant any TV-provider/Watch Next permission the TV allows.
4. Make it the default Home (`cmd package set-home-activity <pkg>/<HomeActivity>`). Disable the stock launcher only after ours works. The README keeps the exact re-enable command.
5. Allow the launcher to install updates for itself (REQUEST_INSTALL_PACKAGES / "install unknown apps" for this app only).
6. Run the debloat batches from the brief.

Manifest: only the HOME activity and the listener service are exported. `networkSecurityConfig` allows HTTPS only.

---

## 8. Updates (everything automatic)

There are three kinds of updates, each automated.

### 8.1 Launcher updates on the TV (self-updater)

```
GitHub Release (tag vX.Y.Z)
  ├─ launcher-X.Y.Z.apk   (signed with our release key)
  └─ update.json          { versionCode, versionName, apkUrl, sha256, minSdk, changelog }

TV: UpdateCheck (daily) → fetch update.json → newer versionCode?
    → download APK to app cache → verify SHA-256
    → wait until TV is idle (no active playback, not in an app)
    → PackageInstaller session (self-update)
    → launcher restarts on the new version → small "Updated to X.Y.Z" toast
```

- **Silent self-updates:** since Android 12, an app holding REQUEST_INSTALL_PACKAGES can update **itself** without a confirmation prompt when it sets `setRequireUserAction(USER_ACTION_NOT_REQUIRED)`, declares `UPDATE_PACKAGES_WITHOUT_USER_ACTION` and targets a recent SDK. Claude Code must verify this on the TV. Because the first install comes from ADB (not from the launcher), the **first** self-update may still show one confirmation; handle `STATUS_PENDING_USER_ACTION` by showing the system prompt. After that it should be silent.
- **Safety:** Android only accepts the update if it's signed with the same key. We also check SHA-256 from `update.json`. A failed install leaves the current version running and retries next day.
- **Rollback:** Android doesn't allow installing an older version over a newer one. Rollback = publish a new release (higher versionCode) with the bad change reverted. Keep every release on GitHub.
- **One channel only** (stable). No beta channel.
- **Manual fallback:** `scripts/update.ps1` installs the latest release over ADB. Obtainium can also track the GitHub releases if the self-updater ever breaks.

### 8.2 Upstream updates (the forked launcher)

`.github/workflows/upstream-sync.yml`, **monthly** (1st of the month) and runnable by hand ("Run workflow" button) whenever Oleg wants:
1. Fetch `upstream/main`, try merging into a branch `sync/upstream-YYYY-MM`.
2. If it merges cleanly and CI passes, open a PR with the upstream changelog.
3. If it conflicts, open an issue listing the conflicting files.
4. Nothing reaches `main` without review. Merging the PR + tagging produces a normal release, which the TV picks up automatically when idle.

### 8.3 Dependency updates

Upstream already uses **Renovate**. Keep it, but calm: grouped **monthly** PRs for AndroidX/Compose/Kotlin, CI must pass, automerge only for patch versions of low-risk libraries.

### 8.4 Content updates

Catalogs, metadata, weather and progress refresh on their own schedules (section 6). Icons/wordmarks ship inside the APK and update with releases.

---

## 9. Build, CI and release

All in GitHub Actions; nothing builds on the laptop.

- **`ci.yml`** (every push/PR): Gradle build with configuration cache, ktlint/detekt, Android Lint, unit tests, **screenshot tests on the JVM** (Roborazzi or Paparazzi, no emulator), assemble debug APK as an artifact.
- **`release.yml`** (on tag `v*`): build release with R8/minify + resource shrinking, sign with the release keystore from secrets (base64 keystore + passwords), generate `update.json` with the SHA-256, publish a GitHub Release with APK, `update.json` and the changelog.
- **Versioning:** SemVer tags. `versionCode` derived from the tag (`MAJOR*10000 + MINOR*100 + PATCH`).
- **Signing key:** generated once, stored in GitHub secrets **and** backed up by Oleg offline. Losing it means the TV can never update again without uninstalling.
- **Baseline + startup profiles:** generated **in CI** on an Android TV emulator using Gradle Managed Devices (Linux runners with KVM), so the laptop never runs it. Run on release tags (or when startup code changes), commit the profiles, and release builds pick them up. Spot-check on the real TV with `am start -W`.

---

## 9b. Lightweight engineering rules (Google's current guidance)

Being light is the #1 requirement. These rules apply to every module.

**Toolchain**
- Latest stable **Kotlin 2.x (K2)**, **AGP**, **Compose BOM** and **Compose for TV** (`androidx.tv:tv-material`). Target the latest SDK; `minSdk` as high as upstream allows (the target TV is Android 14).
- **Compose only, no Leanback/View-based UI** in our code. If upstream still pulls in Leanback, plan to remove it.
- **Strong skipping mode** (default in current Compose compiler). Turn on **Compose compiler metrics/reports** in CI and fail the build on new unstable classes in UI state.

**Startup**
- **Baseline Profiles + Startup Profiles** (DEX layout optimization) for the launch path and the first focus moves.
- **R8 full mode** + resource shrinking. No reflection-based libraries (use **kotlinx.serialization**, not Gson/Moshi-reflect).
- Nothing heavy in `Application.onCreate()`. Lazy-init integrations with **App Startup** / lazy DI. First frame shows cached content; network starts after.

**Compose performance**
- Read fast-changing values (animations, progress, marquee offset, scroll) in **layout/draw phases**: `Modifier.graphicsLayer { }`, `drawBehind`, `offset { }` lambdas, so they don't trigger recomposition.
- `LazyRow`/`LazyColumn` with stable **keys** and **contentType**; immutable UI state (`@Immutable` data classes, `kotlinx.collections.immutable`).
- `derivedStateOf` for derived values, `remember` for expensive objects, no allocations in composition.
- Keep the tree shallow; avoid nested scroll containers and needless `Box` layers.
- Animate only transform/alpha (`animate*AsState`, `updateTransition`, `AnimatedContent` with `graphicsLayer`). Use `Modifier.basicMarquee()` for long titles.
- Blur: precompute small blurred bitmaps once per image. Use `RenderEffect` only where measured to be cheap.

**Memory**
- **Coil 3** with hardware bitmaps, exact-size requests and bounded caches. Smaller caches when `ActivityManager.isLowRamDevice()` or the memory class is low.
- Implement `onTrimMemory()`: drop image memory caches and off-screen state when the system asks.
- No `largeHeap`. No WebView. No native libraries.
- Fonts: bundle only the weights used (Instrument Sans 400/500/600/700, Instrument Serif 400), subset to Latin + Latin Extended (Serbian č ć ž š đ). No Google Play Services fonts.

**Background and battery-of-the-TV**
- **WorkManager** with constraints only; **no foreground services**, no wakelocks, no polling loops.
- Media sessions and input state through callbacks only. Unregister listeners when not needed.
- One **OkHttp** client (HTTP/2, gzip, disk HTTP cache). Respect `Cache-Control`/ETags so refreshes are cheap.

**Quality gates in CI**
- Android Lint (including Compose lint rules), detekt/ktlint, unit tests, JVM screenshot tests.
- APK size check: fail if release APK grows more than 10% without a note.
- Debug builds: **StrictMode** (disk/network on main thread) and **JankStats** logging, so problems show up in logcat on the TV.

**Measuring on the TV (light tools only)**
- `adb shell am start -W` for startup, `dumpsys meminfo` / `dumpsys gfxinfo` / `dumpsys cpuinfo`, and on-device **Perfetto** traces (`adb shell perfetto …`, pulled and opened at ui.perfetto.dev in the browser). No Android Studio needed.

## 10. Performance budget (measure on the VOX)

| Metric | Target | How to measure |
|---|---|---|
| Cold start to interactive Home | ≤ 1.5 s | `adb shell am start -W` |
| Warm return to Home | ≤ 300 ms | `am start -W` |
| Launcher memory (PSS) at rest | aim ≤ 120 MB, and clearly below the stock launcher | `dumpsys meminfo <pkg>` |
| Frame rate while navigating | no janky frames in normal use | `dumpsys gfxinfo <pkg>` |
| Background CPU when idle | ~0 | `top` / `dumpsys cpuinfo` |

If a target is missed, simplify (fewer layers, shorter animations, precomputed blur) before adding anything.

---

## 11. Failure handling

| Failure | Behaviour |
|---|---|
| No internet | Everything shows from cache; weather hides if older than 6 h |
| Addon down / catalog empty | Keep last good catalog; if never loaded, hero shows Continue watching's top item |
| TMDB fails | Fall back to the addon's own poster/background; serif title instead of logo |
| Simkl token expired | Settings shows "Reconnect Simkl"; Home keeps last progress |
| No media session / no queue | Hero falls back to Idle; Up next panel hidden |
| PS state not detectable | Dot never shows; tile still switches input |
| Update fails | Keep current version, retry tomorrow, log reason in Settings → About |
| Launcher crashes | Android falls back to the stock launcher only if it's still enabled, so keep it **disabled, not uninstalled**; the README has the recovery command |

**Diagnostics:** local and size-capped, 30 days (log, daily counts and timings, one record per film); sent only when the user turns reports on, never with titles, keys or addresses. See THE-LAUNCHER.md. Everything new is counted as part of building it.

---

## 12. Build order (milestones)

1. **Fork + CI:** fork, upstream remote, modules skeleton, CI green, release workflow with signing, first APK installs on the TV.
2. **Setup + debloat:** `setup.ps1`, permissions, default Home, debloat batches. Measure baseline.
3. **Design system:** colors, type, glass, focus, motion tokens, marquee, components (screenshot-tested).
4. **Top bar + dock:** clock/date, weather, icon database, wordmark focus pill, PS input switching and status dot.
4b. **All apps + dock customization:** All apps below Home, names under the dock's line, long-press menu, add/remove/reorder dock.
5. **Idle hero + rows:** Stremio catalog, TMDB enrichment, carousel, Continue watching (Simkl → Watch Next fallback).
6. **Now playing:** media session listener, music hero, Up next, ambient palette; then video-paused hero.
7. **Self-updater + upstream sync + Renovate.**
8. **Performance pass on the TV:** baseline/startup profiles from CI, measurements on the VOX, fixes.
9. **Polish:** ambient mode, settings screen, README, recovery docs.

Each milestone ends with a release the TV installs, so progress is visible on the real screen.
