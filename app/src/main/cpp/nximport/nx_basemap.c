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
#include <fcntl.h>
#include <pthread.h>
#include <unistd.h>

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

// ---------------------------------------------------------------- updates without the base file
// An index ("kmap") of one update U1, made from U1's file alone: the base ranges its patch reuses (R virt phys len: U1-section virt holds
// base bytes phys..phys+len) and where its patched RomFS's files sit (F off size path). A .nup built with U1 holds those files, so a later
// update U2 can read the base bytes it needs from the .nup: base offset → U1 offset (R) → file (F) → that file's bytes in the .nup.
// The app resolves F against a .nup into E lines (E virt size nup_off stored codec) and hands the result to the reader below.

static int vb_none(void *user, uint64_t off, void *buf, size_t len) {
    (void)user; (void)buf; (void)len;
    nx_err("reads base data at %llu", (unsigned long long)off);
    return -1;
}

static void put_paths(FILE *f, const NxNode *d, char *path, size_t plen) {
    for (int i = 0; i < d->nkids; i++) {
        const NxNode *k = d->kids[i];
        size_t l = strlen(k->name);
        if (plen + l + 2 >= 4096) continue;
        memcpy(path + plen, k->name, l); path[plen + l] = 0;
        if (k->is_dir) { path[plen + l] = '/'; path[plen + l + 1] = 0; put_paths(f, k, path, plen + l + 1); }
        else fprintf(f, "F %llu %llu %s\n", (unsigned long long)k->off, (unsigned long long)k->size, path);
    }
}

NXIMPORT_API int nximport_make_kmap(const char *update_file, const char *out_path) {
    NxContainer uc; int uco = 0; NxTitle *ut = NULL; int nut = 0; NxNca un; int uno = 0; NxNcz *uz = NULL; NxNode *root = NULL; FILE *f = NULL; int rc = -1;
    char *path = NULL;
    if (!nx_keys.loaded) { nx_err("keys not loaded"); return -1; }
    if (nx_container_open(&uc, update_file)) goto fail;
    uco = 1;
    if (nx_container_titles(&uc, &ut, &nut)) goto fail;
    const NxTitle *u = NULL;
    for (int i = 0; i < nut; i++) if (ut[i].kind == 1 && ut[i].program[0]) { u = &ut[i]; break; }
    if (!u) NX_FAIL("no update in %s", update_file);
    if (open_prog(&un, u, &uz)) goto fail;
    uno = 1;
    int us = nx_nca_find_section(&un, NX_FS_ROMFS);
    if (us < 0) NX_FAIL("the update has no RomFS");
    if (un.sec[us].crypt_type != 4) NX_FAIL("this update carries the whole game itself: a .nup built with it needs no base for it, and no index");
    if (nx_nca_set_vbase(&un, us, vb_none, NULL)) goto fail;
    if (!(root = nx_romfs_tree(&un, us))) {
        char why[600]; snprintf(why, sizeof why, "%s", nximport_last_error());
        NX_FAIL("the update's file list itself lies in the base's data (%s): an index can't be made from the update alone", why);
    }
    if (!(f = fopen(out_path, "w"))) NX_FAIL("can't write %s", out_path);
    fprintf(f, "KMAP 1\ntitle %016llx update %u size %llu\n", (unsigned long long)(u->title_id & ~0xFFFull), u->version, (unsigned long long)un.sec[us].size);
    const NxBktr *k = un.sec[us].bktr;
    for (uint32_t i = 0; i < k->nr; i++) if (!k->r[i].patch && k->r[i].end > k->r[i].virt)
        fprintf(f, "R %llu %llu %llu\n", (unsigned long long)k->r[i].virt, (unsigned long long)k->r[i].phys, (unsigned long long)(k->r[i].end - k->r[i].virt));
    if (!(path = malloc(4096))) NX_FAIL("out of memory");
    path[0] = 0;
    put_paths(f, root, path, 0);
    if (fclose(f)) { f = NULL; NX_FAIL("can't write %s", out_path); }
    f = NULL;
    rc = 0;
fail:
    if (f) fclose(f);
    free(path); nx_node_free(root);
    if (uno) nx_nca_close(&un);
    if (uz) nx_ncz_close(uz);
    free(ut); if (uco) nx_container_close(&uc);
    return rc;
}

