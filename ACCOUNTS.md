# Accounts, profiles and the new phone page

Asked by Oleg on 30 December 2026. Branch `accounts`, cut from v0.8.13. Parts 1 to 5 are written. **The screens are decided (30 December) and are built in the order of `people.md`:** 1. names, picker, change, guest, waking; 2. people on the phone; 3. the lock and "only for you"; 4. joining a second TV. Each step is checked on a real TV before the next one. The server is not deployed, so the account is switched off in every build (`ACCOUNT_URL` is empty).
**Decided by Oleg on 30 December: everything belongs to the person.** Sources, TorBox and every key are never shared with anyone else on the TV. The guide is `branding/guides/people.md`; where it and this file or `accounts.md` disagree, it wins.
What each screen must show, and what the designer is working on: `branding/guides/accounts.md` (laptop only). The backend comes first; screens are built once they are marked decided.
**Proposed** below means Oleg hasn't confirmed it.

## Order
1. **Check for updates in settings** (small, asked separately): a row in "this TV" that asks now, and says "up to date", "getting 0.8.14", "ready, installs when the TV rests" or "can't reach the internet". `update/Updater.kt`: `checkIfDue` asks once a day; it needs a way to ask now that returns what happened. `settings/SettingsScreen.kt` already shows a waiting version
2. One description of every setting
3. Profiles on the TV
4. The account: locking, merging, joining
5. The server
6. The phone page's API, then the page

## 1. One list of settings (`config/SettingsTable.kt`)
One table: key, whose it is, secret or not, allowed values. `SetupBackup`, adb, the phone page and the account read it. A test fails when the code uses a setting that isn't in it, and when a secret isn't the person's.

| Belongs to | What |
|---|---|
| The person | Sources, TorBox, Simkl, Spotify, MDBList, TMDB, Unsplash, Translator: every key and address. Lists, history, ratings, dock, hidden apps, languages, how films play, badges, screensaver, weather place |
| The TV | HDMI, remote buttons, frame rate, PIN for the settings, updates, reports, how fast the line is |
| Secret, travels only when chosen | `tmdb_key`, `mdblist_key`, `unsplash_key`, `translator_key`, TorBox, Simkl. Addon addresses can hold keys too |
| Never travels | Spotify: its refresh token works once, so two TVs would sign each other out |

