#define _GNU_SOURCE

#include <jni.h>
#include <errno.h>
#include <fcntl.h>
#include <poll.h>
#include <signal.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/ioctl.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <time.h>
#include <unistd.h>
#include <termios.h>

extern char **environ;

static int64_t monotonic_millis(void) {
    struct timespec now;
    if (clock_gettime(CLOCK_MONOTONIC, &now) != 0) return 0;
    return (int64_t)now.tv_sec * 1000 + now.tv_nsec / 1000000;
}

static void throw_io(JNIEnv *env, const char *operation, int error_number) {
    char message[256];
    const char *detail = strerror(error_number);
    (void)snprintf(message, sizeof(message), "%s failed (errno=%d): %s",
                   operation, error_number, detail != NULL ? detail : "unknown error");
    jclass exception_class = (*env)->FindClass(env, "java/io/IOException");
    if (exception_class != NULL) {
        (*env)->ThrowNew(env, exception_class, message);
        (*env)->DeleteLocalRef(env, exception_class);
    }
}

static int wait_child(pid_t pid, int timeout_ms, int *exit_code) {
    const int64_t start_ms = monotonic_millis();
    for (;;) {
        int status = 0;
        pid_t result = waitpid(pid, &status, WNOHANG);
        if (result == pid) {
            if (WIFEXITED(status)) *exit_code = WEXITSTATUS(status);
            else if (WIFSIGNALED(status)) *exit_code = 128 + WTERMSIG(status);
            else *exit_code = 255;
            return 1;
        }
        if (result < 0) {
            if (errno == EINTR) continue;
            if (errno == ECHILD) return 1;
            return -1;
        }
        if (timeout_ms == 0) return 0;
        if (timeout_ms > 0 && monotonic_millis() - start_ms >= timeout_ms) return 0;
        struct timespec pause_time = {0, 10 * 1000 * 1000};
        while (nanosleep(&pause_time, &pause_time) < 0 && errno == EINTR) {}
    }
}

static void child_report_error(int fd, int error_number) {
    (void)write(fd, &error_number, sizeof(error_number));
    _exit(127);
}