typedef struct { uint64_t virt, phys, len; } KR;
typedef struct { uint64_t virt, size, noff, stored; int codec; } KE;
typedef struct { uint64_t a, b; const uint8_t *data; } KG;   // base bytes [a, b): data, or zeros when NULL
typedef struct {
    KR *r; size_t nr; KE *e; size_t ne; int fd;
    size_t *pmax;   // pmax[i]: of r[0..i] (sorted by phys), the one reaching furthest — so the range holding an offset is found however far back it starts
    uint8_t *cache; size_t ccap; uint64_t cache_off; int cached;   // the last zstd file, decompressed
    uint64_t tid; uint32_t ver;
    pthread_mutex_t mu;   // the writer reads with several threads: the cache is shared
    uint64_t guessed;     // base bytes the .nup doesn't hold, read as zeros (padding between files); the update's hash check confirms them
    KG *g; size_t ng; uint8_t *gbuf;   // the base's own bytes outside its files, saved when the base file was at hand (nximport_make_gaps): exact, not guessed
} VBase;
#define VB_GUESS_MAX (1ull << 20)   // more than this missing: not padding — the base file is needed

static int kr_by_phys(const void *a, const void *b) { const KR *x = a, *y = b; return x->phys < y->phys ? -1 : x->phys > y->phys; }
static int ke_by_virt(const void *a, const void *b) { const KE *x = a, *y = b; return x->virt < y->virt ? -1 : x->virt > y->virt; }

static void vb_free(VBase *v) {
    if (!v) return;
    free(v->r); free(v->e); free(v->cache); free(v->pmax); free(v->g); free(v->gbuf);
    if (v->fd >= 0) close(v->fd);
    pthread_mutex_destroy(&v->mu);
    free(v);
}

// The saved base bytes (nximport_make_gaps): "KGAP0001", the game's title id (u64), the record count (u64), then each record: offset (u64), length (u64),
// kind (u8: 0 zeros, 1 bytes) and, for kind 1, the bytes. All little-endian. Set by nximport_vbase_gaps before an index is loaded.
static char g_gaps[1024];
NXIMPORT_API void nximport_vbase_gaps(const char *path) { snprintf(g_gaps, sizeof g_gaps, "%s", path ? path : ""); }
static int kg_by_a(const void *a, const void *b) { const KG *x = a, *y = b; return x->a < y->a ? -1 : x->a > y->a; }
static void gaps_load(VBase *v, const char *path) {
    FILE *f = fopen(path, "rb"); if (!f) return;
    uint8_t h[24]; uint64_t tid, n; long sz;
    if (fread(h, 1, 24, f) != 24 || memcmp(h, "KGAP0001", 8)) goto out;
    memcpy(&tid, h + 8, 8); memcpy(&n, h + 16, 8);
    if ((v->tid && tid != v->tid) || n > (64u << 20)) goto out;
    if (fseek(f, 0, SEEK_END) || (sz = ftell(f)) < 24 || fseek(f, 24, SEEK_SET)) goto out;
    if (!(v->gbuf = malloc((size_t)sz)) || !(v->g = calloc(n ? (size_t)n : 1, sizeof(KG)))) goto bad;
    size_t used = 0;
    for (uint64_t i = 0; i < n; i++) {
        uint8_t r[17]; uint64_t a, len;
        if (fread(r, 1, 17, f) != 17) goto bad;
        memcpy(&a, r, 8); memcpy(&len, r + 8, 8);
        if (!len || a + len < a) goto bad;
        const uint8_t *d = NULL;
        if (r[16] == 1) { if (len > (uint64_t)sz || used + len > (uint64_t)sz || fread(v->gbuf + used, 1, (size_t)len, f) != len) goto bad; d = v->gbuf + used; used += (size_t)len; }
        else if (r[16] != 0) goto bad;
        v->g[v->ng++] = (KG){ a, a + len, d };
    }
    qsort(v->g, v->ng, sizeof(KG), kg_by_a);
    goto out;
bad:   // a damaged file: not used at all
    free(v->g); v->g = NULL; v->ng = 0; free(v->gbuf); v->gbuf = NULL;
out:
    fclose(f);
}
// How many bytes from off on the saved base bytes hold (at most len), copied to buf; 0 when off isn't among them
static size_t vb_gap(const VBase *v, uint64_t off, uint8_t *buf, size_t len) {
    size_t lo = 0, hi = v->ng;
    while (lo < hi) { size_t m = (lo + hi) / 2; if (v->g[m].a <= off) lo = m + 1; else hi = m; }
    if (!lo) return 0;
    const KG *g = &v->g[lo - 1];
    if (off >= g->b) return 0;
    size_t k = len; if (off + k > g->b) k = (size_t)(g->b - off);
    if (g->data) memcpy(buf, g->data + (off - g->a), k); else memset(buf, 0, k);
    return k;
}

