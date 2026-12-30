# Changelog

A release is published from GitHub → Actions → Build APK → Run workflow (on `main`, with "Publish this build as a release" ticked), or by pushing a version tag (`v1.0.1`). Its notes are that version's section below.
Every push to the development branch also updates the rolling `latest` pre-release: test builds, installed by hand.
The in-app updater only offers published version releases.

## [1.5.7] - 2026-12-30

### Fixed
- Saves said Banana Native has no saves folder. From 0.4.0 it has one (Settings › System › Folders › Saves folder): set the same
  folder in Kumquat and Banana's saves sync like Peanuts Native's, by themselves and between devices.
- An older Banana Native (before 0.4.0) empties the folder a game saves to, so picking your whole saves folder as one game's save
  folder deletes every game's saves in it. Saves and setup now warn about this up front, and Saves warns in red, with the fix,
  when it finds a save sitting straight in the folder.

## [1.5.6] — 2026-12-27

### Fixed
- Peanuts Native's game list stopped updating at its 0.2.3, which moved the list out of its README. Kumquat now reads it from the
  new place, the peanuts-kits list, so new games and versions show again. Games that list marks Untested, Experimental or Broken
  now say so in the game check.

## [1.5.5] — 2026-12-26

### Improved
- **Check and repair a .nup:** a `.nup`'s page in the Library has **Check**, which reads every file back and says whether the game
  is intact, and if not, which part (base game, update or DLC) is damaged. **Repair** then puts good copies of just those files
  back: from another `.nup` of the game or its NSP / NSZ / XCI files in your folders (works offline), or from your other device while
  Kumquat is open on it.
- **Build all:** under **To build** in the Library, one button opens Build › Files with every game still to build picked, their
  updates and DLC found and ticked.
- **Compare games:** in Devices, see which games only this device has, or has with a newer update, and send them in one go.
- **Send games** shows each game once; if you have it as more than one file, tap the format to send. Games the other device
  already has (in any format) are hidden, also when its update is older; two switches at the top change that. You can also
  search and select all.
- **Convert files** now unpacks game files (NSP, NSZ, XCI, XCZ) into a folder too, not only a `.nup`. Pick all of one game's files
  (base, update, DLC); it needs prod.keys and free space for about twice the game while it works.
- Unpacking into a folder has an **Update applied** switch: the game as it plays, the newest update's exefs/ and romfs/ in one
  folder, for tools such as recomps that want the patched game.
- **Add games** is now **Build**, as on a game's page in the Library. If you installed updates or DLC in Eden, Build › Files lists
  them for the game you add, to tick in. Saving them as files, building every game at once and freeing Eden's space moved to their
  own tool, Repack › **Eden installs**.
- The screen also stays on while files go between devices with Kumquat open, so apps that turn Wi-Fi off when the screen goes off
  don't cut the transfer.
- New choice under **Settings › Keep screen on**: while a job or transfer runs and nobody touches the screen for 30 seconds,
  **Dim** it, or show a **Black screen** with just the time, battery and progress in grey (saves the most on AMOLED).
- **Saves:** when your copies of several games differ, **Use the newest copy for N games** makes the newest one the save everywhere
  in one tap. Under Options, with Sync by itself on, **The first time, the newest wins** does it by itself for games never synced before.
- **Saves:** a game whose copies are all the same takes one line; tap it to see each copy. Copies Kumquat made show the date of the
  save they came from, not of the copying, so synced copies share one date and only playing changes it.
- Transfers say **Sending to** or **Receiving from** the other device, instead of an arrow.
- When a game's update differs from its native player's version and no matching update is in your folders, its page says which
  version to look for.

### Fixed
- When one device slept or lost Wi-Fi during a transfer, the other could wait on it for ever: a stuck bar (next to the resumed
  transfer, on the receiving side) and a screen kept on. Now a transfer with nothing getting through for a minute stops, what
  arrived is kept, and when the send comes back it carries on under the same bar. Compare games, Repair and syncing give up the
  same way.
- A dropped send kept reconnecting for only 10 minutes from when it started, so a big one that dropped late gave up almost at once.
  The 10 minutes now start again whenever data gets through.
- A send that gave up was hard to find: its **Resume** button sat under Recent at the bottom of Devices. It now stays at the top of
  Devices, with **Resume** and **Dismiss**, and on **Library › Sync** with **Resume**.
- Between two devices, saves were passed on by themselves only from one of them, so a save changed on the other waited for a tap.
  Now each device passes on what changed on it, while Saves is open on both, and both lists show it without a refresh.
- A save in the native saves folder could show an old date after you played (Peanuts Native can leave its files with their old
  dates). Saves now shows when its files last changed on the device, which **Use the newest copy** goes by too.
- **Settings › Keep screen on** did nothing: the screen stayed on during jobs either way. Turned off, it now lets the screen sleep.
- After you added prod.keys in Settings, Build and Eden installs kept saying they weren't set up until Kumquat was reopened.
- The queue showed a red "Keys missing" chip, though nothing there needs keys. It's gone; the tools that need keys say so.

Not tried on a device yet: Check and Repair, Compare games, Build all, unpacking with an update or Update applied, Eden's updates
and DLC in Build › Files, a send carrying on after the sending device slept, Resume at the top of Devices, Dim, and the shared save
dates.

