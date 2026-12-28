/*
 * Who handles a signal in this process, read and never changed (SignalOwner.java).
 *
 * Android keeps two answers. The kernel's is the function it really calls. For the signals the runtime has claimed,
 * SIGSEGV first of all, that is always the runtime's own (libsigchain), whatever a library asked for: what the library
 * set is kept by libsigchain and called after it, and that is what sigaction() tells. A library that puts SIGSEGV back
 * to its default there ends the process without a crash record while /proc still shows the signal as handled.
 *
 * Built by scripts/build_signals.py; the two libraries are kept in app/src/main/jniLibs.
 */
#include <jni.h>
#include <signal.h>
#include <stdint.h>
#include <string.h>
#include <sys/syscall.h>
#include <unistd.h>

/* The address of the handler: 0 the default action, 1 ignored, -1 not told. */
JNIEXPORT jlong JNICALL
Java_com_fongmi_android_tv_diagnostics_SignalOwner_chained(JNIEnv *env, jclass type, jint number) {
    struct sigaction now;
    (void) env;
    (void) type;
    memset(&now, 0, sizeof now);
    if (sigaction(number, NULL, &now) != 0) return -1;
    return (jlong) (uintptr_t) now.sa_handler;
}

JNIEXPORT jlong JNICALL
Java_com_fongmi_android_tv_diagnostics_SignalOwner_kernel(JNIEnv *env, jclass type, jint number) {
    /* The kernel's struct begins with the handler on every architecture; the rest (flags, restorer, a mask of 64) fits. */
    uintptr_t now[8];
    (void) env;
    (void) type;
    memset(now, 0, sizeof now);
    if (syscall(__NR_rt_sigaction, number, NULL, now, (size_t) 8) != 0) return -1;
    return (jlong) now[0];
}
