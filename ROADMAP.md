# Roadmap (noted, not built yet)

## Custom screensaver (replace Google's Backdrop)
- Android `DreamService` in The Launcher, set as the TV's screensaver over adb
  (`settings put secure screensaver_components app.thelauncher.tv/<DreamService>`).
- Content: large artwork, slow crossfades with a gentle Ken Burns drift, a big clock in the
  launcher's type. Sources:
  - the hero's addon catalogs (backdrops via TMDB when a key is set), and/or
  - an online source of nice images (e.g. a curated wallpaper/photo API; pick one with a clear
    license and no key, or a user-supplied key).
- While Spotify plays: album art + track instead.
- Then remove Google's `com.google.android.backdrop` (ask first).

## Make the repo ready to share (Reddit)
- README for the fork: what it is, screenshots taken on the TV, features, install/setup,
  recovery, credits (upstream tv-launcher, TMDB attribution, Simple Icons, fonts), license.
- Weather location as a setting (phone setup page: city → Open-Meteo geocoding) instead of the
  hard-coded city; keep Oleg's set via config.
- Review personal details in repo docs/screenshots before posting.

## Other open items
- Route the remote's YouTube button to TizenTube (needs Oleg to press it once), then remove
  stock YouTube's leftover updates.
- Baseline profiles in CI; All apps slide (~43 fps) to 60 fps.
- Crash safety net (no fallback Home since the stock launcher is uninstalled).
- Tests for Simkl/Spotify parsing and Nuvio links.
