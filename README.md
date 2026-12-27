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
<br>
It also keeps your library tidy and can keep your saves in step across Eden, the native ports and your other devices.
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
  <a href="#reporting-a-bug">Reporting a bug</a> •
  <a href="docs/GUIDE.md">Reference guide</a> •
  <a href="#credits">Credits</a> •
  <a href="#ai-generated-code">AI-generated code</a> •
  <a href="#license">License</a>
</p>

---

Kumquat turns each of your Switch games — base game, update and DLC — into one compressed file, in
the format of the app you play it in: `.nup` for Peanuts Native, Banana Native and their forks, `.nsz` for Eden.

- **Less space.** Games are compressed. Some shrink by half, others only a little.
- **A tidier library.** One file per game. Finished a game? Delete one file. **Clean up** finds what's left over.
- **Eden to native in a few taps.** Updates and DLC you installed in Eden go into the game's `.nup` with its base file: tick them in
  **Build**, or build every game whose base file is in your folders at once in **Eden installs**.
- **Switch 2 games too.** A Switch 2 dump folder packs straight into a `.nup`, no `prod.keys` needed.
- **Change versions later.** Put in a newer update, or go back to the one a native port supports — usually without the base game file.
- **Saves everywhere.** One save, kept the same in Eden and the native players, and across your devices.
- **Out again when you need it.** Unpack a `.nup` or a game file into a folder: for mods, or with the update applied for tools
  such as recomps.
- **Your devices together.** Pair two devices over Wi-Fi once, then send games between them — straight into the right game folder,
  resuming if the connection drops. **Compare games** shows what only one of them has; **Send games** hides what the other
  already has.
- **Know your files are good.** **Check** reads a `.nup` back and tells you whether anything is damaged, and in which part.
  **Repair** puts good copies of just those files back, from another copy of the game in your folders or from your other device
  while Kumquat is open on it.

Everything happens on your phone, no PC needed. (The name: a kumquat is the citrus you eat in one
bite, peel and all.)

> [!IMPORTANT]
> Kumquat is not an emulator and contains no Nintendo keys, firmware or games. It works only on
> files and `prod.keys` dumped from **your own** console and games.

## Quick start

1. **Install** `Kumquat.apk` from the [latest release](../../releases) (Android 8.0+, arm64).
2. **Set up** on first start: your `prod.keys`, **All files access**, and your games folders. Only play Switch 2 games? You can
   skip `prod.keys`: they're needed only for Switch 1 game files (NSP, NSZ, XCI, XCZ).
3. **Open Repack → Build** and pick where your game is:
   - NSP / NSZ / XCI files → **Files** (updates and DLC installed in **Eden** can be ticked in there);
   - a dump folder (e.g. a Switch 2 dump) → **Dump folder**.
4. **Check the popup**: it says which games the native ports can play, and makes the others `.nsz` for Eden.
5. **Let it build** in the **Queue** tab; you can leave the app meanwhile. Then add the file in Peanuts Native, Banana Native or Eden and play.

### Where will you play it?

| You play it in | Make | |
|---|---|---|
| **Eden** and other yuzu forks | `.nsz` | Eden can't read `.nup` |
| **Peanuts Native / Banana Native** | `.nup` | plays as it is, still compressed |

The native ports only play games they have a **game profile** for, made for one version of the game.
Kumquat checks this for you. Playing a game in both? Make both, or convert later with **Convert files**.

## What it does

