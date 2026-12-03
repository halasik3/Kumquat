<h1 align="center">
  <br>
  <img src="docs/kumquat-logo.svg" alt="Kumquat" width="180">
  <br>
  <b>Kumquat</b>
  <br>
</h1>

<h4 align="center"><b>Kumquat</b> is an open-source Android toolbox that packs your Nintendo Switch games the way native-port launchers like to eat them: whole.
<br>
Game files, updates and DLC go in — one compressed file comes out.
</h4>

<p align="center">
  <a href="#what-it-does">What it does</a> •
  <a href="#status">Status</a> •
  <a href="#download">Download</a> •
  <a href="#building">Building</a> •
  <a href="#credits">Credits</a> •
  <a href="#ai-generated-code">AI-generated code</a> •
  <a href="#license">License</a>
</p>

---

A kumquat is the citrus you eat in one bite, peel and all. Kumquat does that with Switch games:
base game, update and DLC in one `.nup` that Peanuts Native and BananaNative play directly, with
no import step and no second copy. It also gets updates and DLC back out of Eden (and other yuzu
forks), converts between NSP and NSZ, and clears out the duplicates left behind.

Everything runs on the device, with buttons only: no PC, no Termux, no typing commands.

> [!IMPORTANT]
> Kumquat is not an emulator and contains no Nintendo keys, firmware or games. It works only on
> files and `prod.keys` dumped from **your own** console and games.

## What it does

| Tab | What it's for |
|---|---|
| **Queue** | `.nsp` → `.nsz`, `.xci` → `.xcz` and back, compressed on the device (nsz block mode). |
| **Repack → From Eden** | Reads the updates and DLC installed in Eden (stable, nightly, Duo, other yuzu-family forks). Saves them either as **one NSP / NSZ per update or DLC**, which Eden and other emulators can play, or as **one `.nup`** with the base game, update and DLC together, which only Peanuts Native, BananaNative, Lichii and Eglantine can play. Updates and DLC you have as files can go into the `.nup` too. |
| **Repack → Game files → .nup / .nsz** | NSP / NSZ / XCI / XCZ of a Switch 1 game (+ update, DLC) → one compressed `.nup` for Peanuts Native, one `.nsz` for Eden (game, update and DLC in one file), or both. |
| **Repack → Dump folder → .nup** | A Switch 2 dump folder → `.nup` for BananaNative, freeing space as it goes. |
| **Repack → Edit a .nup** | Add a newer update or DLC to a `.nup`, or remove packages, in place. |
| **Repack → .nup ⇄ .nsz** | Pick either, get the other: a `.nup` becomes one `.nsz` for Eden (game with its update built in, DLC inside); an `.nsz` / `.nsp` / `.xci` / `.xcz` of one game becomes a `.nup`. |
| **Repack → Compress a .nup** | zstd-compresses a raw `.nup`, in place when there's no room for a copy. |
| **Clean up** | Finds copies you no longer need: files already inside a `.nup`, older updates, the same game twice, updates/DLC still installed in Eden. Nothing is deleted until you confirm. |

Also built in:
- **Game list check**: warns when a game version isn't on Peanuts Native's or BananaNative's list of supported versions (both lists are refreshed from their repositories).
- **Found in your folders**: finds a game's update and DLC files in your game folders and Download, and offers them with an Add button.
- **Setup**: All files access and your Switch 1 / Switch 2 game folders, set once and used by every tool.
- Files are named after what's inside: `Mario Kart 8 Deluxe (Update 4.0.1) + 1 DLC.nup`.
- Long jobs can be resumed: packing, in-place compression and editing keep a journal and continue after a crash or a forced stop.

## Status

This is early software. Here's how much of it has been tested, and how:

**✅ Tested on a device** (AYN Thor, Peanuts Native 0.1.11, Mario Kart 8 Deluxe)
- **From Eden → One .nup**: the update and DLC were read from Eden Nightly and packed with the base NSP. Peanuts Native loads the `.nup`, with 6,113 compressed files read on the fly.
- **Edit a .nup → add an update**: a 3.0.5 `.nup` was moved to update 4.0.1 (v1507328) in place, then renamed to match. Peanuts Native reads it as 4.0.1 with the DLC.
- Picking an Eden flavour, the base game file and the output folder; game naming; the version warning.
- **.nup → .nsz**: the MK8D `.nup` converted to one NSZ (game + update 4.0.1 + DLC) plays in Eden, including a Booster Course Pass track (Tour Madrid Drive), which needs the DLC.

