/*
 * speedhack.c - Dual-backend no-root time-domain speed engine.
 *
 * Backends:
 *   1. BACKEND_BYTEHOOK (primary on real ARM64/ARMv7 devices):
 *      ByteHook AUTOMATIC PLT/GOT hooking (handles DT_RELR, 16KB pages, dlopen/dlclose).
 *   2. BACKEND_DIRECT_ELF (automatic fallback for Houdini/x86_64 emulators):
 *      Hardened dl_iterate_phdr GOT/PLT patching with PT_LOAD segment bounds checks,
 *      dlopen/android_dlopen_ext hooks, and a 400ms watchdog for lazily loaded .so libs.
 *
 * Features:
 *   - Seqlock-protected continuous virtual-time anchors (no torn 64-bit reads, no backward jumps).
 *   - Speed range 0.1x .. 50.0x (slow-motion + turbo), plus 0x Freeze/Pause.
 *   - Distinguishes CLOCK_REALTIME vs CLOCK_MONOTONIC for pthread_cond_timedwait / pthread_cond_clockwait.
 *   - Mode-aware caller filter (NATIVE / NATIVE_JAVA / NATIVE_JAVA_H5).
 */
#include <jni.h>
#include <android/log.h>
#include <bytehook.h>
#include <dlfcn.h>
#include <elf.h>
#include <errno.h>
#include <link.h>
#include <pthread.h>
#include <stdatomic.h>
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <sys/epoll.h>
#include <sys/mman.h>
#include <sys/select.h>
#include <sys/time.h>
#include <sys/types.h>
#include <time.h>
#include <unistd.h>
#include <poll.h>

#define TAG "KamiSpeed-Native"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO,  TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

#define NS_PER_SEC   1000000000LL
#define NS_PER_MSEC  1000000LL
#define NS_PER_USEC  1000LL
#define MAX_SLEEP_NS (60LL * NS_PER_SEC)

#define MODE_NATIVE         0
#define MODE_NATIVE_JAVA    1
#define MODE_NATIVE_JAVA_H5 2

#define BACKEND_BYTEHOOK    0
#define BACKEND_DIRECT_ELF  1

#if defined(__LP64__)
#define ELF_R_SYM(i)  ELF64_R_SYM(i)
#define ELF_R_TYPE(i) ELF64_R_TYPE(i)
typedef Elf64_Sym  elf_sym_t;
typedef Elf64_Rela elf_rela_t;
typedef Elf64_Rel  elf_rel_t;
typedef Elf64_Dyn  elf_dyn_t;
#else
#define ELF_R_SYM(i)  ELF32_R_SYM(i)
#define ELF_R_TYPE(i) ELF32_R_TYPE(i)
typedef Elf32_Sym  elf_sym_t;
typedef Elf32_Rela elf_rela_t;
typedef Elf32_Rel  elf_rel_t;
typedef Elf32_Dyn  elf_dyn_t;
#endif

#if defined(__aarch64__)
#define R_JUMP_SLOT R_AARCH64_JUMP_SLOT
#define R_GLOB_DAT  R_AARCH64_GLOB_DAT
#elif defined(__arm__)
#define R_JUMP_SLOT R_ARM_JUMP_SLOT
#define R_GLOB_DAT  R_ARM_GLOB_DAT
#elif defined(__x86_64__)
#define R_JUMP_SLOT R_X86_64_JUMP_SLOT
#define R_GLOB_DAT  R_X86_64_GLOB_DAT
#elif defined(__i386__)
#define R_JUMP_SLOT R_386_JMP_SLOT
#define R_GLOB_DAT  R_386_GLOB_DAT
#else
#define R_JUMP_SLOT 0
#define R_GLOB_DAT  0
#endif

typedef int          (*fn_clock_gettime)(clockid_t, struct timespec *);
typedef int          (*fn_gettimeofday)(struct timeval *, void *);
typedef time_t       (*fn_time)(time_t *);
typedef int          (*fn_nanosleep)(const struct timespec *, struct timespec *);
typedef int          (*fn_usleep)(useconds_t);
typedef unsigned int (*fn_sleep)(unsigned int);
typedef int          (*fn_clock_nanosleep)(clockid_t, int, const struct timespec *, struct timespec *);
typedef int          (*fn_cond_timedwait)(pthread_cond_t *, pthread_mutex_t *, const struct timespec *);
typedef int          (*fn_cond_clockwait)(pthread_cond_t *, pthread_mutex_t *, clockid_t, const struct timespec *);
typedef int          (*fn_epoll_wait)(int, struct epoll_event *, int, int);
typedef int          (*fn_epoll_pwait)(int, struct epoll_event *, int, int, const sigset_t *);
typedef int          (*fn_poll)(struct pollfd *, nfds_t, int);
typedef int          (*fn_select)(int, fd_set *, fd_set *, fd_set *, struct timeval *);
typedef void *       (*fn_dlopen)(const char *, int);
typedef void *       (*fn_android_dlopen_ext)(const char *, int, const void *);

static fn_clock_gettime      raw_clock_gettime      = NULL;
static fn_gettimeofday       raw_gettimeofday       = NULL;
static fn_time               raw_time               = NULL;
static fn_nanosleep          raw_nanosleep          = NULL;
static fn_usleep             raw_usleep             = NULL;
static fn_sleep              raw_sleep              = NULL;
static fn_clock_nanosleep    raw_clock_nanosleep    = NULL;
static fn_cond_timedwait     raw_cond_timedwait     = NULL;
static fn_cond_clockwait     raw_cond_clockwait     = NULL;
static fn_epoll_wait         raw_epoll_wait         = NULL;
static fn_epoll_pwait        raw_epoll_pwait        = NULL;
static fn_poll               raw_poll               = NULL;
static fn_select             raw_select             = NULL;
static fn_dlopen             raw_dlopen             = NULL;
static fn_android_dlopen_ext raw_android_dlopen_ext = NULL;

/* ------------------------------------------------------------------ *
 *  Seqlock-protected time anchor
 * ------------------------------------------------------------------ */
typedef struct {
    atomic_uint_fast32_t seq;
    int64_t mono_real;
    int64_t mono_virt;
    int64_t rt_real;
    int64_t rt_virt;
    double  eff_scale;
    int     paused;
} time_anchor_t;

typedef struct {
    int64_t mono_real;
    int64_t mono_virt;
    int64_t rt_real;
    int64_t rt_virt;
    double  eff_scale;
    int     paused;
} anchor_snap_t;

static time_anchor_t g_anchor = {
    .seq = 0,
    .mono_real = 0,
    .mono_virt = 0,
    .rt_real   = 0,
    .rt_virt   = 0,
    .eff_scale = 1.0,
    .paused    = 0
};

static pthread_mutex_t g_anchor_lock = PTHREAD_MUTEX_INITIALIZER;
static pthread_mutex_t g_init_lock   = PTHREAD_MUTEX_INITIALIZER;

static atomic_int g_enabled        = 0;
static atomic_int g_paused         = 0;
static atomic_int g_scale_milli    = 1000;
static atomic_int g_scale_io       = 0;
static atomic_int g_mode           = MODE_NATIVE;
static atomic_int g_backend        = BACKEND_BYTEHOOK;
static atomic_int g_bh_hits        = 0;
static atomic_int g_direct_hits    = 0;
static atomic_int g_watchdog_run   = 0;
static int        g_inited         = 0;
static int        g_last_mod_count = 0;
static unsigned char g_rescan_guard = 0;
static pthread_t  g_watchdog_thread;

/* Module summary for diagnostics */
#define MAX_MOD_NAMES 16
#define MOD_NAME_LEN  48
static pthread_mutex_t g_mod_lock = PTHREAD_MUTEX_INITIALIZER;
static char g_mod_names[MAX_MOD_NAMES][MOD_NAME_LEN];
static int  g_mod_count = 0;

/* ------------------------------------------------------------------ *
 *  Helpers
 * ------------------------------------------------------------------ */
