"""
Edit a .nup in place: add packages (update / DLC) from another .nup, remove packages.

  describe(path)                     the packages with name, display version, size
  edit(path, add_path, remove, ...)  the work; resumable: run it again after a crash or Stop
  unfinished(path)                   True when an edit of path was interrupted
  programs(path)                     the game programs a .nup holds (a Switch 2 Edition: the Switch 1 game, index 0,
                                     and the Switch 2 program, index 1)
  edit(path, merge=True)             folds those programs into one base package: the highest program's code, every
                                     program's RomFS files laid over each other (the highest's win). Only the table of
                                     contents changes: the files stay where they are.

How (no second copy of the game needed):
  1. plan   the new TOC is computed up front (kept packages + the added ones, files equal by
            SHA-256 share extents) and saved to <path>.edit with the final superblock.
  2. shift  when the new TOC doesn't fit before the data, the data moves up by `delta`
            (at least SHIFT_MIN, so the next edits need no move), from the end down in
            chunks of `delta` bytes: a chunk's new place is exactly the old place of the
            chunk moved before it, so a chunk never overwrites its own unread bytes, and
            every chunk is logged after an fsync.
  3. append the added packages' extents and meta blocks are copied to the end.
  4. toc    the new TOC and superblock are written: the file is a valid .nup again.
  5. compact (only if packages were removed) nup_tools.compress_nup_inplace closes the holes
            (and compresses raw files up to `cap` on the way), itself resumable.
"""

import hashlib
import json
import os
import pickle
import struct
import traceback

from nup import format as F
from nup import meta as M

import nup_tools as T

SHIFT_MIN = 32 << 20


# ----------------------------------------------------------------- the TOC as a tree

class D:
    __slots__ = ("name", "kids")

    def __init__(self, name, kids=None):
        self.name, self.kids = name, kids or []


class Fl:
    __slots__ = ("name", "size", "off", "stored", "sha", "codec", "src")

    def __init__(self, name, size, off, stored, sha, codec, src):
        self.name, self.size, self.off, self.stored, self.sha, self.codec, self.src = name, size, off, stored, sha, codec, src


def _load(path):
    """(superblock dict, [package dict with 'root' D, 'exefs'/'romfs' D|None, 'meta' bytes])"""
    with open(path, "rb") as f:
        sbb = f.read(F.HEADER_SIZE)
        s = F.parse_super(sbb)
        f.seek(s["toc_offset"])
        toc = f.read(s["toc_size"])
        if hashlib.sha256(toc).digest() != s["toc_sha256"]:
            raise RuntimeError(f"{os.path.basename(path)}: table of contents damaged (or an edit/compression of it is unfinished)")
        npk, nd, nf, pool_off, pool_size = struct.unpack_from("<IQQQQ", toc, 4)
        o_pk = 0x30
        o_dir = o_pk + F.PKG_SIZE * npk
        o_file = o_dir + F.DIR_SIZE * nd
        o_ch = o_file + F.FILE_SIZE * nf
        pool = toc[pool_off:pool_off + pool_size]
        dirs_raw = [struct.unpack_from("<IIII", toc, o_dir + F.DIR_SIZE * i) for i in range(nd)]
        files = []
        for i in range(nf):
            r = o_file + F.FILE_SIZE * i
            no, nl, size, off, stored = struct.unpack_from("<IIQQQ", toc, r)
            files.append(Fl(pool[no:no + nl], size, off, stored, toc[r + 0x20:r + 0x40], toc[r + 0x40], path))
        dirs = [D(pool[no:no + nl]) for (no, nl, _fc, _cc) in dirs_raw]
        for i, (_no, _nl, fc, cc) in enumerate(dirs_raw):
            for slot in range(fc, fc + cc):
                nid = struct.unpack_from("<I", toc, o_ch + 4 * slot)[0]
                dirs[i].kids.append(dirs[nid] if nid < nd else files[nid - nd])
        pkgs = []
        for p in range(npk):
            (tid, root, exefs, romfs, ver, kind, flags, _r, _r2, mo, ms) = struct.unpack_from("<QIIIIBBHIQI", toc, o_pk + F.PKG_SIZE * p)
            meta = b""
            if ms:
                f.seek(mo)
                meta = f.read(ms)
            pkgs.append({"title_id": tid, "version": ver, "kind": kind, "flags": flags, "root": dirs[root],
                         "exefs": dirs[exefs] if exefs != F.NO_DIR else None,
                         "romfs": dirs[romfs] if romfs != F.NO_DIR else None, "meta": meta, "meta_off": mo if ms else 0})
    s["file_size_actual"] = os.path.getsize(path)
    return s, pkgs