| | |
|---|---|
| **Queue** | Your jobs, one after another, with progress and time left. Can be paused. Finished ones move to **Repacks** and **Clean up** (everything deleted, and why), searchable and kept after closing the app. |
| **Library** | Every game you have, once, with all its files, 🥜 / 🍌 badges for whether Peanuts Native / Banana Native (or a fork) can play it, and offers when an update or DLC for it is in your folders. Tap a game for what's inside (DLC by name) and its history. **Indexed** means updates go in without the base file. **Check** tells whether a `.nup` is intact; **Repair** puts good copies of just the damaged files back, from another copy of the game in your folders (another `.nup`, or its NSP / NSZ / XCI files) or from your other device while Kumquat is open on it. **Build all** opens Build › Files with every game that has no `.nup` yet picked. Games without artwork (Switch 2 dumps, mostly) can get one, looked up online or picked by you, and saved into the `.nup`. |
| **Build** | **Files**: NSP / NSZ / XCI / XCZ files into one `.nup`, one `.nsz`, or both; updates and DLC installed in Eden can be ticked in. **Dump folder**: a dump (e.g. Switch 2) into a `.nup`, freeing space as it packs. |
| **Eden installs** | Updates and DLC installed in Eden saved as `.nsz` / `.nsp` files, or every game with a base file in your folders built at once; can free Eden's copy afterwards. |
| **Convert files** | Changes a file's format, several files at once: a `.nup` into an `.nsz` for Eden, a game file into a `.nup`, compressed / uncompressed (`.nsp` ⇄ `.nsz`, `.xci` ⇄ `.xcz`), or a `.nup` or a game's files back out into a folder — base, updates and DLC as they are (e.g. for mods), or **Update applied**: the game as it plays, in one exefs/ + romfs/. |
| **Edit** | Add or remove updates and DLC in a `.nup` or `.nsz`, or swap the update for a newer or older one. No base file needed when the update installed is indexed. |
| **Compress** | Shrinks an uncompressed `.nup` in place, e.g. one your native port imported. |
| **Clean up** | Finds leftovers: files already in a `.nup`, older updates, duplicates, copies still in Eden, unfinished transfers, renames for old-style names. Delete for good or move to Kumquat trash. Nothing is removed until you confirm. |
| **Saves** (in the Library) | Your saves, kept the same in Eden, the native players and on your other devices. Each game shows whether every copy matches; pick the one to keep and it's copied everywhere, with a backup of the old one. After the first time, a newer save goes to the other copies by itself (between devices: while Saves is open on both). |
| **Devices** (in the Library) | Pair two devices on the same Wi-Fi once. Send games from your library and other files between devices — games can go straight into the right folder. **Compare games** shows what one device has that the other doesn't, or has with a newer update; **Send games** hides what the other device already has (a switch shows it). Transfers resume after a dropped connection. Indexes sync by themselves. |
| **Keep screen on** (Settings) | While a job or transfer runs with Kumquat open, the screen stays on, so apps that turn Wi-Fi off or lower the clocks when it goes off don't cut or slow it. After 30 seconds untouched it can dim, or show a black screen with just the time, battery and progress (for AMOLED). |

Everywhere, DLC that needs a newer game version than the file will have is left out, so the game still starts.

The details — how editing and indexes work, what's checked, where things are kept — are in the
**[reference guide](docs/GUIDE.md)**.

## Status

Early software. Tested on an AYN Thor and Odin 3 with Peanuts Native 0.1.11, Banana Native and Eden Nightly.

**✅ Tested on a device**
- **Eden installs**: Queue all games, and one game on its own (before 1.5.5, when Eden installs still built single games): Mario Kart 8 Deluxe, Super Mario Odyssey — played
- **Build › Files**: Breath of the Wild 1.9.0 with DLC — played
- **Dump folder** (Switch 2): Fire Emblem: Fortune's Weave — played in Banana Native
- **Edit**: Mario Kart 8 Deluxe moved to update 4.0.1; Xenoblade Chronicles 3 moved back to 2.2.1 without the base file — reaches the main menu; Super Smash Bros. Ultimate swapped between 13.0.4 and 13.0.5 without the base file — played
- **Convert files**: `.nup` → `.nsz`, Mario Kart 8 Deluxe with DLC — played in Eden; a base game file unpacked into a folder
- Queue, Library with its 🥜 / 🍌 badges, Clean up, setup, in-app updates
- **Devices** (Odin 3 ⇄ Thor): pairing, index sync, sending games — Super Mario Odyssey (5 GB in about 5 minutes) and Breath of the Wild; a transfer cut twice by turning Wi-Fi off resumed and the game loads into the map; Send games hiding what the other device has
- **Saves**: Eden ⇄ native on one device; a save taken from the Odin to the Thor, played, and back — loads
- **Keep screen on**: the black screen

**🟡 Should work, not tried on a device yet**
- Eden installs as separate files, Build › Files → `.nsz`, Edit → add DLC / remove, Compress

**🆕 New in 1.5.5, not tried on a device yet**
- Check and Repair, Compare games, Build all, unpacking with an update or Update applied, Eden's updates and DLC in Build › Files,
  the minute-of-silence stop on transfers, Dim

**🆕 New in 1.5.0, not tried on a device yet**
- Original base game, Clean up's kept bases and Kumquat trash, file name styles, update choices, "Always" reachable in the background, saves through an import `.zip` (when no saves folder is set)

**🆕 New in 1.1.0, not tried on a device yet**
- Keep update files, DLC version checks, automatic indexing, offers in the Library

