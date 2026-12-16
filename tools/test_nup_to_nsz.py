#!/usr/bin/env python3
"""Host test for app/src/main/python/nup_to_nsz.py: .nup -> NSZ for Eden.

Packs a synthetic dump (base + update + DLC, and an update-only .nup like Peanuts makes) into .nups,
converts them, then checks each output independently of the writer:
  * the NSZ is a PFS0 whose .ncz decompresses with nsz's own block reader (BlockDecompressorReader
    loaded from the installed nsz package) to an NCA whose SHA-256 matches its name and the CNMT;
  * eden_export's NCA reader (the one From Eden uses) decrypts the header, lists the ExeFS and
    reads RomFS files; every file of the .nup's package comes back byte for byte;
  * the IVFC levels and the ExeFS hash table verify (LibHac's rules: zero-padded last IVFC block);
  * the CNMTs parse with eden_export's parser (type, title ids, content records).
Needs: pip install zstandard pycryptodome nsz
"""
import hashlib
import importlib.util
import io
import json
import os
import shutil
import struct
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "app" / "src" / "main" / "python"))
sys.path.insert(0, str(ROOT / "tools"))
import eden_export as ee  # noqa
import nup_edit as E  # noqa
import nup_to_nsz as C  # noqa
import nup_tools as T  # noqa
from nup import format as F  # noqa
from nup import meta as M  # noqa
from test_nup_edit import sub  # noqa
from test_nup_tools import make_dump  # noqa


def nsz_block_reader():
    import site
    for d in site.getsitepackages():
        p = os.path.join(d, "nsz", "BlockDecompressorReader.py")
        if os.path.exists(p):
            spec = importlib.util.spec_from_file_location("bdr", p)
            m = importlib.util.module_from_spec(spec)
            spec.loader.exec_module(m)
            return m.BlockDecompressorReader
    raise SystemExit("nsz is not installed (pip install nsz)")


BDR = nsz_block_reader()


class _F(io.BytesIO):
    def readInt64(self):
        return struct.unpack("<Q", self.read(8))[0]


class _BlockHeader:
    def __init__(self, f):
        magic = f.read(8)
        assert magic == b"NCZBLOCK", magic
        self.version, self.type, self.unused, self.blockSizeExponent = f.read(4)
        self.numberOfBlocks, self.decompressedSize = struct.unpack("<IQ", f.read(12))
        self.compressedBlockSizeList = list(struct.unpack(f"<{self.numberOfBlocks}I", f.read(4 * self.numberOfBlocks)))


def ncz_to_nca(ncz):
    """The same steps as nsz's __decompressNcz, with nsz's BlockDecompressorReader."""
    f = _F(ncz)
    head = f.read(0x4000)
    assert f.read(8) == b"NCZSECTN"
    n = f.readInt64()
    secs = [struct.unpack("<QQQQ", f.read(32)) + (f.read(32),) for _ in range(n)]
    hb = _BlockHeader(f)
    r = BDR(f, hb)
    out = bytearray(head)
    for off, size, crypto, _pad, _kc in secs:
        assert crypto == 1, "sections are meant to be unencrypted"
        i = off
        if off < 0x4000:
            i = 0x4000
        while i < off + size:
            k = min(0x10000, off + size - i)
            b = r.read(k)
            assert b, "NCZ ended early"
            out += b
            i += len(b)
    return bytes(out)


def pfs0(blob):
    n, st = struct.unpack_from("<II", blob, 4)
    ents = [struct.unpack_from("<QQII", blob, 0x10 + 0x18 * i) for i in range(n)]
    strt = 0x10 + 0x18 * n
    data = strt + st
    out = {}
    for o, s, no, _ in ents:
        name = blob[strt + no:blob.index(b"\0", strt + no)].decode()
        out[name] = blob[data + o:data + o + s]
    return out


class Mem:
    def __init__(self, b):
        self.b, self.size = b, len(b)

    def read(self, o, n):
        return self.b[o:o + n]


def romfs_tree(nca, i):
    """{path: bytes} of RomFS section i, walking the directory entries like yuzu."""
    _s, _e, fsh = nca.section(i)
    l6 = struct.unpack_from("<QQ", fsh, 0x8 + 0x10 + 5 * 0x18)
    img = nca.read_section(i, l6[0], l6[1], {})
    h = struct.unpack_from("<10Q", img, 0)
    dm = img[h[3]:h[3] + h[4]]
    fm = img[h[7]:h[7] + h[8]]
    data = h[9]
    out = {}

    def walk(doff, prefix):
        _p, _sib, child, ffile, _hn, nl = struct.unpack_from("<IIIIII", dm, doff)
        f = ffile
        while f != 0xFFFFFFFF:
            _pp, fsib, o, s, _h, fnl = struct.unpack_from("<IIQQII", fm, f)
            name = fm[f + 0x20:f + 0x20 + fnl].decode()
            out[prefix + name] = img[data + o:data + o + s]
            f = fsib
        c = child
        while c != 0xFFFFFFFF:
            _p2, csib, _c, _f, _h2, cnl = struct.unpack_from("<IIIIII", dm, c)
            walk(c, prefix + dm[c + 0x18:c + 0x18 + cnl].decode() + "/")
            c = csib
    walk(0, "")
    return out


