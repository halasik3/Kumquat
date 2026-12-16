#!/usr/bin/env python3
"""Host test for extracting a .nup to a folder (nup_tools.extract_nup).

  python3 tools/test_nup_extract.py

A synthetic dump (base, two updates, a DLC) is packed with pack_folder (some files compressed, some over the cap), extracted,
and compared file by file with the dump; then packed again from the extracted folder (the layout Dump folder reads) and
extracted again: the same files. A partial run (a file missing, one cut short, a leftover .part) continues to the same result.
Needs: pip install zstandard pycryptodome
"""
import json
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "app" / "src" / "main" / "python"))
sys.path.insert(0, str(ROOT / "tools"))
import nup_tools as T  # noqa
from test_nup_tools import make_dump, tree_of_dump  # noqa


def norm(t):
    return {k.lower(): v for k, v in t.items()}


def main():
    with tempfile.TemporaryDirectory() as tmp:
        tmp = Path(tmp)
        dump = tmp / "dump"; make_dump(dump)
        want = norm(tree_of_dump(dump))
        nup = tmp / "game.nup"
        r = json.loads(T.pack_folder(str(dump), str(nup), cap=100000))
        assert r.get("ok"), r
        out = tmp / "out"
        r = json.loads(T.extract_nup(str(nup), str(out)))
        assert r.get("ok"), r
        got = norm(tree_of_dump(out))
        assert got == want, (sorted(set(want) ^ set(got))[:10], [k for k in want if want.get(k) != got.get(k)][:10])
        print(f"extract: {r['files']} files, identical to the dump")

        # a stopped run: one file gone, one cut short, a leftover .part
        files = sorted(p for p in out.rglob("*") if p.is_file() and p.stat().st_size > 1000)
        files[0].unlink()
        files[1].write_bytes(files[1].read_bytes()[:500])
        (files[2].parent / (files[2].name + ".part")).write_bytes(b"junk")
        r = json.loads(T.extract_nup(str(nup), str(out)))
        assert r.get("ok"), r
        assert not list(out.rglob("*.part")), "leftover .part files"
        assert norm(tree_of_dump(out)) == want
        print(f"continue: {r['files']} written again, {r['skipped']} kept")

        # round trip: the extracted folder packs again (Dump folder) to the same files
        nup2 = tmp / "again.nup"
        r = json.loads(T.pack_folder(str(out), str(nup2), cap=100000))
        assert r.get("ok"), r
        out2 = tmp / "out2"
        assert json.loads(T.extract_nup(str(nup2), str(out2)))["ok"]
        assert norm(tree_of_dump(out2)) == want
        print("round trip: extracted folder → .nup → folder, identical")

        # only some parts: updates + DLC, without the base
        out3 = tmp / "out3"
        r = json.loads(T.extract_nup(str(nup), str(out3), "updates,dlc"))
        assert r.get("ok"), r
        got3 = norm(tree_of_dump(out3))
        want3 = {k: v for k, v in want.items() if not k.startswith("base/")}
        assert got3 == want3 and not (out3 / "base").exists(), sorted(set(want3) ^ set(got3))[:10]
        r = json.loads(T.extract_nup(str(nup), str(tmp / "out4"), "base"))
        assert r.get("ok") and set(norm(tree_of_dump(tmp / "out4"))) == {k for k in want if k.startswith("base/")}
        assert not json.loads(T.extract_nup(str(nup), str(tmp / "out5"), ""))["ok"]
        print("parts: updates + DLC alone, base alone, nothing picked refused")
    print("all ok")


if __name__ == "__main__":
    main()
