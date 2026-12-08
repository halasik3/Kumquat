"""Builds dlc-names.tsv.gz (DLC title id → name) from titledb's region files, for Kumquat's DLC names.
Run by .github/workflows/dlc-names.yml: python3 tools/dlc_names.py US.en.json GB.en.json ..."""
import gzip, json, sys

names = {}
for path in sys.argv[1:]:
    for v in json.load(open(path, encoding="utf-8")).values():
        i = (v.get("id") or "").lower(); n = (v.get("name") or "").strip()
        if len(i) == 16 and n and not i.endswith("000") and not i.endswith("800"):   # not a game, not an update: a DLC
            names.setdefault(i, " ".join(n.split()))
text = "".join(f"{k}\t{v}\n" for k, v in sorted(names.items())).encode()
open("dlc-names.tsv.gz", "wb").write(gzip.compress(text, 9, mtime=0))
print(f"{len(names)} DLC names")
