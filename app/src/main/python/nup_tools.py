"""
.nup tools for NSZ Tool (NUP tab), on top of the reference implementation in ./nup
(github.com/a55uka/nup, MIT, SPEC 1.0-draft).

  pack_folder(src, out, ...)      a dump folder (base/, updates/<v>/, dlc/<tid>/<n>/, or one
                                  exefs/+romfs/ folder) -> one .nup, zstd per file. With
                                  delete_sources, each source file is deleted as soon as its
                                  bytes are safely in the .nup (fsync'd and journaled), so the
                                  dump and the .nup never need to fit side by side.
  compress_nup(path, out, ...)    a raw .nup (e.g. the one Peanuts Native's importer writes)
                                  -> zstd per file, into a new file.
  compress_nup_inplace(path, ...) the same inside the file itself: no free space needed. Every
                                  write that could overwrite bytes not yet consumed goes through
                                  a write-ahead copy first, so a crash or a kill can always be
                                  resumed by running it again.

Files above `cap` bytes stay raw: Peanuts Native / Banana Native decompress a zstd file whole
into memory when the game opens it, so a multi-GB archive must stay raw.

Every public function returns a JSON string {"ok": bool, ...}. Progress: get_progress();
stop: cancel() (the work stops at the next safe point and can be resumed).
"""

import hashlib
import json
import os
import pickle
import struct
import threading
import traceback

import zstandard

from nup import format as F
from nup import meta as M
from nup.discover import ARTIFACT_NAMES, FILE_TAG, Tree, discover
from nup.pack import _build_toc, _derive_uuid, _locate_content_dirs

DEFAULT_CAP = 64 << 20
CHUNK = 8 << 20
COMMIT_BYTES = 256 << 20
COMMIT_FILES = 512

_progress = {"phase": "idle", "fraction": 0.0, "detail": ""}
_stop = threading.Event()


def get_progress() -> str:
    return json.dumps(_progress)


def cancel():
    _stop.set()


def _human(b):
    return f"{b / (1 << 30):.1f} GB" if b >= 1 << 30 else f"{b / (1 << 20):.0f} MB"


def _set(phase, done, total, detail=""):
    _progress["phase"] = phase
    _progress["fraction"] = float(done) / float(total) if total else 0.0
    _progress["detail"] = detail


class Stopped(Exception):
    pass


def _check_stop():
    if _stop.is_set():
        raise Stopped()


def _fsync_dir(path):
    try:
        fd = os.open(os.path.dirname(os.path.abspath(path)) or ".", os.O_RDONLY)
        try:
            os.fsync(fd)
        finally:
            os.close(fd)
    except OSError:
        pass


def _align(x):
    return (x + F.EXTENT_ALIGN - 1) & ~(F.EXTENT_ALIGN - 1)


def _pwrite_all(fd, data, off):
    view = memoryview(data)
    while view:
        n = os.pwrite(fd, view, off)
        view = view[n:]
        off += n


def _pread_all(fd, n, off):
    buf = bytearray()
    while len(buf) < n:
        b = os.pread(fd, n - len(buf), off + len(buf))
        if not b:
            raise IOError(f"short read at {off + len(buf)}")
        buf += b
    return bytes(buf)


def _result(fn):
    def wrapper(*a, **kw):
        _stop.clear()
        try:
            r = fn(*a, **kw)
            r.setdefault("ok", True)
            return json.dumps(r)
        except Stopped:
            return json.dumps({"ok": False, "stopped": True,
                               "error": "Stopped. Run it again to continue where it left off."})
        except Exception as ex:  # noqa
            return json.dumps({"ok": False, "error": str(ex), "trace": traceback.format_exc()[-3000:]})
        finally:
            _set("idle", 0, 0)
    return wrapper


def _compressor(level, threads):
    try:
        return zstandard.ZstdCompressor(level=level, threads=threads, write_content_size=True)
    except TypeError:
        return zstandard.ZstdCompressor(level=level, write_content_size=True)


# ======================================================================= folder -> .nup