JNIEXPORT jintArray JNICALL
Java_org_clarestelle_cpython_terminal_NativePty_openShell(
    JNIEnv *env, jclass clazz, jint columns, jint rows
) {
    (void)clazz;
    if (columns <= 0 || rows <= 0) {
        throw_io(env, "PTY dimensions", EINVAL);
        return NULL;
    }

    int master_fd = posix_openpt(O_RDWR | O_NOCTTY | O_CLOEXEC);
    if (master_fd < 0) {
        throw_io(env, "posix_openpt", errno);
        return NULL;
    }

    int error_number = 0;
    if (grantpt(master_fd) != 0 || unlockpt(master_fd) != 0) {
        error_number = errno;
        close(master_fd);
        throw_io(env, "grantpt/unlockpt", error_number);
        return NULL;
    }

    char slave_name[128];
    int name_result = ptsname_r(master_fd, slave_name, sizeof(slave_name));
    if (name_result != 0) {
        close(master_fd);
        throw_io(env, "ptsname_r", name_result);
        return NULL;
    }

    int slave_fd = open(slave_name, O_RDWR | O_NOCTTY | O_CLOEXEC);
    if (slave_fd < 0) {
        error_number = errno;
        close(master_fd);
        throw_io(env, "open PTY slave", error_number);
        return NULL;
    }

    struct winsize window_size;
    memset(&window_size, 0, sizeof(window_size));
    window_size.ws_col = (unsigned short)columns;
    window_size.ws_row = (unsigned short)rows;
    if (ioctl(master_fd, TIOCSWINSZ, &window_size) != 0) {
        error_number = errno;
        close(slave_fd);
        close(master_fd);
        throw_io(env, "TIOCSWINSZ", error_number);
        return NULL;
    }

    int error_pipe[2];
    if (pipe(error_pipe) != 0) {
        error_number = errno;
        close(slave_fd);
        close(master_fd);
        throw_io(env, "pipe", error_number);
        return NULL;
    }
    if (fcntl(error_pipe[1], F_SETFD, FD_CLOEXEC) != 0) {
        error_number = errno;
        close(error_pipe[0]); close(error_pipe[1]);
        close(slave_fd); close(master_fd);
        throw_io(env, "fcntl(FD_CLOEXEC)", error_number);
        return NULL;
    }

    pid_t child = fork();
    if (child < 0) {
        error_number = errno;
        close(error_pipe[0]); close(error_pipe[1]);
        close(slave_fd); close(master_fd);
        throw_io(env, "fork", error_number);
        return NULL;
    }

    if (child == 0) {
        close(error_pipe[0]);
        if (setsid() < 0) child_report_error(error_pipe[1], errno);
        if (ioctl(slave_fd, TIOCSCTTY, 0) < 0) child_report_error(error_pipe[1], errno);
        /* 確保互動式 Shell 是控制終端的前景程序群組，避免讀取時遭 SIGTTIN 停止。 */
        if (tcsetpgrp(slave_fd, getpid()) < 0) child_report_error(error_pipe[1], errno);
        if (dup2(slave_fd, STDIN_FILENO) < 0) child_report_error(error_pipe[1], errno);
        if (dup2(slave_fd, STDOUT_FILENO) < 0) child_report_error(error_pipe[1], errno);
        if (dup2(slave_fd, STDERR_FILENO) < 0) child_report_error(error_pipe[1], errno);
        close(master_fd);
        if (slave_fd > STDERR_FILENO) close(slave_fd);
        char *const arguments[] = {(char *)"sh", (char *)"-i", NULL};
        execve("/system/bin/sh", arguments, environ);
        child_report_error(error_pipe[1], errno);
    }

    close(error_pipe[1]);
    close(slave_fd);
    int child_error = 0;
    ssize_t handshake;
    do {
        handshake = read(error_pipe[0], &child_error, sizeof(child_error));
    } while (handshake < 0 && errno == EINTR);
    int handshake_errno = errno;
    close(error_pipe[0]);

    if (handshake < 0 || handshake > 0) {
        int ignored_exit_code = 127;
        (void)wait_child(child, 1000, &ignored_exit_code);
        close(master_fd);
        throw_io(env, handshake < 0 ? "read exec handshake" : "exec /system/bin/sh",
                 handshake < 0 ? handshake_errno : child_error);
        return NULL;
    }

    jint values[2] = {(jint)master_fd, (jint)child};
    jintArray result = (*env)->NewIntArray(env, 2);
    if (result == NULL) {
        kill(-child, SIGKILL);
        int ignored_exit_code = 127;
        (void)wait_child(child, 1000, &ignored_exit_code);
        close(master_fd);
        return NULL;
    }
    (*env)->SetIntArrayRegion(env, result, 0, 2, values);
    return result;
}

JNIEXPORT jint JNICALL
Java_org_clarestelle_cpython_terminal_NativePty_read(
    JNIEnv *env, jclass clazz, jint fd, jbyteArray buffer,
    jint offset, jint length, jint timeout_ms
) {
    (void)clazz;
    if (fd < 0 || buffer == NULL || offset < 0 || length < 0 ||
        offset > (*env)->GetArrayLength(env, buffer) - length || timeout_ms < 0) {
        throw_io(env, "PTY read arguments", EINVAL);
        return -1;
    }

    struct pollfd descriptor = {fd, POLLIN | POLLHUP | POLLERR, 0};
    int poll_result;
    do {
        poll_result = poll(&descriptor, 1, timeout_ms);
    } while (poll_result < 0 && errno == EINTR);
    if (poll_result == 0) return -1;
    if (poll_result < 0) {
        throw_io(env, "poll PTY", errno);
        return -1;
    }

    jbyte *bytes = (*env)->GetByteArrayElements(env, buffer, NULL);
    if (bytes == NULL) return -1;
    ssize_t count;
    do {
        count = read(fd, bytes + offset, (size_t)length);
    } while (count < 0 && errno == EINTR);
    int read_errno = errno;
    (*env)->ReleaseByteArrayElements(env, buffer, bytes, count > 0 ? 0 : JNI_ABORT);
    if (count < 0 && (read_errno == EIO || read_errno == EAGAIN)) return 0;
    if (count < 0) {
        throw_io(env, "read PTY", read_errno);
        return -1;
    }
    return (jint)count;
}

