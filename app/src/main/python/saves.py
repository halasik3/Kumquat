"""Game saves between Eden and the native players (Peanuts / Banana / cherry-native), on plain folders.

Eden's side is copied in and out of a staging folder by the app (its files sit behind Eden's DocumentsProvider); everything
here works on plain paths: the native saves folder, the native players' backups, Kumquat's own backups, the staging copies.

A save is two parts: the main save and the device save (a game that has one). Native layout (SavesFolder, SaveStore):
  <saves folder>/<TITLE ID>          the first user's save
  <saves folder>/<TITLE ID>_device   its device save
  <save>.lock                        held while the game runs
  <save>.pend1 / .pend2, <save>.restore-set, <part>.copying
                                     a restore or copy the player hasn't finished: never touched then
Native backups: <switch folder>/save-backups/<TITLE ID>/<yyyyMMdd-HHmmss…>/{main,device}/ with <name>.manifest.tsv beside it
("# nxnative save backup 1", then f<TAB>sha256<TAB>size<TAB>path and d<TAB>path lines).
An import .zip the players take (SaveZip.importRoot): main/… and device/… at its top.

Which side wins (decide): each pair remembers the fingerprint of the save at the last sync. One side changed since: that one
(safe to do by itself). Both changed: the user chooses. None recorded yet: the user chooses (the first sync is never automatic).
File times and sizes are shown as hints only: a sync app can keep old times, and many saves never change size.

Every replace backs the replaced save up first (Kumquat's own backups, the newest KEEP of each game kept).
"""
import errno
import hashlib
import json
import os
import re
import shutil
import time
import zipfile

MANIFEST_HEAD = "# nxnative save backup 1"
KEEP = 10          # backups kept per game; 0 = all (Saves › Backups kept)


def set_keep(n):
    global KEEP
    KEEP = max(0, int(n))
_BUSY_SUFFIXES = (".pend1", ".pend2", ".copying")


def _ok(**kw):
    return json.dumps(dict(ok=True, **kw))


def _err(ex):
    return json.dumps({"ok": False, "error": str(ex)})


def _files(d):
    """[(relative path, absolute path)] of every file under d, sorted; [] for a folder that isn't there."""
    out = []
    if not d or not os.path.isdir(d):
        return out
    for root, dirs, names in os.walk(d):
        dirs.sort()
        for n in sorted(names):
            p = os.path.join(root, n)
            out.append((os.path.relpath(p, d).replace(os.sep, "/"), p))
    return out


