#!/usr/bin/env python3
""".nup -> .nsz (nup_to_nsz) -> .nup again with Peanuts Native's importer (the C library the app
uses for Game files -> .nup, built for the host), then compares the game and DLC files of both .nups.
Build the library first (from the repo root):
    C=app/src/main/cpp; mkdir -p /tmp/nxhost; gcc -O2 -shared -fPIC -o /tmp/nxhost/libnx.so $C/nximport/*.c \
      $C/third_party/zstd/common/*.c $C/third_party/zstd/compress/*.c $C/third_party/zstd/decompress/*.c \
      -I$C/nximport -I$C/third_party/zstd -DZSTD_MULTITHREAD -DZSTD_DISABLE_ASM -D_FILE_OFFSET_BITS=64 -w -lz -lpthread -lm
    python3 tools/test_roundtrip_importer.py        (NXLIB=path overrides the library's location)
"""
import ctypes, hashlib, json, os, shutil, sys, tempfile
from pathlib import Path
ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "app" / "src" / "main" / "python")); sys.path.insert(0, str(ROOT / "tools"))
import nup_edit as E, nup_to_nsz as C, nup_tools as T  # noqa
from nup import format as F, meta as M  # noqa
from test_nup_edit import sub  # noqa
from test_nup_tools import make_dump  # noqa
from test_nup_to_nsz import files_of  # noqa

lib = ctypes.CDLL(os.environ.get("NXLIB", "/tmp/nxhost/libnx.so"))
lib.nximport_last_error.restype = ctypes.c_char_p
PROG = ctypes.CFUNCTYPE(None, ctypes.c_void_p, ctypes.c_char_p, ctypes.c_longlong, ctypes.c_longlong)


def main():
    tmp = Path(tempfile.mkdtemp())
    try:
        hk = os.urandom(32)
        keys = tmp / "prod.keys"; keys.write_text(f"header_key = {hk.hex()}\n" + "".join(f"{k}_{i:02x} = {os.urandom(16).hex()}\n" for k in ("key_area_key_application", "key_area_key_ocean", "key_area_key_system", "titlekek") for i in range(3)))
        assert lib.nximport_keys(str(keys).encode()) == 0, lib.nximport_last_error()
        full = tmp / "full"; make_dump(full)
        d = tmp / "d"; sub(full, d, ["updates/131072", "dlc"])
        nup = str(tmp / "a.nup"); assert json.loads(T.pack_folder(str(d), nup, cap=100000))["ok"]
        nacp = bytearray(0x4000); nacp[0:9] = b"Test Game"; nacp[0x3060:0x3065] = b"2.0.0"
        real = E._load
        def patched(p, real=real):
            s, pk = real(p)
            for x in pk:
                if x["kind"] in (0, 1): x["meta"] = M.serialize_block({int(F.TLV_NACP): bytes(nacp)})
            return s, pk
        E._load = patched
        r = json.loads(C.convert(nup, str(tmp / "o"), 1, 2, str(keys))); assert r["ok"], r
        E._load = real
        nsz = str(tmp / "o" / r["outputs"][0])
        class Info(ctypes.Structure):
            _fields_ = [("title_id", ctypes.c_char * 17), ("app_id", ctypes.c_char * 17), ("kind", ctypes.c_int), ("version", ctypes.c_uint),
                        ("name", ctypes.c_char * 256), ("publisher", ctypes.c_char * 256), ("size", ctypes.c_ulonglong), ("unpack", ctypes.c_ulonglong),
                        ("check", ctypes.c_ulonglong), ("display_version", ctypes.c_char * 17)]
        arr = (Info * 64)(); n = ctypes.c_int()
        assert lib.nximport_probe(nsz.encode(), arr, 64, ctypes.byref(n)) == 0, lib.nximport_last_error()
        got = [(arr[i].kind, arr[i].title_id.decode(), arr[i].version, arr[i].name.decode(), arr[i].display_version.decode()) for i in range(n.value)]
        print("importer probe:", got)
        assert (0, "0100a12011cc8000", 131072, "Test Game", "2.0.0") in got and any(k == 2 for k, *_ in got)
        back = str(tmp / "back.nup")
        lib.nximport_set_compress(3, ctypes.c_ulonglong(64 << 20)); lib.nximport_set_threads(2); lib.nximport_set_keep_base(0)
        ins = (ctypes.c_char_p * 1)(nsz.encode())
        rc = lib.nximport_write_nup(back.encode(), ins, 1, b"0100a12011cc8000", PROG(lambda *a: None), None)
        assert rc == 0, lib.nximport_last_error()
        _s, a = E._load(nup); _s, b = E._load(back)
        ga = max((p for p in a if p["kind"] in (0, 1)), key=lambda p: p["version"]); gb = [p for p in b if p["kind"] in (0, 1)]
        print("back .nup packages:", [(p["kind"], hex(p["title_id"]), p["version"]) for p in b])
        assert len(gb) == 1 and gb[0]["version"] == 131072
        assert files_of(gb[0]["exefs"]) == files_of(ga["exefs"]), "ExeFS differs after the round trip"
        assert files_of(gb[0]["romfs"]) == files_of(ga["romfs"]), "RomFS differs after the round trip"
        da = [p for p in a if p["kind"] == 2]; db = [p for p in b if p["kind"] == 2]
        assert [p["title_id"] for p in da] == [p["title_id"] for p in db] and all(files_of(x["romfs"]) == files_of(y["romfs"]) for x, y in zip(da, db))
        print("ROUND TRIP OK: .nup -> .nsz -> .nup (Peanuts' importer) gives the same game and DLC files")
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


main()
