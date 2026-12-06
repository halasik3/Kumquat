<h1 align="center">
  <br>
  <img src="docs/kumquat-logo.svg" alt="Kumquat" width="180">
  <br>
  <b>Kumquat</b>
  <br>
</h1>

<h4 align="center"><b>Kumquat</b> is an Android app that packs your Nintendo Switch games the way native ports like to eat them: whole.
<br>
Game, updates and DLC go in — one compressed file comes out.
</h4>

<p align="center">
  <a href="../../actions/workflows/build.yml"><img src="https://github.com/halasik3/Kumquat/actions/workflows/build.yml/badge.svg" alt="Build"></a>
  <a href="../../releases"><img src="https://img.shields.io/github/v/release/halasik3/Kumquat?include_prereleases&label=release" alt="Release"></a>
  <a href="LICENSE"><img src="https://img.shields.io/github/license/halasik3/Kumquat" alt="License: MIT"></a>
</p>

<p align="center">
  <a href="#quick-start">Quick start</a> •
  <a href="#what-it-does">What it does</a> •
  <a href="#status">Status</a> •
  <a href="#download">Download</a> •
  <a href="#building">Building</a> •
  <a href="#credits">Credits</a> •
  <a href="#ai-generated-code">AI-generated code</a> •
  <a href="#license">License</a>
</p>

---

Kumquat turns each of your Switch games — base game, update and DLC — into one compressed file, in
the format of the app you play it in: `.nup` for Peanuts Native and BananaNative, `.nsz` for Eden.

- **Less space.** Games are compressed, so they take less room. Some shrink by half, others only a
  little. And Peanuts Native won't need to make its own full-size copy of the game.
- **A tidier library.** One file per game instead of a base, updates and DLC to keep track of.
  Finished a game? Delete one file. **Clean up** finds what's left over: older updates, the original
  dumps, copies still installed in Eden.
- **Eden → native in a few taps.** **Repack → Eden installs** takes the updates and DLC out of Eden's storage and
  packs them with the game into a `.nup` for Peanuts Native — one game, or **Queue all games** for the
  whole library. **Clean up** then frees the space they still take up in Eden.

Everything happens on your phone, no PC needed. (The name: a kumquat is the citrus you eat in one
bite, peel and all.)

> [!IMPORTANT]
> Kumquat is not an emulator and contains no Nintendo keys, firmware or games. It works only on
> files and `prod.keys` dumped from **your own** console and games.

## Quick start

1. **Install** `Kumquat.apk` from the [latest release](../../releases) (Android 8.0+, arm64).
2. **Set up** on first start:
   - pick your `prod.keys`, dumped from your own Switch;
   - allow **All files access**;
   - optionally add your **title.keys** (Settings → Title keys): needed only for games whose keys Kumquat
     can't find in Eden (for example ones with a personalized ticket);
   - choose your **Switch 1 games folder** and, optionally, your **Switch 2 games / dumps folder**.

   Every tool saves to these folders and searches them, plus **Download**. More folders to search (an
   SD card, a downloads subfolder…) go in **Settings → Other folders to search**.
3. **Pick what you want to do:**
   - **Your updates / DLC are installed in Eden** (Eden → **Manage Eden data → Install game content**,
     so they live inside Eden, not as files in your folders). **Repack → Eden installs** takes them out:
     - **with the game's base file, as one `.nup`** for Peanuts Native (or one `.nsz` for Eden when
       the game has no native profile). One game at a time, or **Queue all games** for every game
       whose base file is in your folders;
     - **or just the updates / DLC, as `.nsz` / `.nsp` files**, one per game or one each. Turn on
       *Remove from Eden as it goes* to free Eden's storage while they're written.
   - **You have the game as files** (NSP, NSZ, XCI or XCZ: base, update, DLC)? **Repack → Game files**
     packs them into one `.nup` for Peanuts Native, one `.nsz` for Eden, or both.
   - **You want to convert files**: **Repack → Convert files**, several at once. A `.nup` becomes one
     `.nsz` for Eden (game, update and DLC inside); a game's `.nsp` / `.nsz` / `.xci` / `.xcz` becomes a
     `.nup`, or is compressed / decompressed (`.nsp` ⇄ `.nsz`, `.xci` ⇄ `.xcz`).
