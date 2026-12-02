#!/usr/bin/env python3
"""Host test for app/src/main/python/nup_tools.py.

  python3 tools/test_nup_tools.py [raw.nup ...]

1. folder -> .nup: a synthetic dump (base, two updates, a DLC; small, big, empty, duplicate,
   compressible and random files), with and without deleting the sources; the result checked
   with the reference reader (deep verify) and compared file by file with the dump.
2. the same killed at every Nth write (a child process that _exits), then resumed: the
   result is identical, and with delete_sources no file is lost.
3. in-place compression of a raw .nup (ours with cap=0, and any given on the command line,
   e.g. one written by Peanuts Native's importer), killed and resumed at many points, small
   CHUNK/cap to exercise the chunked moves through the WAL; compared with compress_nup's copy.
Needs: pip install zstandard
"""
import hashlib
import json
import os
import random
import shutil
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "app" / "src" / "main" / "python"))
import nup_tools as T  # noqa
from nup.read import NupReader  # noqa
from nup.access import iter_children  # noqa
from nup.verify import verify  # noqa


def make_dump(d: Path):
    rnd = random.Random(7)
    def put(rel, data):
        p = d / rel
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_bytes(data)
    npdm = b"META" + b"\0" * 0x6C + b"ACI0" + b"\0" * 12 + (0x0100A12011CC8000).to_bytes(8, "little") + b"\0" * 64
    for pkg in ("base", "updates/65536", "updates/131072", "dlc/0100A12011CC9001/0"):
        if not pkg.startswith("dlc"):
            put(f"{pkg}/exefs/main", b"NSO0" + bytes(rnd.getrandbits(8) for _ in range(5000)))
            put(f"{pkg}/exefs/main.npdm", npdm)
        put(f"{pkg}/romfs/text/a.txt", (b"hello world " * 3000) + pkg.encode())
        put(f"{pkg}/romfs/empty.bin", b"")
        put(f"{pkg}/romfs/same.bin", b"identical content" * 999)              # dedup across packages
        put(f"{pkg}/romfs/rand.bin", bytes(rnd.getrandbits(8) for _ in range(70000)))
        put(f"{pkg}/romfs/big/arch.pak", bytes(rnd.getrandbits(2) for _ in range(300000)))  # > cap in the tests
        put(f"{pkg}/romfs/.listing", b"artifact")
        for i in range(30):
            put(f"{pkg}/romfs/many/f{i:02}.dat", bytes([i]) * (i * 37))


def tree_of_dump(d: Path):
    out = {}
    for p in sorted(d.rglob("*")):
        if p.is_file() and p.name != ".listing":
            out[str(p.relative_to(d))] = hashlib.sha256(p.read_bytes()).hexdigest()
    return out


def tree_of_nup(path):
    r = NupReader(path)
    out = {}
    names = {0: "base", 1: "updates", 2: "dlc"}
    for p in r.packages:
        if p.kind == 0:
            pre = "base/"
        elif p.kind == 1:
            pre = f"updates/{p.version}/"
        else:
            pre = f"dlc/{p.title_id:016X}/0/"
        def walk(d, rel):
            for c in iter_children(r, d):
                nm = c.name.decode()
                if c.is_dir:
                    walk(c.index, rel + nm + "/")
                else:
                    out[pre + rel + nm] = hashlib.sha256(r.read_file(c.index)).hexdigest()
        walk(p.root_dir, "")
    r.close()
    return out


def contents(path):
    r = NupReader(path)
    out = {}
    def walk(d, rel):
        for c in iter_children(r, d):
            if c.is_dir:
                walk(c.index, rel + c.name.decode() + "/")
            else:
                out[rel + c.name.decode()] = hashlib.sha256(r.read_file(c.index)).hexdigest()
    for i, p in enumerate(r.packages):
        walk(p.root_dir, f"{p.kind}:{p.title_id:x}:{p.version}/")
    r.close()
    return out


def ok(cond, msg):
    if not cond:
        raise SystemExit("FAIL: " + msg)
    print("  ok:", msg)