static inline int64_t ts_to_ns(const struct timespec *ts) {
    return (int64_t)ts->tv_sec * NS_PER_SEC + (int64_t)ts->tv_nsec;
}

static inline void ns_to_ts(int64_t ns, struct timespec *ts) {
    if (ns < 0) ns = 0;
    ts->tv_sec  = (time_t)(ns / NS_PER_SEC);
    ts->tv_nsec = (long)(ns % NS_PER_SEC);
}

static void *resolve_sym(void *libc, void *libdl, const char *name) {
    void *p = NULL;
    if (libc != NULL) p = dlsym(libc, name);
    if (p == NULL && libdl != NULL) p = dlsym(libdl, name);
    if (p == NULL) p = dlsym(RTLD_DEFAULT, name);
    return p;
}

static void resolve_raw_libc(void) {
    void *libc = dlopen("libc.so", RTLD_NOW | RTLD_NOLOAD);
    if (libc == NULL) libc = dlopen("libc.so", RTLD_NOW);
    void *libdl = dlopen("libdl.so", RTLD_NOW | RTLD_NOLOAD);
    if (libdl == NULL) libdl = dlopen("libdl.so", RTLD_NOW);

    raw_clock_gettime      = (fn_clock_gettime)     resolve_sym(libc, libdl, "clock_gettime");
    raw_gettimeofday       = (fn_gettimeofday)      resolve_sym(libc, libdl, "gettimeofday");
    raw_time               = (fn_time)              resolve_sym(libc, libdl, "time");
    raw_nanosleep          = (fn_nanosleep)         resolve_sym(libc, libdl, "nanosleep");
    raw_usleep             = (fn_usleep)            resolve_sym(libc, libdl, "usleep");
    raw_sleep              = (fn_sleep)             resolve_sym(libc, libdl, "sleep");
    raw_clock_nanosleep    = (fn_clock_nanosleep)   resolve_sym(libc, libdl, "clock_nanosleep");
    raw_cond_timedwait     = (fn_cond_timedwait)    resolve_sym(libc, libdl, "pthread_cond_timedwait");
    raw_cond_clockwait     = (fn_cond_clockwait)    resolve_sym(libc, libdl, "pthread_cond_clockwait");
    raw_epoll_wait         = (fn_epoll_wait)        resolve_sym(libc, libdl, "epoll_wait");
    raw_epoll_pwait        = (fn_epoll_pwait)       resolve_sym(libc, libdl, "epoll_pwait");
    raw_poll               = (fn_poll)              resolve_sym(libc, libdl, "poll");
    raw_select             = (fn_select)            resolve_sym(libc, libdl, "select");
    raw_dlopen             = (fn_dlopen)            resolve_sym(libc, libdl, "dlopen");
    raw_android_dlopen_ext = (fn_android_dlopen_ext)resolve_sym(libc, libdl, "android_dlopen_ext");
}

static void read_real_ns(int64_t *mono_ns, int64_t *rt_ns) {
    struct timespec ts;
    if (raw_clock_gettime == NULL) return;
    if (mono_ns && raw_clock_gettime(CLOCK_MONOTONIC, &ts) == 0) *mono_ns = ts_to_ns(&ts);
    if (rt_ns && raw_clock_gettime(CLOCK_REALTIME, &ts) == 0) *rt_ns = ts_to_ns(&ts);
}

static void read_anchor(anchor_snap_t *out) {
    uint32_t s1, s2;
    do {
        s1 = atomic_load_explicit(&g_anchor.seq, memory_order_acquire);
        if (s1 & 1u) continue;
        out->mono_real = g_anchor.mono_real;
        out->mono_virt = g_anchor.mono_virt;
        out->rt_real   = g_anchor.rt_real;
        out->rt_virt   = g_anchor.rt_virt;
        out->eff_scale = g_anchor.eff_scale;
        out->paused    = g_anchor.paused;
        atomic_thread_fence(memory_order_acquire);
        s2 = atomic_load_explicit(&g_anchor.seq, memory_order_relaxed);
    } while (s1 != s2);
}

static double compute_eff_scale(void) {
    if (atomic_load_explicit(&g_paused, memory_order_relaxed)) return 0.0;
    if (!atomic_load_explicit(&g_enabled, memory_order_relaxed)) return 1.0;
    int m = atomic_load_explicit(&g_scale_milli, memory_order_relaxed);
    if (m < 100) m = 100;
    if (m > 50000) m = 50000;
    return (double)m / 1000.0;
}

static void update_anchor(int reset_to_real) {
    pthread_mutex_lock(&g_anchor_lock);
    int64_t real_mono = 0, real_rt = 0;
    read_real_ns(&real_mono, &real_rt);

    double new_eff = compute_eff_scale();
    int new_paused = atomic_load_explicit(&g_paused, memory_order_relaxed);

    uint32_t s = atomic_load_explicit(&g_anchor.seq, memory_order_relaxed);
    atomic_store_explicit(&g_anchor.seq, s + 1u, memory_order_release);

    if (reset_to_real || g_anchor.mono_real == 0) {
        g_anchor.mono_real = real_mono;
        g_anchor.mono_virt = real_mono;
        g_anchor.rt_real   = real_rt;
        g_anchor.rt_virt   = real_rt;
    } else {
        double old_eff = g_anchor.eff_scale;
        g_anchor.mono_virt = g_anchor.mono_virt + (int64_t)((double)(real_mono - g_anchor.mono_real) * old_eff);
        g_anchor.rt_virt   = g_anchor.rt_virt   + (int64_t)((double)(real_rt   - g_anchor.rt_real)   * old_eff);
        g_anchor.mono_real = real_mono;
        g_anchor.rt_real   = real_rt;
    }
    g_anchor.eff_scale = new_eff;
    g_anchor.paused    = new_paused;

    atomic_store_explicit(&g_anchor.seq, s + 2u, memory_order_release);
    pthread_mutex_unlock(&g_anchor_lock);
}

static inline int64_t warp_mono_snap(const anchor_snap_t *a, int64_t real_ns) {
    return a->mono_virt + (int64_t)((double)(real_ns - a->mono_real) * a->eff_scale);
}

static inline int64_t warp_rt_snap(const anchor_snap_t *a, int64_t real_ns) {
    return a->rt_virt + (int64_t)((double)(real_ns - a->rt_real) * a->eff_scale);
}

static inline int64_t unwarp_mono_snap(const anchor_snap_t *a, int64_t virt_ns) {
    double s = a->eff_scale > 0.01 ? a->eff_scale : 1.0;
    return a->mono_real + (int64_t)((double)(virt_ns - a->mono_virt) / s);
}

static inline int64_t unwarp_rt_snap(const anchor_snap_t *a, int64_t virt_ns) {
    double s = a->eff_scale > 0.01 ? a->eff_scale : 1.0;
    return a->rt_real + (int64_t)((double)(virt_ns - a->rt_virt) / s);
}

static inline int64_t scale_rel_ns(int64_t ns, double s) {
    if (ns <= 0) return ns;
    if (s <= 0.01) s = 0.01;
    double scaled = (double)ns / s;
    if (scaled > (double)MAX_SLEEP_NS) return MAX_SLEEP_NS;
    int64_t out = (int64_t)scaled;
    return out > 0 ? out : 1;
}

static int is_passthrough_clock(clockid_t id) {
    switch (id) {
        case CLOCK_THREAD_CPUTIME_ID:
        case CLOCK_PROCESS_CPUTIME_ID:
        case CLOCK_MONOTONIC_RAW:
            return 1;
#ifdef CLOCK_MONOTONIC_RAW_APPROX
        case CLOCK_MONOTONIC_RAW_APPROX:
            return 1;
#endif
        default:
            return 0;
    }
}

static int is_realtime_domain(clockid_t id) {
    switch (id) {
        case CLOCK_REALTIME:
#ifdef CLOCK_REALTIME_COARSE
        case CLOCK_REALTIME_COARSE:
#endif
#ifdef CLOCK_REALTIME_ALARM
        case CLOCK_REALTIME_ALARM:
#endif
            return 1;
        default:
            return 0;
    }
}

