// Kumquat: a check for "updates without the base file". An update's RomFS is a BKTR patch over the base program NCA's RomFS section: it
// reads the base section's raw bytes at given offsets. A .nup keeps the base's files, not the section around them (RomFS tables, padding,
// the hash layers). This measures, for one base file and the .nup built from it, what a map would have to hold to rebuild that section
// from the .nup: the bytes that are no file's (stored as they are, zstd), and the base files the .nup no longer has (by SHA-256).
// It reads the whole base section once. Nothing is written but the JSON answer.
#include "nximport.h"
#include "nx_internal.h"
#include "nx_crypto.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <strings.h>
#include <zstd.h>

typedef struct { uint64_t off, size; const NxNode *n; } Rng;

static void collect(const NxNode *d, Rng **r, size_t *n, size_t *cap) {
    for (int i = 0; i < d->nkids; i++) {
        const NxNode *k = d->kids[i];
        if (k->is_dir) { collect(k, r, n, cap); continue; }
        if (*n == *cap) { *cap = *cap ? *cap * 2 : 1024; *r = realloc(*r, *cap * sizeof(Rng)); }
        (*r)[(*n)++] = (Rng){ k->off, k->size, k };
    }
}

static int by_off(const void *a, const void *b) {
    const Rng *x = a, *y = b;
    return x->off < y->off ? -1 : x->off > y->off;
}

static int by_sha(const void *a, const void *b) { return memcmp(a, b, 32); }
static int by_u64(const void *a, const void *b) { uint64_t x = *(const uint64_t *)a, y = *(const uint64_t *)b; return x < y ? -1 : x > y; }
#define BLK 4096

static int open_prog(NxNca *n, const NxTitle *t, NxNcz **z) {
    char nm[48]; snprintf(nm, sizeof nm, "%s.nca", t->program);
    const NxEntry *e = nx_container_find(t->c, nm);
    if (!e) { snprintf(nm, sizeof nm, "%s.ncz", t->program); e = nx_container_find(t->c, nm); }
    if (!e) { nx_err("the base program NCA %s is not in the file", t->program); return -1; }
    *z = NULL;
    if (strlen(e->name) > 4 && !strcasecmp(e->name + strlen(e->name) - 4, ".ncz")) {
        if (nx_ncz_open(z, t->c, e)) return -1;
        if (nx_nca_open_store(n, t->c, e, nx_ncz_store(*z))) { nx_ncz_close(*z); *z = NULL; return -1; }
    } else if (nx_nca_open(n, t->c, e)) return -1;
    if (!n->key_ok) { nx_err("the base program NCA can't be decrypted: %s", n->key_why); nx_nca_close(n); if (*z) nx_ncz_close(*z); *z = NULL; return -1; }
    return 0;
}

