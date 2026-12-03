#!/usr/bin/env python3
"""Host test for eden_export.py using synthetic, self-encrypted NCAs (random fake keys).

Builds a fake Eden `registered/` folder containing an update (meta + program +
control with NACP) and a DLC, one NCA split into 00/01 parts, then scans and
exports both and checks the resulting PFS0.

    python3 tools/test_eden_export.py
"""
import json
import os
import struct
import sys
import tempfile
from pathlib import Path

from Crypto.Cipher import AES

ROOT = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(ROOT / "app" / "src" / "main" / "python"))
import eden_export as ee  # noqa

R = os.urandom
HEADER_KEY = R(32)
KAK = R(16)
TITLEKEK = R(16)


def xts_encrypt(key32, data):
    k1 = AES.new(key32[:16], AES.MODE_ECB)
    k2 = AES.new(key32[16:], AES.MODE_ECB)
    out = bytearray()
    for s in range(len(data) // 0x200):
        tw = int.from_bytes(k2.encrypt(s.to_bytes(16, "big")), "little")
        for b in range(0, 0x200, 16):
            t = tw.to_bytes(16, "little")
            blk = data[s * 0x200 + b:s * 0x200 + b + 16]
            x = bytes(a ^ c for a, c in zip(blk, t))
            out += bytes(a ^ c for a, c in zip(k1.encrypt(x), t))
            tw <<= 1
            if tw >> 128:
                tw = (tw & ((1 << 128) - 1)) ^ 0x87
    return bytes(out)


def pfs0(files):
    strtab = b"".join(n.encode() + b"\0" for n in files)
    strtab += b"\0" * ((-len(strtab)) % 4)
    hdr = b"PFS0" + struct.pack("<II", len(files), len(strtab)) + b"\0" * 4
    off = noff = 0
    data = b""
    for n, d in files.items():
        hdr += struct.pack("<QQII", off, len(d), noff, 0)
        off += len(d); noff += len(n) + 1; data += d
    return hdr + strtab + data


def romfs_with(name, content):
    nm = name.encode()
    fmeta = struct.pack("<IIQQII", 0, 0xFFFFFFFF, 0, len(content), 0xFFFFFFFF, len(nm)) + nm
    fmeta += b"\0" * ((-len(fmeta)) % 4)
    hdr_size = 0x50
    fm_off = hdr_size
    data_off = (fm_off + len(fmeta) + 0xF) & ~0xF
    hdr = struct.pack("<10Q", hdr_size, 0, 0, 0, 0, 0, 0, fm_off, len(fmeta), data_off)
    body = hdr + fmeta
    body += b"\0" * (data_off - len(body))
    return body + content


def make_nca(content_type, program_id, section_payload, fs_kind, rights_id=None, body_key=None):
    """fs_kind: 'pfs0' or 'romfs'. Section starts at 0xC00."""
    payload = section_payload + b"\0" * ((-len(section_payload)) % 0x200)
    sec_start, sec_end = 0xC00, 0xC00 + len(payload)
    hdr = bytearray(0xC00)
    hdr[0x200:0x204] = b"NCA3"
    hdr[0x205] = content_type
    hdr[0x206] = 0
    struct.pack_into("<QQ", hdr, 0x208, sec_end, program_id)
    hdr[0x220] = 0
    if rights_id:
        hdr[0x230:0x240] = rights_id
    else:
        area = bytearray(0x40); area[0x20:0x30] = body_key
        hdr[0x300:0x340] = AES.new(KAK, AES.MODE_ECB).encrypt(bytes(area))
    struct.pack_into("<II", hdr, 0x240, sec_start // 0x200, sec_end // 0x200)
    fsh = bytearray(0x200)
    fsh[0x4] = 3
    if fs_kind == "pfs0":
        fsh[0x3] = 2
        struct.pack_into("<QQ", fsh, 0x8 + 0x38, 0, len(section_payload))
    else:
        fsh[0x3] = 3
        fsh[0x8:0xC] = b"IVFC"
        struct.pack_into("<Q", fsh, 0x8 + 0x10 + 5 * 0x18, 0)
    ctr = R(8)
    fsh[0x140:0x148] = ctr
    hdr[0x400:0x600] = fsh
    enc_body = AES.new(body_key, AES.MODE_CTR, nonce=b"",
                       initial_value=bytes(reversed(ctr)) + (sec_start >> 4).to_bytes(8, "big")).encrypt(payload)
    return xts_encrypt(HEADER_KEY, bytes(hdr)) + enc_body


def cnmt(title_id, version, mtype, app_id, contents):
    ext = struct.pack("<QI", app_id, 0) + b"\0" * 8
    d = struct.pack("<QIBBH", title_id, version, mtype, 0, len(ext)) + struct.pack("<HHBBBB", len(contents), 0, 0, 0, 0, 0)
    d += b"\0" * (0x20 - len(d)) + ext
    for nid, size, ctype in contents:
        d += R(0x20) + bytes.fromhex(nid) + size.to_bytes(6, "little") + bytes([ctype, 0])
    return d + R(0x20)


def main():
    tmp = Path(tempfile.mkdtemp())
    reg = tmp / "registered"; reg.mkdir()
    (tmp / "prod.keys").write_text(
        f"header_key = {HEADER_KEY.hex()}\nkey_area_key_application_00 = {KAK.hex()}\ntitlekek_00 = {TITLEKEK.hex()}\n")

    app = 0x0100A12011CC8000
    upd = app | 0x800
    dlc = app + 0x1001
    rights = upd.to_bytes(8, "big") + b"\0" * 7 + b"\0"
    titlekey = R(16)
    enc_tk = AES.new(TITLEKEK, AES.MODE_ECB).encrypt(titlekey)

    nacp = bytearray(0x4000)
    nacp[0:13] = b"FAKE WARRIORS"
    nacp[0x200:0x204] = b"Nobo"
    nacp[0x3060:0x3065] = b"1.5.0"
    prog = make_nca(0, upd, R(0x3000), "pfs0", rights_id=rights, body_key=titlekey)
    ctrl = make_nca(2, upd, romfs_with("control.nacp", bytes(nacp)), "romfs", rights_id=rights, body_key=titlekey)
    prog_id, ctrl_id = R(16).hex(), R(16).hex()
    upd_cn = cnmt(upd, 5 << 16, 0x81, app, [(prog_id, len(prog), 1), (ctrl_id, len(ctrl), 3), (R(16).hex(), 99, 6)])
    meta_key = R(16)
    meta = make_nca(1, upd, pfs0({f"Patch_{upd:016x}.cnmt": upd_cn}), "pfs0", body_key=meta_key)
    meta_id = R(16).hex()

    d1 = reg / "000000AB"; d1.mkdir()
    (d1 / f"{prog_id}.nca").mkdir()                    # split NCA
    (d1 / f"{prog_id}.nca" / "00").write_bytes(prog[:0x1000])
    (d1 / f"{prog_id}.nca" / "01").write_bytes(prog[0x1000:])
    (d1 / f"{ctrl_id}.nca").write_bytes(ctrl)
    (d1 / f"{meta_id}.cnmt.nca").write_bytes(meta)

    dlc_data = make_nca(4, dlc, R(0x800), "pfs0", body_key=R(16))
    dlc_data_id = R(16).hex()
    dlc_meta = make_nca(1, dlc, pfs0({f"AddOnContent_{dlc:016x}.cnmt": cnmt(dlc, 0, 0x82, app, [(dlc_data_id, len(dlc_data), 2)])}), "pfs0", body_key=R(16))
    dlc_meta_id = R(16).hex()
    (reg / f"{dlc_data_id}.nca").write_bytes(dlc_data)
    (reg / f"{dlc_meta_id}.nca").write_bytes(dlc_meta)

    # emulate Kotlin: open fds
    fds = []
    entries = []
    for p in sorted(reg.rglob("*.nca")):
        parts = sorted(p.iterdir()) if p.is_dir() else [p]
        lst = []
        for q in parts:
            fd = os.open(q, os.O_RDONLY); fds.append(fd)
            lst.append({"fd": fd, "size": q.stat().st_size})
        entries.append({"name": str(p.relative_to(reg)), "parts": lst})
    req = {"ncas": entries, "title_keys": f"{rights.hex().upper()} = {enc_tk.hex()}\n", "ticket_files": []}
    res = json.loads(ee.scan(json.dumps(req), str(tmp / "prod.keys")))
    assert res["ok"], res
    print(json.dumps(res, indent=1))
    titles = {t["type"]: t for t in res["titles"]}
    u = titles["Update"]
    assert u["name"] == "FAKE WARRIORS" and u["display_version"] == "1.5.0" and not u["missing"], u
    assert u["missing_titlekeys"] == []
    assert titles["DLC"]["app_id"] == f"{app:016X}"

    for t in res["titles"]:
        out = tmp / ee.suggested_name(t["meta_id"])
        fd = os.open(out, os.O_WRONLY | os.O_CREAT | os.O_TRUNC)
        r = json.loads(ee.export_title(t["meta_id"], fd)); os.close(fd)
        assert r["ok"], r
        files = ee._parse_pfs0(out.read_bytes())
        print(out.name, {k: len(v) for k, v in files.items()}, r["warnings"])
        if t["type"] == "Update":
            assert files[f"{prog_id}.nca"] == prog and files[f"{ctrl_id}.nca"] == ctrl
            assert files[f"{meta_id}.cnmt.nca"] == meta
            tik = files[f"{rights.hex()}.tik"]
            assert len(tik) == 0x2C0 and tik[0x180:0x190] == enc_tk and tik[0x2A0:0x2B0] == rights
            assert len(out.read_bytes()) == r["bytes"]
            # ticket scanning path
            found = {}; ee._scan_tickets(b"junk" * 100 + tik + b"junk", found)
            assert found[rights.hex()] == tik
    # a game's update and DLC in one file
    both = tmp / "both.nsp"
    fd = os.open(both, os.O_WRONLY | os.O_CREAT | os.O_TRUNC)
    r = json.loads(ee.export_titles(json.dumps([titles["Update"]["meta_id"], titles["DLC"]["meta_id"]]), fd)); os.close(fd)
    assert r["ok"], r
    files = ee._parse_pfs0(both.read_bytes())
    assert files[f"{meta_id}.cnmt.nca"] == meta and files[f"{dlc_meta_id}.cnmt.nca"] == dlc_meta and files[f"{prog_id}.nca"] == prog
    assert len(both.read_bytes()) == r["bytes"] and len([n for n in files if n.endswith(".cnmt.nca")]) == 2
    print("combined:", sorted(files))
    for fd in fds:
        os.close(fd)
    print("ALL OK")


if __name__ == "__main__":
    main()
