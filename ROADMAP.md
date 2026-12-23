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
Built: photos (Bing, Wikimedia, Unsplash; Reddit is blocked without login), Apple TV layout,
Ken Burns + crossfades, 1 min per image, time-of-day matching (darker at night), caption
always/brief, album art while Spotify plays, Home dims into it and it fades out on wake. Next:
- **Video aerials:** slow nature/drone video via the TV's hardware decoder. Pexels videos (user's
  free key); optionally Apple's Aerials streamed from Apple's servers like the open-source Mac
  "Aerial" project (Apple's footage, so an opt-in toggle only, never the default).
- **OK shows the place and credit** instead of waking the TV (interactive dream; other keys wake).
- **Reddit photos** again if a login-free route appears (or via the user's own Reddit app id).
- **More variety, fewer repeats** (requested 2026-12-21: "I always end up seeing the same images").
  Likely causes: small pools (Bing's last 16 days + 2 random years, ~14 Wikimedia pictures), each
  session reshuffles the same pool, and nothing remembers what was already shown. Ideas:
  remember recently shown photos (hashes, on the TV only) and skip them for a few weeks; draw from
  much bigger archives (Bing and Wikimedia picture of the day for random past dates across all
  years, more Unsplash topics); refresh the pool in the background more often; report how often a
  photo repeats (`screensaver_repeat` counter) so the fix can be measured.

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
**Done 2026-12-21:** "New episode" on Simkl next-up cards from Simkl's public calendar (last 7 days). Hero still doesn't do new episodes.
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
- ~~**Dock position:**~~ **Done 2026-12-21 (next build, test on TVs).** (phone page too) user picks top bar (compact) or below the hero (current), on the phone page.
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
- Translate the phone setup page; let the user pick the UI language independent of the TV's.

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

## Settings overhaul (requested 2026-12-17, again 2026-12-23: "this is too much"; first big job after New Year)
Rework Launcher settings as a whole once the features settle: clear grouping and order, every
feature's toggle in one place (and on the phone page), consistent row types (switch, choice,
action), descriptions, search maybe, and the same polish everywhere (motion, focus, frosted panel).
Main point: far fewer rows. Smart defaults stay, rare options move behind "Advanced" or only to the phone page.
The 0.8.7 round only fixed scrolling (QR reachable), motion and the YouTube rows.

## Music screensaver rework (requested 2026-12-18)
New look (Oleg 2026-12-18): **no cover.** The background is made of the album
cover's colours: a few large, soft glows that drift slowly on black. Song + "Album, Artist" stay
bottom left, clock bottom right (same as today).
- **Colours:** 3–4 dominant/vibrant colours from the cover (androidx Palette), toned down so white
  text stays readable; fallback palette when there's no art.
- **Cover fetching** (only for the colours, so it must be reliable): media session art first, then
  Spotify's API when connected, then a public lookup (Cover Art Archive / iTunes) by artist + album;
  cache colours per album.
- **Glow count = the cover's colours** (Oleg 2026-12-18): one glow per distinct colour the cover
  really has (Palette swatches above a small share of pixels, near-duplicates merged), so a
  two-colour cover gets 2 glows and a busy one more (capped for performance, ~6).
- **Truly random placement:** positions, sizes and drift paths drawn uniformly over the whole
  screen from SecureRandom (OS entropy), new every track; no presets or hand-picked zones.
  Readability is handled by a soft dark scrim behind the text corners, not by moving the glows.
- Glow size/brightness can follow how much of the cover each colour covers.
- **No progress line** (tried 2026-12-20, Oleg: too much, not needed).
- **Transitions:** on a new track the old glows fade out while the new set fades in (~1.5 s), and the
  text fades.
- **Light on the TV:** glows pre-blurred once into a small bitmap (or drawn as radial gradients),
  then moved/scaled as layers on the RenderThread; no per-frame blur. Measure redraws on the TV.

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

## Custom icons (asked 2026-12-21)
Our own icon set instead of borrowed glyphs: Quick settings tiles, hero buttons, dock/All apps
system tiles (Settings, inputs, HDMI, PlayStation), weather. One consistent style (stroke weight,
corner radius matching the small-corners rule), drawn as vectors, light and dark. Today: Material
Design paths (Quick settings) and Simple Icons brand glyphs (dock).

## Other open items
- Baseline profiles in CI; All apps slide (~43 fps) to 60 fps (hero now holds still underneath; measure per screen in the reports, then next maintenance).
- Tests for Simkl/Spotify parsing and Nuvio links.