def _serialize(pkgs, meta_offsets):
    """TOC bytes for packages whose files have final .off/.stored set."""
    dirs, files, dindex, findex = [], [], {}, {}

    def visit_dir(d):
        if id(d) in dindex:
            return
        dindex[id(d)] = len(dirs)
        dirs.append(d)

    # directories breadth-first from every package root; files in that order too
    queue = []
    for p in pkgs:
        visit_dir(p["root"])
        queue.append(p["root"])
    while queue:
        d = queue.pop(0)
        d.kids.sort(key=lambda n: n.name)
        for k in d.kids:
            if isinstance(k, D):
                if id(k) not in dindex:
                    visit_dir(k)
                    queue.append(k)
            elif id(k) not in findex:
                findex[id(k)] = len(files)
                files.append(k)
    nd, nf = len(dirs), len(files)
    pool, pool_ix = bytearray(), {}

    def intern(b):
        if b not in pool_ix:
            pool_ix[b] = len(pool)
            pool.extend(b)
        return pool_ix[b], len(b)

    children = []
    dir_recs = []
    for d in dirs:
        no, nl = intern(d.name)
        first = len(children)
        for k in d.kids:
            children.append(dindex[id(k)] if isinstance(k, D) else nd + findex[id(k)])
        dir_recs.append(struct.pack("<IIIIQ", no, nl, first, len(d.kids), 0))
    file_recs = []
    for fl in files:
        no, nl = intern(fl.name)
        rec = bytearray(F.FILE_SIZE)
        struct.pack_into("<IIQQQ", rec, 0, no, nl, fl.size, fl.off if fl.size else 0, fl.stored if fl.size else 0)
        rec[0x20:0x40] = fl.sha
        rec[0x40] = fl.codec if fl.size else 0
        file_recs.append(bytes(rec))
    has_base = any(p["kind"] == F.KIND_BASE for p in pkgs)
    pkg_recs = []
    for p, (mo, ms) in zip(pkgs, meta_offsets):
        flags = p["flags"] & ~F.PKG_FLAG_STANDALONE_UPDATE
        if p["kind"] == F.KIND_UPDATE and not has_base:
            flags |= F.PKG_FLAG_STANDALONE_UPDATE
        rec = bytearray(F.PKG_SIZE)
        struct.pack_into("<QIIIIBBHIQI", rec, 0, p["title_id"], dindex[id(p["root"])],
                         dindex[id(p["exefs"])] if p["exefs"] is not None else F.NO_DIR,
                         dindex[id(p["romfs"])] if p["romfs"] is not None else F.NO_DIR,
                         p["version"], p["kind"], flags, 0, 0, mo if ms else 0, ms)
        pkg_recs.append(bytes(rec))
    body = b"".join(pkg_recs) + b"".join(dir_recs) + b"".join(file_recs) + struct.pack(f"<{len(children)}I", *children)
    pool_off = 0x30 + len(body)
    head = struct.pack("<4sIQQQQQ", F.TOC_MAGIC, len(pkgs), nd, nf, pool_off, len(pool), 0)
    return head + body + bytes(pool)


def _all_files(pkgs):
    seen, out = set(), []
    stack = [p["root"] for p in pkgs]
    while stack:
        d = stack.pop()
        for k in d.kids:
            if isinstance(k, D):
                stack.append(k)
            elif id(k) not in seen:
                seen.add(id(k))
                out.append(k)
    return out