## [1.5.4] — 2026-12-20

### Improved
- **Switch 2 games without prod.keys:** if you only play Switch 2 games, you can skip prod.keys in setup. You need them only for
  Switch 1 game files (NSP, NSZ, XCI, XCZ) or making `.nsz` files for Eden; add them later in Settings › prod.keys.

### Fixed
- Settings › prod.keys said **Change prod.keys** when none were set. It now says **Select prod.keys**.
- Repack showed "prod.keys isn't set up" on every tool. It now shows only where keys are needed: **Game files**, **Edit** for an
  `.nsz` / `.nsp` / `.xci` or when adding those files to a `.nup`, and **Convert files** for anything but a `.nup` into a folder.
- **Edit** asked for prod.keys when adding from another `.nup` or a dump folder, which doesn't need them. And with no keys, editing
  an `.nsz` / `.nsp` / `.xci` only failed once it ran; it now says so before you start.
- Queue's **Now** tab, when empty, pushed its message down under the guide card, so only part of it showed. It now fits the space left.

## [1.5.3] — 2026-12-19

### Improved
- **Artwork from SteamGridDB (optional):** a game packed from a dump folder has no artwork of its own, and the source
  **Look up artwork online** uses has no Switch 2 games. SteamGridDB is a second source: add your own key in Settings › Game
  lists, and such a game gets artwork when SteamGridDB has it under the same name. A game's page also gets **Find artwork**
  to search and pick one yourself.
- **Base game files in Clean up:** separate base files (like a base `.nsp`) whose game is in a `.nup` are listed with the space
  they take, and each says whether it's still needed for adding updates. Ones the `.nup`'s index makes unneeded can be
  ticked at once.
- **Save into the file:** on a `.nup`'s page, puts the artwork you picked (or the one found for a game with none) into the
  `.nup` itself, so it goes wherever the file goes. Peanuts Native shows it for games it has no cover for yet.

### Fixed
- Clean up said "frees about 0 B" when only renames were ticked. It now says what the ticked items do (frees space,
  renames files). Removing a kept base names that base's real version instead of always saying "1.0".
- Top bars were about twice as tall as they should be (the status bar's room was added twice), leaving less room to scroll.

## [1.5.2] — 2026-12-19

### Improved
- **Artwork for every game:** a game with no artwork of its own (like one packed from a dump folder) is looked up online by
  its ID. Switch 2 games usually aren't there, so you can also pick any image as a game's artwork on its page. Online lookup
  can be turned off in Settings › Game lists.
- **Game lists cover native forks too:** besides Peanuts and Banana Native's lists, cherry-native's is built in, and any other
  fork's list can be added in Settings › Game lists with a link (Check shows what it found first). Games a fork lists count as
  playable, and the badge names the fork. Lists written in other ways (other columns, HTML, CSV, JSON, plain lines) are read too.

### Fixed
- Picking a folder that isn't a game dump (for example the folder above one) for **Dump folder → .nup** could close Kumquat. It now
  shows what's wrong, and when the folder holds game dumps, each one inside becomes its own `.nup`.
- Switch 2 Editions a fork lists (like Xenoblade on cherry-native) got no badge. They do now, and a game a fork plays
  experimentally says which fork.
- A game's page named Peanuts or Banana Native, and could show a wrong version warning, for a game a fork plays.
- Settings › Game lists had two update buttons. Now there's one, **Update all lists**.
- First-start setup cut off text at the bottom on smaller screens or bigger font sizes. Its pages now scroll.

## [1.5.1] — 2026-12-18

### Changed
- Saves and Devices are now one **Sync** tab in the Library, next to Games.
- **This device only** (Settings › Other devices) hides everything to do with other devices, for anyone using Kumquat on one device.
- The native players' saves folder can be set in first-start setup and in Settings, next to the other folders, and Saves keeps
  reminding you about it until it's set.

## [1.5.0] — 2026-12-18

### New
- **Saves** — keep a game's save the same in Eden, the native players and on your other devices. See every copy at a glance,
  pick the one to keep, and it's copied everywhere (the old one is backed up first). After the first time, a newer save goes
  to the other copies by itself while Saves is open.
- **Devices** — pair two devices on the same Wi-Fi, then send games and other files between them. Games can go straight into
  the right folder, and transfers pick up where they left off if the connection drops.
- **Send** a game to another device right from its page in the Library.
- **Original base game** — get a game's version 1.0 back out of a `.nup` that kept it, so a real update can go on top in Eden.
  (Not tried in Eden yet.)
- **DLC only** — convert just a game's DLC, for a game you already have installed.
- **Clean up** also finds kept base games, unfinished transfers and files with old-style names, and can move files to a trash
  folder instead of deleting them.
- **New settings** — date and time format, compression and speed, file name style, vibration, and how updates install.

### Changed
- File names keep the update and DLC count inside the brackets, so frontends like Cocoon recognise the game and scrape it
  properly. Clean up offers to rename older files.
- Convert files remembers the folder you picked.
- Kumquat starts faster.

### Fixed
- The compression level setting is now used for every `.nsz`.
- Free space is checked in the right place when converting to `.nsz`.
- The Extracted files folder was sometimes ignored.
- A few words weren't translated.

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