4. **Check the popup.** Before a `.nup` is built, Kumquat checks each game against the ports' game
   lists and asks about anything that may not play (see [Which games play as .nup](#which-games-play-as-nup)).
5. **Play**: add the file in your emulator or port (see below). Jobs run in the **Queue** tab; you can
   leave the app.

### Choose by where you'll play it

Kumquat makes **one merged, compressed file per game** — base, update and DLC together. Which type
depends on where you play that game:

| You play it in | Make | Why |
|---|---|---|
| **Eden** (and other yuzu forks) | `.nsz` | Eden reads it as it is. It can't read `.nup`. |
| **Peanuts Native / BananaNative** | `.nup` | The ports play a `.nup` as it is. |

**An `.nsz` doesn't play in the native ports as it is.** They convert it into a `.nup` first, with the
game's files stored **uncompressed**. So by default you end up with two files: your `.nsz` and a
full-size `.nup` next to it, until you delete the `.nsz` (Peanuts Native's *Free up space*). A Kumquat
`.nup` skips that: one file, still compressed. (An uncompressed `.nsp` / `.xci` can also be played as
it is with Peanuts Native's *Load NSP / XCI directly*, but then the game stays uncompressed, taking more space on disk.)

This works best when you know where each game will be played. For a game you play in both, make both
(**Game files → Both**), or keep one and convert it when you need the other (**Repack → Convert files**).
New updates and DLC can be added to either file later (**Edit a .nup / .nsz**).

Lichii and Eglantine read `.nup` too. Either way, the native ports only play games they have a game
profile for — next section.

### Which games play as .nup

Peanuts Native and BananaNative don't emulate a Switch: they run each game's own code with fixes made
for that game, its **game profile**, which is made for one version of the game. Before building a
`.nup`, Kumquat checks every game against their game lists (refreshed daily) and shows a popup:

| Status | Means | Starts on |
|---|---|---|
| **Supported** | Switch 1: on Peanuts Native's list. Switch 2: marked supported by BananaNative | `.nup` |
| **Experimental** | Switch 2 game BananaNative has a profile for but hasn't verified | `.nup` |
| **Not supported** | no game profile for native play | `.nsz` for Eden |

Each game can be switched between `.nup` and `.nsz` (or all at once). When your update isn't the version
the profile is for, the popup says so; you can build the `.nup` anyway and add the right update later
with **Edit a .nup / .nsz**.

### Switch 2 games

Switch 2 games go to **BananaNative** as a `.nup`. They start from a **dump folder** made with a Switch 2
dumping tool, not from NSP / NSZ files: **Repack → Dump folder → .nup** packs it into one compressed
`.nup`.

- The folder can hold the whole game — `base/`, `updates/<version>/`, `dlc/<title ID>/<n>/` — or a
  single `exefs/` + `romfs/` folder.
- With *Free space as it packs* on, each file of the dump is deleted once it's safely in the `.nup`,
  so the dump and the `.nup` never need room side by side. A stopped run continues where it left off.
- An update-only dump (just `updates/`) becomes an update-only `.nup`, marked to need its game.
- **A new update later:** dump just the update, then **Repack → Edit a .nup / .nsz**, pick the game's
  `.nup` and **Add a dump folder (Switch 2)** — it's packed and added to the `.nup`, no base game file
  needed. A `.nup` holding the update can be added the same way.
- Kumquat checks Switch 2 games against BananaNative's game list: **supported** when BananaNative
  marks it so, **experimental** when it has a profile it hasn't verified.

## What it does

| Tab | What it's for |
|---|---|
| **Queue** | Where every job runs: one after another, top to bottom, in the background, so you can line up many games and put the phone down. Each job shows what it's doing, how far it is ("Writing game data · 6.2 GB of 13.6 GB") and roughly how long is left; a notification says when it's done and how much space it saved. The queue can be paused — Dump folder → .nup and compressing in place stop partway and carry on from there. Free space is checked before a job is queued. When Kumquat finds an update or DLC in your folders for a `.nup` you have, it's offered here (**Add update x.x.x**). Finished jobs move to **History** (cleared when the app closes), with the space each one saved; every log is kept under **History → Logs**. |
| **Library** | Every `.nup` and `.nsz` in your folders: icon, update, DLC, size, where it is (phone storage or SD card), whether it could still be compressed, a 🥜 Peanuts Native / 🍌 BananaNative badge (✓ supported at this version, ✗ not, or made for another version), and **Indexed** when updates can go in without the base file. Edit and Compress open with the file picked. |
| **Repack → Eden installs → .nup / .nsz** | Works with Eden's NAND moved to an SD card too (found from Eden's settings). Gets the updates and DLC you installed into Eden's NAND (**Manage Eden data → Install game content**; stable, nightly, Duo, other yuzu forks) back out of it as files. Either only the updates and DLC, as `.nsz` or `.nsp`, one file per game or one file each; they can be removed from Eden as each file is written, so even big ones (several GB) don't need room twice. Or together with the game's base file as one `.nup` — one game, or **Queue all games**: every game whose base file is in your folders, listed for a yes first. Update and DLC files in your folders are used too; each game is offered its newest update that matches its native game profile; you can pick another update from disk instead, or Skip the game. Updates and DLC of games that are gone (not in Eden, not in your folders) are offered for removal. If the folder picker opens on your phone storage, tap ☰ and choose Eden. |
| **Repack → Game files → .nup / .nsz** | A game's NSP / NSZ / XCI / XCZ files (base, update, DLC) made into one `.nup`, one `.nsz`, or both. Add several games' files at once: they're sorted by game and each becomes its own job. |
| **Repack → Convert files** | Several files at once, each its own job: a `.nup` into one `.nsz` for Eden (game with its update built in, DLC inside); a game's `.nsp` / `.nsz` / `.xci` / `.xcz` into a `.nup`, or compressed / decompressed (`.nsp` ⇄ `.nsz`, `.xci` ⇄ `.xcz`). |
| **Repack → Dump folder → .nup** | A Switch 2 dump folder compressed into a `.nup` for BananaNative. Each source file is deleted as soon as it's safely packed, so you don't need room for two copies. |
| **Repack → Edit a .nup / .nsz** | Adds a newer update or DLC to a `.nup` or `.nsz`, or takes packages out. What to add: NSP / NSZ / XCI / XCZ files, or (to a `.nup`) another `.nup` or a Switch 2 dump folder. See [How editing works](#how-editing-works). |
| **Repack → Compress a .nup** | Makes an uncompressed `.nup` smaller (e.g. one Peanuts Native's importer made). It compresses a small sample first and says what you'd save; at least 500 MB or 15 % is queued, less only if you tick it. **Find uncompressed .nups in my folders** lists them all at once. It works inside the file itself, so it needs no free space for a second copy. |
| **Clean up** | Checks for redundant game dumps, updates and DLC still installed in Eden's NAND that you already have as files (or inside a `.nup`), and ones in Eden's NAND for games you no longer have. Results are grouped by game: tick a whole game, or open it to pick single items. Update files you chose to keep (**Settings → Keep update files**: the newest, the native port's version, both or neither) stay unticked. Nothing is deleted until you confirm. |

Packing, compressing and editing can be continued after a crash or a forced stop.

### How editing works

A `.nup` is changed in place; there's no copy of the old file unless you make one. An `.nsz` is
turned into a `.nup` in a work folder next to it, changed there, and written back as a new `.nsz`
that replaces the old one once it's complete (needs about twice its size free while it works).

- **Adding** builds the new update or DLC from your files into a temporary `.nup` next to it, appends
  its data to the end of your `.nup`, and rewrites the table of contents to include it.
- **An update needs the base game's data.** An update only holds what changed since the base game,
  so it's applied to the base game's data on the way in. That data comes from the base NSP / NSZ / XCI,
  or — with an index — from the `.nup` itself. See [Updates without the base file](#updates-without-the-base-file).
  DLC doesn't need either.
- **DLC that needs a newer game version** than the `.nup` will have (each DLC's metadata says which) is
  never put in, and when an older update goes in, such DLC already inside is taken out — Kumquat asks
  first, and can keep a copy of the original `.nup`.
- **Removing** takes the package out of the table of contents, then closes up the space it used.
- The first edit makes room at the start of the file (32 MB) by moving the game data once; later
  edits only write into that room and at the end.
- Every step is written to a journal (`.edit` / `.editlog` next to the `.nup`) before it happens.
  If an edit stops, pick the same `.nup` and continue. Don't open the game while an edit is unfinished.

### Updates without the base file

Every Switch update patches the original base game: it reuses most of the base's data and brings only
what changed. A `.nup` built with an update still holds all the base data that update reuses — usually
most of the game (86.9 % of Smash Bros. Ultimate's with update 13.0.5).

So when a `.nup` is built or edited with an update, Kumquat saves a small **index** of that update (made
from the update file alone, in seconds): which base data it reuses and where that sits in its files.
A later update then takes the base data it needs straight out of the `.nup`:

1. Edit first checks that the `.nup` holds all the base data the new update reads. If anything's
   missing, it stops before changing anything and asks for the base file.
2. While building, every byte is checked against the new update's own hashes, so a wrong guess ends in
   an error, never in a broken game.

For a `.nup` you already have, pick the update file it was built with once in Edit — or keep it in your
folders: Kumquat indexes it on its own. Indexes are kept in **Documents/Kumquat/indexes**, so they
survive reinstalling Kumquat and can be copied to another device. They hold no game data, only
positions and file names. The Library shows **Indexed** / **Not indexed · needs base** per `.nup`.

## Status

This is early software. Here's how much of it has been tested, and how:

**✅ Tested on a device** (AYN Thor, Peanuts Native 0.1.11, Eden Nightly)

Played in Peanuts Native from a `.nup` made with **Eden installs → .nup / .nsz**: **Mario Kart 8 Deluxe** and **Super Mario Odyssey**.
Made with **Game files → .nup**: **The Legend of Zelda: Breath of the Wild** 1.9.0 with DLC.
Made with **Dump folder → .nup** (Switch 2) and played in BananaNative: **Fire Emblem: Fortune's Weave**.
Converted and cleaned up, not played yet: **Super Smash Bros. Ultimate**.
Updated **without the base file** (index of the update inside, AYN Odin 3): **Xenoblade Chronicles 3**, moved from update 3.0.0 back to 2.2.1 (the version Peanuts Native supports) — the update's hash check passed and the game reaches the main menu.

- **Eden installs → One .nup**: the update and DLC were read from Eden Nightly and packed with the base NSP. Peanuts Native loads the `.nup`, with 6,113 compressed files read on the fly.
- **Edit a .nup → add an update**: a 3.0.5 `.nup` was moved to update 4.0.1 (v1507328) in place, then renamed to match. Peanuts Native reads it as 4.0.1 with the DLC.
- **.nup → .nsz**: the MK8D `.nup` converted to one NSZ (game + update 4.0.1 + DLC) plays in Eden, including a Booster Course Pass track (Tour Madrid Drive), which needs the DLC.
- **Edit an .nsz** (through the work `.nup`).
- **Queue**: several jobs lined up and run one after another; **History** and **Logs**.
- **Eden installs → Queue all games**, the **game check popup** (supported / experimental / not supported, other version), and **removing Eden leftovers** of games that are gone.
- **Clean up** grouped by game, with a tick or half tick per game.
- **Setup** (keys, All files access, game folders), **signed builds** and **updates in the app**.
- **Clean up** after its fixes (a base game counts as covered by a `.nup`; Eden updates are matched to the game).
- Picking an Eden flavour, the base game file and the output folder; game naming; the version warning.

**🟡 Should work: same code path as the tested features, not yet tried on a device**
- **Eden installs → updates and DLC only** (one file per game or each, remove from Eden as it goes): the same export step that the `.nup` export runs first. Host test: a game's update and DLC written into one file.
- **Game files → .nsz / both** and **.nsz → .nup**: the tested importer and `.nup → .nsz` steps, chained. Host test: .nup → .nsz → .nup through Peanuts Native's own importer (built for the host) gives back the same game and DLC files.
- **Edit a .nup → add DLC / remove packages**: the same in-place edit engine as the tested update edit. Host tests kill and resume it at dozens of points and compare the result package by package.
- **Compress a .nup**: host-tested the same way, including forced kills.
- **Update / DLC files from outside Eden** and **Found in your folders**: the same file reader and `.nup` writer as above.

**🆕 New, not yet tried on a device**
- **Keep update files** (setup step, one-time question, Clean up keeping them), the **DLC safeguard** (too-new DLC left out, taken out with a keep-a-copy question), the 🥜 / 🍌 badges, folded DLC lists in Edit, and indexing `.nup`s automatically from update files in your folders.

Please report what works and what doesn't in the issues, with the app's log.

## Permissions

| Permission | Why |
|---|---|
| All files access | to read and write game files where they are: `.nup` files are written and edited in place, Clean up deletes duplicates, and the game folders are searched |
| Install apps | only for updates: Android asks you to confirm each one |
| Internet | to refresh the Peanuts Native / BananaNative game lists and to check for updates. Nothing is uploaded |


## Download

Download `Kumquat.apk` from [Releases](../../releases). Android 8.0+ (arm64).

After that, Kumquat updates itself: it checks for a newer build once a day (or Settings → Updates →
Check for updates), downloads it, and Android installs it over the old one, keeping your settings.
Builds are signed with the project's own key for that, so an APK from somewhere else won't update yours.


## Building

```bash
git clone https://github.com/halasik3/Kumquat
cd Kumquat
./gradlew assembleDebug      # app/build/outputs/apk/debug/app-debug.apk
```

Needs JDK 17, Android SDK 34, NDK 28.2.13676358 and CMake 3.22.1.

**Signed builds.** CI signs release builds when the repository has four Actions secrets:
`SIGNING_KEYSTORE_B64`, `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS` and `SIGNING_KEY_PASSWORD`.
Without them it makes a debug build with a throwaway key, which can't update an installed copy and
is never offered by the in-app updater. A fork needs its own key, with its own app ID if it's
published, so its builds don't collide with these.

**Host tests** (no device; `pip install zstandard pycryptodome nsz`):

| Test | Checks |
|---|---|
| `tools/test_eden_export.py` | the Eden installs tool's NCA reading and NSP export, on synthetic encrypted NCAs |
| `tools/test_nup_tools.py` | folder → `.nup` and in-place compression, killed and resumed at many points |
| `tools/test_nup_edit.py` | Edit a `.nup` (add / remove), killed and resumed, compared with a fresh pack |
| `tools/test_nup_to_nsz.py` | `.nup → .nsz`: the NCZ read back with nsz's own block reader, every hash, ExeFS, RomFS and CNMT |
| `tools/test_roundtrip_importer.py` | `.nup → .nsz → .nup` through Peanuts Native's importer, built as a host library (see the file) |

## Reporting a bug

Open an [issue](https://github.com/halasik3/Kumquat/issues/new/choose) and pick **Bug report**. Attach the
job's log: in Kumquat, **History → Logs**, find the job, **Save…** (or **Share**). Don't attach keys, games
or Eden's `config.ini` (it holds a login token).

## Credits

Kumquat is a fork of **[nsz-to-nsp-android](https://github.com/ArticunoFruna/nsz-to-nsp-android) by
[ArticunoFruna](https://github.com/ArticunoFruna)**: the app, its architecture and the
on-device nsz runtime all start there. Thank you!

It also builds on:
- [nsz](https://github.com/nicoboss/nsz) by nicoboss: NSZ / XCZ compression.
- **The native ports:** [nxnative](https://github.com/seedds/nxnative) by seedds runs Switch games natively on Mac, iPhone and iPad. [Banana Native](https://git.eden-emu.dev/Wick3dPhant0m/BananaNative), by moceure and now maintained by Wick3dPhant0m, is its Android port. [Peanuts Native](https://github.com/igawa6/peanuts-native) by igawa6 is a fork of Banana Native for Switch 1 games.
  - Kumquat includes **Peanuts Native's game importer** (`app/src/main/cpp/nximport`, MIT, © seedds and contributors): the C code that decrypts NSP / NSZ / XCI files, applies updates and writes the `.nup`. Kumquat only adds zstd compression to it.
  - The **supported-games lists** for the version warning come from Peanuts Native and Banana Native.
- [nup](https://github.com/a55uka/nup) by a55uka: the specification and reference reader / writer of the `.nup` format (MIT), which the nxnative-based ports read. The desktop emulators Lichii and Eglantine open `.nup` files too.
- [Eden](https://git.eden-emu.dev/eden-emu/eden) and the yuzu family: the NAND layout and file provider that the Eden installs tool reads.
- Fonts: [Fredoka](https://github.com/hafontia/Fredoka-One) and [Nunito](https://github.com/googlefonts/nunito), SIL Open Font License 1.1 (see `licenses/`).
- [zstd](https://github.com/facebook/zstd) (BSD), [stb](https://github.com/nothings/stb) (public domain / MIT), [Chaquopy](https://chaquo.com/chaquopy/), [PyCryptodome](https://www.pycryptodome.org/), [python-zstandard](https://github.com/indygreg/python-zstandard).

Kumquat is not affiliated with Nintendo, Eden, nxnative, Banana Native or Peanuts Native.

## AI-generated code

Most of the code added in this fork was written by an AI model, **Claude (Anthropic)**, working
under the maintainer's direction. That covers the Eden installs tool, the `.nup` and `.nsz` tools, Clean up,
the version check, setup, updates and the UI theme.

- The maintainer decided what to build, tested it on a device, and sent back logs and screenshots. The **Status** section above says exactly what has been tested.
- AI-written code can be wrong in ways that look right. **Keep a backup** of anything you can't easily dump again before you delete, edit in place, or use "free space as it packs".
- The AI-written code is released under the same MIT license as the rest of the project. Reviews and fixes are very welcome.

## License

MIT; see [LICENSE](LICENSE). Copyright © 2026 ArticunoFruna (the original app) and Kumquat contributors.
Third-party code keeps its own license; see `app/src/main/cpp/NOTICE.md`.
