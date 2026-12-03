#!/usr/bin/env python3
"""Host test for app/src/main/python/nup_edit.py: add packages to a .nup and remove them, in place,
killed and resumed at many points; results compared package by package with a .nup packed
directly with the same contents.   python3 tools/test_nup_edit.py   (needs zstandard)"""
import json, os, shutil, sys, tempfile
from pathlib import Path
ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "app" / "src" / "main" / "python"))
sys.path.insert(0, str(ROOT / "tools"))
import nup_tools as T  # noqa
import nup_edit as E  # noqa
from nup.verify import verify  # noqa
from test_nup_tools import make_dump, contents, ok, run_killed  # noqa


def pkgs_of(path):
    """{(kind, title_id, version): {file path: sha}} — content per package, independent of order"""
    from nup.read import NupReader
    from nup.access import iter_children
    import hashlib
    r = NupReader(path); out = {}
    for p in r.packages:
        files = {}
        def walk(d, rel):
            for c in iter_children(r, d):
                if c.is_dir: walk(c.index, rel + c.name.decode() + "/")
                else: files[rel + c.name.decode()] = hashlib.sha256(r.read_file(c.index)).hexdigest()
        walk(p.root_dir, "")
        out[(int(p.kind), p.title_id, p.version)] = files
    r.close()
    return out


def sub(src, dst, keep):
    for k in keep:
        shutil.copytree(src / k, dst / k)


def main():
    tmp = Path(tempfile.mkdtemp())
    try:
        full = tmp / "full"; make_dump(full)
        parts = {"base": ["base", "updates/65536"], "add": ["updates/131072", "dlc"],
                 "all": ["base", "updates/65536", "updates/131072", "dlc"], "after_rm": ["base", "updates/131072", "dlc"]}
        nups = {}
        for name, keep in parts.items():
            d = tmp / name; sub(full, d, keep)
            out = str(tmp / f"{name}.nup")
            r = json.loads(T.pack_folder(str(d), out, cap=100000)); assert r["ok"], r
            nups[name] = out
        want_all, want_rm = pkgs_of(nups["all"]), pkgs_of(nups["after_rm"])

        print("1 add update + DLC")
        t = str(tmp / "t.nup"); shutil.copy(nups["base"], t)
        d = json.loads(E.describe(t)); ok(d["ok"] and len(d["packages"]) == 2, f"describe: {[(p['kind'], p['version']) for p in d['packages']]}")
        r = json.loads(E.edit(t, nups["add"], [], cap=100000))
        ok(r["ok"] and verify(t, deep=True)[0] and pkgs_of(t) == want_all, f"added {r.get('added')}: {r.get('before')} -> {r.get('after')} bytes")
        ok(not os.path.exists(t + ".edit") and not os.path.exists(t + ".editlog"), "no state files left")

        print("2 remove the older update (compacts)")
        idx = [p["index"] for p in json.loads(E.describe(t))["packages"] if p["kind"] == 1 and p["version"] == 65536]
        before = os.path.getsize(t)
        r = json.loads(E.edit(t, "", idx, cap=100000))
        ok(r["ok"] and verify(t, deep=True)[0] and pkgs_of(t) == want_rm, f"removed {r.get('removed')}: {before} -> {os.path.getsize(t)} bytes")

        print("3 add and remove at once, from a raw .nup, small chunks")
        T.CHUNK = 4096; E.SHIFT_MIN = 8192
        raw = str(tmp / "raw.nup"); json.loads(T.pack_folder(str(tmp / "base"), raw, cap=0))
        t2 = str(tmp / "t2.nup"); shutil.copy(raw, t2)
        idx = [p["index"] for p in json.loads(E.describe(t2))["packages"] if p["kind"] == 1]
        r = json.loads(E.edit(t2, nups["add"], idx, cap=100000))
        ok(r["ok"] and verify(t2, deep=True)[0] and pkgs_of(t2) == want_rm, f"both at once: {r.get('before')} -> {r.get('after')}")
        ref3 = pkgs_of(t2)

        print("4 killed and resumed")
        deaths = 0
        for n in list(range(1, 30)) + [45, 70, 110, 170, 260, 400]:
            f = str(tmp / "k.nup"); shutil.copy(raw, f)
            died = run_killed(E.edit, n, f, nups["add"], idx, cap=100000)
            deaths += died
            if died and n % 4 == 0:
                run_killed(E.edit, 3, f, nups["add"], idx, cap=100000)
            r = json.loads(E.edit(f, nups["add"], idx, cap=100000))
            good = r["ok"] and verify(f, deep=True)[0] and pkgs_of(f) == ref3
            ok(good, f"killed at write {n} ({'died' if died else 'finished'}), resumed: intact")
            for e in (".edit", ".editlog", ".plan", ".log", ".wal"):
                assert not os.path.exists(f + e), e
        ok(deaths >= 15, f"{deaths} runs really died part way")
        print("ALL OK")
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


if __name__ == "__main__":
    main()