// the resolved index (R and E lines) and the .nup it points into
static VBase *vb_load(const char *resolved, const char *nup) {
    VBase *v = calloc(1, sizeof *v); FILE *f = NULL; char line[4400]; size_t rc = 0, ec = 0;
    if (!v) { nx_err("out of memory"); return NULL; }
    v->fd = -1;
    pthread_mutex_init(&v->mu, NULL);
    if (!(f = fopen(resolved, "r"))) { nx_err("can't read the index %s", resolved); goto fail; }
    while (fgets(line, sizeof line, f)) {
        unsigned long long a, b, c, d; int cd;
        if (line[0] == 'R' && sscanf(line + 1, "%llu %llu %llu", &a, &b, &c) == 3) {
            if (v->nr == rc) { rc = rc ? rc * 2 : 4096; v->r = realloc(v->r, rc * sizeof(KR)); }
            v->r[v->nr++] = (KR){ a, b, c };
        } else if (line[0] == 'E' && sscanf(line + 1, "%llu %llu %llu %llu %d", &a, &b, &c, &d, &cd) == 5) {
            if (v->ne == ec) { ec = ec ? ec * 2 : 1024; v->e = realloc(v->e, ec * sizeof(KE)); }
            v->e[v->ne++] = (KE){ a, b, c, d, cd };
        } else if (!strncmp(line, "title ", 6)) {
            unsigned long long t; unsigned u;
            if (sscanf(line + 6, "%llx update %u", &t, &u) == 2) { v->tid = t; v->ver = u; }
        }
    }
    fclose(f); f = NULL;
    if (!v->nr || !v->ne) { nx_err("the index is empty"); goto fail; }
    qsort(v->r, v->nr, sizeof(KR), kr_by_phys);
    qsort(v->e, v->ne, sizeof(KE), ke_by_virt);
    if (!(v->pmax = malloc(v->nr * sizeof(size_t)))) { nx_err("out of memory"); goto fail; }
    for (size_t i = 0; i < v->nr; i++) {
        size_t best = i ? v->pmax[i - 1] : 0;
        v->pmax[i] = (!i || v->r[i].phys + v->r[i].len > v->r[best].phys + v->r[best].len) ? i : best;
    }
    if ((v->fd = open(nup, O_RDONLY)) < 0) { nx_err("can't open %s", nup); goto fail; }
    if (g_gaps[0]) gaps_load(v, g_gaps);   // a missing or unusable file only means guessing as before
    return v;
fail:
    if (f) fclose(f);
    vb_free(v);
    return NULL;
}

static const KE *vb_find_e(const VBase *v, uint64_t virt);

