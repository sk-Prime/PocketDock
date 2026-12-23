#include <jni.h>
#include <pty.h>
#include <signal.h>
#include <stdlib.h>
#include <unistd.h>
#include <sys/ioctl.h>
#include <sys/wait.h>

static char **strings(JNIEnv *e, jobjectArray a) {
    int n = (*e)->GetArrayLength(e, a);
    char **r = calloc(n + 1, sizeof(char *));
    if (!r) return NULL;
    for (int i = 0; i < n; i++) {
        jstring s = (jstring) (*e)->GetObjectArrayElement(e, a, i);
        const char *p = s ? (*e)->GetStringUTFChars(e, s, 0) : NULL;
        r[i] = (char *) p;
        if (s) (*e)->DeleteLocalRef(e, s);
    }
    return r;
}

static void releaseStrings(JNIEnv *e, jobjectArray a, char **r) {
    if (!r) return;
    int n = (*e)->GetArrayLength(e, a);
    for (int i = 0; i < n; i++) {
        if (!r[i]) continue;
        jstring s = (jstring) (*e)->GetObjectArrayElement(e, a, i);
        if (s) {
            (*e)->ReleaseStringUTFChars(e, s, r[i]);
            (*e)->DeleteLocalRef(e, s);
        }
    }
    free(r);
}

JNIEXPORT jintArray JNICALL Java_com_pocketdock_app_Pty_start(JNIEnv *e, jclass c, jobjectArray args, jobjectArray env) {
    char **argv = strings(e, args);
    char **envp = strings(e, env);
    int fd = -1;
    pid_t pid = -1;
    if (argv && envp && argv[0]) {
        pid = forkpty(&fd, 0, 0, 0);
        if (pid == 0) {
            execve(argv[0], argv, envp);
            _exit(127);
        }
    }
    releaseStrings(e, args, argv);
    releaseStrings(e, env, envp);
    if (pid < 0 && fd >= 0) { close(fd); fd = -1; }
    jint out[2] = {(jint) pid, (jint) fd};
    jintArray r = (*e)->NewIntArray(e, 2);
    (*e)->SetIntArrayRegion(e, r, 0, 2, out);
    return r;
}

JNIEXPORT void JNICALL Java_com_pocketdock_app_Pty_resize(JNIEnv *e, jclass c, jint fd, jint cols, jint rows) {
    struct winsize w = {(unsigned short) rows, (unsigned short) cols, 0, 0};
    if (fd >= 0) ioctl(fd, TIOCSWINSZ, &w);
}

JNIEXPORT void JNICALL Java_com_pocketdock_app_Pty_stop(JNIEnv *e, jclass c, jint pid) {
    if (pid <= 0) return;
    kill(-pid, SIGKILL);
    waitpid(pid, 0, 0);
}