@_result
def pack_folder(src, out, level=3, cap=DEFAULT_CAP, delete_sources=False, threads=4):
    src = os.path.abspath(src)
    plan_path, journal_path = out + ".plan", out + ".journal"
    resumed = os.path.exists(plan_path)
    if resumed:
        with open(plan_path, "rb") as f:
            plan = pickle.load(f)
        if plan["src"] != src:
            raise RuntimeError(f"{out} belongs to an unfinished run of {plan['src']}; finish that one or delete {plan_path}")
    else:
        if os.path.exists(out):
            raise RuntimeError(f"{out} exists already")
        _set("scan", 0, 0, "Reading the folder")
        packages = discover(src, None)
        if not any(p.kind == F.KIND_BASE for p in packages):
            for p in packages:
                if p.kind == F.KIND_UPDATE:
                    p.flags |= F.PKG_FLAG_STANDALONE_UPDATE
        tree = Tree(set(ARTIFACT_NAMES))
        seen_n, seen_b = [0], [0]

        def on_file(entry):
            seen_n[0] += 1
            try:
                seen_b[0] += entry.stat(follow_symlinks=False).st_size
            except OSError:
                pass
            if seen_n[0] % 100 == 0:
                _check_stop()
                _set("scan", 0, 0, f"Reading the folder · {seen_n[0]:,} files · {_human(seen_b[0])}")
        tree.on_file = on_file
        roots = [tree.add_tree(p.src) for p in packages]
        tree.on_file = None   # the plan is pickled; a closure can't be
        _set("scan", 0, 0, f"Reading the folder · {seen_n[0]:,} files · {_human(seen_b[0])}")
        tree.assign(roots)
        for d in tree.dirs:
            tree.intern(d.name)
        for fn in tree.files:
            tree.intern(fn.name)
            fn.size = os.path.getsize(fn.src_path)
        # space, before anything is written: the whole dump's size, or — deleting files as they're packed, on the
        # same storage — the biggest file plus one commit's worth, since space comes back as it goes
        total_in = sum(fn.size for fn in tree.files)
        try:
            st = os.statvfs(os.path.dirname(os.path.abspath(out)))
            free = st.f_bavail * st.f_frsize
            same = os.stat(os.path.dirname(os.path.abspath(out))).st_dev == os.stat(src).st_dev
            need = (max((fn.size for fn in tree.files), default=0) + COMMIT_BYTES) if (delete_sources and same) else total_in
            if need > free:
                raise RuntimeError(f"Not enough free space for the .nup: up to {_human(need)} needed, {_human(free)} free."
                                   + ("" if delete_sources else " Turn on deleting the dump's files as they're packed, or pick a folder on another storage."))
        except OSError:
            pass
        pkg_records = _locate_content_dirs(packages, roots, tree)
        dump_label = os.path.basename(os.path.normpath(src))
        app_extra = M.app_meta(None, None, None, dump_label)
        app_idx = next((i for i, p in enumerate(packages) if p.kind == F.KIND_BASE), 0)
        metas = [M.meta_block(p, dump_label, app_extra if i == app_idx else b"") for i, p in enumerate(packages)]
        toc_size = (F._toc_head_s.size + len(pkg_records) * F.PKG_SIZE + len(tree.dirs) * F.DIR_SIZE
                    + len(tree.files) * F.FILE_SIZE + len(tree.children) * 4 + tree.pool_size)
        plan = {
            "src": src, "level": level, "cap": cap, "delete": bool(delete_sources),
            "tree": tree, "pkg_records": pkg_records, "metas": metas,
            "uuid": _derive_uuid(pkg_records), "toc_size": toc_size,
            "blob": (F.HEADER_SIZE + toc_size + F.EXTENT_ALIGN - 1) & ~(F.EXTENT_ALIGN - 1),
        }
        with open(plan_path + ".tmp", "wb") as f:
            pickle.dump(plan, f)
            f.flush()
            os.fsync(f.fileno())
        os.replace(plan_path + ".tmp", plan_path)
        with open(out, "wb") as f:
            f.write(b"\0" * plan["blob"])
            f.flush()
            os.fsync(f.fileno())
        open(journal_path, "wb").close()
        _fsync_dir(out)

    tree = plan["tree"]
    files = tree.files
    cap, delete = plan["cap"], plan["delete"]
    zc = _compressor(plan["level"], threads)

    # what earlier runs committed
    seen = {}
    done = 0
    cursor = plan["blob"]
    with open(journal_path, "rb") as jf:
        for line in jf.read().split(b"\n"):
            parts = line.split()
            if len(parts) != 6:
                continue          # a torn last line: that file is done again
            i, off, stored, codec, size = (int(x) for x in parts[:5])
            fn = files[i]
            fn.extent_offset, fn.extent_size, fn.codec, fn.size = off, stored, F.Codec(codec), size
            fn.sha256 = bytes.fromhex(parts[5].decode())
            if size:
                seen.setdefault(fn.sha256, (off, stored, codec))
                cursor = max(cursor, _align(off + stored))
            done = i + 1
    total = sum(f.size for f in files) or 1
    done_bytes = sum(f.size for f in files[:done])

    fd = os.open(out, os.O_RDWR)
    jfd = os.open(journal_path, os.O_WRONLY | os.O_APPEND)
    try:
        os.ftruncate(fd, cursor)          # drop whatever a killed run wrote past its last commit
        pending_lines, pending_delete, pending_bytes = [], [], 0

        def commit():
            nonlocal pending_lines, pending_delete, pending_bytes
            if not pending_lines:
                return
            os.fsync(fd)
            os.write(jfd, b"".join(pending_lines))
            os.fsync(jfd)
            for p in pending_delete:
                try:
                    os.remove(p)
                except FileNotFoundError:
                    pass
            pending_lines, pending_delete, pending_bytes = [], [], 0

        for i in range(done, len(files)):
            if _stop.is_set():
                commit()
                raise Stopped()
            fn = files[i]
            _set("pack", done_bytes, total, fn.src_path[len(src) + 1:])
            size = os.path.getsize(fn.src_path)
            if size != fn.size:
                raise RuntimeError(f"{fn.src_path} changed size while packing")
            if size == 0:
                fn.sha256, fn.extent_offset, fn.extent_size, fn.codec = hashlib.sha256().digest(), 0, 0, F.CODEC_RAW
            elif size <= cap:
                with open(fn.src_path, "rb") as fh:
                    data = fh.read()
                fn.sha256 = hashlib.sha256(data).digest()
                hit = seen.get(fn.sha256)
                if hit:
                    fn.extent_offset, fn.extent_size, fn.codec = hit[0], hit[1], F.Codec(hit[2])
                else:
                    comp = zc.compress(data)
                    payload, codec = (comp, F.CODEC_ZSTD) if len(comp) < size else (data, F.CODEC_RAW)
                    _pwrite_all(fd, payload, cursor)
                    fn.extent_offset, fn.extent_size, fn.codec = cursor, len(payload), codec
                    seen[fn.sha256] = (cursor, len(payload), int(codec))
                    cursor = _align(cursor + len(payload))
                    pending_bytes += len(payload)
            else:   # big: raw, streamed, hashed on the way; a duplicate is cut off again
                h = hashlib.sha256()
                start, pos = cursor, cursor
                with open(fn.src_path, "rb") as fh:
                    while True:
                        _check_stop()
                        chunk = fh.read(CHUNK)
                        if not chunk:
                            break
                        h.update(chunk)
                        _pwrite_all(fd, chunk, pos)
                        pos += len(chunk)
                        _set("pack", done_bytes + (pos - start), total, fn.src_path[len(src) + 1:])
                fn.sha256 = h.digest()
                hit = seen.get(fn.sha256)
                if hit:
                    os.ftruncate(fd, start)
                    fn.extent_offset, fn.extent_size, fn.codec = hit[0], hit[1], F.Codec(hit[2])
                else:
                    fn.extent_offset, fn.extent_size, fn.codec = start, size, F.CODEC_RAW
                    seen[fn.sha256] = (start, size, 0)
                    cursor = _align(start + size)
                    pending_bytes += size
            done_bytes += size
            pending_lines.append(f"{i} {fn.extent_offset} {fn.extent_size} {int(fn.codec)} {size} {fn.sha256.hex()}\n".encode())
            if delete:
                pending_delete.append(fn.src_path)
            if pending_bytes >= COMMIT_BYTES or len(pending_lines) >= COMMIT_FILES:
                commit()
        commit()

        # meta blocks, TOC, superblock
        _set("finish", 1, 1, "Writing the table of contents")
        meta_offsets = []
        end = cursor
        for blk in plan["metas"]:
            _pwrite_all(fd, blk, end)
            meta_offsets.append((end, len(blk)))
            end += len(blk)
        toc = _build_toc(tree, plan["pkg_records"], meta_offsets, len(tree.dirs), len(files), plan["toc_size"])
        sb = F.pack_super(F.MAGIC, F.HEADER_SIZE, 1, F.HEADER_SIZE, plan["toc_size"],
                          hashlib.sha256(toc).digest(), plan["blob"], end, len(plan["pkg_records"]), 0, plan["uuid"])
        _pwrite_all(fd, bytes(toc), F.HEADER_SIZE)
        _pwrite_all(fd, sb, 0)
        os.ftruncate(fd, end)
        os.fsync(fd)
    finally:
        os.close(fd)
        os.close(jfd)

    for p in (journal_path, plan_path):
        try:
            os.remove(p)
        except FileNotFoundError:
            pass
    removed_dirs = 0
    if delete:
        for root, dirs, fls in os.walk(src, topdown=False):
            for nm in fls:   # dump-tool leftovers the .nup leaves out (.listing)
                if nm.encode("utf-8", "surrogateescape") in ARTIFACT_NAMES:
                    try:
                        os.remove(os.path.join(root, nm))
                    except OSError:
                        pass
            try:
                os.rmdir(root)
                removed_dirs += 1
            except OSError:
                pass
    stored = sum(f.extent_size for f in files)
    return {"output": out, "bytes": end, "files": len(files), "stored": stored,
            "original": sum(f.size for f in files), "resumed": resumed, "removed_dirs": removed_dirs}


# ======================================================================= reading a .nup's layout