static void sleep_while_paused(void) {
    struct timespec chunk = { .tv_sec = 0, .tv_nsec = 25 * NS_PER_MSEC };
    while (atomic_load_explicit(&g_paused, memory_order_relaxed)) {
        if (raw_nanosleep) {
            if (raw_nanosleep(&chunk, NULL) == -1 && errno == EINTR) break;
        } else {
            break;
        }
    }
}

static int scale_io_timeout_ms(int timeout_ms) {
    if (!atomic_load_explicit(&g_scale_io, memory_order_relaxed)) return timeout_ms;
    if (timeout_ms <= 0) return timeout_ms;
    anchor_snap_t a;
    read_anchor(&a);
    if (a.paused || !atomic_load_explicit(&g_enabled, memory_order_relaxed) || a.eff_scale == 1.0) {
        return timeout_ms;
    }
    int64_t ns = scale_rel_ns((int64_t)timeout_ms * NS_PER_MSEC, a.eff_scale);
    int ms = (int)(ns / NS_PER_MSEC);
    return ms > 0 ? ms : 1;
}

static const char *extract_basename(const char *path) {
    if (!path) return "";
    const char *slash = strrchr(path, '/');
    const char *base = slash ? slash + 1 : path;
    const char *bang = strrchr(base, '!');
    return bang ? bang + 1 : base;
}

static bool caller_allow_filter(const char *caller_path_name, void *arg) {
    (void)arg;
    if (caller_path_name == NULL || caller_path_name[0] == '\0') return false;

    if (strstr(caller_path_name, "libspeedhack.so") != NULL) return false;
    if (strstr(caller_path_name, "libbytehook.so") != NULL) return false;
    if (strstr(caller_path_name, "libshadowhook") != NULL) return false;
    if (strstr(caller_path_name, "/libc.so") != NULL) return false;
    if (strstr(caller_path_name, "/libdl.so") != NULL) return false;
    if (strstr(caller_path_name, "/libm.so") != NULL) return false;
    if (strstr(caller_path_name, "linker") != NULL) return false;
    if (strstr(caller_path_name, "/liblog.so") != NULL) return false;

    int mode = atomic_load_explicit(&g_mode, memory_order_relaxed);
    int is_sys = (strstr(caller_path_name, "/system/") != NULL ||
                  strstr(caller_path_name, "/apex/") != NULL ||
                  strstr(caller_path_name, "/vendor/") != NULL ||
                  strstr(caller_path_name, "/system_ext/") != NULL ||
                  strstr(caller_path_name, "/product/") != NULL);

    if (!is_sys) return true;

    if (mode >= MODE_NATIVE_JAVA) {
        if (strstr(caller_path_name, "libart.so") != NULL ||
            strstr(caller_path_name, "libandroid_runtime.so") != NULL ||
            strstr(caller_path_name, "libflutter.so") != NULL) {
            return true;
        }
    }

    if (mode >= MODE_NATIVE_JAVA_H5) {
        if (strstr(caller_path_name, "libwebviewchromium.so") != NULL ||
            strstr(caller_path_name, "libmonochrome") != NULL ||
            strstr(caller_path_name, "libtrichrome") != NULL) {
            return true;
        }
    }

    return false;
}

static void record_module(const char *path) {
    const char *base = extract_basename(path);
    if (!base || !base[0]) return;
    pthread_mutex_lock(&g_mod_lock);
    for (int i = 0; i < g_mod_count; i++) {
        if (strncmp(g_mod_names[i], base, MOD_NAME_LEN) == 0) {
            pthread_mutex_unlock(&g_mod_lock);
            return;
        }
    }
    if (g_mod_count < MAX_MOD_NAMES) {
        snprintf(g_mod_names[g_mod_count], MOD_NAME_LEN, "%s", base);
        g_mod_count++;
    }
    pthread_mutex_unlock(&g_mod_lock);
}

static void clear_recorded_modules(void) {
    pthread_mutex_lock(&g_mod_lock);
    g_mod_count = 0;
    pthread_mutex_unlock(&g_mod_lock);
}

static void format_recorded_modules(char *out, size_t cap) {
    if (!out || cap == 0) return;
    out[0] = '\0';
    pthread_mutex_lock(&g_mod_lock);
    int limit = g_mod_count < 10 ? g_mod_count : 10;
    size_t pos = 0;
    for (int i = 0; i < limit && pos + 1 < cap; i++) {
        int n = snprintf(out + pos, cap - pos, "%s%s", i == 0 ? "" : ", ", g_mod_names[i]);
        if (n < 0) break;
        pos += (size_t)n;
        if (pos >= cap) {
            out[cap - 1] = '\0';
            break;
        }
    }
    if (g_mod_count > limit && pos + 8 < cap) {
        snprintf(out + pos, cap - pos, " (+%d)", g_mod_count - limit);
    }
    pthread_mutex_unlock(&g_mod_lock);
}

static int count_modules_cb(struct dl_phdr_info *info, size_t size, void *data) {
    (void)size;
    int *count = (int *)data;
    if (caller_allow_filter(info->dlpi_name, NULL)) {
        (*count)++;
    }
    return 0;
}

static int count_target_modules(void) {
    int count = 0;
    dl_iterate_phdr(count_modules_cb, &count);
    return count;
}

/* ------------------------------------------------------------------ *
 *  Shared Post-Call Time Transformation Helpers
 * ------------------------------------------------------------------ */
static void warp_clock_timespec(clockid_t id, struct timespec *tp) {
    if (tp == NULL || is_passthrough_clock(id)) return;
    anchor_snap_t a;
    read_anchor(&a);
    int64_t real_ns = ts_to_ns(tp);
    int64_t virt_ns = is_realtime_domain(id) ? warp_rt_snap(&a, real_ns) : warp_mono_snap(&a, real_ns);
    ns_to_ts(virt_ns, tp);
}

static void warp_timeval_rt(struct timeval *tv) {
    if (tv == NULL) return;
    anchor_snap_t a;
    read_anchor(&a);
    int64_t real_ns = (int64_t)tv->tv_sec * NS_PER_SEC + (int64_t)tv->tv_usec * NS_PER_USEC;
    int64_t virt_ns = warp_rt_snap(&a, real_ns);
    if (virt_ns < 0) virt_ns = 0;
    tv->tv_sec  = (time_t)(virt_ns / NS_PER_SEC);
    tv->tv_usec = (suseconds_t)((virt_ns % NS_PER_SEC) / NS_PER_USEC);
}

static time_t warp_time_sec(time_t real) {
    anchor_snap_t a;
    read_anchor(&a);
    int64_t virt_ns = warp_rt_snap(&a, (int64_t)real * NS_PER_SEC);
    return (time_t)(virt_ns / NS_PER_SEC);
}

/* ------------------------------------------------------------------ *
 *  Backend 1: ByteHook Proxies (AUTOMATIC mode)
 * ------------------------------------------------------------------ */
static int bh_clock_gettime(clockid_t id, struct timespec *tp) {
    int rc = BYTEHOOK_CALL_PREV(bh_clock_gettime, fn_clock_gettime, id, tp);
    if (rc == 0) warp_clock_timespec(id, tp);
    BYTEHOOK_POP_STACK();
    return rc;
}

static int bh_gettimeofday(struct timeval *tv, void *tz) {
    int rc = BYTEHOOK_CALL_PREV(bh_gettimeofday, fn_gettimeofday, tv, tz);
    if (rc == 0) warp_timeval_rt(tv);
    BYTEHOOK_POP_STACK();
    return rc;
}

static time_t bh_time(time_t *tloc) {
    time_t real = BYTEHOOK_CALL_PREV(bh_time, fn_time, NULL);
    time_t out = warp_time_sec(real);
    if (tloc) *tloc = out;
    BYTEHOOK_POP_STACK();
    return out;
}