Details in the [guide](docs/GUIDE.md#testing-in-detail). Please report what works and what doesn't.

## Download

Download `Kumquat.apk` from [Releases](../../releases). Android 8.0+ (arm64). After that, Kumquat offers its
own updates (Settings → Updates) and Android installs them over the old version, keeping your settings.
Building it yourself: see the [guide](docs/GUIDE.md#building).

## Translations

Kumquat is in English, Polish, Simplified and Traditional Chinese, Spanish, Brazilian Portuguese and Russian. All but English are
machine translations (MTL by halasik3, not proof-read), so fixes from people who speak the language are very welcome — see
**[TRANSLATING.md](TRANSLATING.md)**: one text file, no coding.

## Reporting a bug

Open an [issue](https://github.com/halasik3/Kumquat/issues/new/choose) and pick **Bug report**. Attach the
job's log: in Kumquat, **Queue → Repacks**, find the job, open its **Log**, **Save…** (or **Share**). Don't attach keys, games
or Eden's `config.ini` (it holds a login token).

## Credits

Kumquat is a fork of **[nsz-to-nsp-android](https://github.com/ArticunoFruna/nsz-to-nsp-android) by
[ArticunoFruna](https://github.com/ArticunoFruna)**: the app, its architecture and the
on-device nsz runtime all start there. Thank you!

It also builds on:
- [nsz](https://github.com/nicoboss/nsz) by nicoboss: NSZ / XCZ compression.
- **The native ports:** [nxnative](https://github.com/seedds/nxnative) by seedds runs Switch games natively on Mac, iPhone and iPad. [Banana Native](https://git.eden-emu.dev/Wick3dPhant0m/BananaNative), by moceure and now maintained by Wick3dPhant0m, is its Android port. [Peanuts Native](https://github.com/igawa6/peanuts-native) by igawa6 is a fork of Banana Native for Switch 1 games.
  - Kumquat includes **Peanuts Native's game importer** (`app/src/main/cpp/nximport`, MIT, © seedds and contributors): the C code that decrypts NSP / NSZ / XCI files, applies updates and writes the `.nup`. Kumquat adds zstd compression, reading an update's base data from an existing `.nup` (`nx_basemap.c`), and reading each DLC's required game version.
  - The **game lists** behind the game check and badges come from Peanuts Native and Banana Native, and from forks: [cherry-native](https://github.com/skoghostz/cherry-native) by skoghostz is built in.
- Artwork for games that have none of their own: [api.nlib.cc](https://api.nlib.cc) by game ID, and [SteamGridDB](https://www.steamgriddb.com) by name with your own key.
- [nup](https://github.com/a55uka/nup) by a55uka: the specification and reference reader / writer of the `.nup` format (MIT), which the nxnative-based ports read. The desktop emulators Lichii and Eglantine open `.nup` files too.
- [Eden](https://git.eden-emu.dev/eden-emu/eden) and the yuzu family: the NAND layout and file provider that the Eden installs tool reads.
- [hactool](https://github.com/SciresM/hactool) and [switchbrew](https://switchbrew.org/): the documentation of the Switch formats (BKTR patches, CNMT) the index and DLC checks follow.
- Fonts: [Fredoka](https://github.com/hafontia/Fredoka-One) and [Nunito](https://github.com/googlefonts/nunito), SIL Open Font License 1.1 (see `licenses/`).
- [zstd](https://github.com/facebook/zstd) (BSD), [stb](https://github.com/nothings/stb) (public domain / MIT), [Chaquopy](https://chaquo.com/chaquopy/), [PyCryptodome](https://www.pycryptodome.org/), [python-zstandard](https://github.com/indygreg/python-zstandard).

Kumquat is not affiliated with Nintendo, Eden, nxnative, Banana Native or Peanuts Native.

## AI-generated code

Most of the code added in this fork was written by an AI model, **Claude (Anthropic)**, working
under the maintainer's direction. That covers the Eden installs tool, the `.nup` and `.nsz` tools, Clean up,
the game check, updates without the base file, the Library, Saves, Devices, setup, updates and the UI theme.

- The maintainer decided what to build, tested it on a device, and sent back logs and screenshots. [Testing in detail](docs/GUIDE.md#testing-in-detail) says exactly what has been tested.
- AI-written code can be wrong in ways that look right. **Keep a backup** of anything you can't easily dump again before you delete, edit in place, or use "free space as it packs".
- The AI-written code is released under the same MIT license as the rest of the project. Reviews and fixes are very welcome.

## License

MIT; see [LICENSE](LICENSE). Copyright © 2026 ArticunoFruna (the original app) and Kumquat contributors.
Third-party code keeps its own license; see `app/src/main/cpp/NOTICE.md`.
