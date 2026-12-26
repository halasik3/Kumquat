#!/usr/bin/env python3
"""extract_nup(merged=True): the game as it plays in one exefs/ + romfs/ — the newest update's, the base's RomFS when the update has none —
plus DLC in dlc/ when picked. Needs: pip install zstandard"""
import json, shutil, sys, tempfile
from pathlib import Path
ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "app" / "src" / "main" / "python")); sys.path.insert(0, str(ROOT / "tools"))
import nup_tools as T
from test_nup_tools import make_dump, tree_of_dump

with tempfile.TemporaryDirectory() as tmp:
    tmp = Path(tmp); dump = tmp / "dump"; make_dump(dump)
    src = tree_of_dump(dump)
    nup = tmp / "g.nup"; assert json.loads(T.pack_folder(str(dump), str(nup), cap=100000))["ok"]

    # newest update (131072): its exefs and romfs, nothing of the base or the older update; DLC as usual
    out = tmp / "a"; r = json.loads(T.extract_nup(str(nup), str(out), "game,dlc", True)); assert r["ok"], r
    got = tree_of_dump(out)
    want = {k.replace("updates/131072/", "", 1): v for k, v in src.items() if k.startswith("updates/131072/")}
    want.update({k: v for k, v in src.items() if k.startswith("dlc/")})
    assert {k.lower(): v for k, v in got.items()} == {k.lower(): v for k, v in want.items()}, sorted(set(got) ^ set(want))[:8]

    # game only: no dlc/
    out = tmp / "b"; assert json.loads(T.extract_nup(str(nup), str(out), "game", True))["ok"]
    assert not (out / "dlc").exists() and (out / "exefs" / "main").is_file() and (out / "romfs" / "rand.bin").is_file()

    # an update with no RomFS of its own: exefs from the update, romfs from the base
    d2 = tmp / "dump2"; shutil.copytree(dump, d2)
    shutil.rmtree(d2 / "updates" / "65536"); shutil.rmtree(d2 / "updates" / "131072" / "romfs")
    n2 = tmp / "g2.nup"; assert json.loads(T.pack_folder(str(d2), str(n2), cap=100000))["ok"]
    out = tmp / "c"; assert json.loads(T.extract_nup(str(n2), str(out), "game", True))["ok"]
    got = tree_of_dump(out); s2 = tree_of_dump(d2)
    want = {k.replace("updates/131072/", "", 1): v for k, v in s2.items() if k.startswith("updates/131072/exefs/")}
    want.update({k.replace("base/", "", 1): v for k, v in s2.items() if k.startswith("base/romfs/")})
    assert {k.lower(): v for k, v in got.items()} == {k.lower(): v for k, v in want.items()}, sorted(set(got) ^ set(want))[:8]

    # the old layout is unchanged
    out = tmp / "d"; assert json.loads(T.extract_nup(str(nup), str(out)))["ok"]
    assert {k.lower() for k in tree_of_dump(out)} == {k.lower() for k in src}
print("all ok")