// a KR whose base range holds off, preferring one whose bytes are inside a file of the .nup; NULL when none holds it
static const KR *vb_find_r(const VBase *v, uint64_t off) {
    size_t lo = 0, hi = v->nr;
    while (lo < hi) { size_t m = (lo + hi) / 2; if (v->r[m].phys <= off) lo = m + 1; else hi = m; }
    if (!lo) return NULL;
    const KR *far = &v->r[v->pmax[lo - 1]];
    if (off >= far->phys + far->len) return NULL;   // nothing that starts at or before off reaches it
    if (vb_find_e(v, far->virt + (off - far->phys))) return far;
    // the furthest-reaching one lands between files: another range over off may land inside one
    for (size_t i = lo; i > 0 && lo - i < 100000; i--) {
        const KR *x = &v->r[i - 1];
        if (off < x->phys + x->len && vb_find_e(v, x->virt + (off - x->phys))) return x;
        if (v->r[v->pmax[i - 1]].phys + v->r[v->pmax[i - 1]].len <= off) break;   // nothing further back reaches off
    }
    return far;
}

static const KE *vb_find_e(const VBase *v, uint64_t virt) {
    size_t lo = 0, hi = v->ne;
    while (lo < hi) { size_t m = (lo + hi) / 2; if (v->e[m].virt <= virt) lo = m + 1; else hi = m; }
    if (!lo) return NULL;
    const KE *e = &v->e[lo - 1];
    return virt < e->virt + e->size ? e : NULL;
}

static int vb_read(void *user, uint64_t off, void *out, size_t len) {
    VBase *v = user; uint8_t *buf = out;
    while (len) {
        const KR *r = vb_find_r(v, off);
        if (!r) {   // base data the old update didn't reuse: the saved base bytes, else a few bytes of padding at most (zeros, checked by the update's hashes)
            size_t got = vb_gap(v, off, buf, len);
            if (got) { buf += got; off += got; len -= got; continue; }
            size_t k = len;
            { size_t lo = 0, hi = v->nr; while (lo < hi) { size_t m = (lo + hi) / 2; if (v->r[m].phys <= off) lo = m + 1; else hi = m; }
              if (lo < v->nr && v->r[lo].phys - off < k) k = (size_t)(v->r[lo].phys - off); }
            { size_t lo = 0, hi = v->ng; while (lo < hi) { size_t m = (lo + hi) / 2; if (v->g[m].a <= off) lo = m + 1; else hi = m; }
              if (lo < v->ng && v->g[lo].a - off < k) k = (size_t)(v->g[lo].a - off); }
            pthread_mutex_lock(&v->mu); v->guessed += k; uint64_t g = v->guessed; pthread_mutex_unlock(&v->mu);
            if (g > VB_GUESS_MAX) { nx_err("this update needs base data (at %llu) that the .nup doesn't have: the base game file is needed", (unsigned long long)off); return -1; }
            memset(buf, 0, k); buf += k; off += k; len -= k; continue;
        }
        uint64_t virt = r->virt + (off - r->phys);
        size_t k = len; if (off + k > r->phys + r->len) k = (size_t)(r->phys + r->len - off);
        size_t done = 0;
        while (done < k) {
            const KE *e = vb_find_e(v, virt + done);
            if (!e) {   // between the old update's files: the saved base bytes, else padding (zeros), up to the next file
                size_t got = vb_gap(v, off + done, buf + done, k - done);
                if (got) { done += got; continue; }
                size_t m = k - done;
                { size_t lo = 0, hi = v->ne; while (lo < hi) { size_t q = (lo + hi) / 2; if (v->e[q].virt <= virt + done) lo = q + 1; else hi = q; }
                  if (lo < v->ne && v->e[lo].virt - (virt + done) < m) m = (size_t)(v->e[lo].virt - (virt + done)); }
                { uint64_t bo = off + done; size_t lo = 0, hi = v->ng; while (lo < hi) { size_t q = (lo + hi) / 2; if (v->g[q].a <= bo) lo = q + 1; else hi = q; }
                  if (lo < v->ng && v->g[lo].a - bo < m) m = (size_t)(v->g[lo].a - bo); }
                pthread_mutex_lock(&v->mu); v->guessed += m; uint64_t g = v->guessed; pthread_mutex_unlock(&v->mu);
                if (g > VB_GUESS_MAX) { nx_err("this update needs base data (at %llu) that the .nup doesn't hold in a file: the base game file is needed", (unsigned long long)(off + done)); return -1; }
                memset(buf + done, 0, m); done += m; continue;
            }
            uint64_t in = virt + done - e->virt;
            size_t m = k - done; if (in + m > e->size) m = (size_t)(e->size - in);
            if (e->codec == 0) {
                if (nx_pread_all(v->fd, buf + done, m, e->noff + in)) { nx_err("can't read the .nup"); return -1; }
            } else {
                pthread_mutex_lock(&v->mu);
                if (!v->cached || v->cache_off != e->noff) {
                    int bad = 0; uint8_t *z = NULL;
                    if (e->size > (512ull << 20)) { nx_err("a compressed file in the .nup is too big"); bad = 1; }
                    if (!bad && !(z = malloc((size_t)e->stored))) { nx_err("out of memory"); bad = 1; }
                    if (!bad && v->ccap < e->size) { free(v->cache); v->ccap = (size_t)e->size; if (!(v->cache = malloc(v->ccap))) { v->ccap = 0; nx_err("out of memory"); bad = 1; } }
                    if (!bad && nx_pread_all(v->fd, z, (size_t)e->stored, e->noff)) { nx_err("can't read the .nup"); bad = 1; }
                    if (!bad) { size_t got = ZSTD_decompress(v->cache, (size_t)e->size, z, (size_t)e->stored); if (ZSTD_isError(got) || got != e->size) { nx_err("a file in the .nup doesn't decompress"); bad = 1; } }
                    free(z);
                    v->cached = !bad; v->cache_off = e->noff;
                    if (bad) { pthread_mutex_unlock(&v->mu); return -1; }
                }
                memcpy(buf + done, v->cache + in, m);
                pthread_mutex_unlock(&v->mu);
            }
            done += m;
        }
        buf += k; off += k; len -= k;
    }
    return 0;
}