def _pkg_size(p):
    ext = {}
    for fl in _all_files([p]):
        if fl.size:
            ext[fl.off] = fl.stored
    return sum(ext.values()) + len(p["meta"])


def _meta_str(p, tlv):
    try:
        v = M.parse_block(p["meta"]).get(int(tlv))
        if not v or len(v) > 512:
            return ""
        t = v.decode("utf-8", "strict").strip("\0").strip()
        return t if t.isprintable() else ""     # never show bytes that aren't text (an icon read as a string)
    except Exception:  # noqa
        return ""


# ----------------------------------------------------------------- public

def describe(path) -> str:
    try:
        _s, pkgs = _load(path)
        out = []
        for i, p in enumerate(pkgs):
            out.append({"index": i, "kind": p["kind"], "title_id": f"{p['title_id']:016x}", "version": p["version"],
                        "display_version": _meta_str(p, F.TLV_DISPLAY_VERSION), "name": _meta_str(p, F.TLV_TITLE_NAME),
                        "size": _pkg_size(p)})
        return json.dumps({"ok": True, "packages": out, "size": os.path.getsize(path)})
    except Exception as ex:  # noqa
        return json.dumps({"ok": False, "error": str(ex)})


def unfinished(path) -> bool:
    return os.path.exists(path + ".edit")


@T._result
def edit(path, add_path="", remove=(), level=3, cap=T.DEFAULT_CAP, threads=4, merge=False):
    plan_path, log_path = path + ".edit", path + ".editlog"
    if os.path.exists(plan_path):
        with open(plan_path, "rb") as f:
            plan = pickle.load(f)
    else:
        plan = _plan(path, add_path, set(int(i) for i in remove), merge)
        with open(plan_path + ".tmp", "wb") as f:
            pickle.dump(plan, f)
            f.flush()
            os.fsync(f.fileno())
        os.replace(plan_path + ".tmp", plan_path)
        open(log_path, "wb").close()
        T._fsync_dir(path)

    done = set()
    shifted = 0
    with open(log_path, "rb") as lf:
        for line in lf.read().split(b"\n"):
            p = line.split()
            if not p or p[-1] != b".":
                continue
            if p[0] == b"s":
                shifted = max(shifted, int(p[1]) + 1)
            else:
                done.add(p[0].decode() + (p[1].decode() if len(p) > 2 else ""))

    fd = os.open(path, os.O_RDWR)
    lfd = os.open(log_path, os.O_WRONLY | os.O_APPEND)

    def log(s):
        os.write(lfd, (s + " .\n").encode())
        os.fsync(lfd)

    try:
        # 2. shift the data up
        delta, lo, hi = plan["delta"], plan["old_blob"], plan["old_end"]
        if delta and "shiftdone" not in done:
            if os.path.getsize(path) < hi + delta:
                os.ftruncate(fd, hi + delta)
            n = (hi - lo + delta - 1) // delta
            total = hi - lo
            for i in range(shifted, n):
                T._check_stop()
                b = hi - i * delta
                a = max(lo, b - delta)
                T._set("shift", (hi - b), total, "Making room for the new table of contents")
                pos = a
                while pos < b:      # read and write in pieces; a piece's target lies above b, so never over unread bytes
                    piece = T._pread_all(fd, min(T.CHUNK, b - pos), pos)
                    T._pwrite_all(fd, piece, pos + delta)
                    pos += len(piece)
                os.fsync(fd)
                log(f"s {i}")
            log("shiftdone")
        # 3. append the added packages' data
        if plan["append"] and "appenddone" not in done:
            src = os.open(plan["add_path"], os.O_RDONLY)
            try:
                total = sum(n for _a, n, _d in plan["append"]) or 1
                copied = 0
                for j, (a, n, d) in enumerate(plan["append"]):
                    if f"a{j}" in done:
                        copied += n
                        continue
                    T._check_stop()
                    pos = 0
                    while pos < n:
                        piece = T._pread_all(src, min(T.CHUNK, n - pos), a + pos)
                        T._pwrite_all(fd, piece, d + pos)
                        pos += len(piece)
                        T._set("append", copied + pos, total, "Adding the new packages")
                    copied += n
                    if j % 64 == 63 or j == len(plan["append"]) - 1:
                        os.fsync(fd)
                        log(f"a {j}")
            finally:
                os.close(src)
            log("appenddone")
        # 4. the new TOC and superblock
        if "tocdone" not in done:
            T._set("finish", 1, 1, "Writing the table of contents")
            T._pwrite_all(fd, b"\0" * (plan["blob"] - F.HEADER_SIZE), F.HEADER_SIZE)
            T._pwrite_all(fd, plan["toc"], F.HEADER_SIZE)
            os.ftruncate(fd, plan["end"])
            os.fsync(fd)
            T._pwrite_all(fd, plan["sb"], 0)
            os.fsync(fd)
            log("tocdone")
    finally:
        os.close(fd)
        os.close(lfd)

    # 5. close the holes of removed packages (resumable on its own)
    if plan["removed"]:
        r = json.loads(T.compress_nup_inplace(path, level, cap, threads))
        if not r.get("ok"):
            if r.get("stopped"):
                raise T.Stopped()
            raise RuntimeError("compacting: " + r.get("error", "?"))
    for p in (plan_path, log_path):
        try:
            os.remove(p)
        except FileNotFoundError:
            pass
    return {"output": path, "before": plan["before"], "after": os.path.getsize(path),
            "added": plan["added"], "removed": plan["removed"],
            "added_list": plan.get("added_list", []), "skipped_list": plan.get("skipped_list", [])}


