"""A .nup back into files Eden (and other yuzu-family emulators) can play.

A .nup holds a game decrypted: per package an ExeFS and a RomFS as plain files (for an update, the
whole game with the update applied), plus the control data (NACP, icon) in the package's meta block.
Nothing of the original NCAs is left, so new ones are built, the way hacbrewpack does:

* the game: a Program NCA (section 0 the ExeFS as a PFS0 with a SHA-256 hash table, section 1 the
  RomFS with its IVFC hash tree), a Control NCA (control.nacp + icon), and a Meta NCA with the CNMT.
  It is an Application of the newest package (the update when there is one), carrying that package's
  version, so the game plays updated; Eden shows the update's version from its NACP.
* each DLC: a PublicData NCA (its RomFS) and a Meta NCA (AddOnContent CNMT), in the same NSZ as the
  game: one merged file per game, which Eden loads with its DLC (also when a frontend starts it).

Sections are unencrypted (crypto type 1) and no NCA has a rights id, so no title key or ticket is
needed; only the NCA header is encrypted (AES-XTS with header_key from prod.keys), as the format
requires. Program and PublicData NCAs are written as block-compressed NCZ (nsz's format, 1 MiB zstd
blocks), so the output is an NSZ about the size of the .nup. Hashes are computed in a first pass over
the data, the NCA is streamed in a second one; nothing the size of the game is held in memory or
written twice.

Public: convert(path, out_dir, level=18, threads=4, keys_path) -> JSON {ok, outputs: [...]}.
"""
import hashlib
import json
import os
import struct
from concurrent.futures import ThreadPoolExecutor

import zstandard
from Crypto.Cipher import AES

import nup_edit as E
import nup_tools as T
from nup import format as F
from nup import meta as M

IVFC_BLOCK = 0x4000          # 2^14, every IVFC level
PFS_HASH_BLOCK = 0x10000     # ExeFS hash table block (as Nintendo's)
NCZ_BLOCK_EXP = 20           # 1 MiB NCZ blocks (nsz -B default)
FIRST = 0x4000               # NCZ: the NCA's first 0x4000 bytes are stored as they are
SDK_VERSION = 0x000C1100
CHUNK = 1 << 20

NCA_PROGRAM, NCA_META, NCA_CONTROL, NCA_PUBLICDATA = 0, 1, 2, 5
CNMT_PROGRAM, CNMT_CONTROL, CNMT_DATA = 1, 3, 2


# ----------------------------------------------------------------- keys / crypto

def _header_key(keys_path):
    with open(keys_path, "r", encoding="utf-8", errors="replace") as f:
        for line in f:
            k, _, v = line.partition("=")
            if k.strip().lower() == "header_key":
                b = bytes.fromhex(v.strip())
                if len(b) == 32:
                    return b
    raise RuntimeError("header_key is missing from prod.keys")