def _layout(path):
    """(superblock bytes, toc bytes, file records [(idx, size, off, stored, codec)], package meta [(pkg_index, off, size)])"""
    with open(path, "rb") as f:
        sb = f.read(F.HEADER_SIZE)
        s = F.parse_super(sb)
        f.seek(s["toc_offset"])
        toc = f.read(s["toc_size"])
    if hashlib.sha256(toc).digest() != s["toc_sha256"]:
        raise RuntimeError("the .nup's table of contents is damaged (or a compression of it is unfinished: run Compress again)")
    npk, nd, nf = struct.unpack_from("<IQQ", toc, 4)
    o_pk, o_dir = 0x30, 0x30 + F.PKG_SIZE * npk
    o_file = o_dir + F.DIR_SIZE * nd
    files = []
    for i in range(nf):
        r = o_file + F.FILE_SIZE * i
        size, off, stored = struct.unpack_from("<QQQ", toc, r + 8)
        files.append((i, size, off, stored, toc[r + 0x40]))
    metas = []
    for p in range(npk):
        r = o_pk + F.PKG_SIZE * p
        mo, ms = struct.unpack_from("<QI", toc, r + 0x20)
        if ms:
            metas.append((p, mo, ms))
    return sb, s, toc, files, metas, o_pk, o_file


def _regions(files, metas):
    """Unique stored extents and meta blocks in file order: [(off, stored, size, codec, kind, key)]"""
    ext = {}
    for i, size, off, stored, codec in files:
        if size:
            ext.setdefault(off, (off, stored, size, codec, "f", off))
    regs = list(ext.values()) + [(mo, ms, ms, 0, "m", p) for p, mo, ms in metas]
    regs.sort()
    return regs


def _finish_toc(toc, s, files, metas, o_pk, o_file, ext_map, meta_map, end):
    toc = bytearray(toc)
    for i, size, off, stored, codec in files:
        if not size:
            continue
        noff, nstored, ncodec = ext_map[off]
        r = o_file + F.FILE_SIZE * i
        struct.pack_into("<QQ", toc, r + 0x10, noff, nstored)
        toc[r + 0x40] = ncodec
    for p, mo, ms in metas:
        struct.pack_into("<Q", toc, o_pk + F.PKG_SIZE * p + 0x20, meta_map[p])
    sb = F.pack_super(F.MAGIC, s["header_size"], s["header_version"], s["toc_offset"], s["toc_size"],
                      hashlib.sha256(toc).digest(), s["blob_offset"], end, s["package_count"], s["flags"], s["uuid"])
    return bytes(toc), sb


def _maybe_compress(zc, data, codec, size, cap):
    if codec != 0 or size > cap or not size:
        return data, codec
    comp = zc.compress(data)
    return (comp, 1) if len(comp) < len(data) else (data, 0)


# ======================================================================= .nup -> compressed copy

@_result
def compress_nup(path, out, level=3, cap=DEFAULT_CAP, threads=4):
    sb, s, toc, files, metas, o_pk, o_file = _layout(path)
    regs = _regions(files, metas)
    zc = _compressor(level, threads)
    total = sum(r[1] for r in regs) or 1
    done = 0
    ext_map, meta_map = {}, {}
    tmp = out + ".part"
    src = os.open(path, os.O_RDONLY)
    dst = os.open(tmp, os.O_RDWR | os.O_CREAT | os.O_TRUNC, 0o644)
    try:
        wp = s["blob_offset"]
        _pwrite_all(dst, b"\0" * wp, 0)
        for off, stored, size, codec, kind, key in regs:
            _check_stop()
            _set("compress", done, total)
            wp = _align(wp) if kind == "f" else wp
            if stored <= cap:
                data = _pread_all(src, stored, off)
                payload, ncodec = (data, codec) if kind == "m" else _maybe_compress(zc, data, codec, size, cap)
                _pwrite_all(dst, payload, wp)
                n = len(payload)
            else:
                ncodec, n = codec, 0
                while n < stored:
                    _check_stop()
                    piece = _pread_all(src, min(CHUNK, stored - n), off + n)
                    _pwrite_all(dst, piece, wp + n)
                    n += len(piece)
                    _set("compress", done + n, total)
            if kind == "f":
                ext_map[off] = (wp, n, ncodec)
            else:
                meta_map[key] = wp
            wp += n
            done += stored
        ntoc, nsb = _finish_toc(toc, s, files, metas, o_pk, o_file, ext_map, meta_map, wp)
        _pwrite_all(dst, ntoc, s["toc_offset"])
        _pwrite_all(dst, nsb, 0)
        os.ftruncate(dst, wp)
        os.fsync(dst)
    except BaseException:
        os.close(dst)
        dst = -1
        try:
            os.remove(tmp)
        except OSError:
            pass
        raise
    finally:
        os.close(src)
        if dst >= 0:
            os.close(dst)
    os.replace(tmp, out)
    _fsync_dir(out)
    return {"output": out, "before": os.path.getsize(path), "after": wp}


# ======================================================================= .nup compressed in place

