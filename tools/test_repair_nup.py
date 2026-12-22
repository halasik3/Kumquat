"""Repair: a .nup with damaged files (one small compressed, one big raw) put right from a good copy of the same game."""
import json, os, random, shutil, sys, tempfile
from pathlib import Path
sys.path.insert(0, os.path.dirname(__file__)); sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "python"))
import test_nup_merge as M, nup_tools as T, nup_edit as E
from nup.read import NupReader
from nup.verify import verify

t = Path(tempfile.mkdtemp()); rnd = random.Random(7)
M.put(t / "g", "base/exefs/main", b"NSO0" + bytes(rnd.getrandbits(8) for _ in range(30000)))
M.put(t / "g", "base/exefs/main.npdm", M.npdm(0x0100A12011CC8000))
M.put(t / "g", "base/romfs/big.bin", os.urandom(70 << 20))
M.put(t / "g", "base/romfs/copy.bin", b"same" * 5000)
M.put(t / "g", "base/romfs/copy2.bin", b"same" * 5000)          # same content: one extent, two records
assert json.loads(T.pack_folder(str(t / "g"), str(t / "good.nup"), 3, 1 << 20, False, 1))["ok"]
good = str(t / "good.nup"); bad = str(t / "bad.nup")
b = bytearray(open(good, "rb").read())
with NupReader(good) as r:
    ex = {f[0]: f for f in r.files}
for nm, d in ((b"big.bin", 50 << 20), (b"main", 100), (b"copy.bin", 3)):
    b[ex[nm][3] + d] ^= 0xFF
open(bad, "wb").write(b)
r = json.loads(T.check_nup(bad)); assert not r["good"] and len(r["bad_shas"]) == 3, r
blob = str(t / "blob")
p = json.loads(T.pieces_by_sha(good, json.dumps(r["bad_shas"] + ["00" * 32]), blob)); assert len(p["pieces"]) == 3 and p["missing"] == ["00" * 32], p
# a piece that doesn't match is refused, the file untouched
open(t / "wrong", "wb").write(b"x" * p["pieces"][0]["size"])
before = open(bad, "rb").read()
assert not json.loads(T.repair_nup(bad, str(t / "wrong"), json.dumps(p["pieces"][:1])))["ok"] and open(bad, "rb").read() == before
fx = json.loads(T.repair_nup(bad, blob, json.dumps(p["pieces"]))); assert fx["ok"] and fx["fixed"] == 3 and fx["records"] == 4, fx
r = json.loads(T.check_nup(bad)); assert r["good"], r
assert verify(bad, deep=True)[0]
assert not [x for x in os.listdir(t) if ".nup." in x]
# a damaged copy doesn't hand out its damaged files
open(bad, "wb").write(b)
p2 = json.loads(T.pieces_by_sha(bad, json.dumps(json.loads(T.check_nup(bad))["bad_shas"]), blob)); assert p2["pieces"] == [] and len(p2["missing"]) == 3, p2
print("all ok")
