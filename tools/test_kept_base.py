#!/usr/bin/env python3
"""Host test for Clean up's kept base packages: nup_tools.kept_base finds a base kept beside its update and the space only
it uses; removing it (nup_edit.edit) leaves a .nup that verifies, whose update stands alone, and that frees about that much.

  python3 tools/test_kept_base.py
"""
import json
import os
import sys
import tempfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "app" / "src" / "main" / "python"))
sys.path.insert(0, str(ROOT / "tools"))
import nup_tools as T  # noqa
import nup_edit as E  # noqa
from nup.verify import verify  # noqa
from test_nup_tools import make_dump  # noqa


def main():
    with tempfile.TemporaryDirectory() as tmp:
        tmp = Path(tmp)
        d = tmp / "dump"
        make_dump(d)
        nup = str(tmp / "game.nup")
        assert json.loads(T.pack_folder(str(d), nup, cap=100000))["ok"]
        k = json.loads(T.kept_base(nup))
        assert k["ok"] and k["removable"] and k["frees"] > 0, k
        size0 = os.path.getsize(nup)
        r = json.loads(E.edit(nup, "", [k["index"]]))
        assert r.get("ok"), r
        verify(nup)
        freed = size0 - os.path.getsize(nup)
        # at least that much (removing it also compresses what Edit finds stored raw, so it can be more)
        assert freed >= k["frees"] * 0.9, (freed, k["frees"])
        assert not json.loads(T.kept_base(nup))["removable"]
        _s, pk = E._load(nup)
        assert all(p["kind"] != 0 for p in pk) and any(p["flags"] & 1 for p in pk if p["kind"] == 1)
        print(f"kept base: frees {k['frees']} bytes estimated, {freed} freed; update stands alone; verifies")

        # a base without an update (the base is the game itself): not offered
        only = tmp / "only"
        (only / "base").parent.mkdir(parents=True, exist_ok=True)
        os.rename(d / "base", only / "base")
        nup2 = str(tmp / "base.nup")
        assert json.loads(T.pack_folder(str(only), nup2, cap=100000))["ok"]
        assert not json.loads(T.kept_base(nup2))["removable"]
        print("a base alone: not offered")
    print("all ok")


if __name__ == "__main__":
    main()