## 2. Profiles (`profile/Profiles.kt`)
- The first profile keeps the file and preference names from before, so nothing moves and an update can't lose anything. Others have their own (`simkl@<id>`, `profiles/<id>/…`). A new person starts from the defaults, nothing is copied
- One place decides the name (`Profiles`). Tests fail when something is stored without saying whose it is
- Changing the profile saves everything, writes who is next in one step, and starts the process again. Nothing of one person stays in memory for another, and none of their pages stays open
- **The change** (`WhoActivity`, `ChangeActivity`, `home/Welcome.kt`): the name stands on its line the whole time. Three hands draw it with the same code (`NameOnLine`): the names, a see-through window in a process of its own that ends the old process, and the new Home underneath. Each waits until the next one has drawn
- **The picker** shows the names, and behind them the film that person stopped: one small copy per person (`Stopped`), made while they are on the TV, never fetched by the picker
- **Names:** 20 letters, no two the same, "guest" and "gost" are taken. Someone alone has no name; the TV says "you"
- Progress still on its way is sent later with that person's own sign-in
- One profile: no picker, no cost. "Sign out and clear" is for the person in use
- **The guest** (`use:guest`) is never in the list, has nothing, and is wiped every time the app starts. The app ends itself when the TV sleeps with a guest on it, and **the last person is back** when it wakes, also after a power cut. A guest has quick settings, but not setl settings or updates
- **Ask when the TV wakes** (`ask_on_wake`, the TV's, off, only with two or more): the names are already there when the picture comes, and Home shows nothing until someone is chosen
- The first person must be removable too (step 2 and 3): `remove` still refuses the empty id
- Android's own "Watch Next" rows can't be separated by person: only the first profile sees them
- Over adb, for tests: `--es profile list | new:<name> | call:<place>:<name> | use:<place> | use:guest | remove:<place>` over adb

## 3. The account (`account/`)
One account is **one person's**, not one TV's. `Locks` (locking), `Setup` (merging), `Account` (keeping TVs in step, tested with a pretend server), `AccountHere` (what it means on this TV), `WebVault` (the server).
- A TV that is offline keeps the time of each change, so an old change can't undo a newer one
- Keys and sign-ins travel only when that is turned on. Off again: they leave the server, no TV loses its own
- Signing out by hand signs out all TVs of the account. A sign-in that the service itself ended doesn't
- Dock and hidden apps don't travel: other TVs have other apps
- Joining a TV where somebody already has a setup adds a new person and replaces nothing
- 32 random bytes made on the TV, kept in a no-backup file. HKDF-SHA256 makes three things of it: the address on the server, the proof of access, and the AES-256-GCM key. The server gets the first two and the locked setup, never the key
- The setup is one document: each setting with its value and when it changed. Two TVs merge setting by setting, the newest wins, and a deleted value stays as "deleted" so it doesn't come back. Merging is one pure function with tests, also for TVs with a wrong clock
- Saved with the version it was based on. If the server has a newer one: fetch, merge, send again
- When: after a change (a few seconds later, together), when Home comes back and the last look is older than 15 minutes. No polling, nothing at all when off
- **Joining:** 8 signs out of 32 (no 0, O, 1, I). PBKDF2 makes a lookup name and a key from them, the id is stored under that, locked, once and for 10 minutes. The server allows few tries
- Leaving, removing a TV (new id for the rest), deleting everything online
- The settings file from the phone page stays, for people who don't want an account

## 4. The server (`account-worker/`, not deployed)
A second Cloudflare Worker with its own database, apart from the reports, so anonymous reports can never be linked to an account. It keeps only: address, hash of the proof, locked setup, version, date. Limits on size and tries, and accounts unused for a year are deleted. **Creating the database and deploying need Oleg's yes.**

## 5. The phone page (`assets/phone.html` and `settings/PhoneApi.kt`)
One file without anything from outside: home, watching, people, sources, services, look, this TV. English and Serbian, after the TV's language; a test fails when a sentence has no Serbian one. Not on it yet, because they need step 3 and 4: the lock, "only for you", joining, one setup for all TVs. TorBox, Simkl and Spotify are connected and signed out on the TV only.
A source can rest: it stays in the list and isn't asked (`resting_addons`). `settings/SourceList.kt` reads and writes all of someone's sources as one list.
Anybody can be removed, the first person too, but not who is on the TV now and never the last one.
Only for the person who is on the TV now. Of a source it tells the server's name, never the address.
Every change is sent by itself, one setting at a time. The page says "sending", "on the TV" or "waits for the TV". Keys are never sent back to the phone, only "connected". `SetupServer` protects it with the key from the QR code; anyone who can open setl settings can read that code, so a PIN matters on a TV for guests.

## Tests before anyone else uses it
- An update from v0.8.13 keeps sign-ins, history and continue watching
- Two profiles: nothing of one is visible to the other, also after the TV restarts in the middle of changing
- Two TVs change different settings, and the same one, with and without internet
- Wrong, used and old codes. The server's database holds nothing readable
- Memory and cold start with the account off: the same as v0.8.13

## Diagnostics
Count joins, merges, conflicts, failed sends, profile changes and how long they take. Never the id, a code, a name or a value.

## Decided since
- **A lock of six arrows** instead of a PIN, off by default. Where it has to stand: `people.md`. Not built yet
- **Joining brings the person.** Whoever is on that TV stays, and nothing of theirs changes. The code does this already; nobody can reach it before the server exists. Not built yet: the question when the name is already there
