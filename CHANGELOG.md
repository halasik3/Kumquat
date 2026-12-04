# Changelog

A release is published from GitHub → Actions → Build APK → Run workflow (on `main`, with "Publish this build as a release" ticked), or by pushing a version tag (`v1.0.1`). Its notes are that version's section below.
Every push to the development branch also updates the rolling `latest` pre-release, which the
in-app updater follows.

## [Unreleased]

### Improved
- Compress a .nup checks each picked file first, from its table of contents only, and says how much of it can
  still be compressed: "Already compressed — nothing to gain" (skipped), "Not compressed", or "Partly compressed"
  (e.g. an update added uncompressed with Edit). Files over the size cap that stay uncompressed on purpose are listed too.
  A queued job checks again before it starts, so the same file queued twice isn't rewritten for nothing.
- Edit a .nup / .nsz shows the same line for a picked .nup.

## [1.0.2] — 2026-12-04

### Improved
- The app points to updating a Switch 2 .nup (Edit a .nup / .nsz → Add a dump folder) in the Repack tips,
  the Dump folder and Edit tiles, and both tools' guides.
- The Edit guide says the base game file is only needed for updates from NSP / NSZ / XCI files.

## [1.0.1] — 2026-12-04

### New
- Eden installs and Clean up: Eden's NAND moved elsewhere (e.g. an SD card, Eden's NAND location setting)
  is found from Eden's config; the NAND is read by its path, keys and ticket saves from where Eden keeps them.
- Step 1 status: games (NAND), title keys, tickets — found where, or what to do.
- Eden's game / external content folders can be added to Settings → Other folders to search in one tap.
- Settings → Title keys: your console's title.keys, used by every tool.

### Improved
- Updates / DLC without a readable title key (none found, or a personalized ticket) are marked, left out
  of builds with the reason, and no longer fail a job after minutes.
- Read Eden logs where the NAND, keys and tickets came from.
- Eden installs → Add title keys keeps the keys.

## [1.0.0] — 2026-12-03

First release as **Kumquat** (formerly NSZ Tool, a fork of ArticunoFruna's nsz-to-nsp-android).

### Added
- **Repack → Eden installs**: updates and DLC installed in Eden (any flavour or yuzu-family fork) back
  out: only the updates and DLC as NSZ / NSP (one file per game or one each, optionally removed
  from Eden as each file is written), or packed with the base game into one `.nup`. Update / DLC
  files from outside Eden can go in too, and the game's files found in your folders are offered.
- **Repack → Game files → .nup / .nsz**: one game's NSP / NSZ / XCI / XCZ into a compressed `.nup`
  (Peanuts Native's own importer), an Eden `.nsz` with game, update and DLC in one file, or both.
- **Repack → Dump folder → .nup** for BananaNative, freeing space as it packs.
- **Repack → Edit a .nup / .nsz**: add an update or DLC (from NSP / NSZ / XCI / XCZ files, or — to a
  `.nup` — from another `.nup` or a Switch 2 dump folder, no base game file needed), remove packages; a `.nup` in place, an
  `.nsz` through a work `.nup`. Renames the file to match what's inside.
- **Queue**: every job — conversions and all Repack tools — waits in one list and runs top to bottom in the background
  with a notification. Line up many at once: several games in Game files (sorted by game), several
  dump folders, several `.nup` files to compress, several Eden games. Jobs can be stopped, moved up
  and their log read.
- **History**: finished, failed and stopped jobs with their logs to read, copy, share or save;
  cleared when the app is closed.
- **Repack → Convert files**, several files at once: a `.nup` into one `.nsz` for Eden (game with its
  update built in, DLC inside); a game file into a `.nup`; `.nsp` ⇄ `.nsz`, `.xci` ⇄ `.xcz`.
- **Repack → Compress a .nup**: in place when there's no room for a copy; resumable.
- **Clean up**: finds files already inside a `.nup`, older updates, duplicates, and Eden installs
  you no longer need — including Eden updates / DLC of games that are gone — grouped by game: tick a whole game (half tick when only some are on) or open it. Risky ones are never pre-ticked; Eden DLC comes with a warning.
- Before a `.nup` is built (Game files, Eden installs, Convert files), a popup checks the games. **Supported**:
  a Switch 1 game on Peanuts Native's list, or a Switch 2 game BananaNative has verified.
  **Experimental**: a Switch 2 game BananaNative has a profile for but hasn't verified — built as `.nup`
  unless you switch it. **Not supported**: no game profile for native play — built as `.nsz` for Eden
  unless you switch it. "Queue all games" lists every game for a yes first.
- **Eden installs → Queue all games** uses update / DLC files from your folders too, offers each game its
  newest update that matches its native game profile (or one you pick from disk, or Skip), and offers to remove the updates / DLC of games that are gone (not in
  Eden, not in your folders).
- **Setup**: All files access and your Switch 1 / Switch 2 game folders, used by every tool.
- **Game list check** against Peanuts Native's and BananaNative's supported versions.
- **Updates in the app** from signed builds (Settings → Updates).
- New name, icon and handheld-friendly look.

### Changed
- App ID is now `app.kumquat` and builds are signed with a fixed key: install once
  next to NSZ Tool, then uninstall NSZ Tool.