def run_killed(fn, n_writes, *a, **kw):
    """Run fn in a child that dies at its n-th _pwrite_all; True if it died"""
    pid = os.fork()
    if pid == 0:
        cnt = [0]
        real = T._pwrite_all
        def dying(fd, data, off):
            cnt[0] += 1
            if cnt[0] == n_writes:
                real(fd, bytes(data)[: len(data) // 2], off)   # half a write, then gone
                os._exit(9)
            real(fd, data, off)
        T._pwrite_all = dying
        r = json.loads(fn(*a, **kw))
        os._exit(0 if r["ok"] else 3)
    _, st = os.waitpid(pid, 0)
    return os.WEXITSTATUS(st) == 9


def main():
    tmp = Path(tempfile.mkdtemp())
    try:
        print("1 folder -> .nup")
        src = tmp / "dump"
        make_dump(src)
        want = tree_of_dump(src)
        out = str(tmp / "a.nup")
        r = json.loads(T.pack_folder(str(src), out, cap=100000))
        ok(r["ok"], f"packed ({r.get('error')}) {r.get('original')} -> {r.get('stored')} bytes")
        ok(verify(out, deep=True)[0], "reference deep verify")
        ok(tree_of_nup(out) == want, "every file equals the dump")
        ok(src.exists() and tree_of_dump(src) == want, "sources kept without delete_sources")

        src2 = tmp / "dump2"
        shutil.copytree(src, src2)
        out2 = str(tmp / "b.nup")
        r = json.loads(T.pack_folder(str(src2), out2, cap=100000, delete_sources=True))
        ok(r["ok"] and not src2.exists(), "delete_sources: the dump folder is gone")
        ok(contents(out2) == contents(out), "and the .nup holds the same")

        print("2 killed and resumed")
        deaths = 0
        for n in (1, 2, 3, 5, 8, 13, 20, 40):
            s3 = tmp / f"dump-k{n}"
            shutil.copytree(src, s3)
            o3 = str(tmp / f"k{n}.nup")
            old = T.COMMIT_FILES
            T.COMMIT_FILES = 3
            died = run_killed(T.pack_folder, n, str(s3), o3, cap=100000, delete_sources=True)
            deaths += died
            r = json.loads(T.pack_folder(str(s3), o3, cap=100000, delete_sources=True))
            T.COMMIT_FILES = old
            ok(r["ok"] and contents(o3) == contents(out) and not s3.exists(),
               f"killed at write {n} ({'died' if died else 'finished'}), resumed: same content, sources gone")
        ok(deaths >= 5, f"{deaths} runs really died part way")

        print("3 in-place compression")
        raw = str(tmp / "raw.nup")
        r = json.loads(T.pack_folder(str(src), raw, cap=0))
        ok(r["ok"] and r["stored"] == r["original"], "a raw .nup (cap=0)")
        raws = [raw] + sys.argv[1:]
        T.CHUNK = 4096
        for rawf in raws:
            ref = contents(rawf)
            copy = str(tmp / "copy.nup")
            r = json.loads(T.compress_nup(rawf, copy, cap=100000))
            ok(r["ok"] and verify(copy, deep=True)[0] and contents(copy) == ref,
               f"copy mode {os.path.basename(rawf)}: {r.get('before')} -> {r.get('after')}")
            plain = str(tmp / "inplace.nup")
            shutil.copy(rawf, plain)
            r = json.loads(T.compress_nup_inplace(plain, cap=100000))
            ok(r["ok"] and verify(plain, deep=True)[0] and contents(plain) == ref and os.path.getsize(plain) == r["after"],
               f"in place: {r.get('before')} -> {r.get('after')} (copy mode {os.path.getsize(copy)})")
            deaths = 0
            for n in list(range(1, 25)) + [40, 80, 160, 320]:
                f = str(tmp / "kill.nup")
                shutil.copy(rawf, f)
                died = run_killed(T.compress_nup_inplace, n, f, cap=100000)
                deaths += died
                # a second death while resuming, too
                if died and n % 3 == 0:
                    run_killed(T.compress_nup_inplace, 2, f, cap=100000)
                r = json.loads(T.compress_nup_inplace(f, cap=100000))
                good = r["ok"] and verify(f, deep=True)[0] and contents(f) == ref
                ok(good, f"killed at write {n} ({'died' if died else 'finished'}), resumed: intact")
                for ext in (".plan", ".log", ".wal"):
                    ok(not os.path.exists(f + ext), f"no {ext} left") if n == 1 else None
            ok(deaths >= 10, f"{deaths} in-place runs really died part way")
        print("ALL OK")
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


if __name__ == "__main__":
    main()