static int bh_nanosleep(const struct timespec *req, struct timespec *rem) {
    int rc;
    if (req == NULL) {
        rc = BYTEHOOK_CALL_PREV(bh_nanosleep, fn_nanosleep, req, rem);
        BYTEHOOK_POP_STACK();
        return rc;
    }
    if (atomic_load_explicit(&g_paused, memory_order_relaxed)) sleep_while_paused();

    anchor_snap_t a;
    read_anchor(&a);
    if (!atomic_load_explicit(&g_enabled, memory_order_relaxed) || a.eff_scale == 1.0) {
        rc = BYTEHOOK_CALL_PREV(bh_nanosleep, fn_nanosleep, req, rem);
        BYTEHOOK_POP_STACK();
        return rc;
    }

    struct timespec sreq, srem;
    ns_to_ts(scale_rel_ns(ts_to_ns(req), a.eff_scale), &sreq);
    rc = BYTEHOOK_CALL_PREV(bh_nanosleep, fn_nanosleep, &sreq, rem ? &srem : NULL);
    if (rc == -1 && errno == EINTR && rem != NULL) {
        ns_to_ts((int64_t)((double)ts_to_ns(&srem) * a.eff_scale), rem);
    }
    BYTEHOOK_POP_STACK();
    return rc;
}

static int bh_usleep(useconds_t usec) {
    int rc;
    if (atomic_load_explicit(&g_paused, memory_order_relaxed)) sleep_while_paused();
    anchor_snap_t a;
    read_anchor(&a);
    if (!atomic_load_explicit(&g_enabled, memory_order_relaxed) || a.eff_scale == 1.0) {
        rc = BYTEHOOK_CALL_PREV(bh_usleep, fn_usleep, usec);
        BYTEHOOK_POP_STACK();
        return rc;
    }
    struct timespec req;
    ns_to_ts(scale_rel_ns((int64_t)usec * NS_PER_USEC, a.eff_scale), &req);
    rc = raw_nanosleep ? (raw_nanosleep(&req, NULL) == 0 ? 0 : -1)
                       : BYTEHOOK_CALL_PREV(bh_usleep, fn_usleep, usec);
    BYTEHOOK_POP_STACK();
    return rc;
}

static unsigned int bh_sleep(unsigned int seconds) {
    unsigned int rc = 0;
    if (atomic_load_explicit(&g_paused, memory_order_relaxed)) sleep_while_paused();
    anchor_snap_t a;
    read_anchor(&a);
    if (!atomic_load_explicit(&g_enabled, memory_order_relaxed) || a.eff_scale == 1.0) {
        rc = BYTEHOOK_CALL_PREV(bh_sleep, fn_sleep, seconds);
        BYTEHOOK_POP_STACK();
        return rc;
    }
    struct timespec req, rem;
    ns_to_ts(scale_rel_ns((int64_t)seconds * NS_PER_SEC, a.eff_scale), &req);
    if (raw_nanosleep && raw_nanosleep(&req, &rem) != 0) {
        rc = (unsigned int)(rem.tv_sec + (rem.tv_nsec > 0 ? 1 : 0));
    }
    BYTEHOOK_POP_STACK();
    return rc;
}

static int bh_clock_nanosleep(clockid_t id, int flags,
                              const struct timespec *req, struct timespec *rem) {
    int rc;
    if (req == NULL || is_passthrough_clock(id)) {
        rc = BYTEHOOK_CALL_PREV(bh_clock_nanosleep, fn_clock_nanosleep, id, flags, req, rem);
        BYTEHOOK_POP_STACK();
        return rc;
    }
    if (atomic_load_explicit(&g_paused, memory_order_relaxed)) sleep_while_paused();

    anchor_snap_t a;
    read_anchor(&a);
    struct timespec sreq, srem;
    if (flags & TIMER_ABSTIME) {
        int64_t virt = ts_to_ns(req);
        int64_t real = is_realtime_domain(id) ? unwarp_rt_snap(&a, virt) : unwarp_mono_snap(&a, virt);
        ns_to_ts(real, &sreq);
        rc = BYTEHOOK_CALL_PREV(bh_clock_nanosleep, fn_clock_nanosleep, id, flags, &sreq, NULL);
        BYTEHOOK_POP_STACK();
        return rc;
    }
    if (!atomic_load_explicit(&g_enabled, memory_order_relaxed) || a.eff_scale == 1.0) {
        rc = BYTEHOOK_CALL_PREV(bh_clock_nanosleep, fn_clock_nanosleep, id, flags, req, rem);
        BYTEHOOK_POP_STACK();
        return rc;
    }
    ns_to_ts(scale_rel_ns(ts_to_ns(req), a.eff_scale), &sreq);
    rc = BYTEHOOK_CALL_PREV(bh_clock_nanosleep, fn_clock_nanosleep, id, flags, &sreq, rem ? &srem : NULL);
    if (rc == EINTR && rem != NULL) {
        ns_to_ts((int64_t)((double)ts_to_ns(&srem) * a.eff_scale), rem);
    }
    BYTEHOOK_POP_STACK();
    return rc;
}

static int bh_pthread_cond_timedwait(pthread_cond_t *cond, pthread_mutex_t *mutex,
                                     const struct timespec *abstime) {
    int rc;
    if (abstime == NULL) {
        rc = BYTEHOOK_CALL_PREV(bh_pthread_cond_timedwait, fn_cond_timedwait, cond, mutex, abstime);
        BYTEHOOK_POP_STACK();
        return rc;
    }
    clockid_t inferred_clk = (abstime->tv_sec < 1000000000LL) ? CLOCK_MONOTONIC : CLOCK_REALTIME;
    while (atomic_load_explicit(&g_paused, memory_order_relaxed)) {
        int64_t now_mono = 0, now_rt = 0;
        read_real_ns(&now_mono, &now_rt);
        struct timespec slice;
        ns_to_ts((is_realtime_domain(inferred_clk) ? now_rt : now_mono) + 50 * NS_PER_MSEC, &slice);
        rc = BYTEHOOK_CALL_PREV(bh_pthread_cond_timedwait, fn_cond_timedwait, cond, mutex, &slice);
        if (rc != ETIMEDOUT) {
            BYTEHOOK_POP_STACK();
            return rc;
        }
    }
    anchor_snap_t a;
    read_anchor(&a);
    struct timespec real_abs;
    int64_t virt = ts_to_ns(abstime);
    int64_t real = is_realtime_domain(inferred_clk) ? unwarp_rt_snap(&a, virt) : unwarp_mono_snap(&a, virt);
    ns_to_ts(real, &real_abs);
    rc = BYTEHOOK_CALL_PREV(bh_pthread_cond_timedwait, fn_cond_timedwait, cond, mutex, &real_abs);
    BYTEHOOK_POP_STACK();
    return rc;
}

static int bh_pthread_cond_clockwait(pthread_cond_t *cond, pthread_mutex_t *mutex,
                                     clockid_t clock_id, const struct timespec *abstime) {
    int rc;
    if (abstime == NULL || is_passthrough_clock(clock_id)) {
        rc = BYTEHOOK_CALL_PREV(bh_pthread_cond_clockwait, fn_cond_clockwait, cond, mutex, clock_id, abstime);
        BYTEHOOK_POP_STACK();
        return rc;
    }
    while (atomic_load_explicit(&g_paused, memory_order_relaxed)) {
        int64_t now_mono = 0, now_rt = 0;
        read_real_ns(&now_mono, &now_rt);
        struct timespec slice;
        ns_to_ts((is_realtime_domain(clock_id) ? now_rt : now_mono) + 50 * NS_PER_MSEC, &slice);
        rc = BYTEHOOK_CALL_PREV(bh_pthread_cond_clockwait, fn_cond_clockwait, cond, mutex, clock_id, &slice);
        if (rc != ETIMEDOUT) {
            BYTEHOOK_POP_STACK();
            return rc;
        }
    }
    anchor_snap_t a;
    read_anchor(&a);
    struct timespec real_abs;
    int64_t virt = ts_to_ns(abstime);
    int64_t real = is_realtime_domain(clock_id) ? unwarp_rt_snap(&a, virt) : unwarp_mono_snap(&a, virt);
    ns_to_ts(real, &real_abs);
    rc = BYTEHOOK_CALL_PREV(bh_pthread_cond_clockwait, fn_cond_clockwait, cond, mutex, clock_id, &real_abs);
    BYTEHOOK_POP_STACK();
    return rc;
}

