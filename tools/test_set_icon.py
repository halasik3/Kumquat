"""set_icon: artwork into a .nup's meta block, read back, file still verifies, and a crash halfway resumes."""
import os, random, sys, tempfile
from pathlib import Path
sys.path.insert(0, os.path.dirname(__file__)); sys.path.insert(0, os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "python"))
import json
import test_nup_merge as M, nup_tools as T, nup_edit as E
from nup.verify import verify

t = Path(tempfile.mkdtemp()); rnd = random.Random(3)
M.put(t / "g", "base/exefs/main", b"NSO0" + bytes(rnd.getrandbits(8) for _ in range(3000)))
M.put(t / "g", "base/exefs/main.npdm", M.npdm(0x0400A12011CC8000))
M.put(t / "g", "base/romfs/a.bin", bytes(rnd.getrandbits(8) for _ in range(50000)))
assert json.loads(T.pack_folder(str(t / "g"), str(t / "g.nup"), 3, 1 << 30, False, 1))["ok"]
p = str(t / "g.nup")
jpg = b"\xff\xd8\xff\xe0" + bytes(rnd.getrandbits(8) for _ in range(20000)); (t / "a.jpg").write_bytes(jpg)
png = b"\x89PNG\r\n\x1a\n" + b"x" * 500; (t / "b.png").write_bytes(png)

def icon():
    assert json.loads(T.nup_icon(p, str(t / "o")))["found"]
    return (t / "o").read_bytes()

assert json.loads(E.set_icon(p, str(t / "a.jpg")))["ok"] and icon() == jpg and verify(p, deep=True)[0]
assert json.loads(E.set_icon(p, str(t / "b.png")))["ok"] and icon() == png and verify(p, deep=True)[0]
(t / "x.txt").write_bytes(b"hello")
assert not json.loads(E.set_icon(p, str(t / "x.txt")))["ok"] and icon() == png
orig = E.edit; hit = []
def boom(path, *a, **k):
    if not hit: hit.append(1); raise RuntimeError("crash")
    return orig(path, *a, **k)
E.edit = boom
assert not json.loads(E.set_icon(p, str(t / "a.jpg")))["ok"] and E.unfinished(p)
E.edit = orig
assert json.loads(E.set_icon(p, str(t / "b.png"))).get("resumed") and icon() == jpg and verify(p, deep=True)[0]
assert not [x for x in os.listdir(t) if ".nup." in x]
print("all ok")
