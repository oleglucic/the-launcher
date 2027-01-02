# Roadmap (noted, not built yet)

**Principle: everything is configurable.** Every feature below (hero sources, rows, news,
sports, search, quick settings, screensaver…) can be turned on/off and tuned from Launcher
settings / the phone setup page. Defaults stay calm: a feature nobody enabled draws nothing,
fetches nothing and costs no memory.

**Principle: stable, bug-free and lag-free first.** Features come second. Between feature
rounds we do regular maintenance rounds (below), and a feature only ships when it doesn't make
the launcher slower or less stable on the weakest TV (the family TV: Android 11, ~900 MB RAM).

## Maintenance rounds (recurring, between features)
Every few releases, one round with no new features:
- **Stability:** crash/ANR review (logcat, CrashGuard records), edge cases (no network, no addon,
  empty catalogs, apps uninstalled, TV inputs missing), long-uptime test (days on Home), memory
  leaks, safe mode still works.
- **Performance:** measure on both TVs (cold start, PSS memory, jank on hero changes and slides,
  All apps scroll), remove waste, baseline profiles, keep every disabled feature at zero cost.
- **Security & privacy:** dependency updates, network calls reviewed (HTTPS only, minimal data,
  keys only on the TV), setup server hardening (one-time key, LAN only, closes with the panel),
  permissions still the minimum, nothing personal in the repo.
- **Cleanup:** remove dead code and unused strings, keep docs (THE-LAUNCHER.md, device logs) true.

## Offline mode (requested 2026-12-30)
setl stays useful when there is no internet. To be worked out before building:
- Home, lists, film pages and pictures show what was last loaded, and say calmly that the TV is offline.
- What can't work without internet isn't offered, or says so at once instead of making people wait.
- What was watched or changed meanwhile is sent later (watched marks already wait in the outbox).
- To decide: whether films and episodes can be kept on the TV or on a USB disk. The weakest TVs have
  very little storage.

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

## Screensaver: closer to Apple TV (requested 2026-12-01)