static int bh_epoll_wait(int epfd, struct epoll_event *events, int maxevents, int timeout) {
    int rc = BYTEHOOK_CALL_PREV(bh_epoll_wait, fn_epoll_wait, epfd, events, maxevents, scale_io_timeout_ms(timeout));
    BYTEHOOK_POP_STACK();
    return rc;
}

static int bh_epoll_pwait(int epfd, struct epoll_event *events, int maxevents, int timeout, const sigset_t *sigmask) {
    int rc = BYTEHOOK_CALL_PREV(bh_epoll_pwait, fn_epoll_pwait, epfd, events, maxevents, scale_io_timeout_ms(timeout), sigmask);
    BYTEHOOK_POP_STACK();
    return rc;
}

static int bh_poll(struct pollfd *fds, nfds_t nfds, int timeout) {
    int rc = BYTEHOOK_CALL_PREV(bh_poll, fn_poll, fds, nfds, scale_io_timeout_ms(timeout));
    BYTEHOOK_POP_STACK();
    return rc;
}

static int bh_select(int nfds, fd_set *r, fd_set *w, fd_set *e, struct timeval *timeout) {
    int rc;
    if (timeout == NULL || !atomic_load_explicit(&g_scale_io, memory_order_relaxed)) {
        rc = BYTEHOOK_CALL_PREV(bh_select, fn_select, nfds, r, w, e, timeout);
        BYTEHOOK_POP_STACK();
        return rc;
    }
    struct timeval tv = *timeout;
    int ms = (int)(tv.tv_sec * 1000 + tv.tv_usec / 1000);
    int scaled = scale_io_timeout_ms(ms);
    tv.tv_sec  = scaled / 1000;
    tv.tv_usec = (scaled % 1000) * 1000;
    rc = BYTEHOOK_CALL_PREV(bh_select, fn_select, nfds, r, w, e, &tv);
    BYTEHOOK_POP_STACK();
    return rc;
}

/* ------------------------------------------------------------------ *
 *  Backend 2: Direct-ELF GOT Proxies (Houdini / Emulator fallback)
 * ------------------------------------------------------------------ */
static void direct_elf_scan(void);

static int dir_clock_gettime(clockid_t id, struct timespec *tp) {
    int rc = raw_clock_gettime(id, tp);
    if (rc == 0) warp_clock_timespec(id, tp);
    return rc;
}

static int dir_gettimeofday(struct timeval *tv, void *tz) {
    int rc = raw_gettimeofday(tv, tz);
    if (rc == 0) warp_timeval_rt(tv);
    return rc;
}

static time_t dir_time(time_t *tloc) {
    time_t real = raw_time(NULL);
    time_t out = warp_time_sec(real);
    if (tloc) *tloc = out;
    return out;
}

static int dir_nanosleep(const struct timespec *req, struct timespec *rem) {
    if (req == NULL) return raw_nanosleep(req, rem);
    if (atomic_load_explicit(&g_paused, memory_order_relaxed)) sleep_while_paused();
    anchor_snap_t a;
    read_anchor(&a);
    if (!atomic_load_explicit(&g_enabled, memory_order_relaxed) || a.eff_scale == 1.0) {
        return raw_nanosleep(req, rem);
    }
    struct timespec sreq, srem;
    ns_to_ts(scale_rel_ns(ts_to_ns(req), a.eff_scale), &sreq);
    int rc = raw_nanosleep(&sreq, rem ? &srem : NULL);
    if (rc == -1 && errno == EINTR && rem != NULL) {
        ns_to_ts((int64_t)((double)ts_to_ns(&srem) * a.eff_scale), rem);
    }
    return rc;
}

static int dir_usleep(useconds_t usec) {
    if (atomic_load_explicit(&g_paused, memory_order_relaxed)) sleep_while_paused();
    anchor_snap_t a;
    read_anchor(&a);
    if (!atomic_load_explicit(&g_enabled, memory_order_relaxed) || a.eff_scale == 1.0) {
        return raw_usleep(usec);
    }
    struct timespec req;
    ns_to_ts(scale_rel_ns((int64_t)usec * NS_PER_USEC, a.eff_scale), &req);
    return raw_nanosleep(&req, NULL) == 0 ? 0 : -1;
}

static unsigned int dir_sleep(unsigned int seconds) {
    if (atomic_load_explicit(&g_paused, memory_order_relaxed)) sleep_while_paused();
    anchor_snap_t a;
    read_anchor(&a);
    if (!atomic_load_explicit(&g_enabled, memory_order_relaxed) || a.eff_scale == 1.0) {
        return raw_sleep(seconds);
    }
    struct timespec req, rem;
    ns_to_ts(scale_rel_ns((int64_t)seconds * NS_PER_SEC, a.eff_scale), &req);
    if (raw_nanosleep(&req, &rem) == 0) return 0;
    return (unsigned int)(rem.tv_sec + (rem.tv_nsec > 0 ? 1 : 0));
}

static int dir_clock_nanosleep(clockid_t id, int flags,
                               const struct timespec *req, struct timespec *rem) {
    if (req == NULL || is_passthrough_clock(id)) {
        return raw_clock_nanosleep(id, flags, req, rem);
    }
    if (atomic_load_explicit(&g_paused, memory_order_relaxed)) sleep_while_paused();
    anchor_snap_t a;
    read_anchor(&a);
    struct timespec sreq, srem;
    if (flags & TIMER_ABSTIME) {
        int64_t virt = ts_to_ns(req);
        int64_t real = is_realtime_domain(id) ? unwarp_rt_snap(&a, virt) : unwarp_mono_snap(&a, virt);
        ns_to_ts(real, &sreq);
        return raw_clock_nanosleep(id, flags, &sreq, NULL);
    }
    if (!atomic_load_explicit(&g_enabled, memory_order_relaxed) || a.eff_scale == 1.0) {
        return raw_clock_nanosleep(id, flags, req, rem);
    }
    ns_to_ts(scale_rel_ns(ts_to_ns(req), a.eff_scale), &sreq);
    int rc = raw_clock_nanosleep(id, flags, &sreq, rem ? &srem : NULL);
    if (rc == EINTR && rem != NULL) {
        ns_to_ts((int64_t)((double)ts_to_ns(&srem) * a.eff_scale), rem);
    }
    return rc;
}

static int dir_pthread_cond_timedwait(pthread_cond_t *cond, pthread_mutex_t *mutex,
                                      const struct timespec *abstime) {
    if (abstime == NULL) return raw_cond_timedwait(cond, mutex, abstime);
    clockid_t inferred_clk = (abstime->tv_sec < 1000000000LL) ? CLOCK_MONOTONIC : CLOCK_REALTIME;
    while (atomic_load_explicit(&g_paused, memory_order_relaxed)) {
        int64_t now_mono = 0, now_rt = 0;
        read_real_ns(&now_mono, &now_rt);
        struct timespec slice;
        ns_to_ts((is_realtime_domain(inferred_clk) ? now_rt : now_mono) + 50 * NS_PER_MSEC, &slice);
        int rc = raw_cond_timedwait(cond, mutex, &slice);
        if (rc != ETIMEDOUT) return rc;
    }
    anchor_snap_t a;
    read_anchor(&a);
    struct timespec real_abs;
    int64_t virt = ts_to_ns(abstime);
    int64_t real = is_realtime_domain(inferred_clk) ? unwarp_rt_snap(&a, virt) : unwarp_mono_snap(&a, virt);
    ns_to_ts(real, &real_abs);
    return raw_cond_timedwait(cond, mutex, &real_abs);
}