**🟡 Should work: same code path as the tested features, not yet tried on a device**
- **From Eden → .nsp / .nsz**: the same `export_title` step that the `.nup` export runs first.
- **Game files → .nup**: the same Peanuts Native importer call that From Eden uses.
- **Edit a .nup → add DLC / remove packages**: the same in-place edit engine. Host tests kill and resume it at dozens of points and compare the result package by package.
- **Compress a .nup** and **Dump folder → .nup**: host-tested the same way, including forced kills.
- **Update / DLC files from outside Eden** and **Found in your folders**: the same file reader and `.nup` writer as above.

**🧪 New, not yet confirmed**
- **.nsz → .nup** and **Game files → .nsz / both**: host-tested round trip, .nup → .nsz → .nup through Peanuts Native's own importer (built for the host) gives back the same game and DLC files.
- **Updates in the app** (Settings → Updates).
- **Clean up**: its matching rules were fixed after the first device test.
- **Setup** (game folders, pickers that open in them).

**Good to know**
- After a `.nup` gets a different update (with Edit a .nup), delete that game's pack in Peanuts Native and let it build again. A pack made for the old update left Mario Kart 8 Deluxe with a black screen; after a rebuild it renders.

Please report what works and what doesn't in the issues, with the app's log.

## Download

Get `Kumquat.apk` from the [`latest` release](../../releases/tag/latest), built by GitHub Actions
from every push. Android 8.0+ (arm64).

After that, Kumquat updates itself: it checks for a newer build once a day (or Settings → Updates →
Check for updates), downloads it, and Android installs it over the old one, keeping your settings.
Builds are signed with the project's own key for that, so an APK from somewhere else won't update yours.

> Coming from **NSZ Tool** (the name before 1.11)? Kumquat is a new app ID with a fixed signing key:
> install it next to NSZ Tool, set it up once, then uninstall NSZ Tool.

## Building

```bash
git clone https://github.com/halasik3/nsp-to-nsz-android
cd nsp-to-nsz-android
./gradlew assembleDebug      # app/build/outputs/apk/debug/app-debug.apk
```

Needs JDK 17, Android SDK 34, NDK 28.2.13676358 and CMake 3.22.1.

Host tests (no device): `python3 tools/test_eden_export.py`, `tools/test_nup_tools.py`, `tools/test_nup_edit.py`.

## Credits

Kumquat is a fork of **[nsz-to-nsp-android](https://github.com/ArticunoFruna/nsz-to-nsp-android) by
[ArticunoFruna](https://github.com/ArticunoFruna)**: the app, its architecture and the
on-device nsz runtime all start there. Thank you!

It also builds on:
- [nsz](https://github.com/nicoboss/nsz) by nicoboss: NSZ / XCZ compression.
- [Peanuts Native](https://github.com/igawa6/peanuts-native): Kumquat includes Peanuts Native's own game importer, the C code that decrypts NSP / NSZ / XCI files, applies updates and writes the `.nup` (`app/src/main/cpp/nximport`, MIT; Kumquat only adds zstd compression to it). The `.nup` files Kumquat makes use the format that Peanuts Native and BananaNative read. The desktop emulators Lichii and Eglantine open `.nup` files too.
- [nup](https://github.com/a55uka/nup) by a55uka: the `.nup` reference reader / writer (MIT).
- [BananaNative](https://git.eden-emu.dev/Wick3dPhant0m/BananaNative) by Wick3dPhant0m: its supported-games list.
- [Eden](https://git.eden-emu.dev/eden-emu/eden) and the yuzu family: the NAND layout and file provider that From Eden reads.
- [zstd](https://github.com/facebook/zstd) (BSD), [stb](https://github.com/nothings/stb) (public domain / MIT), [Chaquopy](https://chaquo.com/chaquopy/), [PyCryptodome](https://www.pycryptodome.org/), [python-zstandard](https://github.com/indygreg/python-zstandard).

Kumquat is not affiliated with Nintendo, Eden, Peanuts Native or BananaNative.

## AI-generated code

Most of the code added in this fork was written by an AI model, **Claude (Anthropic)**, working
under the maintainer's direction. That covers From Eden, the `.nup` tools, Clean up, the game
list check, setup and the UI theme.

- The maintainer decided what to build, tested it on a device, and sent back logs and screenshots. The **Status** section above says exactly what has been tested.
- AI-written code can be wrong in ways that look right. **Keep a backup** of anything you can't easily dump again before you delete, edit in place, or use "free space as it packs".
- The AI-written code is released under the same MIT license as the rest of the project. Reviews and fixes are very welcome.

## License

MIT; see [LICENSE](LICENSE). Copyright © 2026 ArticunoFruna and contributors.
Third-party code keeps its own license; see `app/src/main/cpp/NOTICE.md`.