// the writer's virtual base (nximport.c): set before nximport_write_nup, cleared after
static VBase *g_vbase;
NXIMPORT_API int nximport_set_vbase(const char *resolved, const char *nup) {
    vb_free(g_vbase); g_vbase = NULL;
    if (!resolved || !*resolved) return 0;
    return (g_vbase = vb_load(resolved, nup)) ? 0 : -1;
}
int nx_vbase_attach(NxNca *pn, int ro, uint64_t base_tid) {
    if (!g_vbase) return 1;   // none set: the caller's own error
    if (g_vbase->tid && g_vbase->tid != (base_tid & ~0xFFFull)) { nx_err("the index is for another game"); return -1; }
    return nx_nca_set_vbase(pn, ro, vb_read, g_vbase);
}

// before building: does the .nup hold every base byte update U2 reads? {"need", "missing"} in bytes
NXIMPORT_API int nximport_vbase_check(const char *update_file, const char *resolved, const char *nup, char *out, size_t cap) {
    NxContainer uc; int uco = 0; NxTitle *ut = NULL; int nut = 0; NxNca un; int uno = 0; NxNcz *uz = NULL; VBase *v = NULL; Span *cov = NULL; size_t nc = 0, ccap = 0; int rc = -1;
    Span *gap = NULL; size_t ng = 0, gcap = 0;   // the missing parts, in the update's own (patched) offsets: where the guessed zeros land
    if (!nx_keys.loaded) { nx_err("keys not loaded"); return -1; }
    if (!(v = vb_load(resolved, nup))) return -1;
    // what the .nup holds, in base offsets: each R range, cut to the parts of it inside a file of the .nup
    for (size_t i = 0; i < v->nr; i++) {
        uint64_t a = v->r[i].virt, end = a + v->r[i].len;
        while (a < end) {
            const KE *e = vb_find_e(v, a);
            uint64_t b2;
            if (!e) {   // skip to the next file start
                size_t lo = 0, hi = v->ne; while (lo < hi) { size_t m = (lo + hi) / 2; if (v->e[m].virt <= a) lo = m + 1; else hi = m; }
                if (lo >= v->ne) break;
                a = v->e[lo].virt; continue;
            }
            b2 = e->virt + e->size < end ? e->virt + e->size : end;
            if (nc == ccap) { ccap = ccap ? ccap * 2 : 4096; cov = realloc(cov, ccap * sizeof(Span)); }
            cov[nc++] = (Span){ v->r[i].phys + (a - v->r[i].virt), v->r[i].phys + (b2 - v->r[i].virt) };
            a = b2;
        }
    }
    for (size_t i = 0; i < v->ng; i++) {   // the saved base bytes count as held
        if (nc == ccap) { ccap = ccap ? ccap * 2 : 4096; cov = realloc(cov, ccap * sizeof(Span)); }
        cov[nc++] = (Span){ v->g[i].a, v->g[i].b };
    }
    qsort(cov, nc, sizeof(Span), by_a);
    { size_t w = 0; for (size_t i = 0; i < nc; i++) { if (w && cov[i].a <= cov[w - 1].b) { if (cov[i].b > cov[w - 1].b) cov[w - 1].b = cov[i].b; } else cov[w++] = cov[i]; } nc = w; }
    if (nx_container_open(&uc, update_file)) goto fail;
    uco = 1;
    if (nx_container_titles(&uc, &ut, &nut)) goto fail;
    const NxTitle *u = NULL;
    for (int i = 0; i < nut; i++) if (ut[i].kind == 1 && ut[i].program[0]) { u = &ut[i]; break; }
    if (!u) NX_FAIL("no update in %s", update_file);
    if (v->tid && v->tid != (u->title_id & ~0xFFFull)) NX_FAIL("the update is for another game than the .nup");
    if (open_prog(&un, u, &uz)) goto fail;
    uno = 1;
    int us = nx_nca_find_section(&un, NX_FS_ROMFS);
    uint64_t need = 0, missing = 0;
#define GAP_ADD(va, len_) do { if (ng == gcap) { gcap = gcap ? gcap * 2 : 256; Span *g2 = realloc(gap, gcap * sizeof(Span)); if (!g2) NX_FAIL("out of memory"); gap = g2; } \
                               gap[ng++] = (Span){ (va), (va) + (len_) }; } while (0)
    int guess_ok = -1; char guess_why[400] = "";
    if (us >= 0 && un.sec[us].crypt_type == 4) {
        if (nx_nca_set_vbase(&un, us, vb_none, NULL)) goto fail;
        const NxBktr *k = un.sec[us].bktr;
        for (uint32_t i = 0; i < k->nr; i++) {
            if (k->r[i].patch || k->r[i].end <= k->r[i].virt) continue;
            uint64_t a = k->r[i].phys, b = a + (k->r[i].end - k->r[i].virt);
            need += b - a;
            // the part of [a, b) no covered span holds
            size_t lo = 0, hi = nc; while (lo < hi) { size_t m = (lo + hi) / 2; if (cov[m].b <= a) lo = m + 1; else hi = m; }
            uint64_t p = a;
            uint64_t va = k->r[i].virt;
            for (size_t j = lo; j < nc && cov[j].a < b && p < b; j++) {
                if (cov[j].a > p) { missing += cov[j].a - p; GAP_ADD(va + (p - a), cov[j].a - p); }
                if (cov[j].b > p) p = cov[j].b;
            }
            if (p < b) { missing += b - p; GAP_ADD(va + (p - a), b - p); }
        }
        // A little missing is read as zeros while building. Check that guess now, before the long build: read just the update's data blocks that hold
        // those bytes, through the same reader, against the update's own hashes. A wrong guess is then known in seconds, and nothing has been written.
        if (missing && missing <= VB_GUESS_MAX) {
            uint8_t *buf = malloc(1 << 20);
            if (!buf) NX_FAIL("out of memory");
            guess_ok = 1;
            if (nx_nca_set_vbase(&un, us, vb_read, v) || nx_sec_verify(&un, us, "the update")) guess_ok = 0;
            for (size_t g = 0; guess_ok && g < ng; g++)
                for (uint64_t o = gap[g].a; o < gap[g].b; ) {
                    size_t n = (size_t)(gap[g].b - o < (1u << 20) ? gap[g].b - o : (1u << 20));
                    if (nx_sec_read(&un, us, o, buf, n)) { guess_ok = 0; break; }
                    o += n;
                }
            if (!guess_ok) snprintf(guess_why, sizeof guess_why, "%s", nximport_last_error());
            free(buf);
        }
    }