@_result
def compress_nup_inplace(path, level=3, cap=DEFAULT_CAP, threads=4):
    """Rewrites the extents front to back inside the file. The write pointer never passes the
    read pointer (an extent never grows), so only the extent being moved can be overwritten
    before it is consumed; each such write is copied to <path>.wal first. State: <path>.plan
    (the original superblock + TOC), <path>.log (one line per finished step)."""
    plan_path, log_path, wal_path = path + ".plan", path + ".log", path + ".wal"
    if os.path.exists(plan_path):
        with open(plan_path, "rb") as f:
            plan = pickle.load(f)
        resumed = True
    else:
        sb, s, toc, files, metas, o_pk, o_file = _layout(path)
        plan = {"sb": sb, "s": s, "toc": toc, "files": files, "metas": metas, "o_pk": o_pk,
                "o_file": o_file, "level": level, "cap": cap, "size": os.path.getsize(path)}
        with open(plan_path + ".tmp", "wb") as f:
            pickle.dump(plan, f)
            f.flush()
            os.fsync(f.fileno())
        os.replace(plan_path + ".tmp", plan_path)
        open(log_path, "wb").close()
        _fsync_dir(path)
        resumed = False

    s, files, metas = plan["s"], plan["files"], plan["metas"]
    regs = _regions(files, metas)
    cap = plan["cap"]
    zc = _compressor(plan["level"], threads)

    # replay the log: "r <idx> <new_off> <n> <codec>" a finished region, "c <idx> <new_off> <k>" chunk k of a moving one
    ext_map, meta_map = {}, {}
    next_r, chunk_state = 0, None
    with open(log_path, "rb") as lf:
        for line in lf.read().split(b"\n"):
            p = line.split()
            if not p or p[-1] != b".":
                continue
            if p[0] == b"r":
                idx, noff, n, codec = (int(x) for x in p[1:5])
                off, stored, size, _c, kind, key = regs[idx]
                if kind == "f":
                    ext_map[off] = (noff, n, codec)
                else:
                    meta_map[key] = noff
                next_r, chunk_state = idx + 1, None
            elif p[0] == b"c":
                chunk_state = tuple(int(x) for x in p[1:4])   # (idx, new_off, chunks done)

    fd = os.open(path, os.O_RDWR)
    lfd = os.open(log_path, os.O_WRONLY | os.O_APPEND)
    try:
        def log(line):
            os.write(lfd, (line + " .\n").encode())
            os.fsync(lfd)

        # a write the last run copied to the WAL but may not have finished: do it again
        if os.path.exists(wal_path):
            with open(wal_path, "rb") as wf:
                raw = wf.read()
            nl = raw.find(b"\n")
            hdr = json.loads(raw[:nl]) if nl > 0 else None
            if hdr and len(raw) - nl - 1 == hdr["n"]:
                _pwrite_all(fd, raw[nl + 1:], hdr["dst"])
                os.fsync(fd)
                if hdr["what"] == "r" and hdr["idx"] == next_r:
                    log(f"r {hdr['idx']} {hdr['dst']} {hdr['n']} {hdr['codec']}")
                    off, stored, size, _c, kind, key = regs[hdr["idx"]]
                    if kind == "f":
                        ext_map[off] = (hdr["dst"], hdr["n"], hdr["codec"])
                    else:
                        meta_map[key] = hdr["dst"]
                    next_r, chunk_state = hdr["idx"] + 1, None
                elif hdr["what"] == "c":
                    done_k = chunk_state[2] if chunk_state and chunk_state[0] == hdr["idx"] else 0
                    if hdr["k"] == done_k:
                        log(f"c {hdr['idx']} {hdr['base']} {hdr['k'] + 1}")
                        chunk_state = (hdr["idx"], hdr["base"], hdr["k"] + 1)
            os.remove(wal_path)

        def wal_write(hdr, payload):
            hdr["n"] = len(payload)
            with open(wal_path + ".tmp", "wb") as wf:
                wf.write(json.dumps(hdr).encode() + b"\n")
                wf.write(payload)
                wf.flush()
                os.fsync(wf.fileno())
            os.replace(wal_path + ".tmp", wal_path)
            _pwrite_all(fd, payload, hdr["dst"])
            os.fsync(fd)

        # where the next region goes
        wp = s["blob_offset"]
        for idx in range(next_r):
            off, stored, size, codec, kind, key = regs[idx]
            if kind == "f":
                noff, n, _ = ext_map[off]
            else:
                noff, n = meta_map[key], stored
            wp = noff + n

        total = sum(r[1] for r in regs) or 1
        done = sum(r[1] for r in regs[:next_r])
        for idx in range(next_r, len(regs)):
            off, stored, size, codec, kind, key = regs[idx]
            _set("compress", done, total)
            if kind == "f":
                wp = _align(wp)
            if stored <= cap:
                if _stop.is_set():
                    raise Stopped()
                data = _pread_all(fd, stored, off)
                payload, ncodec = (data, codec) if kind == "m" else _maybe_compress(zc, data, codec, size, cap)
                if not (wp == off and payload is data):
                    wal_write({"what": "r", "idx": idx, "dst": wp, "codec": ncodec}, payload)
                log(f"r {idx} {wp} {len(payload)} {ncodec}")
                if os.path.exists(wal_path):
                    os.remove(wal_path)
                n = len(payload)
            else:   # moved raw in chunks; chunk k's own source can be overwritten by its write, so it goes through the WAL
                base = wp
                k0 = chunk_state[2] if chunk_state and chunk_state[0] == idx else 0
                if chunk_state and chunk_state[0] == idx:
                    base = chunk_state[1]
                nchunks = (stored + CHUNK - 1) // CHUNK
                for k in range(k0, nchunks):
                    if _stop.is_set():
                        raise Stopped()
                    a = k * CHUNK
                    piece = _pread_all(fd, min(CHUNK, stored - a), off + a)
                    if base != off:
                        wal_write({"what": "c", "idx": idx, "k": k, "base": base, "dst": base + a, "codec": codec}, piece)
                    log(f"c {idx} {base} {k + 1}")
                    if os.path.exists(wal_path):
                        os.remove(wal_path)
                    _set("compress", done + a + len(piece), total)
                log(f"r {idx} {base} {stored} {codec}")
                wp, n, ncodec = base, stored, codec
                chunk_state = None
            if kind == "f":
                ext_map[off] = (wp, n, ncodec)
            else:
                meta_map[key] = wp
            wp += n
            done += stored

        _set("finish", 1, 1, "Writing the table of contents")
        ntoc, nsb = _finish_toc(plan["toc"], s, files, metas, plan["o_pk"], plan["o_file"], ext_map, meta_map, wp)
        _pwrite_all(fd, ntoc, s["toc_offset"])
        os.fsync(fd)
        _pwrite_all(fd, nsb, 0)
        os.ftruncate(fd, wp)
        os.fsync(fd)
    finally:
        os.close(fd)
        os.close(lfd)
    for p in (log_path, plan_path, wal_path):
        try:
            os.remove(p)
        except FileNotFoundError:
            pass
    return {"output": path, "before": plan["size"], "after": wp, "resumed": resumed}


def unfinished(path) -> str:
    """Which interrupted job, if any, a path has: "pack", "inplace" or ""."""
    if os.path.exists(path + ".journal") and os.path.exists(path + ".plan"):
        return "pack"
    if os.path.exists(path + ".log") and os.path.exists(path + ".plan"):
        return "inplace"
    return ""