def check_ivfc(nca, i):
    _s, _e, fsh = nca.section(i)
    hd = 0x8
    assert fsh[hd:hd + 4] == b"IVFC"
    levels = [struct.unpack_from("<QQI", fsh, hd + 0x10 + k * 0x18) for k in range(6)]
    master = fsh[hd + 0xC0:hd + 0xE0]
    blobs = [nca.read_section(i, o, n, {}) for o, n, _b in levels]
    top = blobs[0] + bytes(0x4000 - len(blobs[0]))
    assert hashlib.sha256(top[:0x4000]).digest() == master, "IVFC master hash"
    for k in range(5):
        want, data = blobs[k], blobs[k + 1]
        for j in range(0, max(len(data), 1), 0x4000):
            b = data[j:j + 0x4000]
            b += bytes(0x4000 - len(b))
            assert hashlib.sha256(b).digest() == want[(j // 0x4000) * 32:(j // 0x4000) * 32 + 32], f"IVFC level {k + 2} block {j // 0x4000}"


def check_pfs_hash(nca, i):
    _s, _e, fsh = nca.section(i)
    hd = 0x8
    master = fsh[hd:hd + 0x20]
    bs, layers = struct.unpack_from("<II", fsh, hd + 0x20)
    to, ts, po, ps = struct.unpack_from("<QQQQ", fsh, hd + 0x28)
    table = nca.read_section(i, to, ts, {})
    assert hashlib.sha256(table).digest() == master and layers == 2
    data = nca.read_section(i, po, ps, {})
    for j in range(0, len(data), bs):
        assert hashlib.sha256(data[j:j + bs]).digest() == table[(j // bs) * 32:(j // bs) * 32 + 32], "PFS0 hash table"


def files_of(d, prefix=""):
    out = {}
    for k in d.kids:
        if isinstance(k, E.D):
            out.update(files_of(k, prefix + k.name.decode() + "/"))
        else:
            out[prefix + k.name.decode()] = b"".join(C._file_chunks(k)) if k.size else b""
    return out


def open_nca(b, keys):
    return ee.Nca(Mem(b), keys)


def check_nsz(path, keys, want_exefs, want_romfs, want_dlc):
    """want_dlc: {title id: {path: bytes}}"""
    blob = Path(path).read_bytes()
    files = pfs0(blob)
    ncas, metas = {}, []
    for n, b in files.items():
        if n.endswith(".ncz"):
            b = ncz_to_nca(b)
        nid = n.split(".")[0]
        assert hashlib.sha256(b).hexdigest()[:32] == nid, f"{n}: name isn't the NCA's hash"
        (metas if n.endswith(".cnmt.nca") else []).append(b)
        if not n.endswith(".cnmt.nca"):
            ncas[nid] = b
    assert len(metas) == (1 if want_exefs is not None else 0) + len(want_dlc), (len(metas), len(want_dlc))
    seen_dlc = set()
    used = set()
    for mb in metas:
        meta = open_nca(mb, keys)
        assert meta.content_type == 1
        check_pfs_hash(meta, 0)
        (cname, cnmt), = meta.pfs0_files(0, {}).items()
        info = ee._parse_cnmt(cnmt)
        base = 0x20 + struct.unpack_from("<H", cnmt, 0xE)[0]
        mine = {}
        for k in range(len(info["contents"])):
            r = cnmt[base + k * 0x38: base + (k + 1) * 0x38]
            nid = r[0x20:0x30].hex()
            assert hashlib.sha256(ncas[nid]).digest() == r[:0x20], "CNMT hash"
            assert int.from_bytes(r[0x30:0x36], "little") == len(ncas[nid]), "CNMT size"
            mine[nid] = open_nca(ncas[nid], keys)
            used.add(nid)
        if info["type"] == 0x80:
            assert cname.startswith("Application_") and info["title_id"] == 0x0100A12011CC8000
            prog = [n for n in mine.values() if n.content_type == 0][0]
            ctl = [n for n in mine.values() if n.content_type == 2][0]
            check_pfs_hash(prog, 0)
            assert prog.pfs0_files(0, {}) == want_exefs, "ExeFS differs"
            check_ivfc(prog, 1)
            assert romfs_tree(prog, 1) == want_romfs, "RomFS differs"
            check_ivfc(ctl, 0)
            assert "control.nacp" in romfs_tree(ctl, 0)
            assert prog.program_id == info["title_id"]
        else:
            assert info["type"] == 0x82 and cname.startswith("AddOnContent_") and info["app_id"] == 0x0100A12011CC8000
            (data,) = mine.values()
            assert data.content_type == 5
            check_ivfc(data, 0)
            assert romfs_tree(data, 0) == want_dlc[info["title_id"]], "DLC RomFS differs"
            seen_dlc.add(info["title_id"])
    assert seen_dlc == set(want_dlc) and used == set(ncas)


def main():
    tmp = Path(tempfile.mkdtemp())
    try:
        hk = os.urandom(32)
        keys_path = tmp / "prod.keys"
        keys_path.write_text(f"header_key = {hk.hex()}\n")
        keys = {"header_key": hk}
        full = tmp / "full"
        make_dump(full)
        rnd = os.urandom
        for pkg in ("base", "updates/131072", "dlc/0100A12011CC9001/0"):
            (full / pkg / "romfs" / "big").mkdir(parents=True, exist_ok=True)
            (full / pkg / "romfs" / "big" / "mixed.bin").write_bytes((rnd(700000) + b"\0" * 900000) * 3)   # several NCZ blocks, raw and compressed
        nacp = bytearray(0x4000)
        nacp[0:9] = b"Test Game"
        nacp[0x3060:0x3065] = b"2.0.0"
        for label, keep in (("with base", ["base", "updates/131072", "dlc"]), ("update only", ["updates/131072", "dlc"])):
            print(label)
            d = tmp / label.replace(" ", "_")
            sub(full, d, keep)
            nup = str(tmp / f"{label}.nup")
            r = json.loads(T.pack_folder(str(d), nup, cap=100000))
            assert r["ok"], r
            # control data in the update's meta block (Peanuts' importer writes it; the folder packer doesn't)
            _s, pkgs = E._load(nup)
            real_load = E._load

            def patched(path, real_load=real_load):
                s, pk = real_load(path)
                for p in pk:
                    if p["kind"] in (F.KIND_BASE, F.KIND_UPDATE):
                        p["meta"] = M.serialize_block({int(F.TLV_NACP): bytes(nacp), int(F.TLV_ICON): b"\xff\xd8JPEGDATA"})
                return s, pk
            E._load = patched
            try:
                out = tmp / f"out_{label.replace(' ', '_')}"
                for lv in (1,):
                    res = json.loads(C.convert(nup, str(out), lv, 3, str(keys_path)))
                    assert res["ok"], res
            finally:
                E._load = real_load
            print("  outputs:", res["outputs"])
            game = max((p for p in pkgs if p["kind"] in (F.KIND_BASE, F.KIND_UPDATE)), key=lambda p: (p["kind"] == F.KIND_UPDATE, p["version"]))
            want_ex = files_of(game["exefs"])
            want_rom = files_of(game["romfs"])
            dl = [p for p in pkgs if p["kind"] == F.KIND_ADDON]
            assert len(res["outputs"]) == 1
            check_nsz(out / res["outputs"][0], keys, want_ex, want_rom, {p["title_id"]: files_of(p["romfs"]) for p in dl})
            assert "Test Game" in res["outputs"][0] and "[v131072] (game + update 2.0.0) + 1 DLC.nsz" in res["outputs"][0], res["outputs"][0]
            print(f"  one NSZ (game + {len(dl)} DLC): NCZ decompresses with nsz's reader; hashes, ExeFS, RomFS, IVFC, CNMTs ok")
            # split: the game alone, then each DLC in a file of its own
            E._load = patched
            try:
                out2 = tmp / f"split_{label.replace(' ', '_')}"
                res2 = json.loads(C.convert(nup, str(out2), 1, 3, str(keys_path), True))
                assert res2["ok"], res2
            finally:
                E._load = real_load
            assert len(res2["outputs"]) == 1 + len(dl), res2["outputs"]
            assert "+ 1 DLC" not in res2["outputs"][0] and "[v131072] (game + update 2.0.0).nsz" in res2["outputs"][0], res2["outputs"][0]
            check_nsz(out2 / res2["outputs"][0], keys, want_ex, want_rom, {})
            for p, n in zip(sorted(dl, key=lambda p: p["title_id"]), res2["outputs"][1:]):
                assert f"[{p['title_id']:016X}]" in n, n
                check_nsz(out2 / n, keys, None, None, {p["title_id"]: files_of(p["romfs"])})
            print(f"  split: {res2['outputs']}: each checked")
            E._load = patched
            try:
                out3 = tmp / f"dlconly_{label.replace(' ', '_')}"
                res3 = json.loads(C.convert(nup, str(out3), 1, 3, str(keys_path), True, True))
                assert res3["ok"], res3
            finally:
                E._load = real_load
            assert res3["outputs"] == res2["outputs"][1:], res3["outputs"]
            assert sorted(os.listdir(out3)) == sorted(res3["outputs"])
            print(f"  DLC only: {res3['outputs']}")
            assert not [n for n in os.listdir(out) if n.endswith(".part")]
        # an NCA whose body is a whole number of NCZ blocks
        print("ALL OK")
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


if __name__ == "__main__":
    main()