NXIMPORT_API int nximport_basemap_check(const char *base_file, const char *shas_file, const char *blocks_file, char *out, size_t cap,
                                        void (*progress)(void *user, const char *step, long long done, long long total), void *user) {
    NxContainer c; int c_open = 0; NxTitle *ts = NULL; int nt = 0; NxNca n; int n_open = 0; NxNcz *z = NULL;
    NxNode *root = NULL; Rng *r = NULL; size_t nr = 0, rcap = 0; uint8_t *shas = NULL; size_t nsha = 0;
    uint8_t *buf = NULL, *zb = NULL, *miss = NULL; uint64_t *blk = NULL; size_t nblk = 0; int rc = -1;
    const size_t CH = 8u << 20;
    if (!nx_keys.loaded) { nx_err("keys not loaded"); return -1; }
    // the .nup's file hashes: one hex SHA-256 per line
    {
        FILE *f = fopen(shas_file, "r"); char line[128]; size_t scap = 0;
        if (!f) { nx_err("can't read %s", shas_file); return -1; }
        while (fgets(line, sizeof line, f)) {
            if (strlen(line) < 64) continue;
            if (nsha == scap) { scap = scap ? scap * 2 : 4096; shas = realloc(shas, scap * 32); }
            if (!nx_hex(line, shas + nsha * 32, 32)) nsha++;
        }
        fclose(f);
        qsort(shas, nsha, 32, by_sha);
    }
    // the .nup's 4 KiB blocks: 8 bytes of SHA-256 each (nup_tools.nup_blocks)
    {
        FILE *f = fopen(blocks_file, "rb");
        if (!f) { nx_err("can't read %s", blocks_file); goto fail; }
        fseeko(f, 0, SEEK_END); long long sz = ftello(f); fseeko(f, 0, SEEK_SET);
        nblk = (size_t)(sz / 8);
        if (nblk && (!(blk = malloc(nblk * 8)) || fread(blk, 8, nblk, f) != nblk)) { fclose(f); nx_err("can't load the block list"); goto fail; }
        fclose(f);
        qsort(blk, nblk, 8, by_u64);
    }
    if (nx_container_open(&c, base_file)) goto fail;
    c_open = 1;
    if (nx_container_titles(&c, &ts, &nt)) goto fail;
    const NxTitle *t = NULL;
    for (int i = 0; i < nt; i++) if (ts[i].kind == 0 && ts[i].program[0]) { t = &ts[i]; break; }
    if (!t) NX_FAIL("no base game in %s", base_file);
    if (open_prog(&n, t, &z)) goto fail;
    n_open = 1;
    int sec = nx_nca_find_section(&n, NX_FS_ROMFS);
    if (sec < 0) NX_FAIL("the base program has no RomFS");
    if (!(root = nx_romfs_tree(&n, sec))) goto fail;
    collect(root, &r, &nr, &rcap);
    qsort(r, nr, sizeof(Rng), by_off);
    NxSection *S = &n.sec[sec];
    uint64_t size = S->size;
    if (!(buf = malloc(CH)) || !(zb = malloc(ZSTD_compressBound(CH))) || !(miss = malloc(CH))) NX_FAIL("out of memory");

    // the base's files: in the .nup or not
    // and block by block: the bytes of a file the .nup has only in a changed (patched) form are mostly still in it
    uint64_t file_bytes = 0, in_nup_bytes = 0, missing_bytes = 0; size_t in_nup = 0, missing = 0;
    uint64_t blk_found = 0, blk_missing = 0, blk_packed = 0; size_t nmiss = 0;
    uint64_t all_files = 0, read_so_far = 0;
    for (size_t i = 0; i < nr; i++) all_files += r[i].size;
    for (size_t i = 0; i < nr; i++) {
        NxSha256 h; nx_sha256_init(&h);
        for (uint64_t o = 0; o < r[i].size; o += CH) {
            size_t k = (size_t)(r[i].size - o < CH ? r[i].size - o : CH);
            if (nx_node_read(r[i].n, o, buf, k)) goto fail;
            nx_sha256_update(&h, buf, k);
            read_so_far += k;
            if (progress) progress(user, "basemap/files", (long long)read_so_far, (long long)all_files);
            for (size_t q = 0; q < k; q += BLK) {
                size_t bl = k - q < BLK ? k - q : BLK;
                uint8_t d8[32]; nx_sha256(buf + q, bl, d8);
                uint64_t key; memcpy(&key, d8, 8);
                if (bsearch(&key, blk, nblk, 8, by_u64)) blk_found += bl;
                else {
                    blk_missing += bl;
                    memcpy(miss + nmiss, buf + q, bl); nmiss += bl;
                    if (nmiss + BLK > CH) { size_t cn = ZSTD_compress(zb, ZSTD_compressBound(nmiss), miss, nmiss, 9); if (!ZSTD_isError(cn)) blk_packed += cn; nmiss = 0; }
                }
            }
        }
        uint8_t d[32]; nx_sha256_final(&h, d);
        file_bytes += r[i].size;
        if (r[i].size == 0 || bsearch(d, shas, nsha, 32, by_sha)) { in_nup++; in_nup_bytes += r[i].size; } else { missing++; missing_bytes += r[i].size; }
    }
    if (nmiss) { size_t cn = ZSTD_compress(zb, ZSTD_compressBound(nmiss), miss, nmiss, 9); if (!ZSTD_isError(cn)) blk_packed += cn; nmiss = 0; }
    // the section bytes no file covers: count the zeros, zstd the rest (as a map would keep them)
    uint64_t gap = 0, gap_zero = 0, gap_packed = 0, pos = 0;
    size_t gi = 0;
    while (pos < size) {
        while (gi < nr && r[gi].off + r[gi].size <= pos) gi++;
        uint64_t end = size;
        if (gi < nr) { if (r[gi].off <= pos) { pos = r[gi].off + r[gi].size; continue; } end = r[gi].off; }
        for (uint64_t o = pos; o < end; o += CH) {
            size_t k = (size_t)(end - o < CH ? end - o : CH);
            if (nx_sec_read(&n, sec, o, buf, k)) goto fail;
            size_t z0 = 0; for (size_t q = 0; q < k; q++) z0 += !buf[q];
            gap += k; gap_zero += z0;
            if (z0 < k) { size_t cn = ZSTD_compress(zb, ZSTD_compressBound(k), buf, k, 9); if (!ZSTD_isError(cn)) gap_packed += cn; }
        }
        pos = end;
    }
    snprintf(out, cap,
             "{\"title_id\":\"%016llx\",\"name\":\"%s\",\"section_size\":%llu,\"data_off\":%llu,\"compressed\":%d,\"crypt_type\":%d,"
             "\"files\":%zu,\"file_bytes\":%llu,\"files_in_nup\":%zu,\"bytes_in_nup\":%llu,\"files_missing\":%zu,\"bytes_missing\":%llu,"
             "\"gap_bytes\":%llu,\"gap_zero\":%llu,\"gap_packed\":%llu,\"block_found\":%llu,\"block_missing\":%llu,\"block_missing_packed\":%llu,\"nup_blocks\":%zu}",
             (unsigned long long)t->title_id, "", (unsigned long long)size, (unsigned long long)S->data_off, S->compressed, S->crypt_type,
             nr, (unsigned long long)file_bytes, in_nup, (unsigned long long)in_nup_bytes, missing, (unsigned long long)missing_bytes,
             (unsigned long long)gap, (unsigned long long)gap_zero, (unsigned long long)gap_packed,
             (unsigned long long)blk_found, (unsigned long long)blk_missing, (unsigned long long)blk_packed, nblk);
    rc = 0;
fail:
    free(buf); free(zb); free(miss); free(blk); free(r); free(shas); nx_node_free(root);
    if (n_open) nx_nca_close(&n);
    if (z) nx_ncz_close(z);
    free(ts); if (c_open) nx_container_close(&c);
    return rc;
}