static int dir_pthread_cond_clockwait(pthread_cond_t *cond, pthread_mutex_t *mutex,
                                      clockid_t clock_id, const struct timespec *abstime) {
    if (abstime == NULL || is_passthrough_clock(clock_id)) {
        return raw_cond_clockwait(cond, mutex, clock_id, abstime);
    }
    while (atomic_load_explicit(&g_paused, memory_order_relaxed)) {
        int64_t now_mono = 0, now_rt = 0;
        read_real_ns(&now_mono, &now_rt);
        struct timespec slice;
        ns_to_ts((is_realtime_domain(clock_id) ? now_rt : now_mono) + 50 * NS_PER_MSEC, &slice);
        int rc = raw_cond_clockwait(cond, mutex, clock_id, &slice);
        if (rc != ETIMEDOUT) return rc;
    }
    anchor_snap_t a;
    read_anchor(&a);
    struct timespec real_abs;
    int64_t virt = ts_to_ns(abstime);
    int64_t real = is_realtime_domain(clock_id) ? unwarp_rt_snap(&a, virt) : unwarp_mono_snap(&a, virt);
    ns_to_ts(real, &real_abs);
    return raw_cond_clockwait(cond, mutex, clock_id, &real_abs);
}

static int dir_epoll_wait(int epfd, struct epoll_event *events, int maxevents, int timeout) {
    return raw_epoll_wait(epfd, events, maxevents, scale_io_timeout_ms(timeout));
}

static int dir_epoll_pwait(int epfd, struct epoll_event *events, int maxevents, int timeout, const sigset_t *sigmask) {
    return raw_epoll_pwait(epfd, events, maxevents, scale_io_timeout_ms(timeout), sigmask);
}

static int dir_poll(struct pollfd *fds, nfds_t nfds, int timeout) {
    return raw_poll(fds, nfds, scale_io_timeout_ms(timeout));
}

static int dir_select(int nfds, fd_set *r, fd_set *w, fd_set *e, struct timeval *timeout) {
    if (timeout == NULL || !atomic_load_explicit(&g_scale_io, memory_order_relaxed)) {
        return raw_select(nfds, r, w, e, timeout);
    }
    struct timeval tv = *timeout;
    int ms = (int)(tv.tv_sec * 1000 + tv.tv_usec / 1000);
    int scaled = scale_io_timeout_ms(ms);
    tv.tv_sec  = scaled / 1000;
    tv.tv_usec = (scaled % 1000) * 1000;
    return raw_select(nfds, r, w, e, &tv);
}

static void *dir_dlopen(const char *filename, int flags) {
    void *h = raw_dlopen(filename, flags);
    if (h != NULL) direct_elf_scan();
    return h;
}

static void *dir_android_dlopen_ext(const char *filename, int flags, const void *info) {
    void *h = raw_android_dlopen_ext(filename, flags, info);
    if (h != NULL) direct_elf_scan();
    return h;
}

/* ------------------------------------------------------------------ *
 *  Direct-ELF GOT/PLT Scanner
 * ------------------------------------------------------------------ */
typedef struct {
    const char *sym_name;
    void       *bh_func;
    void       *dir_func;
    bytehook_stub_t stub;
} hook_entry_t;

static hook_entry_t g_entries[] = {
    { "clock_gettime",          (void *)bh_clock_gettime,          (void *)dir_clock_gettime,          NULL },
    { "gettimeofday",           (void *)bh_gettimeofday,           (void *)dir_gettimeofday,           NULL },
    { "time",                   (void *)bh_time,                   (void *)dir_time,                   NULL },
    { "nanosleep",              (void *)bh_nanosleep,              (void *)dir_nanosleep,              NULL },
    { "usleep",                 (void *)bh_usleep,                 (void *)dir_usleep,                 NULL },
    { "sleep",                  (void *)bh_sleep,                  (void *)dir_sleep,                  NULL },
    { "clock_nanosleep",        (void *)bh_clock_nanosleep,        (void *)dir_clock_nanosleep,        NULL },
    { "pthread_cond_timedwait", (void *)bh_pthread_cond_timedwait, (void *)dir_pthread_cond_timedwait, NULL },
    { "pthread_cond_clockwait", (void *)bh_pthread_cond_clockwait, (void *)dir_pthread_cond_clockwait, NULL },
    { "epoll_wait",             (void *)bh_epoll_wait,             (void *)dir_epoll_wait,             NULL },
    { "epoll_pwait",            (void *)bh_epoll_pwait,            (void *)dir_epoll_pwait,            NULL },
    { "poll",                   (void *)bh_poll,                   (void *)dir_poll,                   NULL },
    { "select",                 (void *)bh_select,                 (void *)dir_select,                 NULL },
};

#define ENTRY_COUNT (sizeof(g_entries) / sizeof(g_entries[0]))

typedef struct {
    const char *sym_name;
    void       *dir_func;
} direct_extra_t;

static direct_extra_t g_direct_extras[] = {
    { "dlopen",             (void *)dir_dlopen },
    { "android_dlopen_ext", (void *)dir_android_dlopen_ext },
};

typedef struct {
    const ElfW(Phdr) *phdr;
    int               phnum;
    uintptr_t         base;
    const char       *path;
} elf_scan_ctx_t;

static int in_load_segment(const elf_scan_ctx_t *ctx, uintptr_t addr) {
    if (ctx->phdr == NULL) return 1;
    for (int i = 0; i < ctx->phnum; i++) {
        if (ctx->phdr[i].p_type != PT_LOAD) continue;
        uintptr_t start = ctx->base + ctx->phdr[i].p_vaddr;
        uintptr_t end   = start + ctx->phdr[i].p_memsz;
        if (addr >= start && addr < end) return 1;
    }
    return 0;
}

static int patch_slot(uintptr_t slot_addr, void *new_func) {
    void **slot = (void **)slot_addr;
    if (slot == NULL || new_func == NULL) return 0;
    if (*slot == new_func) return 0;

    long page_size = sysconf(_SC_PAGESIZE);
    if (page_size <= 0) page_size = 4096;
    uintptr_t p_mask = (uintptr_t)page_size - 1;
    uintptr_t start = slot_addr & ~p_mask;
    uintptr_t end   = (slot_addr + sizeof(void *) + p_mask) & ~p_mask;

    if (mprotect((void *)start, end - start, PROT_READ | PROT_WRITE) != 0) {
        return 0;
    }
    *slot = new_func;
    __builtin___clear_cache((char *)slot_addr, (char *)slot_addr + sizeof(void *));
    return 1;
}

static void match_and_patch(const elf_scan_ctx_t *ctx, elf_sym_t *symtab, const char *strtab,
                            uintptr_t r_offset, unsigned long r_info) {
    unsigned int type = (unsigned int)ELF_R_TYPE(r_info);
    if (type != (unsigned int)R_JUMP_SLOT && type != (unsigned int)R_GLOB_DAT) return;

    unsigned int idx = (unsigned int)ELF_R_SYM(r_info);
    if (idx == 0 || symtab == NULL || strtab == NULL) return;

    const char *name = strtab + symtab[idx].st_name;
    if (name == NULL) return;

    void *target_fn = NULL;
    for (size_t k = 0; k < ENTRY_COUNT; k++) {
        if (strcmp(name, g_entries[k].sym_name) == 0) {
            target_fn = g_entries[k].dir_func;
            break;
        }
    }
    if (target_fn == NULL) {
        for (size_t k = 0; k < sizeof(g_direct_extras) / sizeof(g_direct_extras[0]); k++) {
            if (strcmp(name, g_direct_extras[k].sym_name) == 0) {
                target_fn = g_direct_extras[k].dir_func;
                break;
            }
        }
    }
    if (target_fn == NULL) return;

    uintptr_t slot = ctx->base + r_offset;
    if (!in_load_segment(ctx, slot)) return;
    if (patch_slot(slot, target_fn)) {
        atomic_fetch_add_explicit(&g_direct_hits, 1, memory_order_relaxed);
        record_module(ctx->path);
    }
}

