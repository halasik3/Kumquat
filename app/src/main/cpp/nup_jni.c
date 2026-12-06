// JNI for NSZ Tool's NUP tab: Peanuts Native's importer (nximport/, MIT) makes one .nup of a game's NSP/NSZ/XCI/XCZ dumps,
// with the zstd writer added here (nximport_set_compress). Progress is polled (nupProgress), not called back, so the writer's thread never touches the JVM.
#include <jni.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <pthread.h>
#include "nximport/nximport.h"

static pthread_mutex_t mu = PTHREAD_MUTEX_INITIALIZER;
static char p_step[128];
static long long p_done, p_total;

static void on_progress(void *user, const char *step, long long done, long long total) {
    (void)user;
    pthread_mutex_lock(&mu);
    snprintf(p_step, sizeof p_step, "%s", step ? step : "");
    p_done = done; p_total = total;
    pthread_mutex_unlock(&mu);
}

static jstring js(JNIEnv *env, const char *s) { return (*env)->NewStringUTF(env, s ? s : ""); }

// JSON string escaping for names from NACPs
static void jesc(char *out, size_t cap, const char *s) {
    size_t o = 0;
    for (; *s && o + 7 < cap; s++) {
        unsigned char c = (unsigned char)*s;
        if (c == '"' || c == '\\') { out[o++] = '\\'; out[o++] = (char)c; }
        else if (c < 0x20) o += (size_t)snprintf(out + o, cap - o, "\\u%04x", c);
        else out[o++] = (char)c;
    }
    out[o] = 0;
}

JNIEXPORT jstring JNICALL Java_com_nszconverter_nup_NupNative_loadKeys(JNIEnv *env, jclass cls, jstring path) {
    (void)cls; const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    int rc = nximport_keys(p);
    (*env)->ReleaseStringUTFChars(env, path, p);
    return js(env, rc ? nximport_last_error() : "");
}

// [{"title_id","app_id","kind","version","name","publisher","size","unpack"}...] or {"error": ...}
JNIEXPORT jstring JNICALL Java_com_nszconverter_nup_NupNative_probe(JNIEnv *env, jclass cls, jstring path) {
    (void)cls; const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    NxImportInfo info[64]; int n = 0;
    int rc = nximport_probe(p, info, 64, &n);
    (*env)->ReleaseStringUTFChars(env, path, p);
    if (rc) {
        char e[1200], o[1300]; jesc(e, sizeof e, nximport_last_error());
        snprintf(o, sizeof o, "{\"error\":\"%s\"}", e);
        return js(env, o);
    }
    size_t cap = 256 + (size_t)n * 1400; char *o = malloc(cap); size_t at = 0;
    if (!o) return js(env, "{\"error\":\"out of memory\"}");
    at += (size_t)snprintf(o + at, cap - at, "[");
    for (int i = 0; i < n && i < 64; i++) {
        char nm[600], pub[600], dv[40]; jesc(nm, sizeof nm, info[i].name); jesc(pub, sizeof pub, info[i].publisher); jesc(dv, sizeof dv, info[i].display_version);
        at += (size_t)snprintf(o + at, cap - at, "%s{\"title_id\":\"%s\",\"app_id\":\"%s\",\"kind\":%d,\"version\":%u,\"name\":\"%s\",\"publisher\":\"%s\",\"size\":%llu,\"unpack\":%llu,\"display_version\":\"%s\",\"required\":%u}",
                               i ? "," : "", info[i].title_id, info[i].app_id, info[i].kind, info[i].version, nm, pub, info[i].size, info[i].unpack, dv, info[i].required);
    }
    snprintf(o + at, cap - at, "]");
    jstring r = js(env, o); free(o); return r;
}

// A title's icon (its control data's JPEG) as a PNG at outPng: "" on success, else the reason. titleId "" = the first title with one.
JNIEXPORT jstring JNICALL Java_com_nszconverter_nup_NupNative_icon(JNIEnv *env, jclass cls, jstring path, jstring tid, jstring out) {
    (void)cls;
    const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    const char *t = (*env)->GetStringUTFChars(env, tid, NULL);
    const char *o = (*env)->GetStringUTFChars(env, out, NULL);
    int rc = nximport_icon(p, t, o);
    (*env)->ReleaseStringUTFChars(env, path, p); (*env)->ReleaseStringUTFChars(env, tid, t); (*env)->ReleaseStringUTFChars(env, out, o);
    return js(env, rc ? nximport_last_error() : "");
}

