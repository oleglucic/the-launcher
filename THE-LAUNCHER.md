# The Launcher: setup, updates and recovery

Custom Android TV launcher for Oleg's TV (Vestel / Android 14), forked from
[nielsvanvelzen/tv-launcher](https://github.com/nielsvanvelzen/tv-launcher) (GPL-3.0).
Connect first: `adb connect 192.168.0.32:5555`.

## Install / update
- **Automatic:** the launcher checks GitHub Releases once a day and installs a newer version the
  next time you open an app (SHA-256 verified, same signing key required).
- **Manual:** download `launcher-X.Y.Z.apk` from Releases, then `adb install -r launcher-X.Y.Z.apk`.
- Rollback = publish a new release with a higher version (Android refuses downgrades).

## One-time TV setup (already done on this TV)
```
adb shell appops set app.thelauncher.tv REQUEST_INSTALL_PACKAGES allow                         # self-updates
adb shell cmd notification allow_listener app.thelauncher.tv/app.thelauncher.media.MediaListenerService   # Now Playing
adb shell pm grant app.thelauncher.tv android.permission.READ_TV_LISTINGS
adb shell cmd role add-role-holder android.app.role.HOME app.thelauncher.tv
adb shell cmd package set-home-activity app.thelauncher.tv/app.thelauncher.home.HomeActivity
adb shell pm uninstall -k --user 0 com.google.android.tvlauncher                               # stock launcher removed (user 0)
```
Personal settings (addon URL, catalogs, TMDB key) and Simkl/Spotify sign-in: **All apps →
Launcher settings**, scan the QR with a phone. They are stored on the TV only.

## TizenTube as YouTube (and the remote's YouTube button)
**Launcher settings → YouTube → Show TizenTube as YouTube** (on by default): TizenTube gets
YouTube's name, logo and banner everywhere in the launcher, and the remote's YouTube button opens it.

The button needs the launcher's key remapper (an accessibility service). Allow the launcher to switch
it on by itself, once per TV:
```
adb shell pm grant app.thelauncher.tv android.permission.WRITE_SECURE_SETTINGS
```
Then **YouTube button → OK → press the YouTube button** on the remote: it's learned and works at once.
Without the adb grant, OK opens Android's Accessibility settings to switch "The Launcher" on by hand.
Turning the setting off shows TizenTube as itself and switches the remapper off.

By adb instead: `--es youtube_key <code>` / `--es youtube_camouflage off` on the CONFIG broadcast.

## Weather location
Found automatically: Wi-Fi location first (grant once, no prompt on the TV), then the internet
address. Pick another place on the phone setup page. Grant / undo:
```
adb shell pm grant app.thelauncher.tv android.permission.ACCESS_COARSE_LOCATION
adb shell pm revoke app.thelauncher.tv android.permission.ACCESS_COARSE_LOCATION
```

## Screensaver
The Launcher's screensaver (every photo rises and sets: photos from Bing, Reddit, Wikimedia and optionally Unsplash,
and/or catalog art, chosen on the phone page; album art while
Spotify plays). Turn on / back to Google's:
```
adb shell settings put secure screensaver_components app.thelauncher.tv/app.thelauncher.screensaver.LauncherDream
adb shell settings put secure screensaver_components com.google.android.backdrop/.Backdrop
```
Preview now: `adb shell cmd dreams start-dreaming` (any key ends it).

## Diagnostics (local only)
The launcher keeps a rolling log and daily summaries (start time, memory, smoothness, crashes,
network failures and answer times, why the app stopped, feature use) and one record per film played
(quality, streams tried, stalls, sound, what went wrong when; never which film) on the TV for 30 days.
Nothing is sent anywhere. Get them via the
phone page (this TV → save a health report), or over adb:
```
adb shell am broadcast -a app.thelauncher.tv.CONFIG -n app.thelauncher.tv/app.thelauncher.config.ConfigReceiver --es diagnostics export
adb pull /sdcard/Android/data/app.thelauncher.tv/files/diagnostics.json
python reports-worker/read-reports.py --file diagnostics.json --films
```
New code only has to count things (`Diagnostics.count` / `timing`): what the player, stream search,
subtitles and network count lands on the film's timeline by itself.

### Anonymous reports (opt-in)
Off on every TV until switched on in Launcher settings → Privacy. Then the launcher sends crash
reports and one daily summary with how films played (no keys, titles, history, location or log text;
after a film also the day so far, at most every two hours) to our own
Cloudflare Worker (`reports-worker/`, address and key in the `REPORTS_URL` / `REPORTS_KEY` secrets).
Without them the setting shows "not set up".

## Recovery (if Home breaks or the TV shows a blank screen)
Built in: if Home crashes twice within 5 minutes it opens in **safe mode**, a plain list of apps
with "Try normal Home again". The self-updater keeps running there, and installing a new version
leaves safe mode automatically. Crashes are logged under the `CrashGuard` tag (`adb logcat -s CrashGuard`).
Android itself may drop the Home choice after repeated crashes; if the stock launcher picker or a
blank screen appears, re-select ours:
```
adb shell cmd package set-home-activity app.thelauncher.tv/app.thelauncher.home.HomeActivity
adb shell cmd role add-role-holder android.app.role.HOME app.thelauncher.tv
```
Bring the stock launcher back instead:
```
adb shell cmd package install-existing com.google.android.tvlauncher     # bring the stock launcher back
adb shell cmd package set-home-activity com.google.android.tvlauncher/.MainActivity
adb shell cmd role add-role-holder android.app.role.HOME com.google.android.tvlauncher
```
If adb isn't reachable: Settings is still reachable from the remote's settings button; last resort is
a factory reset (everything removed with `--user 0` comes back).

## Debloat
See `device/debloat-log.md`; undo everything with `.\scripts\restore.ps1`.

## Syncing with upstream
```
git fetch upstream && git merge upstream/master   # our code lives in app/src/thelauncher + app/thelauncher.gradle
```