static int direct_elf_cb(struct dl_phdr_info *info, size_t size, void *data) {
    (void)size; (void)data;
    const char *path = info->dlpi_name ? info->dlpi_name : "";
    if (!caller_allow_filter(path, NULL)) return 0;

    uintptr_t base = (uintptr_t)info->dlpi_addr;
    elf_dyn_t *dyn = NULL;
    for (int i = 0; i < info->dlpi_phnum; i++) {
        if (info->dlpi_phdr[i].p_type == PT_DYNAMIC) {
            dyn = (elf_dyn_t *)(base + (uintptr_t)info->dlpi_phdr[i].p_vaddr);
            break;
        }
    }
    if (dyn == NULL) return 0;

    elf_sym_t *symtab = NULL;
    const char *strtab = NULL;
    void   *jmprel   = NULL;
    size_t  pltrelsz = 0;
    long    pltrel   = DT_RELA;
    void   *rela     = NULL;
    size_t  relasz   = 0;
    void   *rel      = NULL;
    size_t  relsz    = 0;

    for (elf_dyn_t *d = dyn; d->d_tag != DT_NULL; d++) {
        switch (d->d_tag) {
            case DT_SYMTAB:   symtab   = (elf_sym_t *)(base + (uintptr_t)d->d_un.d_ptr); break;
            case DT_STRTAB:   strtab   = (const char *)(base + (uintptr_t)d->d_un.d_ptr); break;
            case DT_JMPREL:   jmprel   = (void *)(base + (uintptr_t)d->d_un.d_ptr); break;
            case DT_PLTRELSZ: pltrelsz = (size_t)d->d_un.d_val; break;
            case DT_PLTREL:   pltrel   = (long)d->d_un.d_val; break;
            case DT_RELA:     rela     = (void *)(base + (uintptr_t)d->d_un.d_ptr); break;
            case DT_RELASZ:   relasz   = (size_t)d->d_un.d_val; break;
            case DT_REL:      rel      = (void *)(base + (uintptr_t)d->d_un.d_ptr); break;
            case DT_RELSZ:    relsz    = (size_t)d->d_un.d_val; break;
            default: break;
        }
    }
    if (symtab == NULL || strtab == NULL) return 0;

    elf_scan_ctx_t ctx = {
        .phdr  = info->dlpi_phdr,
        .phnum = info->dlpi_phnum,
        .base  = base,
        .path  = path,
    };

    if (jmprel != NULL && pltrelsz > 0) {
        if (pltrel == DT_RELA) {
            elf_rela_t *r = (elf_rela_t *)jmprel;
            size_t n = pltrelsz / sizeof(elf_rela_t);
            for (size_t i = 0; i < n; i++) {
                match_and_patch(&ctx, symtab, strtab, (uintptr_t)r[i].r_offset, r[i].r_info);
            }
        } else {
            elf_rel_t *r = (elf_rel_t *)jmprel;
            size_t n = pltrelsz / sizeof(elf_rel_t);
            for (size_t i = 0; i < n; i++) {
                match_and_patch(&ctx, symtab, strtab, (uintptr_t)r[i].r_offset, r[i].r_info);
            }
        }
    }
    if (rela != NULL && relasz > 0) {
        elf_rela_t *r = (elf_rela_t *)rela;
        size_t n = relasz / sizeof(elf_rela_t);
        for (size_t i = 0; i < n; i++) {
            match_and_patch(&ctx, symtab, strtab, (uintptr_t)r[i].r_offset, r[i].r_info);
        }
    }
    if (rel != NULL && relsz > 0) {
        elf_rel_t *r = (elf_rel_t *)rel;
        size_t n = relsz / sizeof(elf_rel_t);
        for (size_t i = 0; i < n; i++) {
            match_and_patch(&ctx, symtab, strtab, (uintptr_t)r[i].r_offset, r[i].r_info);
        }
    }
    return 0;
}

static void direct_elf_scan(void) {
    if (__atomic_test_and_set(&g_rescan_guard, __ATOMIC_ACQ_REL)) {
        return;
    }
    dl_iterate_phdr(direct_elf_cb, NULL);
    __atomic_clear(&g_rescan_guard, __ATOMIC_RELEASE);
}

static void *watchdog_main(void *arg) {
    (void)arg;
    LOGI("direct-elf watchdog started");
    int last_hits = -1;
    while (atomic_load_explicit(&g_watchdog_run, memory_order_relaxed)) {
        struct timespec ts = { .tv_sec = 0, .tv_nsec = 400 * NS_PER_MSEC };
        if (raw_nanosleep) raw_nanosleep(&ts, NULL);
        else usleep(400 * 1000);
        direct_elf_scan();
        int cur_hits = atomic_load_explicit(&g_direct_hits, memory_order_relaxed);
        if (cur_hits != last_hits) {
            char mods[384];
            format_recorded_modules(mods, sizeof(mods));
            LOGI("direct-elf scan: hits=%d modules=[%s]", cur_hits, mods);
            last_hits = cur_hits;
        }
    }
    return NULL;
}

/* ------------------------------------------------------------------ *
 *  ByteHook Install / Uninstall & Backend Selection
 * ------------------------------------------------------------------ */
static void on_hooked_cb(bytehook_stub_t task_stub, int status_code,
                         const char *caller_path_name, const char *sym_name,
                         void *new_func, void *prev_func, void *arg) {
    (void)task_stub; (void)sym_name; (void)new_func; (void)prev_func; (void)arg;
    if (status_code == BYTEHOOK_STATUS_CODE_OK) {
        atomic_fetch_add_explicit(&g_bh_hits, 1, memory_order_relaxed);
        record_module(caller_path_name);
    }
}

static void uninstall_bytehook_hooks(void) {
    for (size_t i = 0; i < ENTRY_COUNT; i++) {
        if (g_entries[i].stub != NULL) {
            bytehook_unhook(g_entries[i].stub);
            g_entries[i].stub = NULL;
        }
    }
    atomic_store_explicit(&g_bh_hits, 0, memory_order_relaxed);
}

static void install_bytehook_hooks(void) {
    for (size_t i = 0; i < ENTRY_COUNT; i++) {
        if (g_entries[i].stub == NULL) {
            g_entries[i].stub = bytehook_hook_partial(
                caller_allow_filter,
                NULL,
                NULL,
                g_entries[i].sym_name,
                g_entries[i].bh_func,
                on_hooked_cb,
                NULL
            );
        }
    }
}

static void activate_direct_elf_locked(void) {
    uninstall_bytehook_hooks();
    clear_recorded_modules();
    atomic_store_explicit(&g_backend, BACKEND_DIRECT_ELF, memory_order_relaxed);
    direct_elf_scan();
    if (!atomic_exchange(&g_watchdog_run, 1)) {
        pthread_create(&g_watchdog_thread, NULL, watchdog_main, NULL);
    }
    char mods[384];
    format_recorded_modules(mods, sizeof(mods));
    LOGI("switched to direct-elf backend: hits=%d modules=[%s]", atomic_load(&g_direct_hits), mods);
}

static int speedhack_start(int mode) {
    pthread_mutex_lock(&g_init_lock);
    atomic_store_explicit(&g_mode, mode, memory_order_relaxed);
    if (g_inited) {
        pthread_mutex_unlock(&g_init_lock);
        return 1;
    }
    resolve_raw_libc();
    if (raw_clock_gettime == NULL) {
        LOGE("failed to resolve raw clock_gettime");
        pthread_mutex_unlock(&g_init_lock);
        return 0;
    }

    atomic_store_explicit(&g_enabled, 0, memory_order_relaxed);
    atomic_store_explicit(&g_paused, 0, memory_order_relaxed);
    update_anchor(1);
    install_bytehook_hooks();
    g_last_mod_count = count_target_modules();
    if (g_last_mod_count > 0 && atomic_load(&g_bh_hits) == 0) {
        activate_direct_elf_locked();
    }
    g_inited = 1;
    LOGI("speedhack initialized (mode=%d, backend=%d, bh_hits=%d, dir_hits=%d)",
         mode, atomic_load(&g_backend), atomic_load(&g_bh_hits), atomic_load(&g_direct_hits));
    pthread_mutex_unlock(&g_init_lock);
    return 1;
}

