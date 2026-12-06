# Changelog

A release is published from GitHub → Actions → Build APK → Run workflow (on `main`, with "Publish this build as a release" ticked), or by pushing a version tag (`v1.0.1`). Its notes are that version's section below.
Every push to the development branch also updates the rolling `latest` pre-release: test builds, installed by hand.
The in-app updater only offers published version releases.

## [Unreleased]

### New
- Updates without the base file. When a .nup is built or edited with an update, Kumquat saves a small index of that update
  (made from the update file alone). A later update then takes the base data it needs straight out of the .nup: Edit checks
  first that the .nup holds all of it, and every byte is checked against the new update's own hashes while building. For a
  .nup you already have, pick the update file it was built with once in Edit — or keep it in your folders: Kumquat indexes it
  on its own. The Library shows which .nups can take updates without the base.

### Improved
- The screen stays on while jobs run and Kumquat is open.
- The queue card's progress has fixed places — step and percentage, then the amount or file and the time left — so nothing
  jumps or flickers; the time left follows the speed of the last minute or so.

### Fixed
- The queue card showed only a moving bar for most jobs: building from game files or Eden, Edit, Compress, Dump folder,
  converting to and from .nsz. It now shows the real progress — what's being done, how far (e.g. "Writing game data ·
  3.1 GB of 9.4 GB"), and roughly how long is left.
- The Queue tab's offer card said "Newer content found", though it can offer an older update (the one Peanuts Native /
  Banana Native supports). It now says "An update or DLC found for a .nup" and explains which update it offers.

## [1.0.5] — 2026-12-05

### Fixed
- Update found offered only the newest update. For a game with a Peanuts Native / Banana Native profile it now offers the
  version that profile supports, even when it's older than the .nup's (e.g. Xenoblade Chronicles 3: 2.2.1, not 3.0.0),
  and offers no update when the .nup already holds that version. Edit unticks the .nup's other update.

## [1.0.4] — 2026-12-05

### New
- Library tab: every .nup / .nsz in your folders with its icon, update, DLC, size, where it is (phone storage or SD card),
  compression and support in Peanuts Native (Switch 1) / Banana Native (Switch 2). Filters for
  not compressed, other version and update found; Edit and Compress open with the file already picked.
- Update found: on start and after each job, Kumquat looks for newer updates and DLC in your folders for the .nups you
  have. The Queue tab and the Library offer them; "Add update x.x.x" opens Edit with the new files added and the older update
  unticked — nothing changes until you queue it. "Not now" hides that offer.
- Game icons, read from the games' own files, in the Library, Clean up, Compress and Edit.

### Improved
- Controller: L1 / R1 switch tabs; more rows can be selected with the D-pad.
- The compression size limit sits right above "Add to the queue" in each tool that uses it, as the last choice.
- Every guide and tip bubble starts closed.
- Library: a .nup counts as partly compressed only when compressing it would really gain (500 MB or 15 %).
- First start: three pages instead of four (prod.keys picked on the page that explains it).
- After an Eden build, the free-up-space popup can also delete the base game file the .nup / .nsz was built from (off by default).

## [1.0.3] — 2026-12-05

### Improved
- Compress a .nup checks each picked file first: what's still uncompressed (from its table of contents) and, from a
  small sample (about 16 MB read), roughly how much compressing would save. At least 500 MB or 15 % of the file: queued.
  Less: listed with a tick box, compressed only if you tick it — the whole file is rewritten for that gain. Already
  compressed: skipped. Files over the size cap that stay uncompressed on purpose are listed too. A queued job checks again before it starts, so the same file queued twice isn't rewritten for nothing.
- Edit a .nup / .nsz shows the same line for a picked .nup.
- Compress a .nup → "Find uncompressed .nups in my folders": lists every .nup in your folders that can still be compressed
  (e.g. after importing games in Peanuts Native), ready to queue in one go.
- History shows the space each job saved, and the total since Kumquat was installed.
- A notification when a job finishes or fails (Android 13+ asks for permission once,
  when the first job is queued). Starting a job on battery under 30% shows a warning.
- The running job shows roughly how long its current step has left. Dump folder → .nup shows the file count and size
  while it reads the folder.
- Free space is checked before Game files and Eden builds are queued (jobs already waiting are counted too); when it may
  not fit, you choose to add anyway or cancel. Dump folder → .nup checks right after reading the folder, before writing.
- The queue can be paused. Dump folder → .nup and compressing a .nup in place pause partway and carry on from that
  point on Resume; other jobs finish first, then the rest waits.
- Queue all games lists, per game, which Eden updates / DLC are left out and why (no title key, personalized ticket,
  files missing from the NAND), and which games can't be built at all.
- After an Eden build, Kumquat offers to remove that game's copy from Eden (game, update, DLC) to free the space —
  on whatever screen is open when the build finishes. Saves aren't touched.
- Settings → Eden games folder (optional): where .nsz files for Eden are saved.
- The in-app updater follows published version releases only, not the rolling test build of every push.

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
- **Repack → Dump folder → .nup** for Banana Native, freeing space as it packs.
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
  a Switch 1 game on Peanuts Native's list, or a Switch 2 game Banana Native has verified.
  **Experimental**: a Switch 2 game Banana Native has a profile for but hasn't verified — built as `.nup`
  unless you switch it. **Not supported**: no game profile for native play — built as `.nsz` for Eden
  unless you switch it. "Queue all games" lists every game for a yes first.
- **Eden installs → Queue all games** uses update / DLC files from your folders too, offers each game its
  newest update that matches its native game profile (or one you pick from disk, or Skip), and offers to remove the updates / DLC of games that are gone (not in
  Eden, not in your folders).
- **Setup**: All files access and your Switch 1 / Switch 2 game folders, used by every tool.
- **Game list check** against Peanuts Native's and Banana Native's supported versions.
- **Updates in the app** from signed builds (Settings → Updates).
- New name, icon and handheld-friendly look.

### Changed
- App ID is now `app.kumquat` and builds are signed with a fixed key: install once
  next to NSZ Tool, then uninstall NSZ Tool.
