// Starts ffmpeg / ffprobe as child processes with inherited file descriptors.
//
// java.lang.ProcessBuilder closes every descriptor above stderr in the child, so it cannot hand
// over the descriptors that the Storage Access Framework gives us. This launcher can.
#include <errno.h>
#include <fcntl.h>
#include <jni.h>
#include <signal.h>
#include <stdlib.h>
#include <string.h>
#include <sys/resource.h>
#include <sys/wait.h>
#include <unistd.h>

static char **to_argv(JNIEnv *env, jobjectArray arr) {
    jsize n = (*env)->GetArrayLength(env, arr);
    char **out = calloc((size_t) n + 1, sizeof(char *));
    if (!out) return NULL;
    for (jsize i = 0; i < n; i++) {
        // Strings arrive as UTF-8 byte arrays: JNI's "modified UTF-8" would break emoji in file names.
        jbyteArray b = (jbyteArray) (*env)->GetObjectArrayElement(env, arr, i);
        jsize len = (*env)->GetArrayLength(env, b);
        out[i] = malloc((size_t) len + 1);
        if (out[i]) {
            (*env)->GetByteArrayRegion(env, b, 0, len, (jbyte *) out[i]);
            out[i][len] = 0;
        }
        (*env)->DeleteLocalRef(env, b);
    }
    return out;
}

static void free_argv(char **v) {
    if (!v) return;
    for (char **p = v; *p; p++) free(*p);
    free(v);
}

__attribute__((visibility("default"))) JNIEXPORT jint JNICALL
Java_com_riyadm_codeclyra_engine_NativeExec_spawn(JNIEnv *env, jclass cls, jobjectArray jargv,
                                                  jobjectArray jenv, jintArray jkeep,
                                                  jintArray jpipes, jint niceness) {
    (void) cls;
    int out[2] = {-1, -1}, err[2] = {-1, -1};
    char **argv = to_argv(env, jargv);
    char **envp = to_argv(env, jenv);
    jsize nkeep = (*env)->GetArrayLength(env, jkeep);
    jint *keep = (*env)->GetIntArrayElements(env, jkeep, NULL);
    int pid = -ENOMEM;

    if (argv && envp && keep) {
        if (pipe2(out, O_CLOEXEC) == 0 && pipe2(err, O_CLOEXEC) == 0) {
            pid = fork();
            if (pid == 0) {
                // Only async-signal-safe calls are allowed between fork and exec.
                sigset_t none;
                sigemptyset(&none);
                sigprocmask(SIG_SETMASK, &none, NULL);
                signal(SIGPIPE, SIG_DFL);
                int devnull = open("/dev/null", O_RDONLY);
                if (devnull >= 0) dup2(devnull, 0);
                dup2(out[1], 1);
                dup2(err[1], 2);
                for (jsize i = 0; i < nkeep; i++) {
                    fcntl(keep[i], F_SETFD, 0);
                    lseek(keep[i], 0, SEEK_SET);
                }
                setpriority(PRIO_PROCESS, 0, niceness);
                execve(argv[0], argv, envp);
                _exit(127);
            }
            if (pid < 0) pid = -errno;
        } else {
            pid = -errno;
        }
    }
    if (out[1] >= 0) close(out[1]);
    if (err[1] >= 0) close(err[1]);
    if (pid > 0) {
        jint fds[2] = {out[0], err[0]};
        (*env)->SetIntArrayRegion(env, jpipes, 0, 2, fds);
    } else {
        if (out[0] >= 0) close(out[0]);
        if (err[0] >= 0) close(err[0]);
    }
    if (keep) (*env)->ReleaseIntArrayElements(env, jkeep, keep, JNI_ABORT);
    free_argv(argv);
    free_argv(envp);
    return pid;
}

// Exit code, or 128 + signal number when the child was killed.
__attribute__((visibility("default"))) JNIEXPORT jint JNICALL
Java_com_riyadm_codeclyra_engine_NativeExec_waitFor(JNIEnv *env, jclass cls, jint pid) {
    (void) env;
    (void) cls;
    int st = 0;
    while (waitpid(pid, &st, 0) < 0) {
        if (errno != EINTR) return -errno;
    }
    if (WIFEXITED(st)) return WEXITSTATUS(st);
    if (WIFSIGNALED(st)) return 128 + WTERMSIG(st);
    return -1;
}

__attribute__((visibility("default"))) JNIEXPORT jint JNICALL
Java_com_riyadm_codeclyra_engine_NativeExec_signal(JNIEnv *env, jclass cls, jint pid, jint sig) {
    (void) env;
    (void) cls;
    return kill(pid, sig) == 0 ? 0 : -errno;
}
