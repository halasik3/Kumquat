#!/usr/bin/env python3
"""Host test for nup_to_nsz.rebuild_base: a .nup that kept its base package, plus the base bytes saved from the
base file (KGAP), back to the original base game: the rebuilt RomFS section must equal the original byte for byte
(hash levels, tables, padding and files), with the hash levels saved and without them; the .nsz must read back
(test_nup_to_nsz.check_nsz); missing pieces must be refused, never guessed.

The "original" is a RomFS section laid out from the base package's own files. File positions are taken from how
that image was assembled, not from the rebuild's own table reader.

  python3 tools/test_rebuild_base.py
Needs: pip install zstandard pycryptodome nsz
"""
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
import nup_edit as E  # noqa
import nup_to_nsz as C  # noqa
import nup_tools as T  # noqa
from test_nup_tools import make_dump  # noqa
from test_nup_to_nsz import check_nsz, files_of  # noqa


def bytes_of(src):
    return b"".join(src.chunks())


def write_gaps(path, tid, gaps):
    with open(path, "wb") as f:
        f.write(b"KGAP0001" + struct.pack("<QQ", tid, len(gaps)))
        for a, d in gaps:
            zero = not any(d)
            f.write(struct.pack("<QQB", a, len(d), 0 if zero else 1))
            if not zero:
                f.write(d)


def main():
    tmp = Path(tempfile.mkdtemp())
    try:
        hk = os.urandom(32)
        keys_path = tmp / "prod.keys"
        keys_path.write_text(f"header_key = {hk.hex()}\n")
        keys = {"header_key": hk}
        d = tmp / "dump"
        make_dump(d)
        (d / "base" / "romfs" / "big").mkdir(parents=True, exist_ok=True)
        (d / "base" / "romfs" / "big" / "mixed.bin").write_bytes((os.urandom(300000) + b"\0" * 500000) * 3)
        nup = str(tmp / "game.nup")
        assert json.loads(T.pack_folder(str(d), nup, cap=100000))["ok"]
        _s, pkgs = E._load(nup)
        base = [p for p in pkgs if p["kind"] == 0][0]
        assert any(p["kind"] == 1 for p in pkgs), "the test .nup should keep base and update"

        # the original section, and where each file sits in it (from the image's own parts)
        img = C._romfs(base["romfs"])
        sec, fsh = C._section_romfs(img, lambda n: None)
        data_off = struct.unpack_from("<Q", fsh, 0x8 + 0x10 + 5 * 0x18)[0]
        orig = bytes_of(sec)
        spans, pos = [], 0
        for kind, v in img.parts:
            n = len(v) if kind == "b" else v if kind == "z" else v.size
            if kind == "f":
                spans.append((data_off + pos, data_off + pos + n))
            pos += n
        gaps, at = [], 0
        for a, b in sorted(spans) + [(len(orig), len(orig))]:
            if a > at:
                gaps.append((at, orig[at:a]))
            at = max(at, b)
        print(f"original section: {len(orig)} bytes, data at {data_off:#x}, {len(spans)} files, {len(gaps)} saved spans")

        # 1. hash levels saved (most games): byte for byte
        g1 = tmp / "full.kgap"
        write_gaps(g1, base["title_id"], gaps)
        _tid, gl = C._read_gaps(str(g1))
        rimg, roff, _end = C._rebuilt_romfs(base, gl)
        rsec, rfsh = C._section_romfs(rimg, lambda n: None)
        assert roff == data_off and rfsh == fsh and bytes_of(rsec) == orig
        print("levels saved: section rebuilt byte for byte, same fs header")

        # 2. hash levels not saved (a very large game): the data from its first byte on, levels recomputed
        g2 = tmp / "nolevels.kgap"
        # (as the app saves them then: from the data's start on, the first span cut there)
        write_gaps(g2, base["title_id"], [(max(a, data_off), x[max(0, data_off - a):]) for a, x in gaps if a + len(x) > data_off])
        _tid, gl2 = C._read_gaps(str(g2))
        rimg2, roff2, _e2 = C._rebuilt_romfs(base, gl2)
        rsec2, rfsh2 = C._section_romfs(rimg2, lambda n: None)
        assert roff2 == data_off and rfsh2 == fsh and bytes_of(rsec2) == orig
        print("levels not saved: recomputed, section byte for byte")

        # 3. the .nsz: reads back, the base's files come out
        out = tmp / "out"
        r = json.loads(C.rebuild_base(nup, str(out), str(g1), 1, 3, str(keys_path)))
        assert r["ok"] and r["outputs"] == [r["outputs"][0]] and "[v0] (base game).nsz" in r["outputs"][0], r
        check_nsz(out / r["outputs"][0], keys, files_of(base["exefs"]), files_of(base["romfs"]), {})
        print(f"{r['outputs'][0]}: reads back, every base file matches")

        # 4. refused, never guessed: a missing span, another game's bytes, a .nup without its base
        holed = [x for i, x in enumerate(gaps) if i != len(gaps) // 2]
        g3 = tmp / "holed.kgap"
        write_gaps(g3, base["title_id"], holed)
        r = json.loads(C.rebuild_base(nup, str(tmp / "o3"), str(g3), 1, 3, str(keys_path)))
        assert not r["ok"] and "rebuilt exactly" in r["error"], r
        g4 = tmp / "other.kgap"
        write_gaps(g4, base["title_id"] ^ 0x1000, gaps)
        r = json.loads(C.rebuild_base(nup, str(tmp / "o4"), str(g4), 1, 3, str(keys_path)))
        assert not r["ok"] and "another game" in r["error"], r
        assert json.loads(E.edit(nup, "", [pkgs.index(base)]))["ok"]
        r = json.loads(C.rebuild_base(nup, str(tmp / "o5"), str(g1), 1, 3, str(keys_path)))
        assert not r["ok"] and "base package" in r["error"], r
        assert not list((tmp / "o3").glob("*.part")) if (tmp / "o3").exists() else True
        print("refused: a missing span, another game's bytes, no base package")
    finally:
        shutil.rmtree(tmp, ignore_errors=True)
    print("all ok")


if __name__ == "__main__":
    main()