// How much of the base's RomFS section an update reuses, from its patch (BKTR) relocation table alone: the base ranges it reads
// (patch index 0) are in a .nup built with that update, inside the patched files. Reads only the NCA headers and the tables.
typedef struct { uint64_t a, b; } Span;
static int by_a(const void *x, const void *y) { const Span *p = x, *q = y; return p->a < q->a ? -1 : p->a > q->a; }

NXIMPORT_API int nximport_bktr_coverage(const char *base_file, const char *update_file, char *out, size_t cap) {
    NxContainer bc, uc; int bco = 0, uco = 0; NxTitle *bt = NULL, *ut = NULL; int nbt = 0, nut = 0;
    NxNca bn, un; int bno = 0, uno = 0; NxNcz *bz = NULL, *uz = NULL; Span *sp = NULL; int rc = -1;
    if (!nx_keys.loaded) { nx_err("keys not loaded"); return -1; }
    if (nx_container_open(&bc, base_file)) goto fail;
    bco = 1;
    if (nx_container_open(&uc, update_file)) goto fail;
    uco = 1;
    if (nx_container_titles(&bc, &bt, &nbt) || nx_container_titles(&uc, &ut, &nut)) goto fail;
    const NxTitle *b = NULL, *u = NULL;
    for (int i = 0; i < nbt; i++) if (bt[i].kind == 0 && bt[i].program[0]) { b = &bt[i]; break; }
    for (int i = 0; i < nut; i++) if (ut[i].kind == 1 && ut[i].program[0]) { u = &ut[i]; break; }
    if (!b) NX_FAIL("no base game in %s", base_file);
    if (!u) NX_FAIL("no update in %s", update_file);
    if ((b->title_id | 0x800) != u->title_id) NX_FAIL("the update %016llx isn't for the base %016llx", (unsigned long long)u->title_id, (unsigned long long)b->title_id);
    if (open_prog(&bn, b, &bz)) goto fail;
    bno = 1;
    if (open_prog(&un, u, &uz)) goto fail;
    uno = 1;
    int bs = nx_nca_find_section(&bn, NX_FS_ROMFS), us = nx_nca_find_section(&un, NX_FS_ROMFS);
    if (bs < 0 || us < 0) NX_FAIL("no RomFS in the base or the update");
    if (un.sec[us].crypt_type != 4) NX_FAIL("the update's RomFS isn't a patch of the base (it carries the whole game itself)");
    if (nx_nca_set_base(&un, us, &bn, bs)) goto fail;
    const NxBktr *k = un.sec[us].bktr;
    uint64_t from_base = 0, from_update = 0; size_t n = 0;
    if (!(sp = malloc(sizeof(Span) * (k->nr ? k->nr : 1)))) NX_FAIL("out of memory");
    for (uint32_t i = 0; i < k->nr; i++) {
        const NxReloc *x = &k->r[i]; uint64_t len = x->end - x->virt;
        if (x->patch == 0) { from_base += len; sp[n++] = (Span){ x->phys, x->phys + len }; } else from_update += len;
    }
    qsort(sp, n, sizeof(Span), by_a);
    uint64_t unique = 0, cur_a = 0, cur_b = 0; int open = 0;
    for (size_t i = 0; i < n; i++) {
        if (open && sp[i].a <= cur_b) { if (sp[i].b > cur_b) cur_b = sp[i].b; continue; }
        if (open) unique += cur_b - cur_a;
        cur_a = sp[i].a; cur_b = sp[i].b; open = 1;
    }
    if (open) unique += cur_b - cur_a;
    snprintf(out, cap,
             "{\"base_section\":%llu,\"update_section\":%llu,\"update_version\":%u,\"relocations\":%u,"
             "\"from_base\":%llu,\"from_update\":%llu,\"base_reused_unique\":%llu,\"base_compressed\":%d}",
             (unsigned long long)bn.sec[bs].size, (unsigned long long)un.sec[us].size, u->version, k->nr,
             (unsigned long long)from_base, (unsigned long long)from_update, (unsigned long long)unique, bn.sec[bs].compressed);
    rc = 0;
fail:
    free(sp);
    if (uno) nx_nca_close(&un);
    if (bno) nx_nca_close(&bn);
    if (uz) nx_ncz_close(uz);
    if (bz) nx_ncz_close(bz);
    free(bt); free(ut);
    if (uco) nx_container_close(&uc);
    if (bco) nx_container_close(&bc);
    return rc;
}
