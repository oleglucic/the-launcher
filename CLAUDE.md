# The Launcher

Custom, lightweight Android TV launcher for Oleg's VOX TV (Android 14), forked from `nielsvanvelzen/tv-launcher`.

Before doing anything, read:
1. `tv-launcher-brief.md`: what to build, design rules, motion, phases, and the ADB debloat guide (Appendix A).
2. `ARCHITECTURE.md`: modules, data flow, background jobs, CI/CD, self-updates, lightweight rules, milestones.
3. `design/`: reference screenshots of the agreed design (home idle, dock focused, music playing, video paused, all apps). Sample titles, artwork and icons are placeholders.

Before changing anything visible, read `branding/BRAND.md` (kept on the laptop, not in the repo).

Ground rules:
- Stop at every ✋ checkpoint in the brief and wait for Oleg's OK.
- Nothing heavy on the laptop (8 GB RAM): no Android Studio, no emulator, no local Gradle builds. Builds run in GitHub Actions; the laptop only runs git, GitHub CLI and adb.
- Everything on the TV must be reversible. Ask before debloat batches, account actions and anything irreversible.
- Performance comes first. Measure on the real TV.
- Keep explanations short and say *why* for key decisions.
