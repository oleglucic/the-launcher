# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

# setl

A calm, light home screen for Android TV, with search, film pages, its own player and a screensaver.
Formerly "The Launcher", forked from `nielsvanvelzen/tv-launcher`. The name is **setl**, always lowercase, said "settle".
Package, class names, repo name, the action `app.thelauncher.tv.CONFIG`, the setup format `the-launcher-setup`, Simkl's `app-name=the-launcher` and the signing key **never change**: updates and sign-ins depend on them.

This repository is **public**.

## Read what your task needs, not everything
| For | Read |
|---|---|
| Why setl is the way it is. Before you design, write or build anything for it | `branding/guides/soul.md` (only on the laptop) |
| What is being built now | `ACCOUNTS.md` (accounts, profiles, phone page) |
| What was decided about the player and streams | `PLAYER.md` |
| How the app is put together | "How it is built" below, then the code |
| The original plan (modules, Room, WorkManager: never built that way) | `ARCHITECTURE.md`, only for its principles and speed targets |
| Setting up a TV, recovery, diagnostics over adb | `THE-LAUNCHER.md` |
| Ideas and what is planned | `ROADMAP.md` |
| Anything visible | `branding/BRAND.md` and `branding/guides/decisions.md` (only on the laptop) |
| Test scripts and how to drive a TV | `local/README.md` (only on the laptop) |
| The TVs, their quirks, Oleg's preferences | The project's memories |
| History, debloating | `tv-launcher-brief.md`, `device/` |

## Working with Oleg
- Short, plain messages. Say why for key decisions, and what was not tested.
- When he asks for one thing first, deliver that first and at once.
- Work in batches: no build for every small change, and keep working while a build runs.
- Research what Android, Jetpack and the service already offer before building something.
- Tell him before the next build. Merging to `master` and releasing need his yes, each time.
- Stop at ✋ checkpoints. Ask before debloating, account actions, deploying to Cloudflare, and anything that can't be undone.
- Agents only when he asks for them.

## How it is built
- One Gradle module, `app`, plus `baselineprofile`. **Our code is in `app/src/thelauncher/`** (package `app.thelauncher`), and our build settings are in `app/thelauncher.gradle`. `app/src/main/` (`nl.ndat.tvlauncher`) is upstream's: touch it as little as possible. Its `LauncherActivity` is removed in our manifest. `README.md` is upstream's too.
- `home/HomeActivity` is Home, and `home/LauncherModel` holds its state as flows. Search, title, player, settings and the picker are activities of their own.
- `home/Repos` holds one shared instance of each repository per process. Get them there, never make a second one. Koin is only upstream's.
- Storage is SharedPreferences and JSON files. `net/Http` is the small HTTPS helper.
- **Playing:** `StreamFinder` asks the addons and `TorBox`, `Ranking` orders the answers, `PlayerSession` tries them in order and moves on when one fails. `ProgressOutbox` sends progress to Simkl and MDBList.
- **Whose is it?** Anything stored belongs to a person or to the TV. A person's goes through `Profiles.prefs` / `Profiles.file`. Changing the person restarts the process.
- **A new setting** needs a row in `config/SettingsTable.kt`. Backup, adb, the phone page and the account all read that table.
- **The phone page** is one file, `assets/phone.html`, served by `SetupServer` and `PhoneApi`. It loads nothing from outside, and every sentence needs its Serbian one in the same file.

## Rules for the code
- **Stable first, then fast.** The weakest TV has about 900 MB of memory. Measure on a real TV.
- **Everything can be turned off,** and what is off draws, loads and keeps nothing.
- **Strong TVs get everything they can do,** weak ones the best possible fallback.
- **Every new or changed feature is wired into diagnostics** (`diag/Diagnostics.kt`) without being asked. Never log or report addresses, keys, titles or account names. TorBox and TMDB addresses contain keys.
- Texts through `L10n.tr`, in English and Serbian (both `l10n.xml`).
- Visible: only what is marked decided in `branding/guides/`. One white block = where the focus is. Never outlines. Corners 4 / 6 / 8. Movement only through `LauncherMotion`.
- `launcherFocus` stands after `tvClickable`. No key ever waits for an animation.
- Kotlin files have CRLF line ends: keep them.
- Simkl: never poll `/sync/all-items`; ask `/sync/activities` first.
- Nuvio, AIOStreams and Comet are GPL: read for facts, never copy code.

## Never in the repository, a build or a message
- Addon addresses, keys, tokens, keystores, setup files, home network addresses. Never print them either.
- `branding/`, `my-badges/`, `local/`, `translation-review.md`, `device/digitech-debloat-log.md`: they stay on the laptop. Film pictures and real badge logos belong to their owners.
- setl ships no stream sources and recommends no torrent finders. Only the user's own accounts and addons.

## Building and releasing
Nothing heavy on the laptop (8 GB): no Android Studio, no emulator, no local Gradle. It runs only git, gh, adb and python. GitHub Actions compiles and tests.
- Always `--repo oleglucic/the-launcher` with gh.
- Test build: `gh workflow run release.yml --repo oleglucic/the-launcher --ref <branch> -f version=0.8.14-test1`. About 4 minutes.
- Release: merge to `master`, then push a tag `v0.8.14`. The workflow builds, signs and publishes; write short release notes with `gh release edit`.
- TVs update by themselves to a **higher version number**. A test build of 0.8.14 does not update to the released 0.8.14.
- Scripts that run on the laptop need a timeout and must end. Never name one like a Python module (`copy.py` once started 1,600 processes and filled the memory).

## Tests
- App: `./gradlew :app:testDebugUnitTest`, one class with `--tests "app.thelauncher.profile.ProfilesTest"`. Only on GitHub, which always runs all of them.
- **Quick check:** `check.yml` compiles and tests every push that changes more than documents. Push and wait for it before asking for a test build.
- **A red test does not stop a release:** in `release.yml` the tests run beside the build. Look at the Tests job before tagging.
- Some tests read the source code: a setting, file or preference without an owner, or an unused setting, fails them.
- Account server: `node --test` in `account-worker/` runs on the laptop. One test: `--test-name-pattern="code"`.
- After bigger UI changes, run `baseline-profile.yml` on the branch. It commits the new profile itself.

## On the TVs
- Everything must be reversible. Put back every setting you change for a test.
- **Check that nobody is watching** before you touch one: what is in front, is something playing, when was the last key.
- Wake the TV and go Home before `adb install`. During the screensaver an install turns the TV off, and every install makes it jump to its last HDMI input for a moment, which can switch on a console.
- **Drive a TV only through `python local/tools/tv.py <tv> <command>`**, never with raw adb: it guards, waits and puts back. Start with `status`, end with `put-back`.
- Play tests under 30 seconds, so nothing reaches Oleg's Simkl. Don't rate or mark anything on his account.
- The guest TV gets no personal accounts.

## Commits
Say what changes for the user, in plain words. End with the attribution line the session gives you.