#undef GAP_ADD
    { char why[480] = ""; size_t w = 0;   // the reason, JSON-escaped
      for (const char *c = guess_why; *c && w + 3 < sizeof why; c++) { if (*c == '"' || *c == '\\') why[w++] = '\\'; why[w++] = (unsigned char)*c < 0x20 ? ' ' : *c; }
        snprintf(out, cap, "{\"need\":%llu,\"missing\":%llu,\"guess_ok\":%d,\"guess_why\":\"%s\",\"saved\":%d,\"update_version\":%u,\"index_version\":%u}",
               (unsigned long long)need, (unsigned long long)missing, guess_ok, why, v->ng > 0, u->version, v->ver); }
    rc = 0;
fail:
    free(gap); free(cov);
    if (uno) nx_nca_close(&un);   // before the index it may read through
    uno = 0; vb_free(v);
    if (uz) nx_ncz_close(uz);
    free(ut); if (uco) nx_container_close(&uc);
    return rc;
}

// Kumquat: the base game's own bytes outside its files — its RomFS header and file tables, the padding between files and, when not too large, the hash
// levels — saved while the base file is at hand, for later updates without it (vb_gap). Zero runs are recorded, not stored. They are game data: the app
// keeps them in its own internal storage only, never next to the indexes (which hold none). {"bytes": stored bytes, "records": n} or -1
#define GAP_PIECE 512
// The records for spans [a, b) of a source read through rd: runs of 512-byte pieces, all-zero runs as kind 0 (no bytes), the rest as kind 1 with their bytes
typedef struct { NxNca *n; int s; } GapNca;
static int gap_nca_read(void *u, uint64_t off, void *buf, size_t len) { GapNca *g = u; return nx_sec_read(g->n, g->s, off, buf, len); }
static int gaps_write(FILE *f, int (*rd)(void *, uint64_t, void *, size_t), void *u, uint64_t tid, const Span *gp, size_t ng, uint64_t *stored, uint64_t *records) {
    uint8_t *buf = malloc(1 << 20); uint64_t cnt = 0;
    if (!buf) { nx_err("out of memory"); return -1; }
    *stored = *records = 0;
    fwrite("KGAP0001", 1, 8, f); fwrite(&tid, 8, 1, f); fwrite(&cnt, 8, 1, f);   // the count is written at the end
    for (size_t g = 0; g < ng; g++) {
        uint64_t run_a = gp[g].a, run_len = 0; int run_kind = -1; long run_pos = 0;
        for (uint64_t o = gp[g].a; o < gp[g].b; ) {
            size_t k = (size_t)(gp[g].b - o < (1u << 20) ? gp[g].b - o : (1u << 20));
            if (rd(u, o, buf, k)) { free(buf); return -1; }
            for (size_t q = 0; q < k; q += GAP_PIECE) {
                size_t m = k - q < GAP_PIECE ? k - q : GAP_PIECE; int kind = 0;
                for (size_t x = 0; x < m; x++) if (buf[q + x]) { kind = 1; break; }
                if (kind != run_kind) {   // close the run, open the next
                    if (run_kind == 1) { long end = ftell(f); fseek(f, run_pos, SEEK_SET); fwrite(&run_len, 8, 1, f); fseek(f, end, SEEK_SET); *stored += run_len; (*records)++; }
                    else if (run_kind == 0) { uint8_t zk = 0; fwrite(&run_a, 8, 1, f); fwrite(&run_len, 8, 1, f); fwrite(&zk, 1, 1, f); (*records)++; }
                    if (run_kind >= 0) run_a += run_len;
                    run_kind = kind; run_len = 0;
                    if (kind == 1) { uint8_t bk = 1; fwrite(&run_a, 8, 1, f); run_pos = ftell(f); fwrite(&run_len, 8, 1, f); fwrite(&bk, 1, 1, f); }
                }
                if (kind == 1) fwrite(buf + q, 1, m, f);
                run_len += m;
            }
            o += k;
        }
        if (run_kind == 1) { long end = ftell(f); fseek(f, run_pos, SEEK_SET); fwrite(&run_len, 8, 1, f); fseek(f, end, SEEK_SET); *stored += run_len; (*records)++; }
        else if (run_kind == 0) { uint8_t zk = 0; fwrite(&run_a, 8, 1, f); fwrite(&run_len, 8, 1, f); fwrite(&zk, 1, 1, f); (*records)++; }
    }
    fseek(f, 16, SEEK_SET); fwrite(records, 8, 1, f); fseek(f, 0, SEEK_END);
    free(buf);
    return ferror(f) ? (nx_err("can't write the saved base bytes"), -1) : 0;
}
NXIMPORT_API int nximport_make_gaps(const char *base_file, const char *out_path, char *out, size_t cap) {
    NxContainer c; int co = 0; NxTitle *ts = NULL; int nt = 0; NxNca n; int no = 0; NxNcz *z = NULL; NxNode *root = NULL;
    Rng *r = NULL; size_t nr = 0, rcap = 0; Span *gp = NULL; size_t ng = 0, gcap = 0; FILE *f = NULL; int rc = -1;
    uint64_t stored = 0, records = 0;
    if (!nx_keys.loaded) { nx_err("keys not loaded"); return -1; }
    if (nx_container_open(&c, base_file)) goto fail;
    co = 1;
    if (nx_container_titles(&c, &ts, &nt)) goto fail;
    const NxTitle *t = NULL;
    for (int i = 0; i < nt; i++) if (ts[i].kind == 0 && ts[i].program[0]) { t = &ts[i]; break; }
    if (!t) NX_FAIL("no base game in %s", base_file);
    if (open_prog(&n, t, &z)) goto fail;
    no = 1;
    int s = nx_nca_find_section(&n, NX_FS_ROMFS);
    if (s < 0) NX_FAIL("the base game has no RomFS");
    if (n.sec[s].crypt_type == 4) NX_FAIL("the base game's RomFS is a patch");
    if (!(root = nx_romfs_tree(&n, s))) goto fail;
    collect(root, &r, &nr, &rcap);
    qsort(r, nr, sizeof(Rng), by_off);
    // the gaps: the section minus its files; the hash levels before the data only when they're not large
    uint64_t size = n.sec[s].size, from = n.sec[s].data_off <= (64ull << 20) ? 0 : n.sec[s].data_off, p = from;
    for (size_t i = 0; i <= nr; i++) {
        uint64_t a = i < nr ? r[i].off : size, b = i < nr ? r[i].off + r[i].size : size;
        if (a > size) a = size;
        if (a > p) { if (ng == gcap) { gcap = gcap ? gcap * 2 : 1024; Span *g2 = realloc(gp, gcap * sizeof(Span)); if (!g2) NX_FAIL("out of memory"); gp = g2; } gp[ng++] = (Span){ p, a }; }
        if (b > p) p = b;
    }
    if (!(f = fopen(out_path, "wb"))) NX_FAIL("can't write %s", out_path);
    uint64_t tid = t->title_id & ~0xFFFull;
    if (gaps_write(f, gap_nca_read, &(GapNca){ &n, s }, tid, gp, ng, &stored, &records)) goto fail;
    if (ferror(f) | fclose(f)) { f = NULL; NX_FAIL("can't write %s", out_path); }
    f = NULL;
    snprintf(out, cap, "{\"bytes\":%llu,\"records\":%llu,\"title\":\"%016llx\"}", (unsigned long long)stored, (unsigned long long)records, (unsigned long long)tid);
    rc = 0;
fail:
    if (f) { fclose(f); remove(out_path); }
    free(gp); free(r); nx_node_free(root);
    if (no) nx_nca_close(&n);
    if (z) nx_ncz_close(z);
    free(ts); if (co) nx_container_close(&c);
    return rc;
}