def _xts_encrypt(key32, data, sector_size=0x200):
    """Nintendo AES-128-XTS (tweak = big-endian sector number), sectors from 0."""
    k1 = AES.new(key32[:16], AES.MODE_ECB)
    k2 = AES.new(key32[16:32], AES.MODE_ECB)
    out = bytearray()
    for s in range(len(data) // sector_size):
        tw = int.from_bytes(k2.encrypt(s.to_bytes(16, "big")), "little")
        sec = data[s * sector_size:(s + 1) * sector_size]
        tws = []
        for _ in range(sector_size // 16):
            tws.append(tw.to_bytes(16, "little"))
            tw <<= 1
            if tw >> 128:
                tw = (tw & ((1 << 128) - 1)) ^ 0x87
        t = b"".join(tws)
        x = bytes(a ^ b for a, b in zip(sec, t))
        y = k1.encrypt(x)
        out += bytes(a ^ b for a, b in zip(y, t))
    return bytes(out)


# ----------------------------------------------------------------- byte streams

class Src:
    """Bytes of an NCA region, read in order: ('b', bytes) | ('f', Fl) | ('z', n zero bytes)."""

    def __init__(self):
        self.parts = []
        self.size = 0

    def add_bytes(self, b):
        if b:
            self.parts.append(("b", b))
            self.size += len(b)

    def add_zero(self, n):
        if n > 0:
            self.parts.append(("z", n))
            self.size += n

    def add_file(self, fl):
        if fl.size:
            self.parts.append(("f", fl))
            self.size += fl.size

    def chunks(self):
        for kind, v in self.parts:
            if kind == "b":
                for i in range(0, len(v), CHUNK):
                    yield v[i:i + CHUNK]
            elif kind == "z":
                n = v
                while n:
                    k = min(n, CHUNK)
                    yield bytes(k)
                    n -= k
            else:
                yield from _file_chunks(v)


_fds = {}


def _fd(path):
    fd = _fds.get(path)
    if fd is None:
        fd = os.open(path, os.O_RDONLY)
        _fds[path] = fd
    return fd


def _close_fds():
    for fd in _fds.values():
        try:
            os.close(fd)
        except OSError:
            pass
    _fds.clear()


def _pread(fd, n, off):
    out = bytearray()
    while len(out) < n:
        b = os.pread(fd, n - len(out), off + len(out))
        if not b:
            raise RuntimeError("the .nup ends early (damaged or still being written)")
        out += b
    return bytes(out)


def _file_chunks(fl):
    fd = _fd(fl.src)
    if fl.codec == 0:                                   # stored as is
        done = 0
        while done < fl.size:
            k = min(CHUNK, fl.size - done)
            yield _pread(fd, k, fl.off + done)
            done += k
    else:                                               # zstd, whole file
        data = zstandard.ZstdDecompressor().decompress(_pread(fd, fl.stored, fl.off), max_output_size=fl.size)
        if len(data) != fl.size:
            raise RuntimeError(f"{fl.name!r}: size mismatch after decompressing")
        for i in range(0, len(data), CHUNK):
            yield data[i:i + CHUNK]


def _blocks(chunks, bs):
    """Re-cut a chunk stream into blocks of bs bytes (the last one may be short), copying each byte once."""
    buf = b""
    for c in chunks:
        if buf:
            need = bs - len(buf)
            if len(c) < need:
                buf += c
                continue
            yield buf + c[:need]
            c = c[need:]
            buf = b""
        mv = memoryview(c)
        n, i = len(c), 0
        while n - i >= bs:
            yield bytes(mv[i:i + bs])
            i += bs
        buf = bytes(mv[i:])
    if buf:
        yield buf


# ----------------------------------------------------------------- PFS0 / RomFS images

def _pfs0(files):
    """files: [(name, bytes)] -> PFS0 bytes (string table padded so data starts 0x20-aligned)."""
    strtab = b"".join(n.encode() + b"\0" for n, _ in files)
    hdr_len = 0x10 + 0x18 * len(files) + len(strtab)
    strtab += b"\0" * ((-hdr_len) % 0x20)
    hdr = b"PFS0" + struct.pack("<II", len(files), len(strtab)) + b"\0" * 4
    off = noff = 0
    for n, d in files:
        hdr += struct.pack("<QQII", off, len(d), noff, 0)
        off += len(d)
        noff += len(n) + 1
    return hdr + strtab + b"".join(d for _, d in files)


def _path_hash(parent, name):
    h = parent ^ 123456789
    for c in name:
        h = ((h >> 5) | (h << 27)) & 0xFFFFFFFF
        h ^= c
    return h


def _hash_count(n):
    if n < 3:
        return 3
    if n < 19:
        return n | 1
    c = n
    while any(c % p == 0 for p in (2, 3, 5, 7, 11, 13, 17)):
        c += 1
    return c


def _romfs(root):
    """A RomFS image of a tree (E.D dirs / E.Fl or InMem files) -> Src. Layout: header (0x50,
    padded to 0x200), file data (each 0x10-aligned), then the four tables."""
    EMPTY = 0xFFFFFFFF
    dirs = []        # [dir node, parent idx, name]
    q = [(root, 0, b"")]
    while q:
        d, parent, name = q.pop(0)
        idx = len(dirs)
        dirs.append([d, parent, name])
        for k in sorted((k for k in d.kids if isinstance(k, E.D)), key=lambda k: k.name):
            q.append((k, idx, k.name))
    # dir entry offsets
    doff, o = [], 0
    for _d, _p, name in dirs:
        doff.append(o)
        o += 0x18 + ((len(name) + 3) & ~3)
    dir_meta_size = o
    # files: per dir, sorted
    files = []       # [fl, dir idx, name]
    first_file = {}
    for i, (d, _p, _n) in enumerate(dirs):
        fs = sorted((k for k in d.kids if not isinstance(k, E.D)), key=lambda k: k.name)
        if fs:
            first_file[i] = len(files)
        for k in fs:
            files.append([k, i, k.name])
    foff, o = [], 0
    for _f, _d, name in files:
        foff.append(o)
        o += 0x20 + ((len(name) + 3) & ~3)
    file_meta_size = o
    # data placement
    data_off, pos = [], 0
    for fl, _d, _n in files:
        data_off.append(pos)
        pos += fl.size
        pos = (pos + 0xF) & ~0xF
    data_size = pos
    # tables
    dh_count, fh_count = _hash_count(len(dirs)), _hash_count(len(files))
    dir_hash = [EMPTY] * dh_count
    file_hash = [EMPTY] * fh_count
    dmeta = bytearray(dir_meta_size)
    fmeta = bytearray(file_meta_size)
    child_dirs = {}
    for i, (_d, p, _n) in enumerate(dirs):
        if i:
            child_dirs.setdefault(p, []).append(i)
    for i, (_d, p, name) in enumerate(dirs):
        sib = EMPTY
        if i:
            kids = child_dirs[p]
            j = kids.index(i)
            sib = doff[kids[j + 1]] if j + 1 < len(kids) else EMPTY
        first_child = doff[child_dirs[i][0]] if i in child_dirs else EMPTY
        first_f = foff[first_file[i]] if i in first_file else EMPTY
        h = _path_hash(doff[p], name) % dh_count
        nxt = dir_hash[h]
        dir_hash[h] = doff[i]
        struct.pack_into("<IIIIII", dmeta, doff[i], doff[p], sib, first_child, first_f, nxt, len(name))
        dmeta[doff[i] + 0x18:doff[i] + 0x18 + len(name)] = name
    for j, (fl, di, name) in enumerate(files):
        sib = foff[j + 1] if j + 1 < len(files) and files[j + 1][1] == di else EMPTY
        h = _path_hash(doff[di], name) % fh_count
        nxt = file_hash[h]
        file_hash[h] = foff[j]
        struct.pack_into("<IIQQII", fmeta, foff[j], doff[di], sib, data_off[j], fl.size, nxt, len(name))
        fmeta[foff[j] + 0x20:foff[j] + 0x20 + len(name)] = name
    HDR = 0x200
    t_dh = HDR + data_size
    t_dm = t_dh + 4 * dh_count
    t_fh = t_dm + dir_meta_size
    t_fm = t_fh + 4 * fh_count
    hdr = struct.pack("<10Q", 0x50, t_dh, 4 * dh_count, t_dm, dir_meta_size, t_fh, 4 * fh_count, t_fm, file_meta_size, HDR)
    s = Src()
    s.add_bytes(hdr + bytes(HDR - len(hdr)))
    pos = 0
    for (fl, _d, _n), at in zip(files, data_off):
        s.add_zero(at - pos)
        if isinstance(fl, InMem):
            s.add_bytes(fl.data)
        else:
            s.add_file(fl)
        pos = at + fl.size
    s.add_zero(data_size - pos)
    s.add_bytes(struct.pack(f"<{dh_count}I", *dir_hash) + bytes(dmeta) + struct.pack(f"<{fh_count}I", *file_hash) + bytes(fmeta))
    return s


class InMem:
    __slots__ = ("name", "size", "data")

    def __init__(self, name, data):
        self.name, self.size, self.data = name, len(data), data


# ----------------------------------------------------------------- NCA sections

def _section_pfs0(pfs):
    """ExeFS / meta PFS0 with a HierarchicalSha256 hash table -> (body bytes, fs header bytes)."""
    bs = PFS_HASH_BLOCK
    table = b"".join(hashlib.sha256(pfs[i:i + bs]).digest() for i in range(0, len(pfs), bs))
    pfs_off = (len(table) + 0x1FF) & ~0x1FF
    body = table + bytes(pfs_off - len(table)) + pfs
    body += bytes((-len(body)) % 0x200)
    fsh = bytearray(0x200)
    struct.pack_into("<HBBB", fsh, 0, 2, 1, 2, 1)          # version, PartitionFs, HierarchicalSha256, no crypto
    hd = 0x8
    fsh[hd:hd + 0x20] = hashlib.sha256(table).digest()     # master hash
    struct.pack_into("<II", fsh, hd + 0x20, bs, 2)          # block size, layer count
    struct.pack_into("<QQQQ", fsh, hd + 0x28, 0, len(table), pfs_off, len(pfs))
    return body, bytes(fsh)


def _section_romfs(img, progress):
    """RomFS image (Src) -> (section Src with the IVFC levels before the data, fs header). Hashes
    every 0x4000 block of the image (zero-padded at the end) in a first pass."""
    lv = []                                                 # lv[0] = hashes of the data
    h = bytearray()
    for blk in _blocks(img.chunks(), IVFC_BLOCK):
        T._check_stop()
        if len(blk) < IVFC_BLOCK:
            blk += bytes(IVFC_BLOCK - len(blk))
        h += hashlib.sha256(blk).digest()
        progress(len(blk))
    lv.append(bytes(h))
    while len(lv) < 5:                                      # levels 5..1 (6 is the data)
        prev = lv[-1]
        h = bytearray()
        for i in range(0, max(len(prev), 1), IVFC_BLOCK):
            b = prev[i:i + IVFC_BLOCK]
            h += hashlib.sha256(b + bytes(IVFC_BLOCK - len(b))).digest()
        lv.append(bytes(h))
    levels = list(reversed(lv))                             # level 1 .. level 5 hash data
    top = levels[0][:IVFC_BLOCK]
    master = hashlib.sha256(top + bytes(IVFC_BLOCK - len(top))).digest()
    sec = Src()
    descs, off = [], 0
    for d in levels:
        descs.append((off, len(d)))
        sec.add_bytes(d)
        pad = (-len(d)) % IVFC_BLOCK
        sec.add_zero(pad)
        off += len(d) + pad
    descs.append((off, img.size))
    sec.parts += img.parts
    sec.size += img.size
    sec.add_zero((-sec.size) % 0x200)
    fsh = bytearray(0x200)
    struct.pack_into("<HBBB", fsh, 0, 2, 0, 3, 1)           # version, RomFs, HierarchicalIntegrity, no crypto
    hd = 0x8
    struct.pack_into("<4sIII", fsh, hd, b"IVFC", 0x20000, 0x20, 7)
    for i, (o, n) in enumerate(descs):
        struct.pack_into("<QQII", fsh, hd + 0x10 + i * 0x18, o, n, 14, 0)
    fsh[hd + 0xC0:hd + 0xE0] = master
    return sec, bytes(fsh)


# ----------------------------------------------------------------- NCA writing

class NcaPlan:
    """An NCA: header fields + sections (Src, fs header). Its bytes are header + sections, the
    first section at 0x4000 (so the NCZ's stored part is the header and padding only)."""

    def __init__(self, content_type, program_id, sections, header_key):
        self.content_type, self.program_id, self.sections, self.hk = content_type, program_id, sections, header_key
        # nsz's block reader takes the last block's size as (body % block size): a body that is a
        # whole number of blocks would read as an empty last block, so pad the last section by 0x200
        body = sum(x.size for x, _f in sections)
        if body % (1 << NCZ_BLOCK_EXP) == 0:
            sections[-1][0].add_zero(0x200)
        starts, pos = [], FIRST
        for s, _f in sections:
            starts.append(pos)
            pos += s.size
        self.starts, self.size = starts, pos

    def header(self):
        h = bytearray(0xC00)
        h[0x200:0x204] = b"NCA3"
        h[0x204] = 0                                        # distribution: download
        h[0x205] = self.content_type
        h[0x206] = 0                                        # key generation (old)
        h[0x207] = 0                                        # key area key index: application
        struct.pack_into("<QQ", h, 0x208, self.size, self.program_id)
        struct.pack_into("<II", h, 0x218, 0, SDK_VERSION)
        h[0x220] = 0                                        # key generation
        for i, ((s, fsh), st) in enumerate(zip(self.sections, self.starts)):
            struct.pack_into("<IIII", h, 0x240 + i * 0x10, st // 0x200, (st + s.size) // 0x200, 1, 0)
            h[0x280 + i * 0x20:0x2A0 + i * 0x20] = hashlib.sha256(fsh).digest()
            h[0x400 + i * 0x200:0x600 + i * 0x200] = fsh
        return _xts_encrypt(self.hk, bytes(h))

    def chunks(self):
        yield self.header() + bytes(FIRST - 0xC00)
        for s, _f in self.sections:
            yield from s.chunks()


def _write_nca(plan, out, progress):
    """Plain NCA -> out (file object). Returns sha256 digest."""
    sha = hashlib.sha256()
    for c in plan.chunks():
        T._check_stop()
        sha.update(c)
        out.write(c)
        progress(len(c))
    return sha.digest()


def _write_ncz(plan, out, level, threads, progress):
    """NCA as block-compressed NCZ -> out (file object at the NCZ's start). Returns
    (sha256 of the NCA, bytes written)."""
    start = out.tell()
    sha = hashlib.sha256()
    it = plan.chunks()
    head = next(it)                                         # exactly FIRST bytes
    sha.update(head)
    out.write(head)
    # section table: the NCA's sections, unencrypted
    secs = struct.pack("<8sQ", b"NCZSECTN", len(plan.sections))
    for (s, _f), st in zip(plan.sections, plan.starts):
        secs += struct.pack("<QQQQ", st, s.size, 1, 0) + bytes(32)
    out.write(secs)
    body = plan.size - FIRST
    bs = 1 << NCZ_BLOCK_EXP
    nblocks = (body + bs - 1) // bs
    out.write(struct.pack("<8sBBBBIQ", b"NCZBLOCK", 2, 1, 0, NCZ_BLOCK_EXP, nblocks, body))
    table_at = out.tell()
    out.write(bytes(4 * nblocks))
    sizes = []
    local = __import__("threading").local()

    def comp(b):
        c = getattr(local, "c", None)
        if c is None:
            c = local.c = zstandard.ZstdCompressor(level=level)
        z = c.compress(b)
        return z if len(z) < len(b) else b

    window = max(2, threads * 2)
    with ThreadPoolExecutor(max_workers=threads) as ex:
        pending = []
        for blk in _blocks(it, bs):
            T._check_stop()
            sha.update(blk)
            pending.append((ex.submit(comp, blk), len(blk)))
            if len(pending) >= window:
                f, n = pending.pop(0)
                z = f.result()
                out.write(z)
                sizes.append(len(z))
                progress(n)
        for f, n in pending:
            z = f.result()
            out.write(z)
            sizes.append(len(z))
            progress(n)
    if len(sizes) != nblocks:
        raise RuntimeError(f"NCZ: {len(sizes)} blocks written, {nblocks} expected")
    end = out.tell()
    out.seek(table_at)
    out.write(struct.pack(f"<{nblocks}I", *sizes))
    out.seek(end)
    return sha.digest(), end - start


# ----------------------------------------------------------------- CNMT / container

def _cnmt(title_id, version, mtype, ext, contents):
    """contents: [(sha256, nca id bytes(16), size, cnmt content type)]"""
    hdr = struct.pack("<QIBBHHHBBBB", title_id, version, mtype, 0, len(ext), len(contents), 0, 0, 0, 0, 0)
    hdr += struct.pack("<II", 0, 0)
    body = b""
    for sha, nid, size, ctype in contents:
        body += sha + nid + size.to_bytes(6, "little") + bytes([ctype, 0])
    return hdr + ext + body + bytes(0x20)


def _write_container(path, files):
    """files: [(name_len_fixed placeholder name, writer(out) -> (name, size))] written one after
    another; a PFS0 header with every name's final length reserved up front, patched at the end."""
    names = [n for n, _w in files]
    strtab_len = sum(len(n) + 1 for n in names)
    hdr_len = 0x10 + 0x18 * len(files) + strtab_len
    strtab_len += (-hdr_len) % 0x20
    hdr_len = 0x10 + 0x18 * len(files) + strtab_len
    tmp = path + ".part"
    entries = []
    with open(tmp, "wb") as out:
        out.write(bytes(hdr_len))
        for _n, w in files:
            at = out.tell()
            name, size = w(out)
            entries.append((name, at - hdr_len, size))
        out.seek(0)
        strtab = b"".join(n.encode() + b"\0" for n, _o, _s in entries)
        if len(strtab) > strtab_len:
            raise RuntimeError("container names grew")
        strtab += bytes(strtab_len - len(strtab))
        h = b"PFS0" + struct.pack("<II", len(entries), strtab_len) + bytes(4)
        noff = 0
        for n, o, s in entries:
            h += struct.pack("<QQII", o, s, noff, 0)
            noff += len(n) + 1
        out.write(h + strtab)
        out.flush()
        os.fsync(out.fileno())
    os.replace(tmp, path)


# ----------------------------------------------------------------- titles

def _clean(s):
    bad = '<>:"/\\|?*'
    return "".join("_" if c in bad or ord(c) < 32 else c for c in s).strip().rstrip(".") or "Game"


def _meta(p):
    try:
        return M.parse_block(p["meta"])
    except Exception:  # noqa
        return {}


def _plan_game(p, nacp, icon, hk):
    """Program + Control NCA plans for a base/update package."""
    if p["exefs"] is None:
        raise RuntimeError("the game package has no ExeFS")
    exe = sorted((k for k in p["exefs"].kids if not isinstance(k, E.D)), key=lambda k: k.name)
    exe_files = [(k.name.decode("utf-8", "replace"), b"".join(_file_chunks(k)) if k.size else b"") for k in exe]
    app_id = p["title_id"] & ~0x800 if p["kind"] == F.KIND_UPDATE else p["title_id"]
    return app_id, exe_files


def _game_job(p, hk):
    meta = _meta(p)
    nacp = meta.get(int(F.TLV_NACP)) or b""
    icon = meta.get(int(F.TLV_ICON)) or b""
    app_id, exe_files = _plan_game(p, nacp, icon, hk)
    exe_body, exe_fsh = _section_pfs0(_pfs0(exe_files))
    s0 = Src()
    s0.add_bytes(exe_body)
    ctl_root = E.D(b"", [InMem(b"control.nacp", nacp)] + ([InMem(b"icon_AmericanEnglish.dat", icon)] if icon else []))
    return app_id, nacp, s0, exe_fsh, ctl_root


def _display(nacp):
    try:
        return nacp[0x3060:0x3070].split(b"\0")[0].decode("utf-8", "replace").strip()
    except Exception:  # noqa
        return ""


def _title(nacp, meta):
    t = ""
    v = meta.get(int(F.TLV_TITLE_NAME))
    if v:
        t = v.decode("utf-8", "replace").strip("\0").strip()
    if not t and len(nacp) >= 0x300:
        for i in range(16):
            n = nacp[i * 0x300:i * 0x300 + 0x200].split(b"\0")[0].decode("utf-8", "replace").strip()
            if n:
                return n
    return t


@T._result
def convert(path, out_dir, level=18, threads=4, keys_path="", split=False, dlc_only=False, name_style="detailed", name_taken="replace"):
    """A .nup into .nsz for Eden: by default one file (the game with its update built in, and every DLC);
    [split]: the game in one file and each DLC in a file of its own. (No separate update file: a .nup holds the
    updated game whole, and an update file is a patch of the original base.)
    [dlc_only] (with split): only the DLC files, for a game that is already installed."""
    hk = _header_key(keys_path)
    _s, pkgs = E._load(path)
    games = [p for p in pkgs if p["kind"] in (F.KIND_BASE, F.KIND_UPDATE)]
    if not games:
        raise RuntimeError("no game in this .nup (only DLC) — nothing Eden can start")
    game = max(games, key=lambda p: (p["kind"] == F.KIND_UPDATE, p["version"]))
    if game["romfs"] is None:
        raise RuntimeError("the game package has no RomFS")
    dlcs = [p for p in pkgs if p["kind"] in (F.KIND_ADDON, F.KIND_ADDON_UPDATE) and p["romfs"] is not None]
    # newest version of each DLC only
    best = {}
    for p in dlcs:
        if p["title_id"] not in best or p["version"] > best[p["title_id"]]["version"]:
            best[p["title_id"]] = p
    dlcs = sorted(best.values(), key=lambda p: p["title_id"])

    app_id, nacp, s0, exe_fsh, ctl_root = _game_job(game, hk)
    meta = _meta(game)
    title = _clean(_title(nacp, meta) or f"{app_id:016X}")
    disp = _display(nacp)
    # the title's version: the update's when it's built in, so a .nup made back from this file (and Peanuts'
    # version check) sees the version the code really is
    gver = game["version"]
    tag = f" (game + update {disp})" if game["kind"] == F.KIND_UPDATE and disp else ""
    os.makedirs(out_dir, exist_ok=True)

    # sizes for the progress bar: hashing pass + writing pass over each RomFS
    img_game = _romfs(game["romfs"])
    imgs_dlc = [_romfs(p["romfs"]) for p in dlcs]
    dlc_only = bool(dlc_only and split)
    if dlc_only and not dlcs:
        raise RuntimeError("this .nup holds no DLC")
    total = 2 * ((0 if dlc_only else img_game.size) + sum(i.size for i in imgs_dlc)) + (0 if dlc_only else s0.size)
    done = [0]
    label = [""]

    def progress(n):
        done[0] += n
        T._set("convert", min(done[0], total), total, label[0])

    outputs = []
    try:
        # ---- the game
        if not dlc_only:
            label[0] = "Hashing the game's files"
            s1, rom_fsh = _section_romfs(img_game, progress)
            prog = NcaPlan(NCA_PROGRAM, app_id, [(s0, exe_fsh), (s1, rom_fsh)], hk)
        cimg = _romfs(ctl_root)
        cs, cfsh = _section_romfs(cimg, lambda n: None)
        ctl = NcaPlan(NCA_CONTROL, app_id, [(cs, cfsh)], hk)
        ndlc = len(dlcs)
        dl = f"{ndlc} DLC{'s' if ndlc > 1 else ''}" if ndlc and not split else ""
        # the DLC count goes inside the brackets: frontends that scrape by title (Cocoon) find the game
        name = f"{title} [{app_id:016X}][v{gver}]" + (f"{tag[:-1]} + {dl})" if tag and dl else tag or (f" ({dl})" if dl else "")) + ".nsz"
        if name_style == "plain":          # Settings › File names: the title alone
            name = f"{title}.nsz"
            # taken: replaced once the new one is written (the writer swaps it in at the end), or a number added
            if name_taken == "number":
                i = 2
                while os.path.exists(os.path.join(out_dir, name)):
                    name = f"{title} ({i}).nsz"; i += 1
        dst = os.path.join(out_dir, name)
        got = {}

        def w_prog(out):
            label[0] = "Writing the game"
            sha, n = _write_ncz(prog, out, level, threads, progress)
            got["prog"] = (sha, prog.size)
            return sha[:16].hex() + ".ncz", n

        def w_ctl(out):
            at = out.tell()
            sha = _write_nca(ctl, out, lambda n: None)
            got["ctl"] = (sha, ctl.size)
            return sha[:16].hex() + ".nca", out.tell() - at

        def w_meta(out):
            ext = struct.pack("<QII", app_id | 0x800, 0, 0)
            cn = _cnmt(app_id, gver, 0x80, ext, [
                (got["prog"][0], got["prog"][0][:16], got["prog"][1], CNMT_PROGRAM),
                (got["ctl"][0], got["ctl"][0][:16], got["ctl"][1], CNMT_CONTROL)])
            body, fsh = _section_pfs0(_pfs0([(f"Application_{app_id:016x}.cnmt", cn)]))
            s = Src()
            s.add_bytes(body)
            mp = NcaPlan(NCA_META, app_id, [(s, fsh)], hk)
            at = out.tell()
            sha = _write_nca(mp, out, lambda n: None)
            return sha[:16].hex() + ".cnmt.nca", out.tell() - at

        files = [("0" * 32 + ".ncz", w_prog), ("0" * 32 + ".nca", w_ctl), ("0" * 32 + ".cnmt.nca", w_meta)]
        apart = []          # split: (file name, its entries) per DLC

        # ---- each DLC goes into the same file: one NSZ per game is what Eden (and frontends
        # that start Eden with one file) load most reliably, as with merged dumps
        for p, img in zip(dlcs, imgs_dlc):
            tid = p["title_id"]
            dg = {}

            def w_data(out, p=p, img=img, tid=tid, dg=dg):
                label[0] = f"Hashing DLC {tid:016X}"
                sec, fsh = _section_romfs(img, progress)
                data = NcaPlan(NCA_PUBLICDATA, tid, [(sec, fsh)], hk)
                label[0] = f"Writing DLC {tid:016X}"
                sha, n = _write_ncz(data, out, level, threads, progress)
                dg["data"] = (sha, data.size)
                return sha[:16].hex() + ".ncz", n

            def w_dmeta(out, tid=tid, ver=p["version"], dg=dg):
                ext = struct.pack("<QIB3x", app_id, 0, 0)
                cn = _cnmt(tid, ver, 0x82, ext, [(dg["data"][0], dg["data"][0][:16], dg["data"][1], CNMT_DATA)])
                body, mfsh = _section_pfs0(_pfs0([(f"AddOnContent_{tid:016x}.cnmt", cn)]))
                s = Src()
                s.add_bytes(body)
                mp = NcaPlan(NCA_META, tid, [(s, mfsh)], hk)
                at = out.tell()
                sha = _write_nca(mp, out, lambda n: None)
                return sha[:16].hex() + ".cnmt.nca", out.tell() - at

            entries = [("0" * 32 + ".ncz", w_data), ("0" * 32 + ".cnmt.nca", w_dmeta)]
            if split:
                apart.append((f"{title} DLC [{tid:016X}][v{p['version']}].nsz", entries))
            else:
                files += entries

        if not dlc_only:
            _write_container(dst, files)
            outputs.append(name)
        for dname, entries in apart:
            _write_container(os.path.join(out_dir, dname), entries)
            outputs.append(dname)
    except BaseException:
        for n in os.listdir(out_dir):
            if n.endswith(".nsz.part"):
                try:
                    os.remove(os.path.join(out_dir, n))
                except OSError:
                    pass
        raise
    finally:
        _close_fds()
    return {"outputs": outputs, "title": title, "update": disp if game["kind"] == F.KIND_UPDATE else "", "dlc": len(dlcs)}


# ----------------------------------------------------------------- the original base game, put back together

def _read_gaps(path):
    """A saved-base-bytes file (KGAP0001, cpp nx_basemap.c nximport_make_gaps) -> (title id, [(start, end, bytes | None for zeros)])."""
    with open(path, "rb") as f:
        h = f.read(24)
        if len(h) != 24 or h[:8] != b"KGAP0001":
            raise RuntimeError("the saved base bytes are damaged")
        tid, n = struct.unpack_from("<QQ", h, 8)
        out = []
        for _ in range(n):
            r = f.read(17)
            if len(r) != 17:
                raise RuntimeError("the saved base bytes are cut short")
            a, ln = struct.unpack_from("<QQ", r)
            d = None
            if r[16] == 1:
                d = f.read(ln)
                if len(d) != ln:
                    raise RuntimeError("the saved base bytes are cut short")
            elif r[16] != 0:
                raise RuntimeError("the saved base bytes are damaged")
            out.append((a, a + ln, d))
    out.sort(key=lambda g: g[0])
    return tid, out


def _gap_read(gaps, off, n):
    """n bytes from off, all of them inside saved gaps (else an error)."""
    out = bytearray()
    for a, b, d in gaps:
        if b <= off or a >= off + n:
            continue
        lo, hi = max(a, off), min(b, off + n)
        if lo != off + len(out):
            break
        out += d[lo - a:hi - a] if d is not None else bytes(hi - lo)
    if len(out) != n:
        raise RuntimeError("the saved base bytes don't cover the game's file tables")
    return bytes(out)


def _levels_size(img_size):
    """Where the data starts in a RomFS section of an image this size, as _section_romfs lays it out."""
    n = (img_size + IVFC_BLOCK - 1) // IVFC_BLOCK * 32          # level 5: a hash per data block
    off = 0
    for _ in range(5):
        off += (n + IVFC_BLOCK - 1) // IVFC_BLOCK * IVFC_BLOCK if n else 0
        n = (max(n, 1) + IVFC_BLOCK - 1) // IVFC_BLOCK * 32
    return off


def _romfs_end(gaps, data_off):
    """Where the RomFS image that starts at data_off ends (its tables and file data; not the section's padding)."""
    v = struct.unpack_from("<10Q", _gap_read(gaps, data_off, 0x50))
    if v[0] != 0x50:
        raise RuntimeError("no RomFS header where the game's data starts")
    files = _romfs_files(gaps, data_off)
    return max([data_off + max(v[1] + v[2], v[3] + v[4], v[5] + v[6], v[7] + v[8], 0x50)] + [o + n for _p, o, n in files])


def _romfs_files(gaps, data_off):
    """The RomFS's own tables, read from the saved bytes: [(path, absolute offset, size)]."""
    hdr = _gap_read(gaps, data_off, 0x50)
    v = struct.unpack_from("<10Q", hdr)
    if v[0] != 0x50:
        raise RuntimeError("no RomFS header where the game's data starts")
    _hs, _dho, _dhs, dmo, dms, _fho, _fhs, fmo, fms, fdo = v
    dmeta = _gap_read(gaps, data_off + dmo, dms)
    fmeta = _gap_read(gaps, data_off + fmo, fms)
    EMPTY = 0xFFFFFFFF
    out = []

    def walk_dir(off, path):
        _par, _sib, child, file, _hs2, nl = struct.unpack_from("<6I", dmeta, off)
        f = file
        while f != EMPTY:
            _fp, fsib, foff, fsize, _fh, fnl = struct.unpack_from("<IIQQII", fmeta, f)
            name = fmeta[f + 0x20:f + 0x20 + fnl]
            out.append((path + name, data_off + fdo + foff, fsize))
            f = fsib
        c = child
        while c != EMPTY:
            _p, csib, _c, _f, _h, cnl = struct.unpack_from("<6I", dmeta, c)
            walk_dir(c, path + dmeta[c + 0x18:c + 0x18 + cnl] + b"/")
            c = csib

    walk_dir(0, b"")
    return out


def _tree_files(d, path=b"", out=None):
    out = {} if out is None else out
    for k in d.kids:
        if isinstance(k, E.D):
            _tree_files(k, path + k.name + b"/", out)
        else:
            out[path + k.name] = k
    return out


def _rebuilt_romfs(base, gaps):
    """The base game's RomFS section rebuilt from its files in the .nup and the saved bytes:
    (image Src from the data start on, data start, section end). Refused unless every byte is accounted for."""
    if not gaps:
        raise RuntimeError("no saved base bytes")
    sec_end = max(b for _a, b, _d in gaps)
    first = gaps[0][0]
    if first > 0:
        data_off = first                                         # hash levels not saved (large): the data starts at the first saved byte
    else:
        # levels saved: where the data starts, as the layout puts it for the image's size (the section's end first,
        # then the image's own end once its header is found there)
        data_off, size, tried = None, sec_end, set()
        while True:
            at = 0
            for _ in range(8):
                nxt = _levels_size(size - at)
                if nxt == at:
                    break
                at = nxt
            if at in tried:
                raise RuntimeError("the game's data start couldn't be found: it can't be rebuilt exactly")
            tried.add(at)
            try:
                size = _romfs_end(gaps, at)
            except RuntimeError:
                raise RuntimeError("the game's data start couldn't be found: it can't be rebuilt exactly")
            if _levels_size(size - at) == at:
                data_off = at
                break
    files = _romfs_files(gaps, data_off)
    rom_end = _romfs_end(gaps, data_off)
    have = _tree_files(base["romfs"])
    if len(have) != len(files):
        raise RuntimeError(f"the base package holds {len(have)} files, the game's tables list {len(files)}")
    placed = []
    for path, off, size in files:
        fl = have.get(path)
        if fl is None:
            raise RuntimeError(f"{path.decode('utf-8', 'replace')} isn't in the base package")
        if fl.size != size:
            raise RuntimeError(f"{path.decode('utf-8', 'replace')}: {fl.size} bytes in the .nup, {size} in the game's tables")
        placed.append((off, size, fl))
    placed.sort(key=lambda t: t[0])
    end = max([rom_end] + [o + n for o, n, _f in placed])
    img = Src()
    pos = data_off
    gi = 0

    def fill(upto):
        nonlocal pos, gi
        while pos < upto:
            while gi < len(gaps) and gaps[gi][1] <= pos:
                gi += 1
            if gi >= len(gaps) or gaps[gi][0] > pos:
                raise RuntimeError(f"bytes at {pos:#x} of the base game are neither a file nor saved: it can't be rebuilt exactly")
            a, b, d = gaps[gi]
            hi = min(b, upto)
            if d is None:
                img.add_zero(hi - pos)
            else:
                img.add_bytes(d[pos - a:hi - a])
            pos = hi

    for off, size, fl in placed:
        if off < pos:
            raise RuntimeError("two files of the base game overlap")
        fill(off)
        img.add_file(fl)
        pos = off + size
    fill(end)
    return img, data_off, end


@T._result
def rebuild_base(path, out_dir, gaps_path, level=18, threads=4, keys_path=""):
    """The original base game of a .nup that kept its base package, put back together with the bytes saved when
    Kumquat had the base file (gaps_path): the same game data byte for byte, so an update file applies to it, in a
    new .nsz (Nintendo's signed headers and ticket aren't kept anywhere, so the wrapper is Kumquat's own)."""
    hk = _header_key(keys_path)
    _s, pkgs = E._load(path)
    bases = [p for p in pkgs if p["kind"] == F.KIND_BASE]
    if len(bases) != 1:
        raise RuntimeError("this .nup doesn't keep one base package (Keep the base package)")
    base = bases[0]
    if base["romfs"] is None:
        raise RuntimeError("the base package has no RomFS")
    tid, gaps = _read_gaps(gaps_path)
    if tid != base["title_id"]:
        raise RuntimeError("the saved base bytes are of another game")
    img, data_off, end = _rebuilt_romfs(base, gaps)
    app_id, nacp, s0, exe_fsh, ctl_root = _game_job(base, hk)
    title = _clean(_title(nacp, _meta(base)) or f"{app_id:016X}")
    name = f"{title} [{app_id:016X}][v0] (base game).nsz"
    os.makedirs(out_dir, exist_ok=True)
    total = 2 * img.size + s0.size
    done = [0]
    label = [""]

    def progress(n):
        done[0] += n
        T._set("convert", min(done[0], total), total, label[0])

    try:
        label[0] = "Hashing the base game"
        s1, rom_fsh = _section_romfs(img, progress)
        at = struct.unpack_from("<Q", rom_fsh, 0x8 + 0x10 + 5 * 0x18)[0]
        if at != data_off:
            raise RuntimeError("the hash layout came out different from the game's: it can't be rebuilt exactly")
        if gaps[0][0] == 0:                                      # the original hash levels were saved: they must come out the same
            want = _gap_read(gaps, 0, data_off)
            got = bytearray()
            for c in s1.chunks():
                got += c
                if len(got) >= data_off:
                    break
            if bytes(got[:data_off]) != want:
                raise RuntimeError("the rebuilt data's hashes differ from the game's own: it can't be rebuilt exactly")
        prog = NcaPlan(NCA_PROGRAM, app_id, [(s0, exe_fsh), (s1, rom_fsh)], hk)
        ctl = NcaPlan(NCA_CONTROL, app_id, [_section_romfs(_romfs(ctl_root), lambda n: None)], hk)
        got = {}

        def w_prog(out):
            label[0] = "Writing the base game"
            sha, n = _write_ncz(prog, out, level, threads, progress)
            got["prog"] = (sha, prog.size)
            return sha[:16].hex() + ".ncz", n

        def w_ctl(out):
            at2 = out.tell()
            sha = _write_nca(ctl, out, lambda n: None)
            got["ctl"] = (sha, ctl.size)
            return sha[:16].hex() + ".nca", out.tell() - at2

        def w_meta(out):
            ext = struct.pack("<QII", app_id | 0x800, 0, 0)
            cn = _cnmt(app_id, 0, 0x80, ext, [
                (got["prog"][0], got["prog"][0][:16], got["prog"][1], CNMT_PROGRAM),
                (got["ctl"][0], got["ctl"][0][:16], got["ctl"][1], CNMT_CONTROL)])
            body, fsh = _section_pfs0(_pfs0([(f"Application_{app_id:016x}.cnmt", cn)]))
            s = Src()
            s.add_bytes(body)
            mp = NcaPlan(NCA_META, app_id, [(s, fsh)], hk)
            at2 = out.tell()
            sha = _write_nca(mp, out, lambda n: None)
            return sha[:16].hex() + ".cnmt.nca", out.tell() - at2

        _write_container(os.path.join(out_dir, name), [("0" * 32 + ".ncz", w_prog), ("0" * 32 + ".nca", w_ctl), ("0" * 32 + ".cnmt.nca", w_meta)])
    except BaseException:
        try:
            os.remove(os.path.join(out_dir, name + ".part"))
        except OSError:
            pass
        raise
    finally:
        _close_fds()
    return {"outputs": [name], "title": title}


def describe(path):
    """What converting would make: {ok, title, update, dlc, has_game}."""
    try:
        _s, pkgs = E._load(path)
        games = [p for p in pkgs if p["kind"] in (F.KIND_BASE, F.KIND_UPDATE)]
        dl = {p["title_id"] for p in pkgs if p["kind"] in (F.KIND_ADDON, F.KIND_ADDON_UPDATE)}
        if not games:
            return json.dumps({"ok": True, "has_game": False, "dlc": len(dl)})
        g = max(games, key=lambda p: (p["kind"] == F.KIND_UPDATE, p["version"]))
        m = _meta(g)
        nacp = m.get(int(F.TLV_NACP)) or b""
        return json.dumps({"ok": True, "has_game": True, "title": _title(nacp, m), "update": _display(nacp) if g["kind"] == F.KIND_UPDATE else "",
                           "dlc": len(dl), "size": os.path.getsize(path)})
    except Exception as ex:  # noqa
        return json.dumps({"ok": False, "error": str(ex)})
