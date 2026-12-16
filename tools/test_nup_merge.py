#!/usr/bin/env python3
"""Host test for folding a Switch 2 Edition's two programs into one (nup_edit.edit(merge=True)), and for
extracting a .nup that holds two programs (nup_tools.extract_nup keeps them apart).

  python3 tools/test_nup_merge.py

A synthetic Switch 2 Edition: program 0 (the Switch 1 game, with the game data and an update), program 1 (the
Switch 2 code, a one-file RomFS of its own) and a DLC standing in for the upgrade add-on. Merged: one base package
with program 1's ID and code, program 0's updated files plus program 1's file, the DLC untouched; the file
verifies, every byte is read back, and it is no bigger than before.
Needs: pip install zstandard pycryptodome
"""
import hashlib
import json
import os
import random
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "app" / "src" / "main" / "python"))
import nup_tools as T  # noqa
import nup_edit as E  # noqa
from nup.read import NupReader  # noqa
from nup.access import iter_children  # noqa
from nup.verify import verify  # noqa

P0, P1, DLC = 0x0100A12011CC8000, 0x0400A12011CC8001, 0x0100A12011CC9001


def npdm(pid):
    return b"META" + b"\0" * 0x6C + b"ACI0" + b"\0" * 12 + pid.to_bytes(8, "little") + b"\0" * 64


def put(d, rel, data):
    p = d / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_bytes(data)


def tree(path):
    """{(kind, title id, version): {path: sha}} of a .nup."""
    r = NupReader(path)
    out = {}
    for p in r.packages:
        files = {}
        def walk(d, rel):
            for c in iter_children(r, d):
                nm = c.name.decode()
                if c.is_dir:
                    walk(c.index, rel + nm + "/")
                else:
                    files[rel + nm] = hashlib.sha256(r.read_file(c.index)).hexdigest()
        walk(p.root_dir, "")
        out[(int(p.kind), p.title_id, p.version)] = files
    return out


def main():
    rnd = random.Random(3)
    with tempfile.TemporaryDirectory() as tmp:
        tmp = Path(tmp)
        # program 0: base + update 65536 (the update changes one file and adds one), DLC beside it
        a = tmp / "p0"
        for pkg in ("base", "updates/65536"):
            put(a, f"{pkg}/exefs/main", b"NSO0" + bytes(rnd.getrandbits(8) for _ in range(4000)))
            put(a, f"{pkg}/exefs/main.npdm", npdm(P0))
            put(a, f"{pkg}/romfs/data/big.bin", bytes(rnd.getrandbits(2) for _ in range(200000)))
            put(a, f"{pkg}/romfs/data/same.bin", b"identical" * 2000)
            put(a, f"{pkg}/romfs/text/version.txt", pkg.encode())
        put(a, "updates/65536/romfs/text/new.txt", b"only in the update")
        put(a, f"dlc/{DLC:016X}/0/romfs/aoc/up.bin", b"upgrade data" * 5000)
        # program 1: its code and one small file, also named as one in program 0 (it must win)
        b = tmp / "p1"
        put(b, "base/exefs/main", b"NSO0" + bytes(rnd.getrandbits(8) for _ in range(3000)))
        put(b, "base/exefs/main.npdm", npdm(P1))
        put(b, "base/romfs/dummy.bin", b"dummy")
        put(b, "base/romfs/text/version.txt", b"program 1")

        n0, n1 = str(tmp / "p0.nup"), str(tmp / "game.nup")
        assert json.loads(T.pack_folder(str(a), n0, cap=100000))["ok"]
        assert json.loads(T.pack_folder(str(b), n1, cap=100000))["ok"]
        r = json.loads(E.edit(n1, n0))                 # the two programs and the DLC in one .nup, as a Switch 2 Edition's
        assert r.get("ok"), r
        before = tree(n1)
        progs = json.loads(E.programs(n1))["programs"]
        assert [p["index"] for p in progs] == [0, 1], progs
        print(f"two programs: {len(before)} packages, programs {[p['program_id'] for p in progs]}")

        # extract keeps the two programs apart
        out = tmp / "out"
        assert json.loads(T.extract_nup(n1, str(out)))["ok"]
        assert (out / "base/exefs/main.npdm").read_bytes() == npdm(P0)
        assert (out / "program1/base/exefs/main.npdm").read_bytes() == npdm(P1)
        assert (out / "updates/65536/romfs/text/new.txt").is_file() and (out / "program1/base/romfs/dummy.bin").is_file()
        print("extract: program 0 in base/ and updates/, program 1 in program1/")

        size0 = os.path.getsize(n1)
        r = json.loads(E.edit(n1, "", [], merge=True))
        assert r.get("ok"), r
        after = tree(n1)
        bases = [k for k in after if k[0] == 0]
        assert bases == [(0, P1, 0)] and not [k for k in after if k[0] == 1], list(after)
        got = after[(0, P1, 0)]
        upd = next(v for k, v in before.items() if k[0] == 1 and k[2] == 65536)
        p1 = before[(0, P1, 0)]
        want = {k: v for k, v in upd.items() if k.startswith("romfs/")}
        want.update({k: v for k, v in p1.items() if k.startswith("romfs/")})
        want.update({k: v for k, v in p1.items() if k.startswith("exefs/")})
        assert got == want, (sorted(set(got) ^ set(want)), [k for k in want if got.get(k) != want[k]])
        assert after[(2, DLC, 0)] == before[(2, DLC, 0)]
        assert json.loads(E.programs(n1))["programs"][0]["index"] == 1
        verify(n1)
        assert os.path.getsize(n1) <= size0, (os.path.getsize(n1), size0)
        print(f"merge: one base ({P1:016x}): program 1's code, program 0's updated files + program 1's own; "
              f"DLC kept; {size0} → {os.path.getsize(n1)} bytes; verifies")

        r = json.loads(E.edit(n1, "", [], merge=True))
        assert not r.get("ok") and "one program" in r.get("error", ""), r
        print("merge again: refused (one program)")
    print("all ok")


if __name__ == "__main__":
    main()
