#include <jni.h>
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <poll.h>
#include <signal.h>
#include <stdio.h>
#include <sys/ioctl.h>
#include <sys/wait.h>
#include <unistd.h>

#ifdef __ANDROID__
#include <pty.h>
#define SHELL "/system/bin/sh"
#define PATH_ENV "PATH=/system/bin:/system/xbin"
#elif defined(__APPLE__) && defined(PTY_HOST_TEST)
#include <util.h>
#define SHELL "/bin/sh"
#define PATH_ENV "PATH=/bin:/usr/bin"
#else
#error Only Android and the macOS PTY smoke test are supported
#endif

#define PTY(name) Java_com_example_data_ssh_PhonePty_##name
#define UNUSED __attribute__((unused))

static void fail(JNIEnv *env, const char *message) {
    (*env)->ThrowNew(env, (*env)->FindClass(env, "java/io/IOException"), message);
}

// The reader owns both resources. No other thread closes or waits for this child.
static void finish(int fd, pid_t pid) {
    close(fd);
    int status;
    for (int i = 0; i < 20; ++i) {
        pid_t result = waitpid(pid, &status, WNOHANG);
        if (result == pid || (result < 0 && errno != EINTR)) return;
        usleep(10000);
    }
    // Only the specific unreaped child, never a process group or a caller-supplied PID.
    if (pid > 0 && waitpid(pid, &status, WNOHANG) == 0) {
        kill(pid, SIGKILL);
        while (waitpid(pid, &status, 0) == -1 && errno == EINTR) {}
    }
}

JNIEXPORT jlong JNICALL PTY(spawn)(JNIEnv *env, jobject self UNUSED, jstring home, jint columns, jint rows) {
    const char *dir = (*env)->GetStringUTFChars(env, home, NULL);
    if (!dir) return 0;
    char home_env[PATH_MAX + 6], tmp_env[PATH_MAX + 8];
    snprintf(home_env, sizeof home_env, "HOME=%s", dir);
    snprintf(tmp_env, sizeof tmp_env, "TMPDIR=%s", dir);
    char *const args[] = { "sh", "-i", NULL };
    char *const vars[] = { PATH_ENV, "SHELL=" SHELL, "TERM=xterm-256color", "LANG=C.UTF-8",
        "PS1=phone@android$ ", "ANDROID_ROOT=/system", "ANDROID_DATA=/data", home_env, tmp_env, NULL };
    struct winsize size = { .ws_row = rows, .ws_col = columns };
    int master = -1;
    long limit = sysconf(_SC_OPEN_MAX);
    if (limit < 0) limit = 65536;
    pid_t pid = forkpty(&master, NULL, NULL, &size);
    if (pid == 0) {
        // Do not pass SSH sockets, app files, JVM signal masks or the parent's environment to sh.
        for (int fd = 3; fd < limit; ++fd) fcntl(fd, F_SETFD, FD_CLOEXEC);
        sigset_t mask;
        sigemptyset(&mask);
        sigprocmask(SIG_SETMASK, &mask, NULL);
        struct sigaction normal = { .sa_handler = SIG_DFL };
        const int signals[] = { SIGINT, SIGQUIT, SIGPIPE, SIGCHLD, SIGHUP, SIGTSTP, SIGTTIN, SIGTTOU };
        for (size_t i = 0; i < sizeof signals / sizeof signals[0]; ++i) sigaction(signals[i], &normal, NULL);
        if (chdir(dir) == 0) execve(SHELL, args, vars);
        const char error[] = "Cannot start the device shell.\n";
        ssize_t ignored = write(STDERR_FILENO, error, sizeof error - 1);
        (void)ignored;
        _exit(127);
    }
    (*env)->ReleaseStringUTFChars(env, home, dir);
    if (pid < 0) { fail(env, "Cannot create PTY"); return 0; }
    if (fcntl(master, F_SETFD, FD_CLOEXEC) < 0 || fcntl(master, F_SETFL, O_NONBLOCK) < 0) {
        finish(master, pid);
        fail(env, "Cannot configure PTY");
        return 0;
    }
    return ((jlong)pid << 32) | (unsigned int)master;
}

JNIEXPORT jint JNICALL PTY(receive)(JNIEnv *env, jobject self UNUSED, jint fd, jbyteArray output) {
    struct pollfd p = { .fd = fd, .events = POLLIN };
    int ready = poll(&p, 1, 400); // Bound cancellation latency without closing a descriptor under read().
    if (!ready || (ready < 0 && errno == EINTR)) return 0;
    if (ready < 0 || (p.revents & POLLNVAL)) { fail(env, "PTY poll failed"); return -1; }
    jbyte buf[8192];
    jsize capacity = (*env)->GetArrayLength(env, output);
    ssize_t n = read(fd, buf, capacity < (jsize)sizeof buf ? (size_t)capacity : sizeof buf);
    if (n > 0) {
        (*env)->SetByteArrayRegion(env, output, 0, (jsize)n, buf);
        return (jint)n;
    }
    if (n < 0 && (errno == EINTR || errno == EAGAIN) && !(p.revents & POLLHUP)) return 0;
    if (n < 0 && errno != EIO && !(p.revents & POLLHUP)) fail(env, "PTY read failed");
    return -1;
}

JNIEXPORT jint JNICALL PTY(transmit)(JNIEnv *env, jobject self UNUSED, jint fd, jbyteArray input, jint offset) {
    jbyte buf[4096];
    jsize length = (*env)->GetArrayLength(env, input) - offset;
    if (length > (jsize)sizeof buf) length = sizeof buf;
    (*env)->GetByteArrayRegion(env, input, offset, length, buf);
    if ((*env)->ExceptionCheck(env)) return -1;
    ssize_t n = write(fd, buf, (size_t)length);
    if (n < 0 && (errno == EINTR || errno == EAGAIN)) return 0;
    if (n < 0) fail(env, "PTY write failed");
    return (jint)n;
}

JNIEXPORT void JNICALL PTY(setSize)(JNIEnv *env UNUSED, jobject self UNUSED, jint fd, jint columns, jint rows) {
    struct winsize size = { .ws_row = rows, .ws_col = columns };
    ioctl(fd, TIOCSWINSZ, &size);
}

JNIEXPORT void JNICALL PTY(release)(JNIEnv *env UNUSED, jobject self UNUSED, jint fd, jint pid) {
    finish(fd, pid);
}
