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

## Richer hero: mix sources beyond Nuvio
Slides rotate between sources (max 2 in a row from one), each with a small source label and a
main button that fits it (Netflix / Google TV pattern). Chosen by Oleg (2026-12-01):
- **Spotify** (Web API, already connected): "Jump back in" (recently played albums/playlists,
  top artists) with large cover art; button plays it in the Spotify app.
- **YouTube via TizenTube:** trending and/or subscriptions through a privacy-friendly YouTube
  front-end (no Google login); button opens the video in TizenTube (check its intent support).
- **PlayStation:** "Continue playing" with game art via the unofficial PSN API (one-time NPSSO
  token from the PSN login, stored on the TV only); button switches to HDMI 1.
- Not possible: Move (no public API/channels) and other apps' Android TV channel rows (readable
  only by system launchers).

## Continue watching: new episodes
- New episodes of shows Oleg watches (Simkl "watching" list, next episode aired recently) show
  up in Continue watching with a "New episode" label, not in the hero.

## News via RSS (requested by people online)
- Feeds (RSS/Atom) added on the phone setup page; refreshed hourly only when stale; parsed with
  Android's built-in XmlPullParser (no new library); image from media:content / enclosure.
- Placement is the user's choice (setting on the phone page): **in the hero** (mixed into the
  carousel, e.g. 1 in 4 slides, headline over the article image, button "Read"), **as its own
  "Headlines" row** below Continue watching, **both**, or **off**.
- Selecting a headline opens an in-launcher reader (image, title, summary) with a QR code to
  read the full article on the phone (TVs have no good browser; no WebView in the launcher).

## Stretch: sports hub (requested by people online)
- Favorite teams/leagues picked on the phone page; fixtures, results and live scores from a free
  sports API (e.g. TheSportsDB, ESPN public scoreboard feeds); shown in the hero or a "Sports" row.
- Optional IPTV link: user adds their own M3U playlist + XMLTV guide; fixtures are matched to the
  channel airing them, "Watch" opens it in their IPTV player (TiviMate / VLC / Just Player).
- Hard parts: fuzzy EPG ↔ fixture matching, players without channel deep links, live scores
  need polling during matches only (the one exception to the no-polling rule).
- Only the user's own legitimate IPTV subscription; the launcher never ships or finds streams.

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
