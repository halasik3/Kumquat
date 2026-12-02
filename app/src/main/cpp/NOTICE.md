# Third-party code in src/main/cpp

- `nximport/` — Peanuts Native's importer, from github.com/igawa6/peanuts-native `dm/peanuts/import`
  (commit 7fa6ddb, MIT, see `nximport/LICENSE`). Changed here: `nximport.c` / `nximport.h` gain
  `nximport_set_compress` (zstd, codec 1, per file up to a size limit). The JNI is our own (`nup_jni.c`).
- `third_party/zstd/` — zstd v1.6.0 `lib/common`, `lib/compress`, `lib/decompress` (BSD, `LICENSE`).
- `third_party/stb/` — stb_image 2.28 and stb_image_write 1.16 (public domain / MIT), used by the importer's icon code.
