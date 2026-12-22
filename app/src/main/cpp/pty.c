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
    for (int i = 0; i < n; i++)
        r[i] = (char *) (*e)->GetStringUTFChars(e, (*e)->GetObjectArrayElement(e, a, i), 0);
    return r;
}
JNIEXPORT jintArray JNICALL Java_com_pocketdock_app_Pty_start(JNIEnv *e, jclass c, jobjectArray args, jobjectArray env) {
    char **argv = strings(e, args), **envp = strings(e, env);
    int fd = -1;
    pid_t pid = forkpty(&fd, 0, 0, 0);
    if (pid == 0) { execve(argv[0], argv, envp); _exit(127); }
    jint out[2] = {pid, fd};
    jintArray r = (*e)->NewIntArray(e, 2);
    (*e)->SetIntArrayRegion(e, r, 0, 2, out);
    return r;
}
JNIEXPORT void JNICALL Java_com_pocketdock_app_Pty_resize(JNIEnv *e, jclass c, jint fd, jint cols, jint rows) {
    struct winsize w = {rows, cols, 0, 0};
    ioctl(fd, TIOCSWINSZ, &w);
}
JNIEXPORT void JNICALL Java_com_pocketdock_app_Pty_stop(JNIEnv *e, jclass c, jint pid) {
    kill(-pid, SIGKILL);
    waitpid(pid, 0, 0);
}