def _plan(path, add_path, remove, merge=False):
    s, pkgs = _load(path)
    kept = [p for i, p in enumerate(pkgs) if i not in remove]
    merged = 0
    if merge:
        n0 = len(kept)
        kept = _merge_programs(kept)
        merged = n0 - len(kept) + 1          # packages folded away (+1: the new one replaces them)
    if not kept and not add_path:
        raise RuntimeError("that would leave the .nup empty")
    have = {(p["kind"], p["title_id"], p["version"]) for p in kept}
    added = []
    if add_path:
        _s2, apk = _load(add_path)
        added = [p for p in apk if (p["kind"], p["title_id"], p["version"]) not in have]
        skipped = [p for p in apk if (p["kind"], p["title_id"], p["version"]) in have]
    else:
        skipped = []
        # an update in the addition is useless without a base: the importer leaves the base package out,
        # so the target must have one, or the addition's updates are standalone (flagged by _serialize)
    result = kept + added
    old_blob, old_end = s["blob_offset"], s["file_size_actual"]

    # sizes first: the TOC with placeholder offsets is as long as the final one
    toc_len = len(_serialize(result, [(0, len(p["meta"])) for p in result]))
    need = (F.HEADER_SIZE + toc_len + 15) & ~15
    delta = 0
    if need > old_blob:
        delta = max(SHIFT_MIN, ((need - old_blob + 0xFFFF) & ~0xFFFF))
    blob = old_blob + delta

    # kept data moves by delta
    by_sha = {}
    for fl in _all_files(kept):
        if fl.size:
            fl.off += delta
            by_sha.setdefault((fl.sha, fl.size), fl)
    # added data goes to the end; equal files (same SHA-256 and size) share the kept extent
    end = (old_end + delta + 15) & ~15
    append = []
    ext_map = {}
    for fl in _all_files(added):
        if not fl.size:
            continue
        same = by_sha.get((fl.sha, fl.size))
        if same is not None:
            fl.off, fl.stored, fl.codec = same.off, same.stored, same.codec
            continue
        if fl.off in ext_map:
            fl.off = ext_map[fl.off]
            continue
        append.append((fl.off, fl.stored, end))
        ext_map[fl.off] = end
        fl.off = end
        by_sha[(fl.sha, fl.size)] = fl
        end = (end + fl.stored + 15) & ~15
    # meta blocks: the kept ones lie in the data region and move with it; the added ones go to the end
    metas = []
    for p in kept:
        ms = len(p["meta"])
        metas.append((p["meta_off"] + delta, ms) if ms else (0, 0))
    for p in added:
        ms = len(p["meta"])
        if ms:
            append.append((p["meta_off"], ms, end))
            metas.append((end, ms))
            end += ms
        else:
            metas.append((0, 0))
    toc = _serialize(result, metas)
    assert len(toc) == toc_len
    sb = F.pack_super(F.MAGIC, F.HEADER_SIZE, s["header_version"], F.HEADER_SIZE, len(toc), hashlib.sha256(toc).digest(),
                      blob, end, len(result), s["flags"], s["uuid"])
    return {"toc": toc, "sb": sb, "blob": blob, "end": end, "delta": delta, "old_blob": old_blob, "old_end": old_end,
            "append": append, "add_path": add_path, "removed": len(remove) + merged, "added": len(added), "before": old_end,
            "added_list": [_label(p) for p in added], "skipped_list": [_label(p) for p in skipped]}


