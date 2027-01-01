# Player, search and info pages: agreed design

Agreed with Oleg on 22 December 2026. Feature freeze 28 December, only testing and fixes on 29-30, release by the 30th.
Built for any TV: it has to check itself on hardware we never tested.

## From Play to picture

1. **Find.** Ask every stream addon the user added, all at once. Merge duplicates, field by field. Nobody is waited for and nobody is left out: with every answer the list is ranked again, for up to a minute, also while the film already plays. Play takes the best one known at that moment and waits (up to 20 s) only while there is nothing TorBox has confirmed: an addon's own link is often a short "not ready yet" clip, so it comes last. RemuxDB (open, no key, only the IMDb number is sent, can be turned off) says what is really inside the files: it beats the names.
2. **Check.** TorBox says which releases are ready (cached).
3. **Rank.** What the TV can decode, measured speed (a stream should need at most about 60% of it), sound and language. Sharpness first, then HDR on a TV that shows it (worth more than a bigger file, unless it is starved: under about 3 Mbit/s at 1080p it counts nothing, full from 6; viewing tests say so), sound the TV can really play (Atmos, disc sound, 5.1), data rate, source, and who made it (the lists of TRaSH Guides). 4K surely without HDR comes after 1080p with it; together these never outweigh a step in sharpness.
4. **Play.** Best first, the rest as fallbacks, continuing at the same position.
5. **Improve.** When a late answer brings something clearly better (a step sharper, or real sound instead of stereo) in the first 3 minutes, it takes over at the same moment of the film.

Fast and steady beats maximum quality. Target: picture within 5 s.
Opening an info page already does steps 1-3. Nothing is added to the TorBox account until Play is pressed.

## Decisions