def _sha(p):
    h = hashlib.sha256()
    with open(p, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()


# fingerprints of files already read: path → (size, mtime_ns, sha256, inode). A file whose size and time are unchanged isn't read again.
_SHA = {}
_SEEN = set()
_CACHE = None
_DIRTY = False


def set_cache(path):
    """Where the fingerprints are kept between runs (read once)."""
    global _CACHE, _SHA
    if _CACHE == path:
        return
    _CACHE = path
    try:
        with open(path, encoding="utf-8") as f:
            _SHA = {k: tuple(v) for k, v in json.load(f).items()}
    except Exception:  # noqa
        _SHA = {}


def save_cache():
    """Writes the fingerprints out; only files seen this run are kept once the list grows big."""
    global _DIRTY, _SHA
    if not _CACHE or not _DIRTY:
        return
    if len(_SHA) > 20000:
        _SHA = {k: v for k, v in _SHA.items() if k in _SEEN}
    try:
        tmp = _CACHE + ".new"
        with open(tmp, "w", encoding="utf-8") as f:
            json.dump(_SHA, f)
        os.replace(tmp, _CACHE)
        _DIRTY = False
    except Exception:  # noqa
        pass


def _sha_of(p, st):
    global _DIRTY
    _SEEN.add(p)
    v = _SHA.get(p)
    # the change time too: an app can set a file's date back after writing it (Peanuts Native does), but not that
    if v and len(v) == 5 and v[0] == st.st_size and v[1] == st.st_mtime_ns and v[3] == st.st_ino and v[4] == st.st_ctime_ns:
        return v[2]
    h = _sha(p)
    _SHA[p] = (st.st_size, st.st_mtime_ns, h, st.st_ino, st.st_ctime_ns)
    _DIRTY = True
    return h


def _info(main, device, changed=False):
    """The save's fingerprint (paths, sizes and contents of both parts), size, file count and newest file time.
    [changed]: the time is when a file last changed on this device (the later of its date and its change time) — for the native
    saves folder, whose player writes saves with old file dates; not for copies Kumquat made itself (those change when copied)."""
    h = hashlib.sha256()
    n = size = 0
    newest = 0.0
    for part, d in (("main", main), ("device", device)):
        for rel, p in _files(d):
            st = os.stat(p)
            h.update(f"{part}/{rel}\0{st.st_size}\0{_sha_of(p, st)}\n".encode())
            n += 1
            size += st.st_size
            newest = max(newest, st.st_mtime, st.st_ctime if changed else 0)
    return {"fp": h.hexdigest() if n else "", "files": n, "bytes": size, "mtime": int(newest * 1000)}


def info(main, device="") -> str:
    """{"ok", "fp", "files", "bytes", "mtime"} of a save (fp "" when it has no file)."""
    try:
        return _ok(**_info(main, device))
    except Exception as ex:  # noqa
        return _err(ex)


def decide(last_a, last_b, a, b) -> str:
    """Which way a pair of saves goes. a, b: each side's fingerprint now ("" = no save); last_a, last_b: each side's right
    after the last sync ("" = never synced; the two can differ, e.g. a device save only one side keeps).
    "same" (identical files) | "a" (a's goes to b) | "b" | "choose" (first time, or both changed) | "none" (neither has a save)
    | "kept" (they differ, but neither changed since the last sync: never called in sync, never moved by itself)."""
    if not a and not b:
        return "none"
    if a == b:
        return "same"
    if not last_a and not last_b:
        return "choose"
    ca, cb = a != last_a, b != last_b
    if not ca and not cb:
        return "kept"
    # one side changed since the last sync: that one goes — unless its save is gone (a deletion is never passed on by itself)
    if ca and not cb:
        return "a" if a else "choose"
    if cb and not ca:
        return "b" if b else "choose"
    return "choose"


# ------------------------------------------------------------------ the native saves folder

def native_paths(root, tid):
    t = tid.upper()
    main = os.path.join(root, t)
    return main, main + "_device"


def _busy(main):
    """Why the native player's save can't be written now, or None: a restore or copy it hasn't finished, or the game running."""
    dev = main + "_device"
    for b in (main, dev):
        for s in _BUSY_SUFFIXES:
            if os.path.exists(b + s):
                return "the player hasn't finished a restore or copy of this save (open the game in it once, then try again)"
    if os.path.exists(main + ".restore-set"):
        return "the player hasn't finished a restore of this save (open the game in it once, then try again)"
    lock = main + ".lock"
    if os.path.exists(lock):
        try:
            import fcntl
            with open(lock, "r+b") as f:
                try:
                    fcntl.lockf(f, fcntl.LOCK_EX | fcntl.LOCK_NB)
                    fcntl.lockf(f, fcntl.LOCK_UN)
                except OSError as ex:
                    if ex.errno in (errno.EAGAIN, errno.EACCES):
                        return "the game is running in the player: close it first"
                    # storage without locks: nothing to learn here
        except OSError:
            pass
    return None


def game_key(tid):
    """The ID a game's saves are matched by: a Switch 2 Edition's program (04…, …001) as its game's 01…000 (as the app's norm)."""
    t = tid.lower()
    if t.startswith("04"):
        t = "01" + t[2:]
    return t[:-3] + "000"


def native_root_stray(root) -> str:
    """A game's save sitting straight in the native saves folder instead of in its title-ID folder: an older Banana Native with
    the whole folder picked as one game's save folder (it saves there as `000/…`, with a `<folder>.work` copy beside it; and it
    clears that whole folder when it saves). {"ok", "stray": [names]}: what looks like it, empty when nothing does."""
    try:
        stray = []
        for n in sorted(os.listdir(root)):
            p = os.path.join(root, n)
            if os.path.isdir(p) and re.fullmatch(r"[0-9]{3}", n):
                stray.append(n)
        if os.path.isdir(root.rstrip("/") + ".work"):
            stray.append(os.path.basename(root.rstrip("/")) + ".work")
        return _ok(stray=stray)
    except Exception as ex:  # noqa
        return _err(ex)


def native_scan(root, only="") -> str:
    """The games in a native saves folder: {"ok", "games": [{"id", "fp", "files", "bytes", "mtime", "busy"}]}.
    [only]: comma-separated game keys (game_key) to read; empty: all."""
    try:
        want = {k.strip().lower() for k in only.split(",") if k.strip()}
        games = []
        for n in sorted(os.listdir(root)):
            if len(n) != 16 or not os.path.isdir(os.path.join(root, n)):
                continue
            try:
                int(n, 16)
            except ValueError:
                continue
            if want and game_key(n) not in want:
                continue
            main, dev = native_paths(root, n)
            games.append(dict(id=n.upper(), busy=_busy(main) or "", **_info(main, dev, changed=True)))
        return _ok(games=games)
    except Exception as ex:  # noqa
        return _err(ex)


# ------------------------------------------------------------------ copying a save into place

def _copy_tree(src, dst):
    for rel, p in _files(src):
        q = os.path.join(dst, rel)
        os.makedirs(os.path.dirname(q), exist_ok=True)
        shutil.copyfile(p, q)
        with open(q, "rb+") as f:
            os.fsync(f.fileno())
        try:                                   # the file's own time, not the copy's (shown as a hint)
            st = os.stat(p)
            os.utime(q, ns=(st.st_atime_ns, st.st_mtime_ns))
        except OSError:
            pass


def _same_tree(a, b):
    fa, fb = _files(a), _files(b)
    if [r for r, _p in fa] != [r for r, _p in fb]:
        return False
    return all(os.path.getsize(p) == os.path.getsize(q) and _sha(p) == _sha(q) for (_r, p), (_s, q) in zip(fa, fb))


def _put_part(src, dst):
    """dst becomes a copy of src: copied beside it, checked, then swapped in (the old one goes only after the new one is in place)."""
    new, old = dst + ".kumquat-new", dst + ".kumquat-old"
    for x in (new, old):
        if os.path.exists(x):
            shutil.rmtree(x)
    os.makedirs(new)
    _copy_tree(src, new)
    if not _same_tree(src, new):
        shutil.rmtree(new)
        raise RuntimeError("the copy didn't come out the same: nothing was changed")
    if os.path.exists(dst):
        os.rename(dst, old)
    os.rename(new, dst)
    if os.path.exists(old):
        shutil.rmtree(old)


def _backup(main, device, backups_root, tid, label):
    """Kumquat's own backup of a save before it's replaced: <root>/<TID>/<stamp>-<label>/{main,device}; the newest KEEP stay."""
    if not _files(main) and not _files(device):
        return ""
    base = os.path.join(backups_root, tid.upper())
    d = os.path.join(base, time.strftime("%Y%m%d-%H%M%S") + "-" + label)
    i = 1
    while os.path.exists(d):
        i += 1
        d = os.path.join(base, time.strftime("%Y%m%d-%H%M%S") + f"-{i}-" + label)
    for part, src in (("main", main), ("device", device)):
        if _files(src):
            os.makedirs(os.path.join(d, part), exist_ok=True)
            _copy_tree(src, os.path.join(d, part))
    olds = sorted(x for x in os.listdir(base) if os.path.isdir(os.path.join(base, x)))
    for x in (olds[:-KEEP] if KEEP > 0 else []):
        shutil.rmtree(os.path.join(base, x), ignore_errors=True)
    return d


def backup(main, device, backups_root, tid, label) -> str:
    """{"ok", "path"}: a backup of the save (path "" when it has no file)."""
    try:
        return _ok(path=_backup(main, device, backups_root, tid, label))
    except Exception as ex:  # noqa
        return _err(ex)


def put_native(src_main, src_device, root, tid, backups_root, label="before-eden") -> str:
    """A save (staging copy) into the native saves folder: refused while the player is busy with it; the current save
    backed up first; each part the source has replaced (a part it lacks is left as it is)."""
    try:
        main, dev = native_paths(root, tid)
        why = _busy(main)
        if why:
            raise RuntimeError(why)
        if not _files(src_main) and not _files(src_device):
            raise RuntimeError("the save to copy is empty")
        b = _backup(main, dev, backups_root, tid, label)
        for s, d in ((src_main, main), (src_device, dev)):
            if _files(s):
                _put_part(s, d)
        return _ok(backup=b, **_info(main, dev, changed=True))
    except Exception as ex:  # noqa
        return _err(ex)


def set_times(main, device, t_ms) -> str:
    """Every file of a save gets the date [t_ms] (a copy shows the time of the save it came from)."""
    try:
        t = t_ms / 1000.0
        for d in (main, device):
            for _rel, p in _files(d):
                os.utime(p, (t, t))
        return _ok()
    except Exception as ex:  # noqa
        return _err(ex)


def put_plain(src_main, src_device, main, device) -> str:
    """A save into plain folders (Eden's staging copy, or Eden's saves when they're on shared storage): the parts the source has replaced."""
    try:
        for s, d in ((src_main, main), (src_device, device)):
            if _files(s):
                _put_part(s, d)
        return _ok(**_info(main, device))
    except Exception as ex:  # noqa
        return _err(ex)


# ------------------------------------------------------------------ the native players' backups and import

def _read_manifest(path):
    with open(path, encoding="utf-8") as f:
        lines = f.read().split("\n")
    if not lines or lines[0] != MANIFEST_HEAD:
        raise RuntimeError("not a save backup manifest")
    files = {}
    for l in lines[1:]:
        c = l.split("\t")
        if c[0] == "f" and len(c) == 4:
            files[c[3]] = (c[1], int(c[2]))
    return files


def native_backups(dirs, tid) -> str:
    """A game's native backups, newest first, from the save-backups folders given: {"ok", "backups": [{"path", "name", "files", "bytes"}]}.
    Only finished ones (a manifest beside the folder)."""
    try:
        out = []
        for d in dirs:
            g = os.path.join(d, tid.upper())
            if not os.path.isdir(g):
                continue
            for n in os.listdir(g):
                p = os.path.join(g, n)
                if n.startswith(".") or not os.path.isdir(p) or not os.path.isfile(p + ".manifest.tsv"):
                    continue
                try:
                    m = _read_manifest(p + ".manifest.tsv")
                except Exception:  # noqa
                    continue
                out.append({"path": p, "name": n, "files": len(m), "bytes": sum(s for _h, s in m.values())})
        out.sort(key=lambda b: b["name"], reverse=True)
        return _ok(backups=out)
    except Exception as ex:  # noqa
        return _err(ex)


def native_backups_in(dirs_text, tid) -> str:
    """native_backups with the folders one per line."""
    return native_backups([d for d in str(dirs_text).split("\n") if d], tid)


def check_backup(path) -> str:
    """A native backup checked file by file against its manifest: {"ok", "main", "device"} (device "" when it has none)."""
    try:
        m = _read_manifest(path + ".manifest.tsv")
        have = {r: p for r, p in _files(path)}
        if set(have) != set(m):
            raise RuntimeError("the backup doesn't match its file list: it's damaged or unfinished")
        for r, (h, s) in m.items():
            if os.path.getsize(have[r]) != s or _sha(have[r]) != h:
                raise RuntimeError(f"{r} in the backup is damaged")
        main, dev = os.path.join(path, "main"), os.path.join(path, "device")
        if not os.path.isdir(main):
            raise RuntimeError("the backup has no main save")
        return _ok(main=main, device=dev if os.path.isdir(dev) else "", **_info(main, dev))
    except Exception as ex:  # noqa
        return _err(ex)


def import_zip(src_main, src_device, out_zip) -> str:
    """A .zip the native players' Import save… takes (main/… and device/… at its top)."""
    try:
        if not _files(src_main):
            raise RuntimeError("the save to export is empty")
        os.makedirs(os.path.dirname(out_zip) or ".", exist_ok=True)
        tmp = out_zip + ".part"
        with zipfile.ZipFile(tmp, "w", zipfile.ZIP_DEFLATED) as z:
            for part, d in (("main", src_main), ("device", src_device)):
                for rel, p in _files(d):
                    z.write(p, f"{part}/{rel}")
        with zipfile.ZipFile(tmp) as z:
            if z.testzip() is not None:
                raise RuntimeError("the .zip came out damaged")
        os.replace(tmp, out_zip)
        return _ok(path=out_zip)
    except Exception as ex:  # noqa
        try:
            os.remove(out_zip + ".part")
        except OSError:
            pass
        return _err(ex)