/* ------------------------------------------------------------------ *
 *  JNI Interface
 * ------------------------------------------------------------------ */
JNIEXPORT jboolean JNICALL
Java_com_kamispeed_speedhack_Speed_nativeInit(JNIEnv *env, jclass clazz, jint mode) {
    (void)env; (void)clazz;
    return speedhack_start((int)mode) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL
Java_com_kamispeed_speedhack_Speed_nativeSetMode(JNIEnv *env, jclass clazz, jint mode) {
    (void)env; (void)clazz;
    pthread_mutex_lock(&g_init_lock);
    if (atomic_load(&g_mode) != (int)mode) {
        atomic_store(&g_mode, (int)mode);
        if (g_inited) {
            if (atomic_load(&g_backend) == BACKEND_BYTEHOOK) {
                uninstall_bytehook_hooks();
                clear_recorded_modules();
                install_bytehook_hooks();
            } else {
                direct_elf_scan();
            }
            LOGI("switched mode -> %d (backend=%d, bh=%d, dir=%d)",
                 (int)mode, atomic_load(&g_backend), atomic_load(&g_bh_hits), atomic_load(&g_direct_hits));
        }
    }
    pthread_mutex_unlock(&g_init_lock);
    return JNI_TRUE;
}

JNIEXPORT void JNICALL
Java_com_kamispeed_speedhack_Speed_nativeSetScale(JNIEnv *env, jclass clazz, jdouble scale) {
    (void)env; (void)clazz;
    if (scale < 0.1) scale = 0.1;
    if (scale > 50.0) scale = 50.0;
    int milli = (int)(scale * 1000.0 + 0.5);
    if (milli < 100) milli = 100;
    if (milli > 50000) milli = 50000;
    atomic_store_explicit(&g_scale_milli, milli, memory_order_relaxed);
    update_anchor(0);
    LOGI("speed -> %.2fx enabled=%d paused=%d hits=%d backend=%d",
         (double)milli / 1000.0,
         atomic_load(&g_enabled),
         atomic_load(&g_paused),
         atomic_load(&g_backend) == BACKEND_DIRECT_ELF ? atomic_load(&g_direct_hits) : atomic_load(&g_bh_hits),
         atomic_load(&g_backend));
}

JNIEXPORT jdouble JNICALL
Java_com_kamispeed_speedhack_Speed_nativeGetScale(JNIEnv *env, jclass clazz) {
    (void)env; (void)clazz;
    int m = atomic_load_explicit(&g_scale_milli, memory_order_relaxed);
    return (jdouble)((double)m / 1000.0);
}

JNIEXPORT void JNICALL
Java_com_kamispeed_speedhack_Speed_nativeSetEnabled(JNIEnv *env, jclass clazz, jboolean on) {
    (void)env; (void)clazz;
    atomic_store_explicit(&g_enabled, on ? 1 : 0, memory_order_relaxed);
    update_anchor(0);
    LOGI("enabled -> %d (scale=%.2fx hits=%d backend=%d)",
         (int)on,
         (double)atomic_load(&g_scale_milli) / 1000.0,
         atomic_load(&g_backend) == BACKEND_DIRECT_ELF ? atomic_load(&g_direct_hits) : atomic_load(&g_bh_hits),
         atomic_load(&g_backend));
}

JNIEXPORT jboolean JNICALL
Java_com_kamispeed_speedhack_Speed_nativeIsEnabled(JNIEnv *env, jclass clazz) {
    (void)env; (void)clazz;
    return atomic_load_explicit(&g_enabled, memory_order_relaxed) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_kamispeed_speedhack_Speed_nativeSetPaused(JNIEnv *env, jclass clazz, jboolean paused) {
    (void)env; (void)clazz;
    atomic_store_explicit(&g_paused, paused ? 1 : 0, memory_order_relaxed);
    update_anchor(0);
}

JNIEXPORT jboolean JNICALL
Java_com_kamispeed_speedhack_Speed_nativeIsPaused(JNIEnv *env, jclass clazz) {
    (void)env; (void)clazz;
    return atomic_load_explicit(&g_paused, memory_order_relaxed) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_kamispeed_speedhack_Speed_nativeSetScaleIo(JNIEnv *env, jclass clazz, jboolean on) {
    (void)env; (void)clazz;
    atomic_store_explicit(&g_scale_io, on ? 1 : 0, memory_order_relaxed);
}

JNIEXPORT jboolean JNICALL
Java_com_kamispeed_speedhack_Speed_nativeIsScaleIo(JNIEnv *env, jclass clazz) {
    (void)env; (void)clazz;
    return atomic_load_explicit(&g_scale_io, memory_order_relaxed) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_kamispeed_speedhack_Speed_nativeHookCount(JNIEnv *env, jclass clazz) {
    (void)env; (void)clazz;
    if (atomic_load_explicit(&g_backend, memory_order_relaxed) == BACKEND_DIRECT_ELF) {
        return (jint)atomic_load_explicit(&g_direct_hits, memory_order_relaxed);
    }
    return (jint)atomic_load_explicit(&g_bh_hits, memory_order_relaxed);
}

JNIEXPORT jint JNICALL
Java_com_kamispeed_speedhack_Speed_nativeRescan(JNIEnv *env, jclass clazz) {
    (void)env; (void)clazz;
    pthread_mutex_lock(&g_init_lock);
    if (!g_inited) {
        pthread_mutex_unlock(&g_init_lock);
        return 0;
    }
    int cur = count_target_modules();
    if (atomic_load(&g_backend) == BACKEND_BYTEHOOK) {
        int bh = atomic_load(&g_bh_hits);
        if (cur != g_last_mod_count || bh == 0) {
            uninstall_bytehook_hooks();
            clear_recorded_modules();
            install_bytehook_hooks();
            g_last_mod_count = cur;
            bh = atomic_load(&g_bh_hits);
            if (cur > 0 && bh == 0) {
                activate_direct_elf_locked();
            } else {
                LOGI("rescan (bytehook): modules=%d hits=%d", cur, bh);
            }
        }
    } else {
        direct_elf_scan();
        g_last_mod_count = cur;
    }
    int out = (atomic_load(&g_backend) == BACKEND_DIRECT_ELF)
        ? atomic_load(&g_direct_hits)
        : atomic_load(&g_bh_hits);
    pthread_mutex_unlock(&g_init_lock);
    return (jint)out;
}

JNIEXPORT jlong JNICALL
Java_com_kamispeed_speedhack_Speed_nativeVirtOffsetMs(JNIEnv *env, jclass clazz) {
    (void)env; (void)clazz;
    anchor_snap_t a;
    read_anchor(&a);
    return (jlong)((a.mono_virt - a.mono_real) / NS_PER_MSEC);
}

JNIEXPORT jstring JNICALL
Java_com_kamispeed_speedhack_Speed_nativeGetHookedModulesSummary(JNIEnv *env, jclass clazz) {
    (void)clazz;
    char buf[MAX_MOD_NAMES * (MOD_NAME_LEN + 2) + 32];
    const char *prefix = (atomic_load_explicit(&g_backend, memory_order_relaxed) == BACKEND_DIRECT_ELF)
        ? "[direct-elf] "
        : "[bytehook] ";
    size_t pos = (size_t)snprintf(buf, sizeof(buf), "%s", prefix);
    pthread_mutex_lock(&g_mod_lock);
    for (int i = 0; i < g_mod_count && pos + MOD_NAME_LEN + 4 < sizeof(buf); i++) {
        if (i > 0) {
            buf[pos++] = ',';
            buf[pos++] = ' ';
        }
        int n = snprintf(buf + pos, sizeof(buf) - pos, "%s", g_mod_names[i]);
        if (n > 0) pos += (size_t)n;
    }
    pthread_mutex_unlock(&g_mod_lock);
    return (*env)->NewStringUTF(env, buf);
}
