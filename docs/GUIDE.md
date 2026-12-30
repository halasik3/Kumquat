# Kumquat — reference guide

The details behind the [README](../README.md): how each tool works, what it checks, and how it's tested.

- [Which games play as .nup](#which-games-play-as-nup)
- [Eden installs](#eden-installs)
- [Switch 2 games](#switch-2-games)
- [Edit](#edit)
- [Updates without the base file](#updates-without-the-base-file)
- [Keeping update files](#keeping-update-files)
- [DLC and game versions](#dlc-and-game-versions)
- [Extracting a .nup or game files](#extracting-a-nup-or-game-files)
- [Switch 2 Editions](#switch-2-editions)
- [Compress](#compress)
- [Library](#library)
- [Checking and repairing a .nup](#checking-and-repairing-a-nup)
- [The Queue](#the-queue)
- [Clean up](#clean-up)
- [Saves](#saves)
- [Devices](#devices)
- [Where Kumquat keeps things](#where-kumquat-keeps-things)
- [Permissions](#permissions)
- [Testing in detail](#testing-in-detail)
- [Building](#building)

## Which games play as .nup

Peanuts Native and Banana Native don't emulate a Switch: they run each game's own code with fixes made for that game, its **game
profile**, which is made for one version of the game. Before building a `.nup`, Kumquat checks every game against their game lists
(refreshed daily) and shows a popup:

| Status | Means | Starts as |
|---|---|---|
| **Supported** | Switch 1: on Peanuts Native's list. Switch 2: marked supported by Banana Native | `.nup` |
| **Experimental** | a Switch 2 game Banana Native has a profile for but hasn't verified | `.nup` |
| **Not supported** | no game profile | `.nsz` for Eden |

Each game can be switched between `.nup` and `.nsz`, or all at once. When your update isn't the version the profile is made for,
the popup says so; build anyway and put the right update in later with **Edit**. In the Library the same check shows
as a badge: 🥜 Peanuts Native (Switch 1) or 🍌 Banana Native (Switch 2), with ✓, ✗ (made for another version) or ~ (experimental). Games without a profile get no badge.

**Forks** of the native players count too. cherry-native's list is built in; add others in **Settings › Game lists › Add a fork**
with a link to their game list (a GitHub page, a README, or any page or file that lists title IDs). A game only a fork lists gets
a badge with the fork's name. Forks you don't use can be turned off.

**Why not just an `.nsz`?** The native ports don't play an `.nsz` as it is: they import it into a `.nup` first, with the game's
files stored uncompressed, so you end up with two files, one of them full size. A Kumquat `.nup` is one file and stays compressed.
(Peanuts Native can also play an uncompressed `.nsp` / `.xci` in place, but then the game stays uncompressed.)

## Eden installs

Repack › **Eden installs** reads the updates and DLC you installed into Eden (**Manage Eden data → Install game content**; stable, nightly, Duo and other yuzu
forks). Eden's settings are read, so a NAND moved to an SD card is found too. If the folder picker opens on your phone storage,
tap ☰ and choose Eden.

- **One game with its base file**: in **Build › Files**. Add the game's file; under it, the updates and DLC Eden has of that game
  are listed to tick (Eden is read once per run, from the same app folder). A file that's as new is used instead of Eden's copy.
- **Every game at once** (Repack › **Eden installs**, **Queue all games**): every
  game in Eden whose base file is in your folders, each listed for a yes first, with the reasons anything is left out (no title
  key, a personalized ticket, files missing from the NAND). Each game is offered the newest update that matches its profile;
  you can pick another update from disk, or skip the game.
- **Just the updates and DLC, as `.nsz` / `.nsp`**, one file per game or one each. *Remove from Eden as it goes* deletes each
  one from Eden once its file is written, so big ones don't need room twice.
- Update and DLC files in your folders go in too; when Eden and a file have the same thing, the newer one is used.
- After a build from Eden installs, Kumquat offers to remove that game's copy from Eden (saves are kept), and the base game file too
  if you tick it. After a build in Build › Files, Clean up finds what Eden still has of it.
- Updates and DLC in Eden for games you no longer have are offered for removal.
- Title keys come from Eden's own folder; **Settings → Title keys** takes your console's `title.keys` for games Eden doesn't
  have keys for.

## Switch 2 games

Switch 2 games go to **Banana Native** as a `.nup`, made from a **dump folder** (from a Switch 2 dumping tool), not NSP / NSZ files.

- The folder can hold the whole game — `base/`, `updates/<version>/`, `dlc/<title ID>/<n>/` — or one `exefs/` + `romfs/` folder.
- *Free space as it packs* deletes each dumped file once it's safely in the `.nup`, so the dump and the `.nup` never need room side
  by side. A stopped run continues where it left off; it can also be paused partway.
- An update-only dump becomes an update-only `.nup`, marked to need its game.
- **A new update later:** dump just the update, then **Edit** → pick the game's `.nup` → **Add a dump folder**. No base file needed.

## Edit

Adds an update or DLC to a `.nup` or `.nsz`, swaps an update for another one — newer or older — or takes packages out. What to add:
NSP / NSZ / XCI / XCZ files, or (to a `.nup`) another `.nup` or a Switch 2 dump folder.

- **A `.nup` is changed in place**; there's no copy unless you make one. An `.nsz` is turned into a `.nup` in a work folder next to
  it, changed there, and written back as a new `.nsz` (needs about twice its size free while it works).
- **Adding** builds the new package into a temporary `.nup`, appends its data to your `.nup`, and rewrites the table of contents.
- **Swapping the update:** add the update you want and untick the one inside. Going back to an older one works the same way — for
  example to the version a native port supports.
- **An update needs the base game's data**, because it only holds what changed. That data comes from the `.nup` itself when its
  update is indexed (next section), otherwise from the base NSP / NSZ / XCI. DLC needs neither.
- **Removing** takes the package out of the table of contents, then closes up the space it used.
- The first edit makes 32 MB of room at the start of the file by moving the game data once; later edits only write into that room
  and at the end.
- Every step goes to a journal (`.edit` / `.editlog` next to the `.nup`) before it happens. If an edit stops, pick the same `.nup`
  and continue. Don't open the game while an edit is unfinished.

## Updates without the base file

Every Switch update patches the original base game: it reuses most of the base's data and brings only what changed. A `.nup` built
with an update still holds all the base data that update reuses — usually most of the game (86.9 % of Super Smash Bros. Ultimate's
with update 13.0.5).

So whenever a `.nup` is built or edited with an update, Kumquat saves a small **index** of that update, made from the update file
alone in seconds: which base data it reuses and where that sits in its files. A later update — newer or older — then takes the base
data it needs straight out of the `.nup`:

1. Edit first checks that the `.nup` holds all the base data the new update reads. If anything is missing, it stops before changing
   anything and asks for the base file.
2. While building, every byte is checked against the new update's own hashes, so a wrong guess ends in an error, never in a broken
   game.

When you use your base file, Kumquat also notes its layout (file tables and checksums), kept on your device, so later updates don't
have to guess it. Otherwise up to 1 MB is filled with zeros and checked against the update's hashes first.

For a `.nup` you already have, pick the update file it was built with once in Edit — or just keep that file in your folders:
Kumquat indexes it on its own. The Library shows **Indexed** or **Not indexed · needs base** for each `.nup`.

Indexes hold no game data: only positions, sizes and file names.

## Keeping update files

An update file lets you switch a `.nup` to that version later (with an index, without the base file). **Settings → Keep update
files** decides which ones Clean up leaves alone: the newest of each game (e.g. for Eden), the one its native profile is made for,
both (one file when they're the same), or neither. Asked on first start, and once after updating Kumquat.

## DLC and game versions

Each DLC records the oldest game version it's made for. A DLC newer than the game's update may stop the game starting, so:

- **Game files** and **Edit** show such DLC locked (🔒 needs update x.x.x); they stay out until a compatible update is in the list.
- Builds from **Eden** leave them out (Eden keeps them).
- When **Edit** moves a `.nup` to an older update, DLC inside that need a newer one are taken out. Kumquat asks first, and can keep a
  copy of the original `.nup`.
- Kumquat remembers each DLC's needed version when it reads one, so this works after the DLC's file is cleaned up.

## Extracting a .nup or game files

**Convert files** (".nup files become: A folder") or **Extract** on a game's page in the Library puts a `.nup`'s files back into a
folder: `base/`, `updates/<version>/` and `dlc/<title id>/<n>/`, each with its `exefs/` and `romfs/`. Tick which parts to write:
base game, updates, DLC, any of them — an update in a `.nup` is complete, so it can go out on its own. Every file is decompressed and
checked against its checksum. It needs free space for the parts picked; a stopped run continues where it left off. With an
**Extracted files folder** set (Settings → setup), that's where it goes. The folder is the layout **Build → Dump folder** reads, so after changing files (mods) it packs back into a `.nup`. A Switch 1 `.nup` usually holds only
the update package — the whole game as patched — so that's what comes out, not a separate untouched base game.

**Update applied** (a switch under the choices) writes the game as it plays instead: one `exefs/` and one `romfs/` at the top of the
folder, from the newest update (its `romfs/` is complete, the patch applied; the base's when the update has none). That's what tools
such as recomps usually ask for. Ticking DLC adds `dlc/` beside them. Dump folder packs this back too, but only as that version.

**Game files** (NSP, NSZ, XCI, XCZ) unpack the same way: **Convert files** › game files become **A folder (unpack)**. Pick all of a
game's files — base, update, DLC — since an update is read against its base; they go into one folder. It needs prod.keys and free
space for about twice the game while it works (Kumquat reads the files into a temporary `.nup` in the output folder, unpacks it, and
deletes it).

## Switch 2 Editions

A Switch 2 Edition is the Switch 1 game plus a second program for the Switch 2 (its ID starts with `04` and ends in `1`) and an
upgrade add-on (a DLC). Its `.nup` can hold two base packages: Edit labels them **Switch 1 game** and **Switch 2 program**. Some
apps take one base only (cherry-native: "nup contains 2 bases"). **Merge into one program** in Edit folds them into one base: the
Switch 2 program's code, with every program's files laid over each other (the Switch 2 program's own win). Only the table of
contents is rewritten; the files stay where they are. Updates and DLC of the Switch 1 game (`01…`) can be added to such a `.nup`.

## Compress

Makes an uncompressed `.nup` smaller — e.g. one your native port imported. It compresses a small sample first and estimates the
saving: at least 500 MB or 15 % of the file is queued, less only if you tick it. *Find uncompressed .nups in my folders* lists them
all. It works inside the file, so it needs no room for a second copy. Files over the size limit (64 MB by default) stay uncompressed
on purpose: the ports read a compressed file whole into memory.

## Library

Every game in your folders, once, with all its files (`.nup`, `.nsz`, `.nsp`, `.xci`, dump folders) on its page. The **To build**
filter lists games that have no `.nup` yet; **Build all** queues them all, with the same game check popup as one at a time.

**Artwork.** A game file brings its own picture; a game packed from a dump folder (Switch 2 games, mostly) has none. For those:

- **Look up artwork online** (Settings, on by default) looks the game up by its ID on api.nlib.cc. Switch 2 games are rarely there.
- With your own **SteamGridDB key** (Settings; free at steamgriddb.com › Preferences › API), games still without artwork are looked
  up by name, and a game's page gets **Find artwork** to choose one yourself.
- **Pick artwork** on a game's page takes any image on your device. **Use the game's own** goes back.
- **Save into the file** puts the picture inside the `.nup`, so it travels with the file: another device, or Kumquat after
  reinstalling, shows it without looking it up again. It's a small edit in place, as safe as **Edit**.

## Checking and repairing a .nup

**Check** on a game's page reads the whole `.nup` and compares every file with the checksum stored for it. A good file says
*Intact*. A damaged one says which part is hit — base game, update, or which DLC — and what to do about that part.

**Repair** puts good copies of just the damaged files back. Run **Check** first, then pick where they come from:

- **From files on this device**: your other `.nup` files of the game first, then the game's own NSP / NSZ / XCI / XCZ files in your
  folders (needs prod.keys, and free space for about twice those files while it reads them). Works offline.
- **From <device>**: a paired device, while Kumquat is open on it; it looks in its own `.nup` files of the game.

Only exact copies go in: each file is checked first, and a wrong one leaves the `.nup` as it was. A file found nowhere stays damaged,
and the log says so; then copy the `.nup` again, or put that part back with **Edit**.

## The Queue

Jobs run one at a time, top to bottom, also in the background (the screen stays on while a job runs with Kumquat open). Each shows its step, how
far it is and roughly how long is left. Free space is checked before a job is queued. The queue can be paused: Dump folder and
compressing in place stop partway and continue from there; other jobs finish first. A notification says when a job is done and how
much space it saved. Finished jobs move to **Repacks**, and anything that deleted files to **Clean up**, both inside the Queue tab: searchable,
grouped by day, with each job's log (colored, to copy, share or save), and kept when the app closes (the newest 300 repacks and 500 deletion
records). A failed job can be tried again with the same settings until the app closes.

## Clean up

Scans by itself when you open it, and suggests what you no longer need after repacking: files already inside a `.nup`, older updates, the same game stored twice, updates /
DLC still installed in Eden that you have as files, and Eden updates / DLC of games that are gone. Grouped by game; safe suggestions
come pre-ticked, risky ones explain why. A base game file is never pre-ticked. Update files you keep stay unticked. Nothing is
deleted until you confirm.

## Saves

**Saves** shows each game once, with every copy of its save: Eden and the native player on this device, and the same on each paired
device that has Saves open. Copies with the same letter are identical; dates are hints only (a copy can carry the date it was made).

- **The first sync of a game** is chosen by hand: **Use this one** on a copy, or **Use the newest copy for N games** for every game
  whose copies differ. With **The first time, the newest wins** (Options) it happens by itself instead.
- After that, when only one copy changed since the last sync, it goes to the others by itself, if **Sync by itself** is on. Between
  devices, each one passes on what changed on it, while Saves is open on both.
- **Use this one** makes a copy the save everywhere: this device's other app and every paired device with a different copy.
- **Never passed on:** a deleted save, or any write while the game is open or the native player is busy with that save.
- **Backups:** every replaced copy is backed up first, in `Documents/Kumquat/save-backups` (the newest 3 / 10 / 30 / all per game).
- **The native players' saves folder:** set the same one as theirs: **Settings › Library › Saves** in Peanuts Native and
  cherry-native, **Settings › System › Folders › Saves folder** in Banana Native 0.4.0 or newer (all keep saves by title ID, so one
  folder can serve them all). **An older Banana** only has a save folder per game: give each game its own folder inside, named with
  its title ID. **Never pick the whole saves folder for one game there:** that Banana clears the folder it saves to, so it can wipe
  every other game's saves. Saves warns when it finds a save sitting straight in the folder. With no folder set, Kumquat reads the players' **Back up saves**, and
  a save for them becomes a `.zip` in `Documents/Kumquat/save-imports` for their **Import save…**.
- **Saves from other devices go to:** where the game already is (default), Eden only, the native player only, or both.

## Devices

Two devices with Kumquat on the same Wi-Fi find each other. **Pair** once: both show a 6-digit code; tap **Codes match** on both if
they're the same. After that only paired devices can connect, and everything between them is encrypted (P-256 keys, AES-GCM).

- **Reachable:** only on Devices and Saves, while Kumquat is open (default), or always (in the background, with a notification).
- **Compare games** lists what one device has that the other doesn't, and the games with a newer update on one side. Tick what
  to send and **Send**; the other device's list is as of its last Library scan.
- **Sending:** **Send games** (your library as artwork tiles), other files, or a folder. The other side asks where to save — or, with
  **Games into game folders**, puts each into its own game folder (Switch 1 / Switch 2 `.nup`, `.nsz` for Eden) without asking.
- **Resuming:** data goes in 64 MB pieces, each checked as it arrives. If the connection drops, the sender reconnects by itself and continues,
  for up to 10 minutes since data last got through; a minute with nothing getting through counts as dropped. After that, **Resume**
  (at the top of Devices, and on Library › Sync), or send the same files again. Unfinished transfers are deleted after 24 hours
  (1 hour / 7 days in the options) and listed in Clean up.
- **Indexes** sync between paired devices by themselves (only ever added). The saved base-game layouts stay on the device that made them.

## Where Kumquat keeps things

| What | Where |
|---|---|
| Your games | the folders you choose in setup, plus Download and **Settings → Other folders to search** |
| Update indexes, DLC versions | `Documents/Kumquat/` — kept when Kumquat is uninstalled, and can be copied to another device |
| Logs (Repacks, Clean up) | inside the app; **Queue → Repacks / Clean up** to view, share or save |
| DLC names | inside the app, looked up once each (see Permissions) |
| `prod.keys`, `title.keys` | inside the app only. Switch 2 dump folders and `.nup` files don't need them; Switch 1 NSP / NSZ / XCI / XCZ files do |
| Artwork you picked or found | inside the app, unless you **Save into the file** |
| Save backups, save imports | `Documents/Kumquat/save-backups`, `Documents/Kumquat/save-imports` |
| Paired devices, this device's key | inside the app only |
| Base game layouts (see [Updates without the base file](#updates-without-the-base-file)) | inside the app |

## Permissions

| Permission | Why |
|---|---|
| All files access | to read and write game files where they are: `.nup` files are written and edited in place, Clean up deletes duplicates, and your folders are searched |
| Notifications | the Queue's progress, and when a job finishes |
| Install apps | only for updates: Android asks you to confirm each one |
| Internet | to refresh the Peanuts Native / Banana Native and fork game lists, check for updates, and download a small list of DLC names (weekly; no title ids are sent) — off in **Settings → Game lists**. Artwork: a game's ID to api.nlib.cc, and with your key its name to SteamGridDB (both off in Settings). **Devices** talks only to your paired devices on your own network |
| Wi-Fi state, network service discovery | **Devices**: to find other Kumquats on the same Wi-Fi and keep Wi-Fi awake during a transfer |

## Testing in detail

**Tested on a device** (AYN Thor and Odin 3, Peanuts Native 0.1.11, Banana Native, Eden Nightly):

- **Eden installs → one `.nup`**: Mario Kart 8 Deluxe and Super Mario Odyssey, played in Peanuts Native (6,113 compressed files read
  on the fly). **Queue all games**, the game check popup, removing Eden leftovers, freeing Eden's copy after a build.
- **Game files**: The Legend of Zelda: Breath of the Wild 1.9.0 with DLC, played.
- **Dump folder** (Switch 2): Fire Emblem: Fortune's Weave, played in Banana Native.
- **Edit**: an MK8D `.nup` moved from 3.0.5 to 4.0.1 in place; an `.nsz` edited; Xenoblade Chronicles 3 moved from 3.0.0 back to 2.2.1
  **without the base file** — the hash check passed and the game reaches the main menu; Super Smash Bros. Ultimate swapped from 13.0.5 to
  13.0.4 with the base file, then back to 13.0.5 without it, using the layout noted in the first edit — played.
- **Convert files**: the MK8D `.nup` as one `.nsz` plays in Eden, Booster Course Pass included.
- Queue, finished-job logs, Library with its 🥜 / 🍌 badges, Clean up by game, setup, signed builds and in-app updates.

**Same code as the tested parts, not yet tried on a device:** Eden installs → updates and DLC only; Game files → `.nsz` / both;
`.nsz` → `.nup`; Edit → add DLC / remove packages; Compress (host-tested with forced kills).

**New in 1.1.0, not yet tried on a device:** keeping update files, the DLC version checks, automatic indexing from update files in
your folders, offers in the Library.

## Building

```bash
git clone https://github.com/halasik3/Kumquat
cd Kumquat
./gradlew assembleDebug      # app/build/outputs/apk/debug/app-debug.apk
```

Needs JDK 17, Android SDK 34, NDK 28.2.13676358 and CMake 3.22.1.

**Signed builds.** CI signs release builds when the repository has four Actions secrets: `SIGNING_KEYSTORE_B64`,
`SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS` and `SIGNING_KEY_PASSWORD`. Without them it makes a debug build with a throwaway key,
which can't update an installed copy. A fork needs its own key, and its own app ID if it's published.

**Host tests** (no device; `pip install zstandard pycryptodome nsz`):

| Test | Checks |
|---|---|
| `tools/test_eden_export.py` | Eden installs' NCA reading and NSP export, on synthetic encrypted NCAs |
| `tools/test_nup_tools.py` | Dump folder and in-place compression, killed and resumed at many points |
| `tools/test_nup_edit.py` | Edit (add / remove), killed and resumed, compared with a fresh pack |
| `tools/test_base_gaps.c` | a base game's layout, noted and read back exactly (build line at the top of the file) |
| `tools/test_repair_twice.py` | Repair from two sources in turn on one `.nup` (as From files on this device does): intact after |
| `tools/test_nup_extract.py` | a `.nup` extracted to a folder: identical to the dump it came from, continued after a stop, and packed back again |
| `tools/test_extract_merged.py` | Update applied: the newest update's exefs/ and romfs/ (the base's romfs when the update has none), DLC beside them |
| `tools/test_nup_to_nsz.py` | `.nup → .nsz`: the NCZ read back with nsz's own reader, every hash, ExeFS, RomFS and CNMT |
| `tools/test_roundtrip_importer.py` | `.nup → .nsz → .nup` through Peanuts Native's importer, built as a host library |
