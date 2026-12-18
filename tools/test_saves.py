#!/usr/bin/env python3
"""Host test for app/src/main/python/saves.py: saves between Eden and the native players on plain folders.

  python3 tools/test_saves.py
"""
import hashlib
import json
import os
import sys
import tempfile
import time
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "app" / "src" / "main" / "python"))
import saves as S  # noqa

TID = "0100152000022000"


def j(s):
    r = json.loads(s)
    return r


def put(d, rel, data):
    p = Path(d) / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_bytes(data)


def tree(d):
    return {str(p.relative_to(d)): p.read_bytes() for p in Path(d).rglob("*") if p.is_file()}


def main():
    # decide: never automatic the first time or when both changed
    D = S.decide
    assert D("", "", "", "") == "none" and D("x", "x", "a", "a") == "same"
    assert D("", "", "a", "b") == "choose" and D("", "", "a", "") == "choose"
    assert D("A", "B", "A", "b") == "b" and D("A", "B", "a", "B") == "a" and D("A", "B", "a", "b") == "choose"
    assert D("A", "B", "A", "B") == "kept"         # differ, but neither changed since: not "in sync", nothing moves by itself
    assert D("A", "B", "", "B") == "choose"        # a save gone on one side: asked, never passed on by itself
    assert D("A", "B", "A", "") == "choose"        # the same the other way
    print("decide: first time and both-changed ask; one side changed goes that way; unchanged since the last sync stays")

    with tempfile.TemporaryDirectory() as t:
        t = Path(t)
        eden = t / "eden"
        put(eden / "main", "save.dat", b"eden progress" * 100)
        put(eden / "main", "sub/opt.bin", b"\1\2\3")
        put(eden / "device", "dev.bin", b"device")
        a = j(S.info(str(eden / "main"), str(eden / "device")))
        assert a["ok"] and a["files"] == 3 and a["fp"]
        assert j(S.info(str(eden / "main"), str(eden / "device")))["fp"] == a["fp"]
        assert j(S.info(str(t / "none")))["fp"] == ""
        put(eden / "main", "save.dat", b"eden progress" * 101)
        os.utime(eden / "main" / "save.dat", (1700000000, 1700000000))
        b = j(S.info(str(eden / "main"), str(eden / "device")))
        assert b["fp"] != a["fp"]
        print("fingerprint: stable, changes with the contents, empty when there's no save")

        # the native saves folder
        nat = t / "saves"
        put(nat / TID, "save.dat", b"native progress")
        put(nat / (TID + "_device"), "dev.bin", b"native device")
        (nat / "not-a-game").mkdir()
        g = j(S.native_scan(str(nat)))["games"]
        assert [x["id"] for x in g] == [TID] and g[0]["files"] == 2 and not g[0]["busy"]
        print("native folder: games by ID, main and device save together")

        bk = t / "kbackups"
        # busy: an unfinished restore of the player's
        (nat / (TID + ".pend1")).write_text("x")
        r = j(S.put_native(str(eden / "main"), "", str(nat), TID, str(bk)))
        assert not r["ok"] and "restore" in r["error"] and tree(nat / TID) == {"save.dat": b"native progress"}
        os.remove(nat / (TID + ".pend1"))
        # busy: the game running (another process holds the lock)
        import fcntl
        (nat / (TID + ".lock")).write_bytes(b"")
        rd, wr = os.pipe()
        pid = os.fork()
        if pid == 0:
            f = open(nat / (TID + ".lock"), "r+b")
            fcntl.lockf(f, fcntl.LOCK_EX)
            os.write(wr, b"1")
            time.sleep(5)
            os._exit(0)
        os.read(rd, 1)
        r = j(S.put_native(str(eden / "main"), "", str(nat), TID, str(bk)))
        os.kill(pid, 9)
        os.waitpid(pid, 0)
        assert not r["ok"] and "running" in r["error"], r
        print("refused while the player is busy: an unfinished restore, the game running")

        # into the native folder: backup first, main replaced, device (not in the source) left alone
        r = j(S.put_native(str(eden / "main"), "", str(nat), TID, str(bk)))
        assert r["ok"], r
        assert tree(nat / TID) == tree(eden / "main") and tree(nat / (TID + "_device")) == {"dev.bin": b"native device"}
        assert r["backup"] and tree(Path(r["backup"]) / "main") == {"save.dat": b"native progress"}
        assert not any(n.endswith((".kumquat-new", ".kumquat-old")) for n in os.listdir(nat))
        assert abs(os.stat(nat / TID / "save.dat").st_mtime - os.stat(eden / "main" / "save.dat").st_mtime) < 1
        print("Eden → native: backed up first, main save replaced, device save untouched, file times kept")

        # the newest KEEP backups stay
        for _ in range(S.KEEP + 2):
            j(S.backup(str(eden / "main"), "", str(bk), TID, "x"))
        assert len(os.listdir(bk / TID)) == S.KEEP
        print(f"backups: the newest {S.KEEP} kept")

        # native backups (Back up saves): listed newest first, checked against the manifest
        sb = t / "switch" / "save-backups"

        def nat_backup(name, files):
            d = sb / TID / name
            lines = [S.MANIFEST_HEAD, "layout\t2", "source\tx", f"files\t{len(files)}", f"bytes\t{sum(len(v) for v in files.values())}"]
            for rel, data in files.items():
                put(d, rel, data)
                lines.append(f"f\t{hashlib.sha256(data).hexdigest()}\t{len(data)}\t{rel}")
            (sb / TID / (name + ".manifest.tsv")).write_text("\n".join(lines) + "\n")
            return d
        nat_backup("20261201-100000", {"main/save.dat": b"old"})
        d2 = nat_backup("20261218-090000", {"main/save.dat": b"new", "device/dev.bin": b"dv"})
        (sb / TID / ".partial-20261218-100000").mkdir()
        bl = j(S.native_backups([str(sb), str(t / "missing")], TID))["backups"]
        assert [x["name"] for x in bl] == ["20261218-090000", "20261201-100000"], bl
        c = j(S.check_backup(bl[0]["path"]))
        assert c["ok"] and tree(c["main"]) == {"save.dat": b"new"} and tree(c["device"]) == {"dev.bin": b"dv"}
        (d2 / "main" / "save.dat").write_bytes(b"NEW")
        assert not j(S.check_backup(bl[0]["path"]))["ok"]
        print("native backups: newest first, unfinished ones skipped, damage refused")

        # native → Eden staging (plain)
        es = t / "eden-staging"
        put(es / "main", "save.dat", b"to be replaced")
        r = j(S.put_plain(str(nat / TID), str(nat / (TID + "_device")), str(es / "main"), str(es / "device")))
        assert r["ok"] and tree(es / "main") == tree(nat / TID) and tree(es / "device") == {"dev.bin": b"native device"}
        print("native → Eden (staging): both parts")

        # an import .zip: main/ and device/ at its top
        z = t / "out" / "game.zip"
        r = j(S.import_zip(str(eden / "main"), str(eden / "device"), str(z)))
        assert r["ok"]
        names = sorted(zipfile.ZipFile(z).namelist())
        assert names == ["device/dev.bin", "main/save.dat", "main/sub/opt.bin"], names
        assert not j(S.import_zip(str(t / "empty"), "", str(t / "out" / "e.zip")))["ok"]
        print("import .zip: main/ and device/ at the top, as the players' Import save… takes")
    print("all ok")


if __name__ == "__main__":
    main()
