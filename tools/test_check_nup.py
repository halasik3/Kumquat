"""check_nup: an intact .nup passes; a flipped byte in a file (compressed or raw, the raw one read in pieces) is caught."""
import json, os, random, sys, tempfile
from pathlib import Path
sys.path.insert(0, os.path.dirname(__file__)); sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "python"))
import test_nup_merge as M, nup_tools as T
from nup.read import NupReader

t = Path(tempfile.mkdtemp()); rnd = random.Random(5)
M.put(t / "g", "base/exefs/main", b"NSO0" + bytes(rnd.getrandbits(8) for _ in range(3000)))
M.put(t / "g", "base/exefs/main.npdm", M.npdm(0x0100A12011CC8000))
M.put(t / "g", "base/romfs/big.bin", os.urandom(70 << 20))
assert json.loads(T.pack_folder(str(t / "g"), str(t / "g.nup"), 3, 1 << 20, False, 1))["ok"]
p = str(t / "g.nup")
r = json.loads(T.check_nup(p)); assert r["ok"] and r["good"] and r["files"] == 3, r
with NupReader(p) as rd:
    big = next(f for f in rd.files if f[0].endswith(b"big.bin")); small = next(f for f in rd.files if f[0].endswith(b"main"))
for off in (big[3] + (40 << 20), small[3] + 10):
    b = bytearray(open(p, "rb").read()); b[off] ^= 0xFF
    q = str(t / "bad.nup"); open(q, "wb").write(b)
    r = json.loads(T.check_nup(q)); assert r["ok"] and not r["good"] and r["bad"] == 1, r
    assert r["parts"] == [{"kind": 0, "title_id": "0100a12011cc8000", "version": 0, "bad": 1, "files": 3}], r["parts"]
print("all ok")
