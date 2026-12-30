# Accounts, profiles and the new phone page

Asked by Oleg on 30 December 2026. Branch `accounts`, cut from v0.8.13. No code is written yet.
What each screen must show, and what the designer is working on: `branding/guides/accounts.md` (laptop only). The backend comes first; screens are built once they are marked decided.
**Proposed** below means Oleg hasn't confirmed it.

## Order
1. **Check for updates in settings** (small, asked separately): a row in "this TV" that asks now, and says "up to date", "getting 0.8.14", "ready, installs when the TV rests" or "can't reach the internet". `update/Updater.kt`: `checkIfDue` asks once a day; it needs a way to ask now that returns what happened. `settings/SettingsScreen.kt` already shows a waiting version
2. One description of every setting
3. Profiles on the TV
4. The account: locking, merging, joining
5. The server
6. The phone page's API, then the page when its design is decided

## 1. One list of settings
Today the keys are in `LauncherConfig.EXTRAS`, `SetupBackup` and three lists of exceptions. Make one table: key, whose it is (person, TV, shared), secret or not, allowed values. `SetupBackup`, the phone page, the account and "whose setting" all read it. A test fails when a key is missing from it.

| Belongs to | What |
|---|---|
| Person | Simkl and MDBList sign-ins, catalogues and lists for Home, spoilers, languages of sound and subtitles, hidden shows, watched lists, history |
| Shared by the user's TVs | Sources, badges, screensaver, weather place, how the player behaves |
| One TV | Dock, hidden apps, HDMI, remote keys, PIN, frame rate, reports |
| Secret, travels only when chosen | `tmdb_key`, `mdblist_key`, `unsplash_key`, `translator_key`, TorBox, Simkl. Addon addresses can hold keys too |
| Never travels | Spotify: its refresh token works once, so two TVs would sign each other out |

## 2. Profiles (proposed)
- The first profile keeps today's file and preference names, so nothing moves and an update can't lose anything. Others get their own names (`simkl@<id>`, `profiles/<id>/…`)
- One place decides the name (`Profiles`); every repository asks it when it's created. Personal stores today: preferences `simkl`, `hero`, `spotify`, hidden shows, `kept_at`, hero taste, and the files `watch_history.json`, `progress_outbox.json`, `simkl_*.json`, `hero_catalog.json`. Personal keys inside `config` need their own store
- Changing the profile starts the process again. Repositories live as long as the process (`Repos`), and nothing of one person may stay in memory for another
- Progress already on its way for one person must be sent with that person's sign-in, also after the change
- One profile: no picker, no cost. "Sign out and clear" clears the profile in use, and TorBox for the TV

## 3. The account (proposed)
- 32 random bytes made on the TV, kept in a no-backup file. HKDF-SHA256 makes three things of it: the address on the server, the proof of access, and the AES-256-GCM key. The server gets the first two and the locked setup, never the key
- The setup is one document: each setting with its value and when it changed. Two TVs merge setting by setting, the newest wins, and a deleted value stays as "deleted" so it doesn't come back. Merging is one pure function with tests, also for TVs with a wrong clock
- Saved with the version it was based on. If the server has a newer one: fetch, merge, send again
- When: after a change (a few seconds later, together), when Home comes back and the last look is older than 15 minutes. No polling, nothing at all when off
- **Joining:** 8 signs out of 32 (no 0, O, 1, I). PBKDF2 makes a lookup name and a key from them, the id is stored under that, locked, once and for 10 minutes. The server allows few tries
- Leaving, removing a TV (new id for the rest), deleting everything online
- The settings file from the phone page stays, for people who don't want an account

## 4. The server (proposed)
A second Cloudflare Worker with its own database, apart from the reports, so anonymous reports can never be linked to an account. It keeps only: address, hash of the proof, locked setup, version, date. Limits on size and tries, and accounts unused for a year are deleted. **Creating the database and deploying need Oleg's yes.**

## 5. The phone page
Every change is sent by itself, one setting at a time. The page says "sending", "on the TV" or "waits for the TV". Keys are never sent back to the phone, only "connected". `SetupServer` protects it with the key from the QR code; anyone who can open setl settings can read that code, so a PIN matters on a TV for guests.

## Tests before anyone else uses it
- An update from v0.8.13 keeps sign-ins, history and continue watching
- Two profiles: nothing of one is visible to the other, also after the TV restarts in the middle of changing
- Two TVs change different settings, and the same one, with and without internet
- Wrong, used and old codes. The server's database holds nothing readable
- Memory and cold start with the account off: the same as v0.8.13

## Diagnostics
Count joins, merges, conflicts, failed sends, profile changes and how long they take. Never the id, a code, a name or a value.

## To decide by Oleg
- Is the split between person, shared and TV right?
- Guest profile that remembers nothing: wanted?
- Ask who is watching when the TV wakes: off by default, right?