**Rebuilt 2026-12-28:** every photo is a day. It rises out of the dark and sets, the words leave after 8 s and
setl stands opposite the time; Up/Down bring the words back, Left/Right the next photo, other keys wake. Only
one photo in memory. `screensaver_wait_ms`, `screensaver_open_ms`, `screensaver_empty`, `screensaver_words`, `screensaver_next`.
Built: photos (Bing, Wikimedia, Unsplash; Reddit is blocked without login), Apple TV layout,
Ken Burns + crossfades, 1 min per image, time-of-day matching (darker at night), caption
always/brief, album art while Spotify plays, Home dims into it and it fades out on wake. Next:
- **Video aerials:** slow nature/drone video via the TV's hardware decoder. Pexels videos (user's
  free key); optionally Apple's Aerials streamed from Apple's servers like the open-source Mac
  "Aerial" project (Apple's footage, so an opt-in toggle only, never the default).
- **OK shows the place and credit** instead of waking the TV (interactive dream; other keys wake).
- **Reddit photos** again if a login-free route appears (or via the user's own Reddit app id).
- **More variety, fewer repeats** (requested 2026-12-21: "I always end up seeing the same images").
  Written 2026-12-24, for the build after test11. The cause: the Bing archive has no address at Bing
  for photos before the end of 2023, and the two random years were mostly older, so usually only ~16
  Bing and 14 Wikimedia photos were left. Now: the archive's own copies from 2017 on, three years at a
  time, 50 random landscapes from Wikimedia's best, two random Unsplash topics, and the TV remembers
  what it has shown (never shown first, then the longest ago). `screensaver_repeat` counts a photo
  that comes back within 30 days.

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
**Done 2026-12-21:** "New episode" on Simkl next-up cards (last 7 days; since 0.8.16 from the library itself, the old calendar file ends on 2027-02-01). Hero still doesn't do new episodes.
- New episodes of shows Oleg watches (Simkl "watching" list, next episode aired recently) show
  up in Continue watching with a "New episode" label, not in the hero.

## News feed via RSS (requested by people online; Oleg wants it too, 2026-12-13)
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

## Everyday conveniences (chosen 2026-12-01)
- **One search for everything:** a search icon in the dock; results from movies/shows (TMDB →
  opens in Nuvio), YouTube (→ TizenTube) and Spotify, in one list.
- **Phone as keyboard and remote:** the phone setup page can type into search and act as a
  touchpad/D-pad (typing with a TV remote is the worst part of every TV).
- ~~**Quick settings panel:**~~ **Done 2026-12-21 (next build, test on TVs).** Settings button + All apps tile; sleep timer not possible for apps. Was: one icon (or long-press Settings): switch input (PlayStation/HDMI),
  sound output (TV / Bluetooth headphones), picture mode, sleep timer (check first whether a
  normal app may put this TV to standby).
- ~~**Watchlist:**~~ **Done 2026-12-21 (next build, test on TVs).** Simkl "plan to watch" titles appear now and then in the hero ("From your watchlist").

## Further ideas (outside the box, still calm)
- ~~**Copy setup to another TV:**~~ **Done 2026-12-21 (next build).** (file download/upload on the phone page; QR between TVs still open) export/import all settings (addon, catalogs, dock, toggles) via
  the phone page or a QR "send my setup" between TVs; useful with a second TV.
- ~~**Time-of-day Home:**~~ **Done 2026-12-21 (next build, test on TVs).** the hero mix adapts by time (morning: news + weather; evening: movies,
  music; late: calmer, dimmer), learned locally, never leaves the TV.
- ~~**Context nudges from HDMI-CEC:**~~ **Done 2026-12-21 (next build, test on TVs).** (PlayStation card; test with the console) when the PlayStation turns on, a small "Switch to PlayStation"
  prompt appears on Home (event-driven, dismissible), instead of digging for the input.
- **"Because you watched…" via Watchly:** integrate Watchly (personalised-recommendation Stremio
  addon), e.g. its ElfHosted instance, instead of building our own: it's a Stremio addon, so its
  catalogs plug into the hero like any other. Needs: **multiple addon URLs** on the phone page
  (not just one), each with its own catalog picks and on/off toggle.
- ~~Watch trailer button~~: dropped, Nuvio already plays trailers from its info page (our ⓘ button).
- ~~**Send to phone:**~~ **Done 2026-12-21 (next build, test on TVs).** (QR to IMDb/TMDB) a QR on any hero / Continue watching item to open details, cast, reviews on
  the phone without leaving the TV.
- ~~**Spoiler-free mode:**~~ **Done 2026-12-21 (next build).** hide episode titles and thumbnails for shows still being watched.
- ~~**Guest / kids mode:** hide chosen apps and lock Launcher settings behind a PIN.~~ **Done 2026-12-21 (next build).**
- ~~**Idle power saver:**~~ Dropped 2026-12-21: Android's own "Start after" screensaver timer does it; standby needs a system permission. if Home sits untouched with nothing playing for N hours, dim to the
  screensaver and (if the TV allows it) go to standby.

## From what people praise / wish for in other launchers (research 2026-12-01)
Praised: no ads and a clean screen (top complaint about Google TV), speed/low RAM (FLauncher
~50 MB), hide/reorder apps, rotating wallpapers, Continue watching across apps, launch-on-boot,
easy sideloading, Apple TV's Top Shelf (app content shown above the dock).
Wished for: reliable animated wallpapers with fades, folders/groups, control over what appears
in Continue watching (hide items/apps, no duplicates), profiles, All apps reachable from the top.
Ideas for us:
- **Top Shelf mode:** while a dock icon is focused, the hero previews that app's content
  (Spotify → Jump back in, Nuvio → picks, YouTube → trending, PlayStation → recent games).
  Apple TV's most-praised Home feature; reuses the mixed-hero sources.
- **Launch on boot / wake:** stay on Home, open a chosen app, or reopen the last app.
- **Folders / groups and hidden apps** in All apps (hidden apps still searchable).
- ~~**Continue watching control:**~~ **Done 2026-12-21 (next build).** long-press a card → "Remove from row" / "Hide this show";
  per-source toggles; no duplicates.
- **Install an app from the phone:** upload an APK on the phone setup page → the TV shows
  Android's install prompt (easy sideloading without Downloader).
- **Profiles (later):** per-person Simkl/Spotify and hero mix, picked on wake.
- **Principle: never any ads or sponsored content.**

## Downloader codes (requested 2026-12-01)
- "Install from code" in Launcher settings / the phone page: enter an AFTVnews Downloader code
  (e.g. 12345) → resolve it via the aftv.news short link → show the target URL and file size →
  download the APK → Android's own install prompt (user confirms; launcher never installs silently).
- If the code points to a web page instead of an APK, show a QR to open it on the phone.
- Shares the download/install path with "Install an app from the phone". Warn once that codes
  can point anywhere; show the package name and signature before installing.

## Continue watching from more apps (requested 2026-12-01)
One row, sources mixed by last watched, each card with a small app badge; each source toggleable.
- **Stremio:** sign in to the Stremio account (api.strem.io library has progress per item);
  resume opens Stremio or Nuvio, user's choice. **Nuvio:** already via Simkl.
- **Android TV Watch Next:** apps like Netflix, Prime Video, Disney+ publish "continue watching"
  to the system Watch Next list. Checked 2026-12-01: The Launcher (READ_EPG_DATA only) already
  reads Watch Next rows that are not its own (2 rows on the VOX TV), so any installed app that
  publishes there should show up for free. Confirm with Netflix etc. when one is installed.
- **Anything that plays (fallback):** we already see media sessions (Now Playing). Record the
  last item per app with title, art and position when playback stops; resume opens the app
  (deep link when the app supports one). This is the way for **YouTube/TizenTube** (YouTube
  has no watch-history API) and **IPTV players** (TiviMate, Smarters: last channel/VOD).
- **IPTV with Xtream/M3U login (stretch):** read the provider's VOD/series list to show proper
  art and "next episode"; only the user's own subscription.
- Not possible: reading another app's private history where it publishes neither Watch Next
  nor a media session; Netflix has no public API.

## Dock and discovery (requested 2026-12-01)
- ~~**Brand icon database for popular apps:**~~ **Done 2026-12-21 (next build).** 19 brands; Disney+ and Pluto TV aren't in Simple Icons. extend `icons/IconDatabase.kt` beyond Oleg's apps
  (Netflix, Prime Video, Disney+, Max, Apple TV, Plex, Jellyfin, Emby, Kodi, VLC, Stremio,
  SmartTube, TiviMate, Twitch, Crunchyroll, Paramount+, DAZN, Pluto…), built by
  `scripts/icons/build_icons.py` from Simple Icons (CC0) where available, same metrics as now.
  Unknown apps keep falling back to their own banner/icon.
- ~~**Dock position:**~~ **Done 2026-12-21 (next build, test on TVs).** (phone page too) user picks top bar (compact) or below the hero (current), on the phone page. **Gone again 2026-12-27:** Home is one line about one title with the apps in one line under it, always; the setting and "where you left off" are removed (an old saved setup with them still loads).
- **Fallback hero + "Watch on…":** Partly done 2026-12-21: "Popular on <service>" from the public Streaming Catalogs addon for installed apps, "Watch on" from those lists + TMDB watch providers (JustWatch, needs the TMDB key; attribution still to add in About). Opens the app's search, else the app. Still open: TMDB trending without an addon, real Top 10 lists (MDBList). Was: when no addon/recommendations are set up, the hero shows TMDB
  trending (or a list the user picks: popular, top rated, by genre, by streaming service).
  TMDB's watch-provider data (from JustWatch, per country) tells where each title streams; the
  main button opens it in an **installed** app that has it (Netflix, Prime…), else Nuvio/Stremio,
  else hidden. Needs a mapping provider → package → deep link (lives next to the icon database).
  TMDB requires JustWatch attribution for this data.

## Local weather and live scores (requested 2026-12-01)
- **Local weather:** location from the city typed on the phone page (Open-Meteo geocoding), or
  automatic from the IP address; °C/°F; top-bar chip plus an optional forecast panel (today,
  next hours, 5 days) on select. Open-Meteo, no key. Replaces the hard-coded city.
- **Live sports scores (Oleg likes this):** pick teams/leagues; while a followed match is live, a
  small score chip appears in the top bar (and a slide in the hero if enabled), updating every
  minute or so only during the match; goal = brief, subtle highlight. Nothing polls when no
  followed match is live. First step toward the sports hub above.

## Translation: thorough overhaul (PRIORITY, Oleg 2026-12-17: "this is shit")
Not a tweak round: a dedicated pass until Serbian reads like it was written in Serbian.
- Audit every screen in Serbian on the TV (Home, hero, weather, All apps, menus, settings, phone page,
  screensaver, update prompts) and list every English leftover and awkward phrase.
- Hero text: prefer TMDB's own Serbian (sr-RS / sr-Latn) overview, genres and titles; machine
  translation only when TMDB has none; weather words from the API in Serbian.
- Catalog names, genres and fixed words from a hand-written Serbian glossary, not the translator.
- Native-speaker review (Oleg) of a generated sheet of all strings before release.
- Everything follows the TV's language (decided 2026-12-17); per-app override only as an option.
- **Open to community translations (Oleg 2026-12-18), like other FOSS apps:**
  - Move every UI string out of code (`L10n.tr` / `if serbian`) into Android string resources
    (`values/strings.xml` + `values-<lang>/`, with plurals), and the phone page's text into a
    matching JSON file per language; English is the source, Serbian the first full translation.
  - Hosted **Weblate** (free for libre projects; used by many FOSS Android apps) connected to the
    GitHub repo: anyone translates in the browser, Weblate opens pull requests, CI builds them.
    (Crowdin is the alternative if Weblate doesn't fit.)
  - Translator notes/context and screenshots for each string; a glossary (brand names, "hero",
    "dock") so terms stay consistent; CI check that no string is hard-coded and placeholders match.
  - New languages appear automatically when enough strings are translated; untranslated strings
    fall back to English. Credit translators in the README / About.
  - CONTRIBUTING.md section on translating; done as part of "make the repo ready to share".

Earlier notes (2026-12-01): Serbian UI (Latin) works; machine translation of hero descriptions and
screensaver captions needs tuning. Known issues and ideas:
- Quality check on real captions/descriptions (place names, grammar cases, headings like
  "November in Sierra", odd Unsplash texts); grow the glossary and the name-protection rules.
- Microsoft Translator (official, Serbian Latin output) as the main engine once a key is set;
  compare against the free fallback; maybe an on-device option later.
- Move UI strings from code (`L10n.tr`) to string resources so more languages can be added.
- ~~Translate the phone setup page~~ (built for 0.8.15); let the user pick the UI language independent of the TV's.

## Hotel / guest mode (requested 2026-12-17, for the rented-house TV)
A locked-down, host-customised experience for guests:
- **Lock:** Launcher settings, All apps' uninstall/move, TV Settings and app installs behind a host PIN;
  hidden apps; guests can't change Home, the dock or network settings.
- **Customise:** host's welcome screen (house name, Wi-Fi name + password QR, check-out time, house
  rules, local tips, host contact), shown on first start of a stay and reachable from the dock.
- **Privacy between stays:** "end of stay" reset signs out streaming apps guests logged into
  (clear their data), clears search/history, keeps the host's setup.
- **Remote management:** configure from the host's phone / over the network (no adb at the house).
- Related: guest/kids PIN idea in "Further ideas"; TizenTube camouflage; reports to see if the TV
  misbehaves while guests use it.

## Integrated stream player (long-term goal, requested 2026-12-17, vision 2026-12-18)
**Vision (Oleg):** the Google TV that's actually useful: search everything, press play, it just
works: cheaply, natively, automatically. Replaces Nuvio with a built-in, uncluttered experience.
- **Smart, not settings-heavy (Oleg 2026-12-18):** feature rich, but every feature works out of the
  box with smart defaults decided from the TV, the connection and what the user does; nothing
  should need configuring to be good. A "More" / advanced section lets enthusiasts tune everything
  granularly (stream ranking, codecs, bitrate caps, subtitle style/sync, languages, debrid order).
- **Research first:** before building, survey the available tech and APIs (Media3 features,
  Android TV platform APIs, debrid APIs, subtitle services, what Kodi/Stremio/Nuvio/Plex/Infuse do
  well) and pick what makes it smoothest and lightest on the real TVs.
- **One search for everything:** launcher search over catalogs (TMDB/Cinemeta) and the user's
  Stremio-protocol addons; results open a clean details page with one "Play" button.
- **Hero info button → our details page** (noted 2026-12-21): today the hero's ⓘ opens Nuvio's page
  when Nuvio is installed, else a stopgap info card (details + QR for the phone). With the player,
  wire ⓘ to our own details page (cast, seasons, where to watch, Play) for every title and source.
- **Debrid, connect once:** user connects Real-Debrid / AllDebrid / Premiumize / TorBox on the phone
  page (OAuth/device-code where the service offers it, else API key); the TV stores it only locally.
  From then on everything is automatic: instant-availability (cached) check, add, unrestrict, play.
  No addon-config URLs to build by hand.
- **Automatic stream selection** from what this TV and connection can really do:
  - TV specs: hardware decoders via MediaCodecList (HEVC/AV1/VP9, 10-bit), HDR types from the
    display (HDR10/HLG/Dolby Vision), panel resolution, audio passthrough (AC3/EAC3/DTS/Atmos via
    AudioCapabilities), RAM/CPU class (32-bit, low-RAM TVs get lighter files).
  - Connection: measured bandwidth (rolling estimate + quick probe), Wi-Fi vs. Ethernet, debrid
    server latency; bitrate cap = what plays without buffering, with margin.
  - Rank: playable without transcoding > cached on debrid > resolution/HDR the TV shows > audio the
    TV/soundbar passes > sensible size > language/subtitles match; avoid known-bad releases (CAM/TS).
- **Silent fallback:** if a stream fails to start, stalls or decodes badly, switch to the next-best
  one automatically (keep position), and remember per-TV what failed; show the list only on request.
- **Native and light:** Media3/ExoPlayer with hardware decoders (MediaCodec), tunnelled playback where
  supported, frame-rate matching (Surface.setFrameRate / display modes), Android's subtitle styling
  (CaptioningManager) + OpenSubtitles when missing, MediaSession for the remote, audio passthrough.
- **Native subtitle sync (Oleg 2026-12-18):** subtitles line up automatically, no manual offset
  fiddling: pick the subtitle file that matches the release (OpenSubtitles moviehash/file size,
  release name), then auto-align it to the audio (voice-activity detection on the decoded audio vs.
  subtitle timing, like ffsubsync/alass, run on-device in the background, light enough for 32-bit
  TVs); fix constant offset and frame-rate drift (23.976 vs 25). Manual +/- nudge with the remote
  as a last resort, remembered per file.
  - **Research first:** what's available to make it smooth: Media3 text tracks/offset support,
    Android's on-device speech/VAD (e.g. WebRTC VAD, Android SpeechRecognizer on-device), alass/
    ffsubsync algorithms (port or native lib), OpenSubtitles API hash matching, embedded subtitle
    tracks in the file before downloading any. Pick the lightest approach that works on the TVs.
- **Remembers:** progress/Continue watching via the system TV provider and Simkl; next episode
  auto-queued, skip intro/recap where data exists.
- Platform search (Google TV search / voice) where the APIs allow; feeds the hero's "Play" button.
- Only the user's own accounts and services; the launcher ships no sources. Nuvio stays supported
  until this is ready; personal config (addons, debrid keys) never in the repo/APK.

## The loader finishes before the film (FIX, asked 2027-01-02)
**Done for 0.8.16, seen on the family TV 2027-01-02** (test5). Not tried there: OK in the middle of the light.
Before, when a film loads quickly, the light in its logo was cut off and the screen jumped to the picture.
- **Wanted:** the light always rises to the top, then the loader fades into the film. The few seconds
  this takes are used to load more of the film, so it starts with a bigger buffer.
- **This replaces the older rule** in the loader's guide ("it never holds up the film"), for the start of a film only.
- The film waits paused on its first picture, without sound, and starts with the fade. Nobody misses a second of it.
- When the film is ready early, the light goes calmly from where it is to full: 2 seconds for the whole rise,
  then the loader goes dark (0.5 s) and the film comes out of the black (0.9 s). Never more than 3.5 seconds of extra waiting.
- Settled at 2 seconds: with the dark part the film was held 2.9 s and 4 s more of it were loaded. With 1.4 seconds: 2.3 s and 2 s. With 3 the limit cuts the light off.
- Through black, because straight into the film one saw its edges through the loader; and the first version
  built the controls in the same moment, which froze the screen for 0.7 s and swallowed the fade.
- Keys still work at once: Back leaves, OK skips the rest of the light.
- Not after a stop in the middle, a jump, or when the next episode follows by itself. With "remove animations" nothing waits.
- Diagnostics: how long the loader held the film, and how much was buffered when it started.
- Where: `shown()` in `player/PlayerSession.kt`, `Loading` in `player/PlayerScreen.kt`.

## Search becomes a place to discover (asked 2027-01-02)
Oleg: the search screen is crowded with categories, yet no catalogs show and there is no discovery
(horror, romance and so on). **The plan below is proposed, its look is not decided.**

**Why it feels crowded:** before typing, up to six lists stand in one row (popular now, trending on Simkl,
my list, watching, on hold, watched). Five of them are about what you already know or what Simkl counts;
none helps with "what shall we watch?". The user's own catalogs only feed Home's titles.

**The screen before typing**
- Two words instead of six: **discover** and **yours**. Letters stay on the left as they are.
- **discover:** the genres as plain words, then rows of posters below: popular now, then the user's own
  catalogs under their own names, then popular on the services installed here. Trending on Simkl is one of the rows.
- **yours:** my list, watching, on hold and watched, as rows. An empty one isn't there, except my list.
- Typing works as today: the results take the place of all this.

**A genre**
- Its name on top, posters below, more of them while going down. Back returns to the same word.
- **filter** stands beside the name and opens the whole filter below, with this genre already chosen.
- To start with about twelve: comedy, drama, thriller, crime, horror, romance, action, sci-fi, fantasy, family,
  animation, documentary. The ones this person opens often come first, but the order only changes while nobody looks.

**The filter** (asked by Oleg the same day)
- One word, **filter**, in discover, in a genre and on every catalog's own page. It opens a panel from the right, one row
  per choice, and the posters behind it change at once. Nothing of it is on the screen until it is opened.
- **Kind:** film, series, anime. **Genre:** one or more, and "not this one". **Year:** this year, then decades, or from and to.
  **Rating:** from 6, 7 or 8. **Length:** under 90 minutes, under two hours, longer. **Country or language.**
  **Where:** the services installed here. **Seen:** everything, or only what this person hasn't watched.
  **Order:** popular, best rated, new.
- What is chosen stands in one quiet line above the posters ("horror, 1990s, from 7"), and "clear" takes it all off.
  A choice that would leave nothing says so, and offers to take off the last one.
- It stays as it was while search is open, and starts empty the next time. Later: keep a filter as a row of one's own in discover.
- Best rated always needs enough votes, so a film with three votes never comes first.

**Later, one at a time**
- Evenings instead of genres: under 90 minutes, a short series, for the whole family, highly rated and not seen yet.
- "Because you watched ..." as a row, from TMDB's similar titles.
- People: an actor or director as a result, with their films.

**Where the titles come from** (checked 2027-01-02)
- Without any key: Cinemeta has 19 genres for films and 22 for series, popular and by rating, with paging. Horror and
  romance answered in 0.2 to 0.6 s on the laptop. Its "by rating" lists were full of new titles, so they can't be used as "best rated".
- With the user's TMDB key: `discover` filters by genre, length, year, votes and streaming service, so "best rated" and the evenings need it.
  Without a key those choices aren't shown.
- **The filter in full needs the TMDB key:** its `discover` can combine genre, years, rating, votes, length, country, language and
  service. Anime there is animation with Japanese as the original language. Seen or not is decided on the TV.
- **Without a key** Cinemeta can't combine: asked for horror of 1999 it gave all horror. But nearly every title comes with its
  genres, year, rating, length and country, so setl can sort out what it has read, page after page with a limit. Slower and
  never complete, so it says "from the popular ones". To look at first: Simkl's lists by genre, which include anime.
- The user's addons: the same catalog code as Home's (`HeroRepository.fetchCatalog`), moved so that both can use it.

**Rules**
- Nothing is loaded before it is opened or close to the screen. One genre of series is about 0.6 MB: one answer at a time, and
  only the fields a poster needs are kept. Lists stay for a day. Measure memory and scrolling on the weakest TV.
- "Hide what you've watched" counts here too. The guest sees no list of anybody else.
- Each part can be turned off (the genres, the catalog rows, yours); which rows and in what order is chosen on the phone page.
- Genre names from a hand-written list in English and Serbian, never from the translator.
- Diagnostics: which genre, row and kind of filter is used, how long it took, and lists that failed or came back empty. Never titles.

**Order:** 1. two words instead of six, and the genres. 2. the filter. 3. the catalog rows. 4. the "later" list.

## Settings overhaul (requested 2026-12-17, again 2026-12-23: "this is too much"; first big job after New Year)
**Written 2026-12-27, first in test17: check on both TVs.** Six groups on one screen, per the setl branding.
Rework Launcher settings as a whole once the features settle: clear grouping and order, every
feature's toggle in one place (and on the phone page), consistent row types (switch, choice,
action), descriptions, search maybe, and the same polish everywhere (motion, focus, frosted panel).
Main point: far fewer rows. Smart defaults stay, rare options move behind "Advanced" or only to the phone page.
The 0.8.7 round only fixed scrolling (QR reachable), motion and the YouTube rows.

## Music screensaver: a song is a day (built 2027-01-01)
Three soft lights in the cover's colours rise with the song, go over the sky with it and set when it
ends (`screensaver/SongSky.kt`). Each is drawn once per song, then only moved and faded. No cover, no
progress line. It replaced the glows that drifted at random.

## Hero carousel pill: smooth fill (noted 2026-12-17)
The active pill's progress fill steps (it updates 4×/s since 0.8.6, to cut idle redraws) and looks
snappy. Make it smooth without the cost: animate it as a layer transform (scaleX of a pre-drawn fill,
one linear animation per slide on the RenderThread) instead of redrawing the dots each frame; measure
idle redraws on the TV before/after.

## Google Assistant / voice (requested 2026-12-17)
Support the TV's own assistant where it exists (Google TV / Android TV with Assistant): the remote's
mic button and a voice/search entry in the launcher hand off to it (ACTION_ASSIST / voice search
intents, katniss), and results deep-link into our hero and apps. Keep it working with Google's Home
disabled. Later, maybe our own voice search (on-device speech → launcher search) if it can be
lighter or better.

## Low-res hero pictures (noted 2026-12-17, coding round)
**Done 2026-12-21 (next build).** Cinemeta "large", TMDB ≥ 1920 px; soft slides now counted in reports (`hero_soft:*`): skip them if any remain.
On the 4K guest TV some slides still look soft although original-size TMDB images are used: likely
titles where the TMDB lookup failed and the addon's smaller background was used. Check which
source each slide uses; retry TMDB, and prefer skipping a slide over showing a small image.

## Hide apps from the launcher (requested 2026-12-17)
**Done 2026-12-21 (next build).** Hide + Hidden apps list + PIN. Still open: defaults per TV, search.
Hide any app from All apps and search without disabling it: system/vendor tiles like SystemUpdater,
Live TV, Wi-Fi Display Sink, MultiMediaPlayer, factory menus. Per-app "Hide" in the long-press
menu, a "Hidden apps" list in settings to bring them back, sensible defaults per TV (system tools
hidden), and a PIN option for hotel mode.

## Full remote button remapping (requested 2026-12-17)
Remote buttons differ per TV maker, so generalise the YouTube remap into a button map:
- Any learnable button → an action: open an app, Live TV/inputs, our quick-settings panel, profiles
  (Account button), screensaver, sleep timer, launcher search.
- Learn mode per action ("press the button now"), defaults per known remote, all in settings.
- Later: recognise remotes by their key codes and suggest the mapping automatically.
- Same accessibility service, still only key filtering; switched on by itself where allowed.

## Responsive catalogs (requested 2026-12-17)
The hero adapts to the apps installed on each TV:
- Nuvio installed → Cinemeta (or the configured addon) catalogs, "Play in Nuvio".
- Netflix / Disney+ / Max / Prime Video / Apple TV installed → "Popular on <service>" from a public
  list (e.g. TMDB watch-provider discovery per region, or FlixPatrol-style top 10), with an
  "Open in <service>" button (deep link when the app supports it, else open the app).
- Mixed across services, weighted by what's installed; a service's catalog disappears when its app does.

## Profiles on the remote's Account button (noted 2026-12-17)
**Being built since 2026-12-30: `ACCOUNTS.md`.**
Google TV remotes have an Account/profile button: use it to switch launcher profiles (dock, hero
sources, guest vs. owner, kids). Pairs with hotel mode.

## Quick settings panel (noted 2026-12-17)
Google TV's Settings button opens a quick-settings sidebar (Wi-Fi, picture, sound, inputs) that
belongs to Google's Home. With our launcher as Home, offer our own frosted sidebar on that button
(Wi-Fi, inputs, sleep timer, picture mode shortcut, full Settings) if Google's stops working.

## Friendly update card on Android 11 (requested 2026-12-18)
Android 11 TVs (the family TV) can't self-update silently: Android always shows its own plain
"Install this update?" prompt, and on 2026-12-18 it was dismissed, so the TV stayed on 0.8.6.
- Before Android's prompt, show our own frosted card on Home: "The Launcher update ready:
  what's new in one line. Install now / Later". Only then hand over to Android's prompt.
- "Later" (or Back) asks again the next day; never interrupts something playing; only on Home.
- In Serbian/English like the rest; shown only on TVs that need a prompt (Android 11, or a first
  update installed by adb on newer TVs); Android 12+ TVs keep updating silently.

## Updates for other apps (requested 2026-12-17)
The launcher keeps sideloaded apps current, like it updates itself:
- Watch GitHub releases for TizenTube (reisxd/TizenTubeCobalt) and Nuvio (NuvioMedia/NuvioTV), pick
  the APK matching the TV's ABI, verify, install with PackageInstaller (install permission already held).
- First update of an app installed by adb asks once on screen; after that the launcher is its
  installer and later updates go through silently (Android 12+ rule).
- Per-app toggle + stable/beta channel in settings; only update while the TV is idle.

## Branding (requested 2026-12-01)
**Written 2026-12-27, first in test17: check on both TVs.** The name is setl; colours, type, signs, movement and screens follow the brand guides. README and store pictures come last.
Bring the whole project's branding together: keep what's good, improve what's weak, invent
what's missing.
- **Audit what exists:** name ("The Launcher"), app icon and TV banner, type (Instrument Sans +
  Instrument Serif), colours and radii (tokens), motion, screensaver look, phone setup page,
  Spotify callback page (GitHub Pages), README/screenshots, release notes, QR/setup screens.
- **Decide:** final name (is "The Launcher" searchable/ownable?), wordmark + logo mark, app icon
  and Android TV banner, accent colour (if any), tone of voice for all UI text.
- **Apply everywhere:** TV app, phone page, GitHub Pages, README, release notes, Reddit post,
  screenshots; a small brand sheet (logo, colours, type, do/don't) in the repo.

## Make the repo ready to share (Reddit), later (Oleg, 2026-12-01)
- README for the fork: what it is, screenshots taken on the TV, features, install/setup,
  recovery, credits (upstream tv-launcher, TMDB attribution, Simple Icons, fonts), license.
- Weather location as a setting (phone setup page: city → Open-Meteo geocoding) instead of the
  hard-coded city; keep Oleg's set via config.
- Review personal details in repo docs/screenshots before posting.

## List providers: Trakt, TMDB, MDBList (groundwork 2026-12-21)
`sources/Providers.kt`: one interface; MDBList (key + list ids) and TMDB lists (own key + list ids)
work via config (adb / setup file), Trakt public lists wait for a TRAKT_CLIENT_ID CI secret. To do
when connecting: phone-page fields, Trakt device-code sign-in, Trakt watchlist/history for the
seen filter, MDBList "Top 10 on <service>" lists for the service slides.

## Poster badges like Netflix (asked 2026-12-23)
Small labels on posters and wide cards: "Top 10", "New series", "New season", "New episode", "Leaving
soon" and the like. Only from data we really have (Simkl's calendar, TMDB dates, MDBList's Top 10
lists), one at most per card, same lettering as the picture and sound badges, with a setting.

## One language, one alphabet for all metadata (FIX, asked 2026-12-23)
In Serbian, TMDB's texts are partly Cyrillic, partly Latin, partly missing, so the app shows a mix.
Rule for every text from outside, everywhere (Home, search, info page, episodes, pause screen, up next,
Continue watching, screensaver, reports of what's ready): Cyrillic is transliterated to Latin; what has no
Serbian text goes through our own translator; names of people stay as they write them themselves.
- Do it in one place, where the answer is read, not in each screen; then no screen can forget it.
- Known gaps: episode names and texts without a Serbian version stay English (info page and pause
  screen), so do roles; a missing tagline is replaced by the title (Oleg loves the tagline: fill it); similar titles and the collection's name are only transliterated.
- Translate only what is shown, off the main thread, and remember it: a season is up to 25 texts.
- Written 2026-12-24: tagline and episode texts are translated (info page and pause screen), studios, networks and original titles in Latin letters. Open: similar titles' own names, roles only in English.
- Written 2026-12-26: roles ("Self", "voice", "Narrator") and collections in Serbian. Films without an official Serbian name keep the one they're known by: a machine's guess at a title is worse than English.
- Names of people: written 2026-12-23 (cast and makers took TMDB's Cyrillic), in the build after test11.
- Test with one Cyrillic, one Latin and one untranslated title, film and series.

## Nothing pops in: calm arrival of late data (FIX, asked 2026-12-23)
Written 2026-12-24 for the info page: words, logo and buttons fade in together over the picture (1.5 s at most). Written 2026-12-26: resting on a poster for 0.6 s loads its page. Open: Home, seasons, the player's start and pause screens.

Opening a title shows its name as text on black, then the logo, picture, facts, buttons and rows jump in and
push each other (recorded on the family TV, 2026-12-23). The user should never see the page being built.
- Carry over what the screen before already has (logo, picture, year, story), so the first frame is the page.
- Never the name as text and then the logo: hold the place, fade in the logo, text only when there is none.
- Keep room for what is known to come (facts, two lines of story, buttons, cast), so nothing is pushed.
- What is late fades in together, once, not piece by piece; below the fold it's simply there.
- Ask for details while a poster has the focus for a moment, so most pages open complete.
- The same check for Home's hero, search results, seasons, the player's start and pause screens.
- Measure it: record the opening on both TVs and count frames in which something moves by itself.

## Room for the episode's text only when it's needed (asked 2026-12-23)
Written 2026-12-26, to be checked on the TV.

The space under the episode row holds the text of the highlighted episode, and Oleg likes that. With no
episode highlighted it's an empty gap: it should close, and open smoothly when an episode gets the focus.
- Rows below glide with it, in step with the page's own move between sections, never as a second jump.
- Moving from one episode to the next keeps the space open, also when one has no text.
- Also closed while a season is being chosen above the row.

## Account id: settings saved and synced between TVs (asked 2026-12-23)
**Being built since 2026-12-30: `ACCOUNTS.md`.**
A kind of account that is only an id (a UID, no email or password needed): the setup is saved online under
it and every TV connected to the id gets it, and later changes too. Builds on "Copy setup to another TV"
(the same export/import) and on the Cloudflare Worker + D1 we already have for reports.
To decide first:
- Joining a TV: a short code or QR from a TV that's already in, so the long id is never typed.
- Whoever has the id has the setup: encrypt it on the TV with a key that never reaches the server.
- Keys and sign-ins (TMDB, TorBox, Simkl, the addon link) stay out unless chosen separately.
- What is shared (looks, catalogues, lists) and what stays with one TV (dock, HDMI names, sound, TV limits).
- Two TVs changing the same setting; leaving, and "delete everything online".
- Off by default, costs nothing when off; guest TVs never join by themselves.

## Choosing the stream: know more, wait for everyone, then pick (asked 2026-12-23, before the freeze on the 28th)
Written 2026-12-24, for the build after test11: 1 in a better form (Oleg: never stop listening; play the best known so
far, change to the better one while playing), of 2 TorBox's file name, merging field by field and the edition, 2b, and
sound in the ranking. Open: the rest of 2, and 2c.

Oleg: knowing what a stream really is comes first, and never just take the addon that replied first.

1. Wait for all sources (gap found in `StreamFinder.askAddons`)
- Today the 3 s of grace count from the start: when the first answer takes longer, nobody else is waited for.
  Late answers are kept but not used, because the finished search is kept for 10 minutes.
- New: a set time for all from the opening of the info page; stop early only when everyone has answered.
  When the first answer is late, the others still get their own few seconds after it.
- Late answers are added to the list and it's sorted again, as long as Play hasn't been pressed.
- One slow or dead source must not hold up Play each time: learn each source's usual time (a speed, not a failure).

2. Better facts about each stream (`Release.parse`)
- Read TorBox's real file and release name too; today only the size is taken from it, the rest from the addon's text.
- Merge what several sources say about one release, field by field; today only seeders and size.
- Also read: release group, edition (extended, director's cut), proper/repack, languages of sound and of subtitles.
- Check the title and year against the film, so another film or a remake never gets in.
- Once a file has been opened, keep its true facts (picture, sound, languages, subtitles) by release id. They
  beat the name. Facts only, never "this one failed".

2b. RemuxDB: what files really contain, read from the files (Oleg's idea, checked 2026-12-23)
- Open lookup, no key: `GET https://remuxdb.1632022.xyz/api/media/{tt…[:season:episode]}/versions` with an
  `x-client-id` header (a random id). Spec: `/api/openapi.json`. Each version: size, length, bitrate, picture
  (lines, codec, HDR, Dolby Vision profile), every sound and subtitle track with language, and the release ids + file index.
- Tried: Dune 398 versions (315 with a release id), The Matrix 463, Wind River 130, The Pitt 1x1 100, Friends 1x1 53.
  0.2-1.2 s from the laptop. Answers are up to 3.2 MB: read as a stream and keep only our release ids (weak TVs, 4 MB limit in `Http`).
- Asked beside the sources, never waited for longer than they are; only the film's IMDb number is sent.
- Match by release id AND file index or name, and size within a little: ids tied to the wrong file have been reported.
- Order of trust: the file we opened ourselves, RemuxDB, TorBox's file name, the addon's text.
- It may vanish or be wrong: everything works without it; setting to turn it off; credit it with the other sources.
- Also gives: subtitles inside the file before Play, and sound in the wrong language without guessing.
- Others: Debrid Media Manager has the same but for sponsors only (key); StremThru's shared data goes through a server of one's own.

2c. Giving back to RemuxDB (Oleg: "automatically contribute as well")
- `POST /api/mediainfo` takes a file's facts without an account. Only for files it doesn't have, only after the film
  has played properly, once per file, at an idle moment.
- Needs every track's codec, picture size, frames per second, channels, sample rate: only send what the player
  really read; when something required is unknown, send nothing (no guesses in a shared database).
- It tells an outside service which file was played (release id, file name, film, a random id, the IP address): so a
  setting of its own, explained in one sentence. Decided by Oleg 2026-12-23: off by default, on for his TVs, never on the guest TV. Never links, keys or TorBox data.
- No licence or terms are stated on the site or in the spec: ask its author before other people's TVs use or fill it.

3. Better order (`Ranking.score`)
- Sound counts for nothing among those the TV can play: add 5.1 and Atmos, only as far as the TV and speakers use them.
- Unknown facts cost a little, so a well described stream beats a mystery one.
- Bitrate judged by codec and kind of source; the best and the worst release groups known by type of source, not by a list of names.
- Next episode: prefer the same release as the last one, so picture, sound and subtitle timing stay the same.
- The 8 fallbacks should differ (another group, codec, size), not be eight copies of the same problem.
- The speed really reached while playing counts more than the short speed test.

4. Proof
- Tests with real lists saved as names only (no links): several films and series, both TVs' abilities, slow and fast line.
- "Other versions" shows in a few words why each one stands where it does.
- Reports count (no names) how often the first pick plays, falls back, or is changed by hand: that is the score to improve.

## Phone setup page: new page and new logic (asked 2026-12-23)

**Built for 0.8.15:** the new page (`ACCOUNTS.md`, part 5), with people and "check for updates". Still open: what needs the account (one setup for all TVs, working while settings are closed).

Oleg couldn't find where to add sources. Rework the page together with the account id above, because then
the setup is managed in one central place instead of on each TV. Same round as the settings overhaul.
Logic:
- One description of every setting (name, type, default, shared or only this TV), used by the TV's settings,
  the phone page, "Copy setup" and the account. Today each has its own list, so they drift apart.
- With an account: the page edits the shared setup and shows which TVs have it; one TV can differ.
  Without one it works as now, straight to the TV on the same Wi-Fi.
- Each change is saved by itself and confirmed by the TV; no single Save for everything.
- Now the page only answers while the panel is open on the TV: with an account it works any time.
Page:
- Short sections by what people want to do (Home, Sources, Accounts, Look, This TV), in the TV's language.
- "Add a source" first in its section: paste, checked at once, shows its name and whether it returns films;
  each source is a row that can be turned off, moved or removed, instead of lines in a text box.
- Browse split into subtitles and streams, without the addons that only give ratings or trivia (checked
  2026-12-23: Stremio's public list is mostly those and subtitles).
- Keys are never shown again after saving, only "connected" with a way to remove them.

## One subtitle look, everywhere (asked 2026-12-24)

**Built for 0.8.14:** one drawing for every text subtitle, living subtitles, a sample while the size is chosen.
Still open from the list below: colour, background and height as settings, signs from ASS files, a calmer white in HDR.

Oleg: our own subtitle styling that all subtitles must follow.

- One look for every source: subtitles inside the file, from OpenSubtitles, from an addon. Files bring their own
  fonts, colours, sizes and places (ASS/SSA, WebVTT, TTML): by default none of that counts, only the words, line
  breaks and italics.
- Settings with a live preview: size, colour, outline or shadow, background, height on the screen. Good defaults first.
- Keep what carries meaning: signs and songs placed elsewhere in the picture (ASS, mostly anime) must not land on top
  of the dialogue. Picture subtitles (PGS, VobSub) can't be restyled, only moved and scaled: prefer a text version
  in the same language when there is one.
- HDR: white at full brightness hurts in a dark film, so a calmer white there.
- Someone who set up captions in Android's accessibility settings keeps those: that wins over our look.

## Findings of the UI and UX review (2026-12-26)
Written: shade behind the top row, names on the info page's small buttons, search leftovers, quiet list names.
Open, after New Year: settings in groups (its own item), Other versions in plain words with the file name only for
the highlighted one, 12 as the smallest text, a too dark film logo replaced by its name, the phone code in Search smaller.

### Seen on the family TV with test16 (2026-12-27)
- Choosing a PIN: the settings show through behind the keypad and make it hard to read. Needs a solid panel where the TV can't blur.
- The Menu button does nothing on an episode; only holding OK opens its menu. Everywhere else both work.
- After changing the TV's language, "Next: S2 E7" under Continue watching stays in the old language.
- Diagnostics of the day: closed once for lack of memory while on screen, and Home froze 6 times (worst 3.4 s), while screens were being photographed. Look at it in the maintenance round.

## Custom icons (asked 2026-12-21)
**Written 2026-12-27, first in test17: check on both TVs.** Our own solid signs everywhere; apps keep their own logos.
Our own icon set instead of borrowed glyphs: Quick settings tiles, hero buttons, dock/All apps
system tiles (Settings, inputs, HDMI, PlayStation), weather. One consistent style (stroke weight,
corner radius matching the small-corners rule), drawn as vectors, light and dark. Today: Material
Design paths (Quick settings) and Simple Icons brand glyphs (dock).

## Trailers inside the app (asked 2026-12-30, after New Year)
Possible, the official way: YouTube's own player (IFrame) in a WebView. TMDB and Cinemeta only know YouTube trailers,
so there is no direct film file to give to our player, and pulling one out of YouTube breaks its rules. To know:
- the app must say who it is (Referer with our app id), nothing may be drawn over the player, and its buttons stay YouTube's
- some owners forbid playing elsewhere (errors 101/150): then the YouTube app opens, as today
- a WebView is heavy for the ~900 MB TVs: measure memory and start time first; those may keep opening YouTube

## Other open items
- Baseline profiles in CI; All apps slide (~43 fps) to 60 fps (hero now holds still underneath; measure per screen in the reports, then next maintenance).
- **Fixed for 0.8.16, checked on the family TV:** logos with their own colours (two pictures, one per state) lost their text description with the focus, so a screen reader had nothing to say. Seen 2027-01-02 on the Nuvio tile.
- **Changed for 0.8.16, cause not proven:** requests from setl sometimes hung for 60 to 180 seconds (family TV, 2027-01-02). Likely: the TV had an
  IPv6 address that led nowhere, and Android's own client tries one address after another, each for the whole limit. Now OkHttp 5 tries IPv6 and
  IPv4 side by side, a limit is the limit for the whole request, and closing a page or film ends its requests. While testing, the TV only used IPv4, so
  the broken case was only seen in the tests. To watch in the reports: `ip_lost:v6`, `net_late`.
- **Built for 0.8.16:** black film logos turn white outside the player. On the family TV nine logos from TMDB were looked at, and none was black, so a
  turned one was only seen in the tests. In the reports: `black_logo:turned`. Cards only know the answer once the film's page or Home has shown that logo.
- Tests for Simkl/Spotify parsing and Nuvio links.
