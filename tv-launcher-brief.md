# Project brief: **The Launcher**: custom Android TV launcher + TV performance cleanup

> Read this together with **ARCHITECTURE.md** (repo layout, data flow, background jobs, CI/CD and automatic updates). Follow its milestone order.

You are helping me (Oleg) turn my Android TV into a fast, minimal, beautiful setup. You have CLI access on my Windows laptop; use it to do the work yourself (install tools, run ADB, build, install). Work in phases, and stop for my OK at every checkpoint marked ✋.

## Naming
- The app is called **The Launcher** (exactly that, as the app label and in About).
- Repo name: `the-launcher`. Application ID: `app.thelauncher.tv` (propose another if it clashes with the fork's setup). Keep the upstream license and credit the original project in the README and About screen.

## My setup
- **TV:** VOX, 32", Android 14. Exact model, chipset, RAM, resolution, and whether it's "Google TV" or "Android TV" are still unknown. Find them via ADB in Phase 1 (`getprop`, `dumpsys meminfo`, `wm size`, etc.) and report back.
- **Laptop:** Windows, 8 GB RAM, and it's already tight. **Run nothing heavy on it:** no Android Studio, no emulator, no local Gradle builds. All builds run in **GitHub Actions**. The laptop only runs lightweight tools: git, GitHub CLI and adb. Testing happens **on the real TV** over ADB (install the APK built in CI, take screenshots with `adb exec-out screencap -p`, read `logcat`).
- **Apps I actually use:** Nuvio (Stremio-style streaming, with AIOStreams + TorBox), Spotify, Move (Telekom Srbija TV app), and **TizenTube Cobalt** as my YouTube. Plus a **PlayStation on a fixed HDMI port**.
- **Watch history sync:** Nuvio is connected to **Simkl** (not Trakt).
- I care about privacy and FOSS. Minimal Google.
- **Goal #1 is performance.** Everything feels slow right now. Looks are goal #2, but they matter a lot.

## Phase 1: connect and inspect (no changes)
1. Install only what's needed via CLI (winget or similar): Android platform-tools (adb), git, GitHub CLI. Nothing else.
2. Connect to the TV over WiFi ADB. I'll enable Developer options, USB debugging and network debugging and accept the pairing prompt.
3. Report: device model, chipset, RAM, free storage, resolution/density, Android version, which launcher is running, whether it's Google TV or Android TV.
4. Export the full installed package list to a file in the repo (`device/packages-before.txt`) as a backup.
5. Measure the baseline: `dumpsys meminfo` summary, top RAM users, and anything running in the background that I don't need.

✋ Show me the findings before changing anything.

## Phase 2: debloat and tune (reversible only). Follow Appendix A
- Propose a removal list in batches with a one-line reason for each package. Use `pm uninstall -k --user 0` or `pm disable-user`, which are reversible. **Never** remove anything from /system, and never root.
- **Must keep:** Nuvio, Spotify, Move, TizenTube Cobalt; Google Play Services; Android System WebView; Play Store (for Move/Spotify updates); DRM/media components (Widevine etc.); Settings; keyboard; the TV's input/Live TV/HDMI app (needed to switch to the PlayStation port); HDMI-CEC services; anything setup or system-critical.
- **Likely remove/disable:** manufacturer bloat, stock YouTube (only after the TizenTube redirect works), Google TV recommendations, Assistant/voice, Chromecast built-in (ask me first), Play Movies/Games, Photos screensaver, feedback/diagnostics.
- **Tweaks:** animation scales to 0.5x (or off), background process limit (test 3 vs. standard), clear caches, check free storage, disable auto-updates except my 3 apps.
- Re-measure memory after each batch and report the difference.

✋ Approve each batch before it runs.

## Phase 3: the launcher ("The Launcher")
**Base:** fork `nielsvanvelzen/tv-launcher` (Kotlin + Jetpack Compose, GPL-3.0) into my GitHub account. Add the original as `upstream`. Keep our code in separate modules/files where possible so upstream merges stay easy. Check the repo's current state first. If it turns out unsuitable, tell me why and propose an alternative before switching.

### Look
- **Pure black (#000000) base.** Blacks must be truly black.
- **Frosted glass** panels and cards.
- Elegant and calm, made for a TV viewed from the couch. D-pad-first, with clear focus states.

### Layout (top to bottom)
1. **Top bar:** clock and date on the left; weather (for Čačak, city name not shown) on the right, **mirroring the clock**: the condition word ("Cloudy", "Clear", "Snow"…) in the date's style, then the temperature (no weather icon) in the clock's size and weight, baseline-aligned. No pill backgrounds. Lightweight and cached. No separate PlayStation indicator: when the console is on (if detectable via HDMI-CEC / the TV input state), show a small green status dot on the PlayStation icon in the dock.
2. **Hero carousel:** items from my Nuvio catalog **"Top picks for you"**. Figure out which Stremio addon provides that catalog (I'll help find the addon/manifest URL in Nuvio). Fetch it using the Stremio addon protocol (`/catalog/{type}/{id}.json`), show backdrops fading into black, with title and short info on glass. Selecting an item opens it in Nuvio via deep link. Inspect Nuvio's source code for supported intents/deep links.
3. **Apps (in the top bar dock, see design rules):** Nuvio, Spotify, YouTube, Live TV (Move), PlayStation, Settings. Nothing else.
   - **Themed logos from a built-in icon database, not the apps' own colorful icons.** Every logo is a single-color vector glyph, drawn in the theme's color (white on glass by default, optionally tinted by the ambient) so nothing stands out. Build it as a small in-app map of package name → vector drawable:
     - Use **Simple Icons** (simpleicons.org, CC0 SVG brand glyphs) where it has the logo, e.g. Spotify, YouTube, PlayStation. Convert to Android VectorDrawables at build time and keep the license note in the repo.
     - **Nuvio:** Nuvio is open source, so extract its real logo from Nuvio's GitHub repo (SVG or vector drawable in its resources/assets). Convert it to a single-color glyph in the same style, and note in the repo where it came from and under which license.
     - **Move is my live TV app:** show its tile as **"Live TV"** with a clean monochrome live-TV glyph. The tile opens Move. Optional: check whether Move registers as a TV input with channels; if it does and the launcher can read them on this TV, we could add a small "channels" row later.
     - Any other logo Simple Icons doesn't have: make a clean monochrome glyph in the same style, and tell me which ones you made.
     - **Fallback** for any other app: the app's own monochrome themed-icon layer (`AdaptiveIconDrawable.getMonochrome()`, Android 13+) tinted to the theme, then a generic glyph. Never show a full-color icon.
     - Keep the database easy to extend: one entry per app, e.g. `icons/` plus a mapping file.
   - **YouTube = TizenTube Cobalt:** the YouTube tile is labelled "YouTube" but launches TizenTube Cobalt (find its package name on the TV). Also make the remote's YouTube button and YouTube links open TizenTube where possible: check what the button sends on this TV; if a launcher can't catch it, use a remap app such as Button Mapper. Only disable the stock YouTube app once TizenTube handles all of this. Ask me first.
4. **Continue watching / Next up:** first try Android's Watch Next provider (does Nuvio publish to it, and can a third-party launcher read it on this TV, maybe with a permission granted over ADB?). Fallback: read in-progress and next-up items from the **Simkl API** (check their docs for playback/progress endpoints and TV-friendly PIN auth). Also check how Nuvio itself exposes this.
5. **Now Playing (only while music or media plays):** use MediaSession via a NotificationListenerService (grant over ADB) to show album art, title, artist, progress, and play/pause/skip. While Spotify plays, the screen's **ambient adapts**: extract the album art palette and slowly shift the background glow and glass tint toward it, keeping blacks black. Screen only, no room lights.

### All apps screen + customizable dock
- **Opening it:** from the last row on Home (Continue watching), press **Down** once more and the whole Home slides up out of view while the All apps screen slides up from the bottom (one continuous vertical motion, ~350 ms, transform only). **Up** from the first row of apps (or Back) slides Home back down, focus returns to where it was.
- **Layout:** pitch black; only the title **"All apps"** at the top left (serif, like the other titles), no clock, date or weather. A quiet hint on the right: "Hold OK on an app for more options".
- **Grid:** 5 columns of **the apps' own Android TV banners** (16:9, from `PackageManager.getApplicationBanner()`), app name underneath. Apps without a banner get a neutral dark tile with the app's monochrome icon from our icon database (or its themed icon), name underneath. HDMI inputs (e.g. "PlayStation (HDMI 2)") appear as tiles too. Sorted: dock apps first in dock order, then the rest alphabetically. Apps that are in the dock show a small "In dock" badge.
- **Focus:** banner scales ~8% with a soft white glow, never an outline; name brightens.
- **Long press OK (or the remote's menu/options key)** on an app opens a small menu next to it: **Add to dock / Remove from dock**, **Move in dock** (only for dock apps), **App info**, **Uninstall** (system confirmation). Uninstall is hidden for system apps.
- **Customizing the dock:**
  - Add/remove from the All apps menu as above. Dock limit: 8 apps (enough to stay calm in the top bar); adding a 9th asks which one to replace.
  - **Reorder:** long press an app in the dock → "Move" mode: Left/Right moves it, OK confirms, Back cancels. The pill shows small left/right arrows while moving.
  - The dock order and contents are saved in DataStore and survive updates.
  - Newly installed apps appear in All apps automatically (listen for package added/removed broadcasts / `LauncherApps` callbacks). Removed apps disappear from the dock too.
- The icon database still themes the **dock** icons; the All apps grid deliberately uses the colorful official banners so apps are easy to recognize there.

### Artwork and metadata from TMDB
- Catalog items carry TMDB/IMDb IDs. Use the **TMDB API** (free key; I'll create it, so ask me) to fetch, for hero and cards: **textless backdrops**, the film's **title logo artwork** (shown in the hero instead of plain text when available; fall back to the serif title), and clean metadata.
- Cache images and metadata on disk with long expiry. TMDB is never on the path to opening Home.
- Add TMDB's required attribution line on an About screen.
- **Spotify:** stay with MediaSession for now-playing (instant, offline, no login). The Spotify Web API is an optional later add-on (e.g. an "Up next" queue). Don't add it without asking.

### Design rules from the review (keep these)
- Glass only where there's imagery behind it to frost (hero area, now-playing panel). On plain black, tiles are subtle solid surfaces.
- The album ambient glows **from behind the album art** and fades to pure #000 before mid-screen. Corners and the right half stay black.
- Text on artwork always gets a strong enough dark scrim to stay readable from the couch.
- **App dock lives in the top bar (final choice):** six small monochrome icons (about 60×60 hit area, ~30 dp glyph, no tile backgrounds, ~75% opacity at rest), centered horizontally between the clock (left) and the weather (right). There is no dock row in the page body; the hero gets that space.
  - **Navigation:** press Up from the hero (or anywhere in the top area) to enter the dock; Left/Right moves between apps; Down returns to the hero. Opening Home focuses the hero's main button, not the dock.
  - **Focus:** the focused icon morphs into a white pill (about 60 dp tall) showing **only the app's wordmark** in black. The icon fades out as the wordmark fades in (fallback when there's no wordmark: the name in the launcher's font). Scales ~6%, with only a neutral soft shadow, **no brand-color glow**. Neighbouring icons slide aside smoothly; the dock stays centered while it grows.
  - While the dock has focus, the hero's main button shows its unfocused style (glass), so there is only ever one white focused element on screen.
  - The PlayStation icon keeps its small green "on" dot.
  - Same dock on every screen (idle, music, video).
- **Dock focus (superseded details: no glow, wordmark only, see the top bar dock rule above).** On focus the icon **expands into the app's official wordmark** (monochrome, black on the white pill) instead of icon + typed name. Wordmarks: Simple Icons mostly has symbols only, so source official wordmark SVGs (the brand's press/brand page, or Wikimedia Commons), convert them to single-color vector drawables, and record each source. If an app has no usable wordmark, fall back to its logo + name in the launcher's font. Keep controls and text in the Now Playing middle column left-aligned to one edge. Never bundle proprietary brand fonts.
- **Now Playing layout (three columns):** album art left; in the middle, directly on the ambient (no box), "Playing on Spotify", a large serif track title, artist and album, a progress bar and previous/pause/next; on the right an **"Up next"** panel with the next 3 tracks and an "Open Spotify" button. Up next source: first check whether Spotify shares its queue through the media session (`MediaController.getQueue()`); if it doesn't, the Spotify Web API is the optional fallback (ask me first). If there's no queue data, hide the panel and let the middle column take the space.
- **Video paused (Nuvio's media session):** when a movie or episode is paused and you press Home, the hero shows a 16:9 backdrop (TMDB) on the left, "Paused in Nuvio", the title, episode and progress with time left, and **Resume** (focused) plus **Start over**. The ambient comes from the backdrop's colors. The right panel shows **Next episodes** (series, from TMDB/Simkl) or **More like this** (films, from TMDB recommendations). Hide the current title from the Continue watching row while it's in the hero.
- **Continue watching cards:** show a progress bar only for started items. "Next up" items (not started) show no bar.
- **Up next / Next episodes panel** matches the size of the art on its left (440×440 next to album art; 440×338 next to a 16:9 backdrop) and uses the same corner radius. Each track or episode in it is a focusable button (jump to that track / play that episode) with the standard focus style. In the video version there's no separate "Open in Nuvio" button.
- **Hero label:** no "Top picks for you" heading above the title. The catalog name sits as small, quiet text just left of the carousel dots at the right edge, on the same line as the hero buttons.
- Content stays inside the TV safe area. No separate "Top picks" row: that catalog lives in the hero carousel only.

### Motion and transitions (everything animates, cheaply)
Use Compose animation APIs. Only animate transform (scale/translate) and opacity, plus color where noted. Target smooth 60 fps on this TV, and measure it (`dumpsys gfxinfo`). Respect Android's "Remove animations" / animator duration scale setting.

- **Long titles glide (marquee):** if a song, episode or movie title is wider than its space, wait about 2 s, scroll it left slowly (around 30–40 dp/s), pause about 2 s at the end, then fade back to the start and repeat. Soft fade masks on both edges. Use `Modifier.basicMarquee()` with these settings. Short titles never move. Stop marqueeing while the screen is idle or in ambient mode, after a few loops, or when the item scrolls off screen.
- **Focus (D-pad):** focused items scale up about 8% with a soft glow, ~150 ms ease-out; unfocus ~120 ms. The glow fades in, never pops; no outlines.
- **Dock:** the focused icon morphs into the white wordmark pill (width grows while the icon crossfades into the wordmark, ~220 ms, gentle spring, no bounce). Neighbouring icons slide smoothly to make room. No glow.
- **Hero carousel:** auto-advances every ~8 s while Home is idle (paused while you're navigating). Backdrops crossfade (~600 ms). Title logo and text fade and slide up slightly, staggered ~60 ms. The dots animate their width.
- **Now Playing appears / disappears:** the panel fades in and slides up slightly (~300 ms); the hero content crossfades between "Top picks", "music playing" and "video paused" states.
- **Track change:** album art crossfades (~300 ms), title and artist crossfade, the **ambient color eases to the new album's palette over ~1 s**. The progress bar moves smoothly between position updates, never in jumps.
- **Rows:** vertical scrolling between rows and horizontal scrolling within a row are smooth (bring the focused item into view with an eased scroll, not a jump).
- **Returning to Home** from an app: content fades in (~200 ms). Nothing waits on the network; images fade in when they arrive (~200 ms) over a dark placeholder.
- **Optional ambient mode:** after a while idle with music playing, cross-dissolve (~1.5 s) to a full-screen centered view: big album art, title, artist, clock. Any remote key brings Home back.
- No animation may block input or cause dropped frames. If the TV can't keep it smooth, shorten or simplify the animation instead of keeping a janky one.

### PlayStation tile
Open the PS HDMI input directly (TvInputManager / passthrough input URI). Check that HDMI-CEC wake/auto-switch works. Make sure the debloat didn't remove what this needs.

### Move
A plain tile, unless Move publishes channels or Watch Next entries we can use.

### Performance rules (non-negotiable)
- Nothing polls; everything is event-driven or scheduled (catalog and weather refresh every few hours, cached on disk). Opening Home must never wait on the network.
- Images are decoded at display size and cached. No full-resolution backdrops in memory.
- **Blur is precomputed** (once per image or track, downscaled) instead of a live per-frame blur, unless measurements on this TV show live RenderEffect blur is cheap enough. Measure, don't assume.
- Animations only use transforms and opacity. Add Baseline Profiles for fast startup.
- Measure RAM (PSS) and startup time vs. the stock launcher and report the numbers.

### Setup on the TV
- Grant the needed permissions over ADB (notification listener, package visibility, any TV provider permissions).
- Make it the default Home so the remote's Home button opens it. Disable the stock launcher only after ours works, and keep the exact re-enable command in the README.

✋ Show me a design preview (screenshots taken from the TV over ADB) before polishing.

## Phase 4: repo and updates
- GitHub Actions builds a signed release APK on every tag.
- A README with install, update and rollback steps, the debloat list, and how to sync from upstream.
- A one-command script (`scripts/update.ps1`) that installs the latest APK on the TV over ADB.

## Ground rules
- Ask before anything irreversible, before anything that touches my accounts (GitHub, Simkl, Spotify), and before each debloat batch.
- If something I asked for isn't technically possible on this TV, say so plainly and suggest the closest alternative.
- Keep explanations short. I'm a student learning this, so tell me *why* for the key decisions.


---

## Appendix A: TV debloat and tuning guide (ADB)

Use this in Phases 1 and 2. **Rules:** everything reversible, nothing from /system, no root. Never run a removal batch without showing it to me first. Package names below are *typical* for Android TV / Google TV on VOX-type TVs (often MediaTek or Amlogic chips). **Verify every name on the TV** with `pm list packages` before touching it, and look up anything unknown before deciding.

### A1. Connect
1. On the TV: Settings → Device Preferences → About → click **Build** 7 times → back to Device Preferences → **Developer options**: enable **USB debugging**, and **Wireless debugging** or **Network debugging** (whichever the TV has).
2. Install tools on the laptop (light): `winget install Google.PlatformTools` (adb).
3. Find the TV's IP: Settings → Network → your WiFi.
4. Connect:
   - Wireless debugging (Android 11+): on the TV choose "Pair device with pairing code", then `adb pair <ip>:<pair-port>` (enter the code) and `adb connect <ip>:<port>`.
   - Network debugging: `adb connect <ip>:5555`.
   - Accept the "Allow debugging?" prompt on the TV (tick "Always allow").
5. Check: `adb devices` shows the TV as `device`.

### A2. Inspect and back up (no changes)
```
adb shell getprop ro.product.model
adb shell getprop ro.build.version.release
adb shell getprop ro.board.platform          # chipset family
adb shell cat /proc/meminfo | head -3        # total RAM
adb shell wm size; adb shell wm density
adb shell df -h /data                        # free storage
adb shell pm list packages -f > device/packages-before.txt
adb shell pm list packages -s > device/packages-system.txt
adb shell pm list packages -3 > device/packages-user.txt
adb shell pm list packages -d > device/packages-disabled-before.txt
adb shell dumpsys meminfo > device/meminfo-before.txt
adb shell cmd package resolve-activity --brief -c android.intent.category.HOME -a android.intent.action.MAIN   # current launcher
```
Report model, chip, RAM, storage, resolution, Android TV vs Google TV, and the top RAM users from `meminfo`.

### A3. Never touch (keep list)
The system itself and anything these apps need:
- `android`, `com.android.systemui`, `com.android.settings` / `com.android.tv.settings`, `com.android.providers.*` (especially `com.android.providers.tv`, needed for Watch Next and channels), `com.android.shell`, `com.android.packageinstaller` / `com.google.android.packageinstaller`, `com.android.permissioncontroller` / `com.google.android.permissioncontroller`, `com.android.externalstorage`, `com.android.inputdevices`, keyboard (e.g. `com.google.android.leanback.ime`).
- **Google Play Services** `com.google.android.gms`, **Google Services Framework** `com.google.android.gsf`, **Play Store** `com.android.vending`, **WebView** `com.google.android.webview` / `com.android.webview`.
- **DRM / media:** anything with `drm`, `mediadrm`, `widevine`, `media.codec`, `mediaprovider`.
- **TV inputs and HDMI:** the TV's input/Live TV app (e.g. `com.android.tv`, `com.google.android.tv` or vendor ones like `com.mediatek.*`, `com.droidlogic.*`, `com.vox.*`), HDMI-CEC services, picture/sound settings apps. **Needed for the PlayStation tile.**
- **Remote:** remote pairing/Bluetooth services (e.g. `com.google.android.tv.remote.service`, vendor remote services), `com.android.bluetooth`.
- Setup/OOBE packages (e.g. `com.google.android.tungsten.setupwraith`, vendor setup), the stock launcher (**disable it later, never uninstall it**).
- My apps: Nuvio, Spotify, Move, TizenTube Cobalt, and whatever they depend on.
- If unsure about a vendor package (`com.mediatek.*`, `com.droidlogic.*`, `com.vox.*`, `com.tcl.*` etc.): **keep it** and ask me.

### A4. Likely removable (propose in batches, with a one-line reason each)
- Google TV recommendation/ads pieces: e.g. `com.google.android.tvrecommendations`, `com.google.android.leanbacklauncher.recommendations`, `com.google.android.apps.tv.launcherx` *recommendations parts only after our launcher works*.
- Assistant/voice: `com.google.android.katniss` (voice search/Assistant). Note: the remote's mic button stops working.
- Chromecast built-in: `com.google.android.apps.mediashell` (**ask me first**).
- Stock YouTube: `com.google.android.youtube.tv` (**only after the TizenTube redirect works**).
- Play Movies / Google TV app content: `com.google.android.videos`; Play Games: `com.google.android.play.games`.
- Ambient/screensaver with Google Photos: `com.google.android.backdrop`.
- Feedback/diagnostics: `com.google.android.feedback`, vendor "user experience"/telemetry apps.
- Vendor bloat: preinstalled shopping/video/game apps, vendor app stores, demo modes.

### A5. Removal commands (reversible)
```
# remove for the current user (data cleared, APK stays in /system, reversible)
adb shell pm uninstall -k --user 0 <package>
# or just disable (gentler; use for anything you're less sure about)
adb shell pm disable-user --user 0 <package>
```
After each batch: reboot, check that the remote, HDMI/PlayStation switching, Nuvio, Spotify, Move and TizenTube all still work, then `adb shell dumpsys meminfo` and report the RAM difference. Log every change to `device/debloat-log.md` (package, method, date, reason).

### A6. Restore commands
```
adb shell cmd package install-existing <package>   # undo pm uninstall --user 0
adb shell pm enable <package>                      # undo disable-user
```
Keep a `scripts/restore.ps1` that re-enables everything in `debloat-log.md` in one go.

### A7. Tuning
```
adb shell settings put global window_animation_scale 0.5
adb shell settings put global transition_animation_scale 0.5
adb shell settings put global animator_duration_scale 0.5
adb shell pm trim-caches 999G                      # clear app caches
```
- **Background process limit:** set in Developer options → "Background process limit" (try "At most 3 processes"). Measure app switching before keeping it.
- **Auto-updates:** in Play Store settings, turn off auto-update; update Nuvio/Spotify/Move/TizenTube manually or via Obtainium.
- **Picture:** turn off motion smoothing; enable "match frame rate" if the TV offers it (tell me where it is).
- Check free storage stays above ~1–2 GB.

### A8. Make The Launcher the Home app
```
adb install -r the-launcher.apk
adb shell cmd notification allow_listener app.thelauncher.tv/<ListenerService>
adb shell cmd package set-home-activity app.thelauncher.tv/<HomeActivity>
# only after it has worked for a while:
adb shell pm disable-user --user 0 <stock launcher package>
```

### A9. Recovery (if Home breaks or the TV boots to a blank screen)
```
adb shell pm enable <stock launcher package>
adb shell cmd package install-existing <stock launcher package>
adb shell cmd package set-home-activity <stock launcher package>/<its HomeActivity>
```
If ADB isn't reachable: Settings is usually still reachable from the remote's settings button. Last resort: factory reset (everything removed with `--user 0` comes back). Write these exact commands into the README with the real package names once known.
