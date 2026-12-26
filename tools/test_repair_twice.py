"""Repair from files on this device can take damaged files from two sources in turn: two repair_nup edits on one .nup, then intact."""
import json, os, random, shutil, sys, tempfile
from pathlib import Path
sys.path.insert(0, os.path.dirname(__file__)); sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "python"))
import test_nup_merge as M, nup_tools as T
from nup.read import NupReader

t = Path(tempfile.mkdtemp()); rnd = random.Random(9)
M.put(t / "g", "base/exefs/main", b"NSO0" + bytes(rnd.getrandbits(8) for _ in range(3000)))
M.put(t / "g", "base/exefs/main.npdm", M.npdm(0x0100A12011CC8000))
M.put(t / "g", "base/romfs/a.bin", os.urandom(300000))
M.put(t / "g", "base/romfs/b.bin", os.urandom(300000))
assert json.loads(T.pack_folder(str(t / "g"), str(t / "good.nup"), 3, 1 << 20, False, 1))["ok"]
# source 1 has only a.bin as it is; source 2 has only b.bin as it is
for name, keep in (("s1", "a.bin"), ("s2", "b.bin")):
    shutil.copytree(t / "g", t / name)
    other = "b.bin" if keep == "a.bin" else "a.bin"
    (t / name / "base" / "romfs" / other).write_bytes(os.urandom(300000))
    assert json.loads(T.pack_folder(str(t / name), str(t / f"{name}.nup"), 3, 1 << 20, False, 1))["ok"]
p = str(t / "bad.nup"); shutil.copy(t / "good.nup", p)
with NupReader(p) as rd:
    offs = [f[3] for f in rd.files if f[0].endswith(b"a.bin") or f[0].endswith(b"b.bin")]
b = bytearray(open(p, "rb").read())
for o in offs: b[o + 100] ^= 0xFF
open(p, "wb").write(b)
r = json.loads(T.check_nup(p)); assert r["bad"] == 2, r
left = r["bad_shas"]
for src in ("s1.nup", "s2.nup"):
    blob = str(t / "blob.bin")
    pr = json.loads(T.pieces_by_sha(str(t / src), json.dumps(left), blob)); assert pr["ok"] and len(pr["pieces"]) == 1, pr
    rr = json.loads(T.repair_nup(p, blob, json.dumps(pr["pieces"]))); assert rr["ok"], rr
    left = [s for s in left if s in pr["missing"]]
assert not left
r = json.loads(T.check_nup(p)); assert r["good"], r
print("all ok")
