# Changelog

A release is published from GitHub → Actions → Build APK → Run workflow (on `main`, with "Publish this build as a release" ticked), or by pushing a version tag (`v1.14.0`). Its notes are that version's section below.
Every push to the development branch also updates the rolling `latest` pre-release, which the
in-app updater follows.

## [1.14.0] — 2026-12-03

First release as **Kumquat** (formerly NSZ Tool, a fork of ArticunoFruna's nsz-to-nsp-android).

### Added
- **Repack → From Eden**: updates and DLC installed in Eden (any flavour or yuzu-family fork) back
  out: only the updates and DLC as NSZ / NSP (one file per game or one each, optionally removed
  from Eden as each file is written), or packed with the base game into one `.nup`. Update / DLC
  files from outside Eden can go in too, and the game's files found in your folders are offered.
- **Repack → Game files → .nup / .nsz**: one game's NSP / NSZ / XCI / XCZ into a compressed `.nup`
  (Peanuts Native's own importer), an Eden `.nsz` with game, update and DLC in one file, or both.
- **Repack → Dump folder → .nup** for BananaNative, freeing space as it packs.
- **Repack → Edit a .nup / .nsz**: add an update or DLC, remove packages; a `.nup` in place, an
  `.nsz` through a work `.nup`. Renames the file to match what's inside.
- **Repack → .nup ⇄ .nsz**: a `.nup` into one Eden `.nsz`, or an `.nsz` / `.nsp` / `.xci` / `.xcz`
  into a `.nup`.
- **Repack → Compress a .nup**: in place when there's no room for a copy; resumable.
- **Clean up**: finds files already inside a `.nup`, older updates, duplicates, and Eden installs
  you no longer need. Risky ones are never pre-ticked; Eden DLC comes with a warning.
- **Setup**: All files access and your Switch 1 / Switch 2 game folders, used by every tool.
- **Game list check** against Peanuts Native's and BananaNative's supported versions.
- **Updates in the app** from signed builds (Settings → Updates).
- New name, icon and handheld-friendly look.

### Changed
- App ID is now `io.github.halasik3.kumquat` and builds are signed with a fixed key: install once
  next to NSZ Tool, then uninstall NSZ Tool.