// Kumquat: updates without the base file — an update's index, the writer's virtual base, the coverage check
JNIEXPORT jstring JNICALL Java_com_nszconverter_nup_NupNative_makeKmap(JNIEnv *env, jclass cls, jstring upd, jstring out) {
    (void)cls;
    const char *u = (*env)->GetStringUTFChars(env, upd, NULL), *o = (*env)->GetStringUTFChars(env, out, NULL);
    int rc = nximport_make_kmap(u, o);
    (*env)->ReleaseStringUTFChars(env, upd, u); (*env)->ReleaseStringUTFChars(env, out, o);
    return js(env, rc ? nximport_last_error() : "");
}
JNIEXPORT jstring JNICALL Java_com_nszconverter_nup_NupNative_setVbase(JNIEnv *env, jclass cls, jstring resolved, jstring nup) {
    (void)cls;
    const char *r = (*env)->GetStringUTFChars(env, resolved, NULL), *n = (*env)->GetStringUTFChars(env, nup, NULL);
    int rc = nximport_set_vbase(r, n);
    (*env)->ReleaseStringUTFChars(env, resolved, r); (*env)->ReleaseStringUTFChars(env, nup, n);
    return js(env, rc ? nximport_last_error() : "");
}
JNIEXPORT jstring JNICALL Java_com_nszconverter_nup_NupNative_vbaseCheck(JNIEnv *env, jclass cls, jstring upd, jstring resolved, jstring nup) {
    (void)cls;
    const char *u = (*env)->GetStringUTFChars(env, upd, NULL), *r = (*env)->GetStringUTFChars(env, resolved, NULL), *n = (*env)->GetStringUTFChars(env, nup, NULL);
    char o[1400];
    int rc = nximport_vbase_check(u, r, n, o, sizeof o);
    (*env)->ReleaseStringUTFChars(env, upd, u); (*env)->ReleaseStringUTFChars(env, resolved, r); (*env)->ReleaseStringUTFChars(env, nup, n);
    if (rc) { char e[400]; jesc(e, sizeof e, nximport_last_error()); snprintf(o, sizeof o, "{\"error\":\"%s\"}", e); }
    return js(env, o);
}

// Kumquat: the base's own bytes outside its files, saved for later updates without the base file: JSON, or {"error": ...}
JNIEXPORT jstring JNICALL Java_com_nszconverter_nup_NupNative_makeGaps(JNIEnv *env, jclass cls, jstring base, jstring out) {
    (void)cls;
    const char *b = (*env)->GetStringUTFChars(env, base, NULL), *p = (*env)->GetStringUTFChars(env, out, NULL);
    char o[512];
    int rc = nximport_make_gaps(b, p, o, sizeof o);
    (*env)->ReleaseStringUTFChars(env, base, b); (*env)->ReleaseStringUTFChars(env, out, p);
    if (rc) { char e[400]; jesc(e, sizeof e, nximport_last_error()); snprintf(o, sizeof o, "{\"error\":\"%s\"}", e); }
    return js(env, o);
}
JNIEXPORT void JNICALL Java_com_nszconverter_nup_NupNative_vbaseGaps(JNIEnv *env, jclass cls, jstring path) {
    (void)cls;
    const char *p = (*env)->GetStringUTFChars(env, path, NULL);
    nximport_vbase_gaps(p);
    (*env)->ReleaseStringUTFChars(env, path, p);
}

// Kumquat: an update's reuse of its base (nx_basemap.c): JSON, or {"error": ...}
JNIEXPORT jstring JNICALL Java_com_nszconverter_nup_NupNative_bktrCoverage(JNIEnv *env, jclass cls, jstring base, jstring upd) {
    (void)cls;
    const char *b = (*env)->GetStringUTFChars(env, base, NULL);
    const char *u = (*env)->GetStringUTFChars(env, upd, NULL);
    char o[1024];
    int rc = nximport_bktr_coverage(b, u, o, sizeof o);
    (*env)->ReleaseStringUTFChars(env, base, b); (*env)->ReleaseStringUTFChars(env, upd, u);
    if (rc) { char e[700]; jesc(e, sizeof e, nximport_last_error()); snprintf(o, sizeof o, "{\"error\":\"%s\"}", e); }
    return js(env, o);
}

