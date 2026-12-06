// Host test of the saved base bytes (nx_basemap.c): written, loaded and read back, in pieces and through the virtual base reader. Build from the repo root:
//   gcc -w -DZSTD_DISABLE_ASM -Iapp/src/main/cpp/nximport -Iapp/src/main/cpp/third_party/zstd -Iapp/src/main/cpp/third_party/zstd/common -Iapp/src/main/cpp/third_party/stb \
//       -o /tmp/test_base_gaps tools/test_base_gaps.c $(ls app/src/main/cpp/nximport/*.c | grep -v nx_basemap) $(find app/src/main/cpp/third_party/zstd -name "*.c") -lz -lpthread -lm && /tmp/test_base_gaps
#include "../app/src/main/cpp/nximport/nx_basemap.c"
#include <assert.h>
static uint8_t SRC[3u << 20];
static int mem_read(void *u, uint64_t off, void *buf, size_t len) { (void)u; memcpy(buf, SRC + off, len); return 0; }
int main(void) {
    srand(7);
    for (size_t i = 0; i < sizeof SRC; i++) SRC[i] = (uint8_t)rand();
    memset(SRC + 5000, 0, 70000);          // a zero run inside a span, not 512-aligned
    memset(SRC + 2000000, 0, 600000);      // a long zero run across a 1 MB read
    SRC[2300001] = 9;                      // one stray byte in it
    Span sp[] = { {100, 1200}, {3000, 90000}, {1900000, 3u << 20} };
    FILE *f = fopen("/tmp/test_base_gaps.kgap", "wb"); uint64_t st, rec;
    assert(!gaps_write(f, mem_read, NULL, 0x0100ABCD00000000ull, sp, 3, &st, &rec)); fclose(f);
    VBase v; memset(&v, 0, sizeof v); v.tid = 0x0100ABCD00000000ull; pthread_mutex_init(&v.mu, NULL);
    gaps_load(&v, "/tmp/test_base_gaps.kgap"); assert(v.ng == rec && v.ng > 3);
    printf("stored %llu of %llu bytes in %llu records\n", (unsigned long long)st, (unsigned long long)(1100 + 87000 + (3u<<20) - 1900000), (unsigned long long)rec);
    static uint8_t b[3u << 20];
    for (int s = 0; s < 3; s++) {   // every span reads back exactly, in odd-sized pieces
        for (uint64_t o = sp[s].a; o < sp[s].b; ) {
            size_t want = (size_t)(sp[s].b - o < 77777 ? sp[s].b - o : 77777), got = 0;
            while (got < want) { size_t k = vb_gap(&v, o + got, b + got, want - got); assert(k); got += k; }
            assert(!memcmp(b, SRC + o, want)); o += want;
        }
    }
    // through vb_read (no index ranges): saved spans exact, the rest guessed as zeros and counted
    memset(b, 0xEE, 1500);
    assert(!vb_read(&v, 0, b, 1500));
    for (int i = 0; i < 100; i++) assert(b[i] == 0);
    assert(!memcmp(b + 100, SRC + 100, 1100));
    for (int i = 1200; i < 1500; i++) assert(b[i] == 0);
    assert(v.guessed == 400);
    puts("gaps round trip ok"); return 0;
}