def _program_id(p):
    """A base / update package's program: its title ID without the update bit (…800)."""
    return p["title_id"] & ~0x800


def _program_ix(pid):
    return pid & 0x7FF


def programs(path) -> str:
    """{"ok", "programs": [{"program_id", "index", "packages"}]}: more than one = a Switch 2 Edition's two programs."""
    try:
        _s, pkgs = _load(path)
        progs = {}
        for i, p in enumerate(pkgs):
            if p["kind"] in (F.KIND_BASE, F.KIND_UPDATE):
                progs.setdefault(_program_id(p), []).append(i)
        out = [{"program_id": f"{pid:016x}", "index": _program_ix(pid), "packages": ix} for pid, ix in sorted(progs.items(), key=lambda kv: _program_ix(kv[0]))]
        return json.dumps({"ok": True, "programs": out})
    except Exception as ex:  # noqa
        return json.dumps({"ok": False, "error": str(ex)})


def _clone(d):
    return D(d.name, [_clone(k) if isinstance(k, D) else k for k in d.kids])


def _overlay(dst, src):
    """src's files over dst's (same path: src's wins), directories merged."""
    by = {k.name: i for i, k in enumerate(dst.kids)}
    for k in src.kids:
        i = by.get(k.name)
        if i is None:
            dst.kids.append(_clone(k) if isinstance(k, D) else k)
            by[k.name] = len(dst.kids) - 1
        elif isinstance(k, D) and isinstance(dst.kids[i], D):
            _overlay(dst.kids[i], k)
        else:
            dst.kids[i] = _clone(k) if isinstance(k, D) else k


def _merge_programs(pkgs):
    """One base package in place of every program's base and updates (see the module's notes)."""
    progs = {}
    for p in pkgs:
        if p["kind"] in (F.KIND_BASE, F.KIND_UPDATE):
            progs.setdefault(_program_id(p), []).append(p)
    if len(progs) < 2:
        raise RuntimeError("this .nup holds one program only: nothing to merge")
    order = sorted(progs, key=_program_ix)
    # each program as it plays: its newest update (complete in a .nup), else its base
    eff = {pid: max(ps, key=lambda p: (p["kind"] == F.KIND_UPDATE, p["version"])) for pid, ps in progs.items()}
    top = eff[order[-1]]
    if top["exefs"] is None:
        raise RuntimeError(f"program {order[-1]:016x} has no code (ExeFS)")
    romfs = D(b"romfs")
    for pid in order:
        if eff[pid]["romfs"] is not None:
            _overlay(romfs, eff[pid]["romfs"])
    root = D(top["root"].name, [top["exefs"], romfs])
    new = dict(top)
    new.update({"title_id": order[-1], "kind": F.KIND_BASE, "version": 0, "flags": 0, "root": root, "romfs": romfs})
    out, placed = [], False
    for p in pkgs:
        if p["kind"] in (F.KIND_BASE, F.KIND_UPDATE):
            if not placed:
                out.append(new)
                placed = True
        else:
            out.append(p)
    return out


