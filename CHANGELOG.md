# Changelog

A release is published from GitHub → Actions → Build APK → Run workflow (on `main`, with "Publish this build as a release" ticked), or by pushing a version tag (`v1.0.1`). Its notes are that version's section below.
Every push to the development branch also updates the rolling `latest` pre-release: test builds, installed by hand.
The in-app updater only offers published version releases.

## [Unreleased]
- **Unfinished transfers** are deleted after 24 hours without a resume (1 hour / 24 hours / 7 days under Devices › Receiving options), checked at start and on the Devices screen; Clean up lists them too.
- **Transfers resume:** data goes in 64 MB pieces, each checked and saved as it arrives; if the connection drops, what arrived is kept, the sender reconnects by itself for up to 10 minutes and continues where it stopped (no re-reading or combining afterwards). Stop / Resume on the sending side, Delete partial file on the receiving side; a resumed send goes to the same place without asking again.
- **Index sync** (automatic) now runs whenever a paired device is reachable — any screen, or the background with Always — not only on the Devices screen; again at most every 30 minutes.
- **Reachable for paired devices** (Devices › Receiving options): only on Devices and Saves, while Kumquat is open (default: send and pairing requests pop up on any screen), or always (background, with a notification; requests arrive as notifications). Saves still sync only while Saves is open on both.
- **Faster:** Saves copies and fingerprints only save files that changed since it last looked (Eden's folders are listed once per read); transfers reuse their buffers and read the next piece while sending the current one (writing and checking happen beside receiving); Python starts in the background, so the first screen doesn't wait for it; game icons in memory are capped; the Saves list is merged only when something changed; indexes are streamed, not loaded whole.
- **Saves, one list:** one card per game with every copy of its save (Eden and native here and on each paired device); a coloured letter per copy (same letter = identical save); Use this one puts that copy everywhere (backups first). Setup, sync options and the log fold away.
- **Devices redesigned:** this device with its name, visibility and address; paired devices as cards with Send games / Other files / Folder (index sync and Forget in a menu); nearby devices to pair; transfers with the game's artwork, percent, speed and time left; receiving options folded away.
- **Fixed (saves between devices):** a save without a device save going into Eden no longer fails after writing (only the parts it has are checked); the sync record is what the device holds afterwards, so a kept device save no longer makes the next compare send it back; when Eden and native differ on a device nothing is guessed from dates — Send Eden's / Send native's there, and the other device waits for a choice; a clear reason when a game's save here is only in Banana's backups.
- **Fixed:** Devices › Replace keeps the old file until the new one is in place; Title-only file names: a taken name is replaced once the new file is complete, or gets a number (your choice) instead of being skipped or silently overwritten; Kumquat trash sits at the top of the real storage; labels for index sync and "not seen" say what actually happens.
- **Artwork:** Send games shows the library as artwork tiles to tick; every save card in Saves shows the game's artwork, and a paired device sends its artwork along for games this one hasn't seen.
- **Saves:** "In sync" now only means the same files on both sides (dates can still differ, e.g. copies made before file dates were kept). Saves that differ but where neither side changed since the last sync were wrongly shown as in sync; they now say so and offer both Keep buttons.
- **Fixed:** Settings › Compression level now applies to every .nsz (Convert to .nsz, separate files, Original base game used 18 regardless).
- **New choices** (each default is the old behaviour): .nup compression level; threads (Auto or a number); file name style (detailed / with title ID / title only; other styles stay recognised); Clean up: delete for good or move to Kumquat trash (emptied on the Clean up screen), and whether suggestions come ticked; vibration when a job finishes; updates: install by itself (straight to Android's installer, no Kumquat popups) / ask first / only when I check; save backups kept per game (3 / 10 / 30 / all); from paired devices: ask where to save or games straight into game folders; a received file whose name exists: keep both / replace / skip; index sync automatic or by hand.
- **Saves:** after a sync only the games it touched are read again, not the whole list.
- **Saves from other devices go to:** where the game already is (default; a game new on that device goes into every app set up there), Eden only, native player only, or both.
- **Sync all missing:** two buttons in Saves — on this device (Eden ↔ native) and with each paired device — copy every save that exists on one side only and was never synced. Deleted saves, open games and Banana's import .zips are left out.
- **Saves between devices:** with Saves open on two paired devices, each game shows this device's save next to the other's. The first sync of a game is your choice (Keep this device's / Keep Thor's); after that, a save changed on one side only goes over by itself. Each device counts its own save after its Eden ↔ native sync; the replaced save is always backed up first on the device that gets the new one. A deleted save is never passed on.
- **Sync by itself** switch in Saves (on by default): off, every sync — on this device and with paired devices — waits for a tap; a device with it off also refuses automatic saves from others.
- **Send games from the Library:** a Send button on each game's files, and Send games on the Devices screen; the other device can save each file into its own game folder (Switch 1 / Switch 2 / Eden).
- **Devices** (Library, top bar): Kumquats on the same Wi-Fi find each other. Pair once by checking the same 6-digit code on both; after that only paired devices can connect, and everything between them is encrypted. Send files or a whole folder (e.g. an extracted game); the other device asks where to save it (its game folders, Extracted files, Download/Kumquat, or a folder picked then) and checks every file as it arrives. Indexes sync by themselves while both screens are open (only ever added). Transfers keep going with the screen off. Pair by address when the network hides devices from each other.
- **Clean up** offers to rename .nup/.nsz files that have the old "+ 3 DLCs" ending (ticked, nothing else changes).
- **Date and time format** (Settings › Appearance): System (your phone's region and 24-hour switch), 31.12.2026, 31/12/2026, 31-12-2026, 12/31/2026, 2026-12-31, 2026/12/31, 2026.12.31; 24- or 12-hour time. Used in Saves, History, Library and task cards. "just now" and "min ago" are translated now.
- **Names:** the DLC count now sits inside the brackets — `Title (game + update 1.5.0 + 3 DLCs).nup`, `Title (3 DLCs).nup`, and the same for .nsz — so frontends that scrape by title (Cocoon) find the game. Edit offers to rename .nup files that have the old "+ 3 DLCs" ending (in Peanuts, add the file as the game again after renaming).

### Added
- **Saves** (Library, top bar): a game's save kept the same in Eden and the native players. Peanuts' and cherry-native's
  saves folder (Settings › Library › Saves, picked once in Kumquat too) is read and written directly; Banana Native's saves
  through its Back up saves, and Eden's go to it as a .zip for Import save…. The first sync of each game is always chosen
  by hand (times and sizes shown as hints); after that a save that changed on one side only goes by itself, only while
  the Saves screen is open. Both changed: you choose. A save that disappeared is never passed on. The replaced save is
  always backed up first (Documents/Kumquat/save-backups, the newest 10 of each game), and nothing is written while the
  native player has the game open or hasn't finished a restore. Not yet tried on a device.
  Save times are the files' own (Eden's read through its folder access, and kept on every copy), not when Kumquat read them.
- Clean up lists base packages kept in `.nup` files (**Keep the base package**) with the space each takes, and a line with
  their total. They're never ticked by themselves; ticked, the base is removed from the `.nup` (the update in it is the whole
  game, so it plays the same; only version 1.0 can't be played from it any more).

- Convert files → Separate .nsz files → **Original base game**: for a `.nup` that kept its base package, the original
  base game (version 1.0) instead of the game with its update, rebuilt byte for byte from the `.nup` and the base bytes
  Kumquat saved when it built from the base file, so a real update file can go on top in Eden. Only on the phone that
  built the `.nup`; anything that isn't exact is refused. Nintendo's signed headers and ticket aren't kept anywhere, so
  the file's wrapper is Kumquat's own. Not yet tried in Eden.

### Changed
- **Keep the base package** says what it costs (about the game's size again) and where to remove it later.

## [1.4.2] — 2026-12-16

### Fixed
- A `.nsz` from a `.nup`: free space is checked in the folder the files really go to, and for DLC only, against the DLC's
  size, not the whole game's. The Queue says "(DLC only)" for those jobs.
- Convert files: the **Extracted files folder** was skipped when the files were picked after choosing "A folder", or when
  the output had been set before. It's now used for a `.nup` going to a folder, and for **separate .nsz files** too, unless you
  picked an output folder by hand.
- The job log of a `.nsz` for Eden names the folder the files went to.
- A `.nsz` made from a `.nup` was named "(Update x.y.z)", though it is the whole game with that update built in, not the
  update. It's now named "(game + update x.y.z)". New `.nup` files are named that way too; a `.nup` named the old way
  ("(Update x.y.z)") isn't flagged as misnamed.

### Added
- Convert files → Separate .nsz files: a **DLC only** switch, for a game that's already installed: only the DLC files,
  without writing the game again.
- Convert files remembers the output folder you pick: for a `.nup` to a folder or separate files it becomes the
  **Extracted files folder** (the same one as in setup); for anything else, the folder Convert files starts in next time.

## [1.4.1] — 2026-12-16

### Added
- Convert files: a `.nup` can become **separate .nsz files**: the game (its update built in) in one, each DLC in its own.
  (A separate update file can't be made: a `.nup` holds the updated game, not the update.) Tried with Digimon Story Time
  Stranger 1.2.2 and its 11 DLC.

### Changed
- The icon's background is charcoal (#2E3038) instead of near-black.

## [1.4.0] — 2026-12-16

### Changed
- Repack: **Eden installs**, **Game files** and **Dump folder** are one page, **Add games**, with three tabs: Files,
  Dump folder, From Eden. They work as before; only where you find them changed.

### Added
- Extract (Convert files → a folder, or Extract in the Library): pick which parts to write — base game, updates, DLC,
  any of them. Updates and DLC can come out without the base.
- Setup: an optional **Extracted files folder**, where Extract puts a `.nup`'s files.
- Edit, Switch 2 Editions: a `.nup` holding two programs (the Switch 1 game and the Switch 2 program) shows them as such, and
  **Merge into one program** folds them into one base package, for apps that take one only (cherry-native: "2 bases").
  Only the table of contents changes; nothing is copied. Tried with Xenoblade Chronicles: Definitive Edition – Nintendo Switch 2
  Edition: cherry-native 1.1.3 takes the merged file and prepares it (the game then stops in cherry-native itself, a separate issue).
- Edit: updates and DLC of the Switch 1 game can go into its Switch 2 Edition's `.nup` (`01…` and `04…` IDs count as one game).

### Fixed
- Extract of a `.nup` with two programs wrote both into `base/`; the second now goes to `program1/`.

## [1.3.3] — 2026-12-09

### Fixed
- 1.3.2 crashed on start (it was taken down). If you installed 1.3.2: it crashes before its updater can run, so install this
  version by hand from this page.
- Translations: the rest of the on-screen text is translated too — switches, big buttons, tool tiles, setup steps, the Queue tabs
  and guide, Eden installs steps, the Game lists status, popups and notes. (Job logs stay English, for bug reports.)
- Settings → About: "Kumquat by halasik3 · based on nsz-to-nsp-android by ArticunoFruna", linking the original app.

## [1.3.1] — 2026-12-08

### Fixed
- Settings → Language: Chinese is listed as 简体中文 (Simplified) and 繁體中文 (Traditional), not by country.

## [1.3.0] — 2026-12-08

### Added
- **Kumquat in more languages:** Polish, Simplified Chinese, Traditional Chinese, Spanish, Brazilian Portuguese and Russian.
  These are machine translations (MTL by halasik3, not proof-read) — fixes from people who speak them are very welcome, see
  TRANSLATING.md.
- **Settings → Language:** pick a language from the ones Kumquat has (or follow the phone).
- **Settings → Language → Try a translation file:** translators see their strings.xml in the app straight away.

### Fixed
- DLC names: the title database Kumquat asked no longer lists Switch DLC, so names never showed. Kumquat now downloads a small
  list of all DLC names (about 200 KB, made weekly from titledb) and looks them up on the phone — no title ids are sent.
- Eden installs' temporary files go in Kumquat's own folder on the same storage, not among your games where ROM frontends could
  list them.
- Kumquat's leftover temporary files are deleted on start when nothing is queued (listed in Queue → Clean up); Clean up also
  finds them in picked output folders.

### Changed
- Repack → Edit now reads "Add/remove updates and DLC".

## [1.2.1] — 2026-12-07

### Fixed
- DLC names didn't show up: the lookup now uses both of Nlib's addresses, tries again after a failed attempt, and Settings → Game
  lists shows how many names are known and why the last lookup failed, if it did.
- Temporary files left by a job that was cut off (app closed, phone restarted) — Eden installs' `.eden_tmp` folders and hidden
  `.<name>.nup.tmp` files — are found by Clean up as "Kumquat's leftovers", only while no job is queued or running.

## [1.2.0] — 2026-12-06

### New
- **A new layout.** Five tabs: Library, Repack, Queue, Clean up, Settings. History now lives in the Queue: Now | Repacks | Clean up.
- **History that stays.** Finished jobs are kept after closing the app: searchable, grouped by day, with sizes, time taken, the
  error of a failed job, colored logs (copy / share / save), Try again and a link to the game in the Library.
- **A record of every deletion.** Clean up, removing from Eden and deleting base game files are listed file by file, with
  where it was, its size and why it went.
- **Library:** one tile per game (its .nup, .nsz and game files together); search and sort; a page per game with what's inside,
  what plays it, each file's actions and the game's history. Game files (.nsp / .xci) not built yet show up with a Build button.
- **DLC by name**, looked up once each from the open Nlib title database (only the DLC's id is sent; off in Settings).
- **Extract a .nup to a folder** (Convert files, or Extract on a game's page): base/, updates/, dlc/ with exefs and romfs, every file
  checked; packs back with Dump folder — e.g. for mods.
- **Open with Kumquat** from a file manager: a .nup opens its Library page, a game file opens Game files.

### Improved
- Landscape: Repack, Library and History use as many columns as fit; forms and lists keep a readable width.
- The Library opens much faster (what's inside each .nup is remembered until the file changes).
- Clean up scans by itself when opened, shows what can go on its tab, and folds long notes away.
- Queue: game icons, ▲▼ to reorder, an "All done" summary; a short vibration when a job ends.
- Undo after hiding an update offer; game lists moved to Settings; the same size format everywhere.

## [1.1.0] — 2026-12-06

### New
- **Updates without the base file.** Swap a .nup's update for a newer or an older one — e.g. back to the version your
  native port supports — without the base game file. When a .nup is built or edited with an update, Kumquat saves a small index
  of it (or indexes update files in your folders on its own). Edit checks first that the .nup holds the base data the new
  update needs, and every byte is checked against the update's own hashes. When you use a base file, Kumquat also notes its
  layout, so later updates don't have to guess it. The Library shows which .nups are indexed.
- **DLC that needs a newer game version stays out.** Game files and Edit show it locked (🔒 needs update x.x.x) until a
  compatible update is in the list; Eden builds leave it out. Moving a .nup to an older update takes such DLC out — Kumquat
  asks first and can keep a copy of the original.
- **Keep update files** (setup, Settings): keep the newest update of each game, the one its native profile is made for,
  both, or neither. Clean up leaves the kept ones alone. Asked once after updating.
- **Library:** 🥜 Peanuts Native / 🍌 Banana Native badges (✓ supported, ✗ made for another version, ~ experimental; none
  without a profile), and update / DLC offers in a side panel (a bar on narrow screens) with a count on the Library tab.

### Improved
- Real progress on every job: what it's doing, how far (e.g. "Writing game data · 3.1 GB of 9.4 GB") and roughly how long
  is left, from the recent speed. The screen stays on while jobs run.
- Simpler names: Eden installs, Game files, Dump folder, Convert files, Edit, Compress. Shorter texts throughout.
- The top bar shows free space (and "Keys missing" only when they are).
- Many DLC fold into one row in Edit.
- A shorter README; the details moved to a reference guide (docs/GUIDE.md).

### Fixed
- Edit or Compress opened from the Library no longer traps the Library tab.
- Swapping a .nup's update no longer shows the whole file as removed.
- Offers said "Newer content found" even for an older update.

### Hotfix (same version, build 80)
- The queue card's progress lines no longer swap places or vanish: two readers wrote the progress in different words and
  took turns; the queue's own one is now only a fallback for jobs that report nothing.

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