// Kumquat: the updates-without-the-base check (nx_basemap.c): its JSON, or {"error": ...}
JNIEXPORT jstring JNICALL Java_com_nszconverter_nup_NupNative_basemapCheck(JNIEnv *env, jclass cls, jstring base, jstring shas, jstring blocks) {
    (void)cls;
    const char *b = (*env)->GetStringUTFChars(env, base, NULL);
    const char *s = (*env)->GetStringUTFChars(env, shas, NULL);
    const char *k = (*env)->GetStringUTFChars(env, blocks, NULL);
    char o[2048];
    on_progress(NULL, "basemap/files", 0, 0);
    int rc = nximport_basemap_check(b, s, k, o, sizeof o, on_progress, NULL);
    on_progress(NULL, "", 0, 0);
    (*env)->ReleaseStringUTFChars(env, base, b); (*env)->ReleaseStringUTFChars(env, shas, s); (*env)->ReleaseStringUTFChars(env, blocks, k);
    if (rc) { char e[1200]; jesc(e, sizeof e, nximport_last_error()); snprintf(o, sizeof o, "{\"error\":\"%s\"}", e); }
    return js(env, o);
}

// "" on success, else the reason
JNIEXPORT jstring JNICALL Java_com_nszconverter_nup_NupNative_writeNup(JNIEnv *env, jclass cls, jstring out, jobjectArray inputs, jstring base_tid,
                                                                      jboolean keep_base, jint level, jlong cap, jint threads, jstring tmpdir) {
    (void)cls;
    int n = (*env)->GetArrayLength(env, inputs);
    const char **in = calloc((size_t)n + 1, sizeof *in); jstring *refs = calloc((size_t)n + 1, sizeof *refs);
    if (!in || !refs) { free(in); free(refs); return js(env, "out of memory"); }
    for (int i = 0; i < n; i++) { refs[i] = (jstring)(*env)->GetObjectArrayElement(env, inputs, i); in[i] = (*env)->GetStringUTFChars(env, refs[i], NULL); }
    const char *o = (*env)->GetStringUTFChars(env, out, NULL), *t = (*env)->GetStringUTFChars(env, base_tid, NULL), *td = (*env)->GetStringUTFChars(env, tmpdir, NULL);
    if (td && *td) setenv("NXIMPORT_TMPDIR", td, 1); else unsetenv("NXIMPORT_TMPDIR");
    nximport_set_keep_base(keep_base);
    nximport_set_compress(level, (unsigned long long)cap);
    nximport_set_threads(threads);
    nximport_cancel(0);
    on_progress(NULL, "probe", 0, 0);
    int rc = nximport_write_nup(o, in, n, t, on_progress, NULL);
    char err[1024] = ""; if (rc) snprintf(err, sizeof err, "%s", nximport_last_error());
    (*env)->ReleaseStringUTFChars(env, out, o); (*env)->ReleaseStringUTFChars(env, base_tid, t); (*env)->ReleaseStringUTFChars(env, tmpdir, td);
    for (int i = 0; i < n; i++) { (*env)->ReleaseStringUTFChars(env, refs[i], in[i]); (*env)->DeleteLocalRef(env, refs[i]); }
    free(in); free(refs);
    on_progress(NULL, "", 0, 0);
    return js(env, err);
}

JNIEXPORT void JNICALL Java_com_nszconverter_nup_NupNative_cancel(JNIEnv *env, jclass cls) { (void)env; (void)cls; nximport_cancel(1); }

// "<step>\t<done>\t<total>"
JNIEXPORT jstring JNICALL Java_com_nszconverter_nup_NupNative_progress(JNIEnv *env, jclass cls) {
    (void)cls; char b[200];
    pthread_mutex_lock(&mu); snprintf(b, sizeof b, "%s\t%lld\t%lld", p_step, p_done, p_total); pthread_mutex_unlock(&mu);
    return js(env, b);
}