def _label(p):
    kind = {0: "base", 1: "update", 2: "DLC"}.get(p["kind"], "package")
    v = _meta_str(p, F.TLV_DISPLAY_VERSION) or (f"v{p['version']}" if p["version"] else "")
    return f"{kind} {v}".strip() + (f" ({p['title_id']:016x})" if p["kind"] == 2 else "")


# ----------------------------------------------------------------- artwork into the file

def set_icon(path, image_path) -> str:
    """Puts an image (JPEG or PNG) into the .nup as the game's icon (its base package's meta block, SPEC §5 type 3), where
    Peanuts Native and nxnative's reader find it. Replaces the icon (and the per-language icons) the file had.

    Nothing of the game moves: the new meta block goes at the end, the table of contents points the package at it, the old
    block stays as a few unused bytes. Runs through edit()'s plan and log, so a crash halfway is finished (or the file is
    as it was) the next time: {"ok"} or {"ok": False, "error"}."""
    tmp = path + ".icon"
    try:
        if os.path.exists(path + ".edit"):          # an edit of it left unfinished (this one or another): finish that first
            edit(path)
            if os.path.exists(tmp):
                os.remove(tmp)
            return json.dumps({"ok": True, "resumed": True})
        with open(image_path, "rb") as f:
            img = f.read()
        if not (img[:3] == b"\xff\xd8\xff" or img[:8] == b"\x89PNG\r\n\x1a\n"):
            raise RuntimeError("not a JPEG or PNG")
        if len(img) > (4 << 20):
            raise RuntimeError("image too large")
        s, pkgs = _load(path)
        if not pkgs:
            raise RuntimeError("no packages")
        ix = next((i for i, p in enumerate(pkgs) if p["kind"] == F.KIND_BASE), 0)
        rec = M.parse_block(pkgs[ix]["meta"]) if pkgs[ix]["meta"] else {}
        rec.pop(F.TLV_LOCALIZED_ICONS, None)
        rec[F.TLV_ICON] = img
        block = M.serialize_block(rec)
        with open(tmp + ".tmp", "wb") as f:
            f.write(block)
            f.flush()
            os.fsync(f.fileno())
        os.replace(tmp + ".tmp", tmp)

        old_end = s["file_size_actual"]
        end = (old_end + 15) & ~15
        metas = [((p["meta_off"], len(p["meta"])) if p["meta"] else (0, 0)) for p in pkgs]
        metas[ix] = (end, len(block))
        toc = _serialize(pkgs, metas)
        if F.HEADER_SIZE + len(toc) > s["blob_offset"]:
            raise RuntimeError("table of contents doesn't fit")       # same length as before, so it always does
        sb = F.pack_super(F.MAGIC, F.HEADER_SIZE, s["header_version"], F.HEADER_SIZE, len(toc), hashlib.sha256(toc).digest(),
                          s["blob_offset"], end + len(block), len(pkgs), s["flags"], s["uuid"])
        plan = {"toc": toc, "sb": sb, "blob": s["blob_offset"], "end": end + len(block), "delta": 0,
                "old_blob": s["blob_offset"], "old_end": old_end, "append": [(0, len(block), end)], "add_path": tmp,
                "removed": 0, "added": 0, "before": old_end}
        with open(path + ".edit.tmp", "wb") as f:
            pickle.dump(plan, f)
            f.flush()
            os.fsync(f.fileno())
        os.replace(path + ".edit.tmp", path + ".edit")
        open(path + ".editlog", "wb").close()
        T._fsync_dir(path)
        edit(path)
        os.remove(tmp)
        return json.dumps({"ok": True})
    except Exception as ex:  # noqa
        return json.dumps({"ok": False, "error": str(ex)})