JNIEXPORT jint JNICALL
Java_org_clarestelle_cpython_terminal_NativePty_write(
    JNIEnv *env, jclass clazz, jint fd, jbyteArray buffer, jint offset, jint length
) {
    (void)clazz;
    if (fd < 0 || buffer == NULL || offset < 0 || length < 0 ||
        offset > (*env)->GetArrayLength(env, buffer) - length) {
        throw_io(env, "PTY write arguments", EINVAL);
        return -1;
    }
    jbyte *bytes = (*env)->GetByteArrayElements(env, buffer, NULL);
    if (bytes == NULL) return -1;
    ssize_t count;
    do {
        count = write(fd, bytes + offset, (size_t)length);
    } while (count < 0 && errno == EINTR);
    int write_errno = errno;
    (*env)->ReleaseByteArrayElements(env, buffer, bytes, JNI_ABORT);
    if (count < 0) {
        throw_io(env, "write PTY", write_errno);
        return -1;
    }
    return (jint)count;
}

JNIEXPORT void JNICALL
Java_org_clarestelle_cpython_terminal_NativePty_resize(
    JNIEnv *env, jclass clazz, jint fd, jint columns, jint rows
) {
    (void)clazz;
    if (fd < 0 || columns <= 0 || rows <= 0) {
        throw_io(env, "PTY resize arguments", EINVAL);
        return;
    }
    struct winsize window_size;
    memset(&window_size, 0, sizeof(window_size));
    window_size.ws_col = (unsigned short)columns;
    window_size.ws_row = (unsigned short)rows;
    if (ioctl(fd, TIOCSWINSZ, &window_size) != 0) {
        throw_io(env, "TIOCSWINSZ", errno);
    }
}

JNIEXPORT jint JNICALL
Java_org_clarestelle_cpython_terminal_NativePty_waitFor(
    JNIEnv *env, jclass clazz, jint pid, jint timeout_ms
) {
    (void)clazz;
    if (pid <= 0 || timeout_ms < -1) {
        throw_io(env, "waitFor arguments", EINVAL);
        return INT32_MIN;
    }
    int exit_code = 255;
    int result = wait_child((pid_t)pid, timeout_ms, &exit_code);
    if (result < 0) {
        throw_io(env, "waitpid", errno);
        return INT32_MIN;
    }
    return result == 0 ? INT32_MIN : exit_code;
}

JNIEXPORT void JNICALL
Java_org_clarestelle_cpython_terminal_NativePty_closeSession(
    JNIEnv *env, jclass clazz, jint fd, jint pid
) {
    (void)clazz;
    if (fd >= 0 && close(fd) != 0 && errno != EINTR) {
        throw_io(env, "close PTY master", errno);
        return;
    }
    if (pid <= 0) return;

    (void)kill(-(pid_t)pid, SIGHUP);
    int exit_code = 255;
    int result = wait_child((pid_t)pid, 1000, &exit_code);
    if (result == 0) {
        (void)kill(-(pid_t)pid, SIGTERM);
        result = wait_child((pid_t)pid, 1000, &exit_code);
    }
    if (result == 0) {
        (void)kill(-(pid_t)pid, SIGKILL);
        result = wait_child((pid_t)pid, -1, &exit_code);
    }
    if (result < 0) throw_io(env, "reap PTY child", errno);
}