def _estimate_saved(path, files, total, budget=16 << 20, pieces=48):
    """Roughly how many bytes compressing `files` (raw, stored as-is) would save: zstd level 3 on up to
    `pieces` samples spread over them, `budget` bytes read in all, the ratio applied to `total`."""
    if not files or not total:
        return 0
    files = sorted(files, key=lambda f: f.off)
    step = max(1, len(files) // pieces)
    picks = files[::step][:pieces]
    each = max(64 << 10, budget // len(picks))
    zc = zstandard.ZstdCompressor(level=3)
    raw = packed = 0
    with open(path, "rb") as fh:
        for f in picks:
            n = min(f.stored, each)
            # from the middle of the file: headers alone compress better than the data after them
            fh.seek(f.off + max(0, (f.stored - n) // 2))
            data = fh.read(n)
            if not data:
                continue
            raw += len(data)
            packed += min(len(zc.compress(data)), len(data))
    if not raw:
        return 0
    return int(total * (1 - packed / raw))


def compress_info(path, cap=DEFAULT_CAP, sample=True) -> str:
    """How much of a .nup Compress a .nup can still shrink, from its table only (no file data read):
    {"ok", "unfinished", "total", "compressible", "compressed", "big", "saved"} in stored bytes; saved is an
    estimate from a small sample (about 16 MB read).

    Packing and compressing try every file at or under `cap` and keep a file raw when zstd doesn't
    make it smaller, so a package with any compressed file has been through it already: its raw
    files there don't shrink. A package with no compressed file at all (Peanuts Native's importer,
    or one added raw with Edit) is what's left to do. big: raw files over `cap`, kept raw on purpose."""
    try:
        job = unfinished(path)
        if job:
            return json.dumps({"ok": True, "unfinished": job})
        import nup_edit
        _s, pkgs = nup_edit._load(path)
        seen = set()
        comp = done = big = 0
        todo = []
        for p in pkgs:
            fl, stack = [], [d for d in (p["root"],) if d is not None]
            while stack:
                d = stack.pop()
                for k in d.kids:
                    (stack if hasattr(k, "kids") else fl).append(k)
            fl = [f for f in fl if f.size and f.off not in seen]
            seen.update(f.off for f in fl)
            tried = any(f.codec != 0 for f in fl)
            for f in fl:
                if f.codec != 0:
                    done += f.stored
                elif f.size > cap:
                    big += f.stored
                elif not tried:
                    comp += f.stored
                    todo.append(f)
        saved = _estimate_saved(path, todo, comp) if sample else -1
        return json.dumps({"ok": True, "unfinished": "", "total": os.path.getsize(path),
                           "compressible": comp, "compressed": done, "big": big, "saved": saved})
    except Exception as ex:  # noqa
        return json.dumps({"ok": False, "error": str(ex)})


def library_info(path, cap=DEFAULT_CAP) -> str:
    """One .nup for the Library: {"ok", "name", "packages": [{"kind", "title_id", "version", "display_version"}],
    "compressible", "compressed", "big", "unfinished"} — table and meta blocks only, nothing else read."""
    try:
        if unfinished(path) or os.path.exists(path + ".edit"):
            return json.dumps({"ok": True, "unfinished": True, "packages": []})
        import nup_edit
        _s, pkgs = nup_edit._load(path)
        name = ""
        out = []
        for p in pkgs:
            nm = nup_edit._meta_str(p, F.TLV_TITLE_NAME)
            if nm and (not name or p["kind"] == 0):
                name = nm
            out.append({"kind": int(p["kind"]), "title_id": f"{p['title_id']:016x}", "version": int(p["version"]),
                        "display_version": nup_edit._meta_str(p, F.TLV_DISPLAY_VERSION)})
        c = json.loads(compress_info(path, cap, sample=False))
        return json.dumps({"ok": True, "unfinished": False, "name": name, "packages": out,
                           "compressible": c.get("compressible", 0), "compressed": c.get("compressed", 0), "big": c.get("big", 0)})
    except Exception as ex:  # noqa
        return json.dumps({"ok": False, "error": str(ex)})


def nup_shas(path, out) -> str:
    """Every file's SHA-256 in a .nup (all packages), one hex per line, into `out`: {"ok", "files"}."""
    try:
        import nup_edit
        _s, pkgs = nup_edit._load(path)
        seen = set()
        for p in pkgs:
            stack = [p["root"]]
            while stack:
                d = stack.pop()
                for k in d.kids:
                    if hasattr(k, "kids"):
                        stack.append(k)
                    elif k.size:
                        seen.add(bytes(k.sha).hex())
        with open(out, "w") as f:
            f.write("\n".join(sorted(seen)) + "\n")
        return json.dumps({"ok": True, "files": len(seen)})
    except Exception as ex:  # noqa
        return json.dumps({"ok": False, "error": str(ex)})


BLOCK = 4096


def nup_blocks(path, out) -> str:
    """For the base-map check: the first 8 bytes of the SHA-256 of every 4 KiB block of every file in a .nup (counted from
    each file's start; a file's last block is the bytes left), little-endian into `out`, one per block. Reads the whole .nup.
    {"ok", "blocks", "bytes"}"""
    try:
        import hashlib
        import zstandard
        import nup_edit
        _s, pkgs = nup_edit._load(path)
        seen, n, total = set(), 0, 0
        dz = zstandard.ZstdDecompressor()
        grand, offs = 0, set()   # the bytes to read, for real progress
        for p in pkgs:
            stack = [p["root"]]
            while stack:
                d = stack.pop()
                for k in d.kids:
                    if hasattr(k, "kids"):
                        stack.append(k)
                    elif k.size and k.off not in offs:
                        offs.add(k.off)
                        grand += k.size
        with open(path, "rb") as fh, open(out, "wb") as fo:
            for p in pkgs:
                stack = [p["root"]]
                while stack:
                    d = stack.pop()
                    for k in d.kids:
                        if hasattr(k, "kids"):
                            stack.append(k)
                            continue
                        if not k.size or k.off in seen:
                            continue
                        seen.add(k.off)
                        _check_stop()
                        _set("blocks", total, grand, k.name)
                        fh.seek(k.off)
                        if k.codec == 0:
                            left, buf = k.size, b""
                            while left:
                                chunk = fh.read(min(left, 8 << 20))
                                if not chunk:
                                    raise RuntimeError("the .nup ends early")
                                left -= len(chunk)
                                buf += chunk
                                _set("blocks", total + k.size - left, grand, k.name)
                                cut = len(buf) - len(buf) % BLOCK if left else len(buf)
                                for i in range(0, cut, BLOCK):
                                    fo.write(hashlib.sha256(buf[i:i + BLOCK]).digest()[:8])
                                    n += 1
                                buf = buf[cut:]
                        else:
                            data = dz.decompress(fh.read(k.stored), max_output_size=k.size)
                            for i in range(0, len(data), BLOCK):
                                fo.write(hashlib.sha256(data[i:i + BLOCK]).digest()[:8])
                                n += 1
                        total += k.size
        return json.dumps({"ok": True, "blocks": n, "bytes": total})
    except Stopped:
        return json.dumps({"ok": False, "stopped": True})
    except Exception as ex:  # noqa
        return json.dumps({"ok": False, "error": str(ex)})


def nup_update_version(path) -> str:
    """The update a .nup holds (the newest, if several): {"ok", "title_id", "version"} (version 0: none)."""
    try:
        import nup_edit
        _s, pkgs = nup_edit._load(path)
        ups = [p for p in pkgs if p["kind"] == 1]
        base = next((p for p in pkgs if p["kind"] == 0), None)
        tid = (base or (ups[0] if ups else pkgs[0]))["title_id"] & ~0xFFF
        u = max(ups, key=lambda p: p["version"]) if ups else None
        return json.dumps({"ok": True, "title_id": f"{tid:016x}", "version": int(u["version"]) if u else 0})
    except Exception as ex:  # noqa
        return json.dumps({"ok": False, "error": str(ex)})


def resolve_kmap(kmap, nup, out) -> str:
    """Turns an update's index (F lines: its RomFS files and their offsets) into E lines pointing at where those files are in
    this .nup (the update package of that version): E virt size nup_off stored codec. The R lines are copied.
    {"ok", "files", "found", "missing": [paths, up to 5]}"""
    try:
        import nup_edit
        with open(kmap) as f:
            lines = f.read().splitlines()
        if not lines or not lines[0].startswith("KMAP"):
            raise ValueError("not an index file")
        head = lines[1].split()
        tid, ver = int(head[1], 16), int(head[3])
        _s, pkgs = nup_edit._load(nup)
        pk = next((p for p in pkgs if p["kind"] == 1 and p["version"] == ver and (p["title_id"] & ~0xFFF) == tid), None)
        if pk is None:
            raise ValueError(f"the .nup has no update v{ver} for this game — the index is for that update")
        files = {}
        stack = [(pk["romfs"], "")] if pk.get("romfs") is not None else []
        while stack:
            d, pre = stack.pop()
            for k in d.kids:
                nm = k.name.decode("utf-8", "replace") if isinstance(k.name, bytes) else k.name
                if hasattr(k, "kids"):
                    stack.append((k, pre + nm + "/"))
                else:
                    files[pre + nm] = k
        n = found = 0
        missing = []
        with open(out, "w") as fo:
            fo.write(lines[0] + "\n" + lines[1] + "\n")
            for ln in lines[2:]:
                if ln.startswith("R "):
                    fo.write(ln + "\n")
                elif ln.startswith("F "):
                    n += 1
                    _f, off, size, path = ln.split(" ", 3)
                    k = files.get(path)
                    if k is None or k.size != int(size):
                        if len(missing) < 5:
                            missing.append(path)
                        continue
                    if not k.size:
                        continue
                    found += 1
                    fo.write(f"E {off} {size} {k.off} {k.stored} {k.codec}\n")
        return json.dumps({"ok": True, "files": n, "found": found, "missing": missing})
    except Exception as ex:  # noqa
        return json.dumps({"ok": False, "error": str(ex)})


def nup_icon(path, out) -> str:
    """The game's icon from a .nup's meta block (the base package's, else the first that has one), written to `out`
    as it's stored (a JPEG): {"ok", "found"}."""
    try:
        import nup_edit
        from nup import meta as M
        _s, pkgs = nup_edit._load(path)
        for p in sorted(pkgs, key=lambda p: p["kind"] != 0):
            if not p["meta"]:
                continue
            ic = M.parse_block(p["meta"]).get(int(F.TLV_ICON))
            if ic and len(ic) < (4 << 20):
                with open(out, "wb") as f:
                    f.write(ic)
                return json.dumps({"ok": True, "found": True})
        return json.dumps({"ok": True, "found": False})
    except Exception as ex:  # noqa
        return json.dumps({"ok": False, "error": str(ex)})


def _is_dump(d):
    """A folder discover() takes: a dump bundle (base/ or updates/) or a content folder (exefs/ or romfs/)."""
    return any(os.path.isdir(os.path.join(d, x)) for x in ("base", "updates", "exefs", "romfs"))


def find_dumps(src, depth=3) -> str:
    """Game dumps inside a folder that isn't one itself (e.g. the folder holding several games): {"ok", "dumps": [paths]}.
    Looks up to [depth] levels down and doesn't look inside a dump it found."""
    try:
        out = []

        def walk(d, left):
            try:
                names = sorted(os.listdir(d))
            except OSError:
                return
            for n in names:
                p = os.path.join(d, n)
                if n.startswith(".") or not os.path.isdir(p):
                    continue
                if _is_dump(p):
                    out.append(p)
                elif left > 1:
                    walk(p, left - 1)
        if _is_dump(src):
            out.append(src)
        else:
            walk(os.path.abspath(src), depth)
        return json.dumps({"ok": True, "dumps": out})
    except Exception as ex:  # noqa
        return json.dumps({"ok": False, "error": str(ex)})


def folder_info(src) -> str:
    """The packages of a dump folder, for the game-list check: kind, title_id, version, display version
    (from a control.nacp near the package root, when the dump has one)."""
    try:
        pkgs = discover(os.path.abspath(src), None)
        out = []
        for p in pkgs:
            disp = ""
            for rel in ("control.nacp", "control/control.nacp", "romfs/control.nacp", "../control/control.nacp"):
                f = os.path.join(p.src, rel)
                if os.path.isfile(f) and os.path.getsize(f) >= 0x3070:
                    with open(f, "rb") as fh:
                        fh.seek(0x3060)
                        disp = fh.read(16).split(b"\0", 1)[0].decode("utf-8", "replace")
                    break
            out.append({"kind": int(p.kind), "title_id": f"{p.title_id:016x}", "version": int(p.version), "display_version": disp})
        return json.dumps({"ok": True, "packages": out})
    except Exception as ex:  # noqa
        return json.dumps({"ok": False, "error": str(ex)})


def kept_base(path) -> str:
    """A base package a .nup keeps beside its update: {"ok", "removable", "index", "frees" (bytes only it uses)}.
    Removable when the .nup holds one program with a base and an update of it: the update is the whole game, so the base
    is only for version 1.0. Not for a Switch 2 Edition's two programs, or a .nup whose base is the game itself."""
    try:
        import nup_edit as E
        _s, pkgs = E._load(path)
        pids = {p["title_id"] & ~0x800 for p in pkgs if p["kind"] in (F.KIND_BASE, F.KIND_UPDATE)}
        bases = [i for i, p in enumerate(pkgs) if p["kind"] == F.KIND_BASE]
        if len(pids) != 1 or len(bases) != 1 or not any(p["kind"] == F.KIND_UPDATE for p in pkgs):
            return json.dumps({"ok": True, "removable": False})

        def offs(d, out):
            for k in d.kids:
                if isinstance(k, E.D):
                    offs(k, out)
                else:
                    out[k.off] = k.stored
            return out
        mine = offs(pkgs[bases[0]]["root"], {})
        others = {}
        for i, p in enumerate(pkgs):
            if i != bases[0]:
                offs(p["root"], others)
        frees = sum(n for o, n in mine.items() if o not in others)
        return json.dumps({"ok": True, "removable": True, "index": bases[0], "frees": frees})
    except Exception as ex:  # noqa
        return json.dumps({"ok": False, "error": str(ex)})


def nup_contents(path) -> str:
    """The packages of a .nup: {"ok", "packages": [{"kind": 0 base/1 update/2 dlc, "title_id", "version"}], "unfinished"}"""
    try:
        if unfinished(path) or os.path.exists(path + ".edit"):
            return json.dumps({"ok": True, "packages": [], "unfinished": True})
        # the same lenient table reader Edit a .nup uses: the strict reference reader turns down
        # .nups it didn't write itself (made by the Peanuts importer, or edited in place)
        import nup_edit
        _s, pkgs = nup_edit._load(path)
        pk = [{"kind": int(p["kind"]), "title_id": f"{p['title_id']:016x}", "version": int(p["version"])} for p in pkgs]
        return json.dumps({"ok": True, "packages": pk, "unfinished": False})
    except Exception as ex:  # noqa
        return json.dumps({"ok": False, "error": str(ex)})


@_result
def verify(path):
    from nup.verify import verify as _verify
    _set("verify", 0, 1, "Checking every file's hash")
    ok, msgs = _verify(path, deep=True)
    if not ok:
        raise RuntimeError("; ".join(msgs[:5]) or "verify failed")
    return {"output": path}


def extract_nup(path, out_dir, parts="base,updates,dlc", merged=False) -> str:
    """A .nup's files back out into a folder, in the dump layout Add games → Dump folder packs again:
    base/, updates/<version>/, dlc/<title id>/<n>/ — each with its exefs/ and romfs/ as in the .nup.
    [parts]: which of base, updates, dlc to write (comma-separated); an update in a .nup is complete, so it can go out alone.
    [merged]: the game as it plays, in one exefs/ + romfs/ at the top of out_dir (for tools that want the patched game): the newest
    update's exefs, and its romfs (complete, the patch applied) unless it has none, then the base's. [parts] is then "game" and/or "dlc".
    Every file is decompressed and checked against its SHA-256. Files already there with the right size are
    kept, so a stopped run continues where it left off. {"ok", "files", "bytes", "skipped", "out"} or {"ok": false, "error"}"""
    import nup_edit
    _stop.clear()
    try:
        _s, pkgs = nup_edit._load(path)
        jobs = []                                       # (target path, file)
        dlc_n = {}
        want = {x.strip() for x in str(parts).split(",") if x.strip()}
        # a .nup with several programs (a Switch 2 Edition): program 0 as usual, each other one in program<n>/
        pids = {p["title_id"] & ~0x800 for p in pkgs if int(p["kind"]) in (F.KIND_BASE, F.KIND_UPDATE)}
        multi = len(pids) > 1
        if not want:
            raise RuntimeError("nothing picked to extract")

        def walk(d, at):
            stack = [(d, at)]
            while stack:
                d, at = stack.pop()
                for k in d.kids:
                    nm = bytes(k.name).decode("utf-8", "surrogateescape")
                    if nm in ("", ".", "..") or "/" in nm:
                        raise RuntimeError(f"unsafe name in the .nup: {nm!r}")
                    if hasattr(k, "kids"):
                        stack.append((k, os.path.join(at, nm)))
                    else:
                        jobs.append((os.path.join(at, nm), k))

        def kid(p, name):
            return next((k for k in p["root"].kids if hasattr(k, "kids") and bytes(k.name) == name), None)

        def has_files(d):
            return d is not None and any(not hasattr(k, "kids") or has_files(k) for k in d.kids)

        if merged:
            if "game" in want:
                progs = {}
                for p in pkgs:
                    if int(p["kind"]) in (F.KIND_BASE, F.KIND_UPDATE):
                        progs.setdefault((p["title_id"] & 0x7FF) if multi else 0, []).append(p)
                for ix, ps in progs.items():
                    pre = os.path.join(out_dir, f"program{ix}") if ix else out_dir
                    base = next((p for p in ps if int(p["kind"]) == F.KIND_BASE), None)
                    upd = max((p for p in ps if int(p["kind"]) == F.KIND_UPDATE), key=lambda p: int(p["version"]), default=None)
                    top = [p for p in (upd, base) if p is not None]
                    exefs = next((kid(p, b"exefs") for p in top if has_files(kid(p, b"exefs"))), None)
                    romfs = next((kid(p, b"romfs") for p in top if has_files(kid(p, b"romfs"))), None)
                    if exefs is not None:
                        walk(exefs, os.path.join(pre, "exefs"))
                    if romfs is not None:
                        walk(romfs, os.path.join(pre, "romfs"))
            want = {"dlc"} & want                          # the DLC below, as usual
        for p in pkgs:
            kind = int(p["kind"])
            part = "base" if kind == F.KIND_BASE else "updates" if kind == F.KIND_UPDATE else "dlc"
            if part not in want:
                continue
            ix = (p["title_id"] & 0x7FF) if multi and kind in (F.KIND_BASE, F.KIND_UPDATE) else 0
            pre = f"program{ix}" if ix else ""
            if kind == F.KIND_BASE:
                rel = os.path.join(pre, "base")
            elif kind == F.KIND_UPDATE:
                rel = os.path.join(pre, "updates", str(int(p["version"])))
            else:
                tid = f"{p['title_id']:016x}"
                n = dlc_n.get(tid, 0)
                dlc_n[tid] = n + 1
                rel = os.path.join("dlc", tid, str(n))
            walk(p["root"], os.path.join(out_dir, rel))
        if not jobs:
            raise RuntimeError("this .nup holds none of the picked parts")
        total = sum(k.size for _, k in jobs) or 1
        left = sum(k.size for t, k in jobs if not (os.path.isfile(t) and os.path.getsize(t) == k.size))
        os.makedirs(out_dir, exist_ok=True)
        st = os.statvfs(out_dir)
        free = st.f_bavail * st.f_frsize
        if left > free:
            return json.dumps({"ok": False, "error": f"Not enough free space: {_human(left)} needed, {_human(free)} free."})
        import nup_to_nsz as N
        done = files = skipped = 0
        for target, k in jobs:
            _check_stop()
            if os.path.isfile(target) and os.path.getsize(target) == k.size:
                if os.path.exists(target + ".part"):
                    os.remove(target + ".part")       # left from an earlier stopped run
                done += k.size; skipped += 1
                _set("extract", done, total, f"{_human(done)} of {_human(total)}")
                continue
            os.makedirs(os.path.dirname(target), exist_ok=True)
            part = target + ".part"
            h = hashlib.sha256()
            with open(part, "wb") as out:
                for chunk in N._file_chunks(k):
                    _check_stop()
                    out.write(chunk); h.update(chunk)
                    done += len(chunk)
                    _set("extract", done, total, f"{_human(done)} of {_human(total)}")
            if h.digest() != bytes(k.sha):
                os.remove(part)
                raise RuntimeError(f"{target}: doesn't match its checksum in the .nup — the .nup may be damaged")
            os.replace(part, target)
            files += 1
        _set("idle", 0, 0)
        return json.dumps({"ok": True, "files": files, "skipped": skipped, "bytes": total, "out": out_dir})
    except Stopped:
        _set("idle", 0, 0)
        return json.dumps({"ok": False, "stopped": True, "error": "Stopped — start it again to continue"})
    except Exception as ex:  # noqa
        _set("idle", 0, 0)
        return json.dumps({"ok": False, "error": str(ex)})
    finally:
        try:
            import nup_to_nsz as N2
            N2._close_fds()
        except Exception:  # noqa
            pass


@_result
def check_nup(path):
    """The whole .nup checked: its structure, then every file's SHA-256 against the one stored for it, read in pieces (a raw file of
    several GB never sits in memory whole). Phase "verify" with progress by bytes; stoppable.
    Damage is reported by part (base / update / DLC), since that's what can be put right (re-add that part in Edit):
    {"ok", "good": bool, "files", "bytes", "bad", "parts": [{"kind", "title_id", "version", "bad", "files"}], "problems": [structure, first 20]}"""
    from nup.verify import verify as _verify
    from nup.read import NupReader
    _set("verify", 0, 1, "")
    _ok, problems = _verify(path, deep=False)
    with NupReader(path) as r:
        # file index -> package index, walking each package's folder tree
        owner = {}
        for pk in r.packages:
            stack = [pk.root_dir]
            while stack:
                d = stack.pop()
                if d >= r.dir_count:
                    continue
                _n, first, count = r.dirs[d]
                for cid in r.children[first:first + count]:
                    if cid < r.dir_count:
                        stack.append(cid)
                    else:
                        owner.setdefault(cid - r.dir_count, pk.index)
        total = sum(size for (_n, size, _s, _o, _e, _c) in r.files) or 1
        done = 0
        bad_by = {}
        bad_shas = set()
        for fi, (name, size, sha, eoff, esz, codec) in enumerate(r.files):
            _check_stop()
            try:
                if codec == F.CODEC_RAW and size > (64 << 20):
                    h = hashlib.sha256()
                    if esz != size:
                        raise RuntimeError("stored size differs")
                    pos = 0
                    while pos < size:
                        _check_stop()
                        n = min(CHUNK, size - pos)
                        piece = r._mm[eoff + pos:eoff + pos + n]
                        if len(piece) != n:
                            raise RuntimeError("the file ends early")
                        h.update(piece)
                        pos += n
                        _set("verify", done + pos, total, "")
                    good = h.digest() == sha
                else:
                    good = hashlib.sha256(r.read_file(fi)).digest() == sha
            except Stopped:
                raise
            except Exception:  # noqa
                good = False
            if not good:
                k = owner.get(fi, -1)
                bad_by[k] = bad_by.get(k, 0) + 1
                bad_shas.add(sha.hex())
            done += size
            _set("verify", done, total, "")
        files_in = {}
        for fi, k in owner.items():
            files_in[k] = files_in.get(k, 0) + 1
        parts = []
        for k, n in sorted(bad_by.items()):
            pk = r.packages[k] if 0 <= k < len(r.packages) else None
            parts.append({"kind": int(pk.kind) if pk else -1, "title_id": f"{pk.title_id:016x}" if pk else "",
                          "version": pk.version if pk else 0, "bad": n, "files": files_in.get(k, 0)})
        nfiles = len(r.files)
    bad = sum(bad_by.values())
    return {"good": not problems and bad == 0, "files": nfiles, "bytes": done, "bad": bad, "parts": parts, "problems": problems[:20],
            "bad_shas": sorted(bad_shas)}


def _hash_piece(r, fi, out=None):
    """SHA-256 of a .nup's file [fi], read in pieces for a big raw one; its content also written to [out] when given."""
    _name, size, _sha, eoff, esz, codec = r.files[fi]
    h = hashlib.sha256()
    if codec == F.CODEC_RAW:
        pos = 0
        while pos < size:
            _check_stop()
            n = min(CHUNK, size - pos)
            piece = r._mm[eoff + pos:eoff + pos + n]
            if len(piece) != n:
                raise RuntimeError("the file ends early")
            h.update(piece)
            if out is not None:
                out.write(piece)
            pos += n
    else:
        data = r.read_file(fi)
        h.update(data)
        if out is not None:
            out.write(data)
    return h.digest()


@_result
def pieces_by_sha(path, shas_json, out_path):
    """For repairing another copy of the same game: the files of this .nup whose stored SHA-256 is in [shas_json], each read and
    checked (a damaged one here isn't sent), written one after another into [out_path].
    {"ok", "pieces": [{"sha", "size"}] in the order written, "missing": [sha]}"""
    from nup.read import NupReader
    want = [x.lower() for x in json.loads(shas_json)]
    pieces, missing = [], []
    with NupReader(path) as r, open(out_path, "wb") as out:
        by = {}
        for fi, f in enumerate(r.files):
            by.setdefault(f[2].hex(), fi)
        for sh in want:
            fi = by.get(sh)
            if fi is None:
                missing.append(sh)
                continue
            start = out.tell()
            try:
                ok_piece = _hash_piece(r, fi, out).hex() == sh
            except Stopped:
                raise
            except Exception:  # noqa — damaged here too (e.g. a broken compressed frame)
                ok_piece = False
            if not ok_piece:
                out.seek(start)
                out.truncate()
                missing.append(sh)
                continue
            pieces.append({"sha": sh, "size": r.files[fi][1]})
            pad = (-out.tell()) % F.EXTENT_ALIGN           # each piece starts aligned, as extents in a .nup must
            if pad:
                out.write(b"\0" * pad)
    return {"pieces": pieces, "missing": missing}


@_result
def repair_nup(path, blob_path, pieces_json):
    """Damaged files of a .nup put right from good copies: [blob_path] holds the files of [pieces_json] ([{"sha", "size"}]) one after
    another. Each is checked against its SHA-256, then the blob goes at the end of the .nup and every file record with that SHA-256
    points at it (stored as is). Nothing else moves; runs through Edit's plan and log, so a crash halfway finishes next time.
    {"ok", "fixed": n files, "records": n records repointed}"""
    import nup_edit as E
    pieces = json.loads(pieces_json)
    if os.path.exists(path + ".edit"):
        raise RuntimeError("an edit of this .nup is unfinished: finish it in Edit first")
    # check every piece first
    offs, pos = {}, 0
    with open(blob_path, "rb") as b:
        for pc in pieces:
            h = hashlib.sha256()
            left = pc["size"]
            while left > 0:
                _check_stop()
                d = b.read(min(CHUNK, left))
                if not d:
                    raise RuntimeError("the received files end early")
                h.update(d)
                left -= len(d)
            if h.hexdigest() != pc["sha"]:
                raise RuntimeError("a received file doesn't match its fingerprint")
            offs[pc["sha"]] = (pos, pc["size"])
            pos += pc["size"]
            pad = (-pos) % F.EXTENT_ALIGN                     # the padding the sender put after it
            if pad:
                b.read(pad)
                pos += pad
    s, pkgs = E._load(path)
    old_end = s["file_size_actual"]
    end = (old_end + 15) & ~15
    seen, n_rec = set(), 0

    def walk(d):
        nonlocal n_rec
        for k in d.kids:
            if isinstance(k, E.Fl):
                if id(k) in seen:
                    continue
                seen.add(id(k))
                o = offs.get(k.sha.hex() if isinstance(k.sha, (bytes, bytearray)) else bytes(k.sha).hex())
                if o is not None:
                    k.off, k.stored, k.codec = end + o[0], o[1], F.CODEC_RAW
                    n_rec += 1
            else:
                walk(k)
    for pk in pkgs:
        walk(pk["root"])
    if n_rec == 0:
        raise RuntimeError("none of the received files belongs to this .nup")
    metas = [((p["meta_off"], len(p["meta"])) if p["meta"] else (0, 0)) for p in pkgs]
    toc = E._serialize(pkgs, metas)
    if F.HEADER_SIZE + len(toc) > s["blob_offset"]:
        raise RuntimeError("table of contents doesn't fit")
    sb = F.pack_super(F.MAGIC, F.HEADER_SIZE, s["header_version"], F.HEADER_SIZE, len(toc), hashlib.sha256(toc).digest(),
                      s["blob_offset"], end + pos, len(pkgs), s["flags"], s["uuid"])
    plan = {"toc": toc, "sb": sb, "blob": s["blob_offset"], "end": end + pos, "delta": 0, "old_blob": s["blob_offset"],
            "old_end": old_end, "append": [(0, pos, end)], "add_path": blob_path, "removed": 0, "added": 0, "before": old_end}
    with open(path + ".edit.tmp", "wb") as f:
        pickle.dump(plan, f)
        f.flush()
        os.fsync(f.fileno())
    os.replace(path + ".edit.tmp", path + ".edit")
    open(path + ".editlog", "wb").close()
    _fsync_dir(path)
    E.edit(path)
    return {"fixed": len(offs), "records": n_rec}