| Topic | Decision |
|---|---|
| Ready or not | Only TorBox decides, never the addon's label: also for links, when they name their release. Links that can't be checked come last, and one far shorter than the film is dropped |
| Stream addons | None built in, no list of torrent finders. "Add addon" on the phone page takes any link; "Browse" shows Stremio's public catalogue with credits. "Copy setup to a TV" can carry them over. Best without a debrid key: they only supply release ids; merging, the ready check and the choice are ours. Torznab services (Prowlarr, Jackett) work too, when they say which film a release is |
| Debrid | TorBox first (needs a paid plan: the free one has no API access). Other services and Usenet later |
| Hidden by default | Cinema recordings, 3D, AI upscales, anything the TV can't play. A setting shows them |
| DTS only | Stays listed, never picked automatically when the TV can't play it |
| Nothing ready | TorBox prepares the best well-seeded release by itself, one per title, only after Play. No progress in 10 min: the next one |
| While preparing | "Getting it ready" with progress on the button. A small notice on Home when ready. Never starts by itself |
| Play | Always resumes. Holding Play opens a menu: Start over, Other versions, Open in Nuvio |
| Who gets Play and Info | Our player and info page everywhere once TorBox is connected. TVs without TorBox work as before |
| End of episode | Card with what comes next, from the credits on (IntroDB knows when; else the last 15 s, for a film 90 s). An episode counts down 10 s; the next film of the same series (needs the TMDB key) waits for OK. Back cancels. The Next button exists only when something follows |
| Skipping | "Skip intro / recap" on the picture for 10 s, then in the controls; credits only when a scene follows them. Times from IntroDB (free, only the IMDb id is sent); times that can't fit the file are ignored. Setting: button, by itself (never credits) or off |
| Watch history | On the TV, plus every connected service (Simkl, MDBList; Trakt once it has an app id). Each pause and stop is written to the TV first and stays queued until the service confirms it. Reported after 30 s of playing; watched from 90 % |
| Sign out | "Sign out and clear" removes the TorBox access, the stream addons (their links can hold the same key) and the watch history, and turns the player off |
| TorBox cleanup | Setting: remove what the launcher added, 30 days after last watched. Never what the user added |
| Languages | Audio and subtitle languages in settings. New users: TV language, subtitles only when the audio is in another language |
| Subtitles | Inside the file first, then Stremio's OpenSubtitles service (no key; check that other apps may use it), then addons. Size and timing adjustable. One drawing for the file's and the internet's: light letters with a soft shadow, and every voice looks the way it sounds (two people apart, sounds small, songs between two lines). When unsure, an ordinary line. Can be turned off in the player's subtitle list. Picture subtitles, more than four lines at once and a caption style set in Android keep the player's own drawing |
| 24 fps matching | Automatic only without a black screen; a setting forces it |
| 4K | Used when the TV says it can decode it and the speed is at least twice what the file needs. Dropped frames in the first minute: 1080p at the same spot, for this film only |
| Internet drops | Play what's buffered, then the film's white logo and "no internet. the film goes on when it's back." It looks every 10 s, later once a minute, and never gives up while the player is open; the place is kept at once |
| Memory | During a film Home drops its artwork and background work pauses |
| Speed | Sources, TorBox and the speed test run side by side, and nobody waits for the speed test once one is known. A source that answers late is kept, not asked again. The releases of the last 60 titles stay on the TV (ids and names; links of sources that give nothing else for one day), so Play only asks TorBox what is ready. The sources are asked the moment a details page opens, beside the details. Resting on a Continue watching card looks ahead, like opening a details page. A link is made ahead only for what is already in the account |
| Watched by hand | Films: the eye on the details page. Series: the eye (all), hold a season, hold an episode (also "up to here"). Counts on the TV at once and reaches every service through the same queue as progress. On Simkl a film marked as not watched leaves the lists |
| Hold in Continue watching | Details, watched, not watched (a started one goes back to the beginning, "Next up" takes back the episode before), remove from the row, hide the title |
| Library | My list (saved for later), Watching and Watched above the posters in search: Simkl's lists and this TV's own history. Everything is read once, then only what changed. A setting turns it off |
| Badges | Only what this TV plays: Dolby Vision with an HDR10 layer shows as HDR on a TV without it, disc sound as its 5.1 track. Own pictures by link or as a file on the phone page (the list format of Fusion and Nuvio); the launcher ships and suggests none, because the companies' logos are theirs |
| Own rating | A star on the details page while signed in to Simkl: ten stars, OK saves, "No rating" removes. Simkl marks a rated film as watched if it was on no list |
| Voice search | A Speak key above the letters, only on TVs with a speech service (the VOX has none: no microphone, Google's app removed). Uses the TV's own "speak now" screen, so no microphone permission |
| Search | Lies above Home as All apps lies below: Up from the top row slides it down, Back (or Down past the letters while nothing is typed) slides it away. No icon. Capital letters on the left, posters on the right updating while typing, popular titles before typing, phone typing by QR. Remote's search button if the TV allows it. Films and series now; people, voice, YouTube and Spotify later |
| Loading | The film's darkened picture with its logo gently breathing; fades into the film. No "resuming" text, no progress line |
| Player controls | Name top left (no logo), "Ends at" top right, timeline, under it on one line the time, small icons (Audio, Subtitles; for series also Start over and Next episode; the name slides out to the right on focus) and the time left. OK on the timeline plays and pauses, so there's no button or mark for it |
| Subtitle list | Languages only: the user's own and the file's, then "Other languages" with everything found online (looked up for every film once it runs). They slide up while the controls are on screen. OK picks the best version (inside the file first, then online) and times it by itself. Holding a language lists its versions and manual timing. The pick stays for the next episode |
| Refused sound | Some TVs say they take DTS-HD and then refuse it (the VOX). The same film goes on at once with the plain DTS inside it or decoded sound; only a film without any playable sound is swapped |
| Changing to a better version | A second player opens it silently 12 s ahead, stops at a picture that stands on its own, and takes over when the film gets there. With two video decoders its picture is already there; with one, the last picture stays while the decoder starts. Never when the user picked a version or a sound track, when the length differs by more than 1.5 s, when memory is low or while the film has too little in store. If anything goes wrong the film just goes on. One setting turns it off |
| Longer cuts | Extended, director's, final and uncut versions are told apart by their name and, when RemuxDB knows it, their real length: that decides. The usual cut comes first (a setting turns that around); the list says which cut each one is. Going on with a started film prefers the cut it was started in, and so do the fallbacks. For series only the names count |
| Strong TVs | The store for the film grows with the memory the TV gives an app: 24 MB to 160 MB, up to 2 minutes ahead |
| Sound and picture | Dolby and DTS go to the TV untouched, and its store for them is small (about 170 ms on the VOX). After a stutter that emptied it, the player opens a new sound channel by itself: Android would go on with the old one, whose clock no longer fits the picture. Reports count it as `sound_renewed` |
| Seeking | The film's own picture follows (Media3 scrubbing mode; no online service offers preview pictures). OK takes the place at once, Back returns to where it was. Can be turned off for slow internet |
| Pause screen | After 4 s: name, episode, picture and sound badges, short text over the dimmed picture |
| Language lists | Only the language and what tells two apart (SDH, commentary, 5.1, Atmos). Release names never show; "Try another version" steps through the rest |
| Subtitle timing | Downloaded subtitles are compared with one made for this very file (by its fingerprint or release name), else with the file's own subtitles as they go by, and moved into place. Unsure = left alone. Can be turned off |
| Content warning | Age rating (TMDB) and "violence, nudity…" (IMDb visitors' votes through Tiffara's free API, unofficial) top left for 7 s. Fails silently, can be turned off |
| Details page | Age rating, IMDb score (Rotten Tomatoes and Metacritic with an MDBList key), what Play would start (4K, Dolby Vision, Atmos, 5.1; glides in once it's known), time left above the progress bar, the other films of the same series. The story in two lines: of all the texts TMDB has in the user's language, the fullest one that fits. About, at the bottom, has the longest text and up to twelve facts (makers, writers, music, dates, studio, language, budget, awards) |
| Titles | Cinemeta is the base (no key). With a TMDB key, TMDB fills in what Cinemeta lacks: roles and photos of the cast, similar titles, original language, Serbian text, better pictures, episode texts |
| Next episode | Play and the episode list agree: where it was left, else the one after the last episode watched here or on Simkl, else the first. The list never moves by itself while someone is choosing in it |
| Poster menu | Holding OK on a poster in search or under More like this slides a menu out of its right side (left at the edge), over its neighbours: Play or Resume, Details, My list, watched. A title is only taken off My list when that loses no history or rating on Simkl |
| Info page | Backdrop, logo, description, rating, cast, Play or Resume, trailer, My list, seasons and episodes, similar titles as posters, the film series as wide cards (the picture, darkened, with the logo; so are similar titles without a poster) |

Nothing is remembered about a TV's failures: every film is judged fresh, and a failed stream is skipped only while that film is being watched. One bad file or a slow evening must not hold a TV back.

Everything can be turned off, and what is off costs nothing. Links and tokens never reach logs or reports.

**What a film leaves behind** (`FilmLog`, `LegWatch`): one record without its title. How long it took to find and start, every stream tried (promised and real quality, decoder, how the sound went out, stalls, dropped pictures, sound running dry, the clock jumping against real time, memory, heat, speed) and a timeline of what happened when. Media3 does the counting (`PlaybackStatsListener`). Kept every minute, so a TV switched off at the wall still tells most of it.

## Measured on the VOX (0.8.12-test1, 22 December)

- Broken first link: dropped, next film decoding about 1.8 s later.
- Film time matches real time. A skip inside the buffer takes under 1 s; outside it, as long as the server needs.
- H.265 1080p at 25 Mbit/s: 300 frames, 1 dropped.
- H.264 level 5.1 is refused by the decoder at once; ordinary H.264 opens. File names don't say the level, so fallback must stay instant.
- About 131 MB for the whole app while playing, 229 MB still free.
- Waking the TV makes its firmware open live TV a few seconds later, which takes the video decoder. A decoder lost while we're not in front is not the stream's fault.

## Still open

- 0.8.12-test2 checked on the VOX: search, info page, play, skip, subtitle list, resume. Not tested yet: progress reaching Simkl, series and next episode, preparing, a full film, 4K and surround.
- 0.8.12-test3 checked on the VOX: search above Home, details page, loading, content warning, controls, pause screen, HDR picture, audio and subtitle lists, Simkl accepting progress. Found: DTS-HD refused by the TV, pause screen shown while changing streams (both fixed for test4). Not tested yet: next episode, preparing, a full film, 4K, surround.
- 4K and HDR are untested: the VOX can't show 4K.
- Long films, surround sound, real releases with many tracks.
