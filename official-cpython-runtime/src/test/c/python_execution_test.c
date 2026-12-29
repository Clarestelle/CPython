/*
 * Host-side test for python_execution.h — the real execution core used by the JNI layer.
 * Needs host CPython >= 3.12 development headers and pthreads.
 */
#include <Python.h>
#include <pthread.h>
#include <stdio.h>
#include <string.h>
#include <time.h>
#include "../../main/cpp/python_execution.h"

static int failures = 0;

#define CHECK(cond, label) do { \
    if (cond) { printf("PASS %s\n", label); } \
    else { printf("FAIL %s\n", label); failures++; } \
} while (0)

static const char *text_of(PyObject *value) {
    const char *text = value != NULL ? PyUnicode_AsUTF8(value) : NULL;
    return text != NULL ? text : "";
}

static void run(const char *code, cpython_run_result *out) {
    cpython_run_source(code, "<test>", 0, out);
}

static void run_as(const char *code, const char *name, int isolated, cpython_run_result *out) {
    cpython_run_source(code, name, isolated, out);
}

static void release(cpython_run_result *out) {
    Py_XDECREF(out->stdout_value);
    Py_XDECREF(out->stderr_value);
}

static void *cancel_after_start(void *unused) {
    (void)unused;
    struct timespec pause = {0, 10 * 1000 * 1000};
    for (int attempt = 0; attempt < 500; attempt++) {
        if (atomic_load(&g_active_execution_id) != 0) {
            nanosleep(&pause, NULL);
            long delivered = cpython_request_cancel();
            return (void *)delivered;
        }
        nanosleep(&pause, NULL);
    }
    return (void *)0L;
}

int main(void) {
    Py_Initialize();
    cpython_run_result r;

    run("print('hello')\nimport sys\nprint('oops', file=sys.stderr)", &r);
    CHECK(r.exit_code == 0 && strcmp(text_of(r.stdout_value), "hello\n") == 0, "stdout captured");
    CHECK(strcmp(text_of(r.stderr_value), "oops\n") == 0, "stderr captured");
    release(&r);

    PyObject *before = PySys_GetObject("stdout");
    run("print('x')", &r);
    CHECK(PySys_GetObject("stdout") == before, "sys.stdout restored");
    release(&r);

    run("1/0", &r);
    CHECK(r.exit_code == 1 && strstr(text_of(r.stderr_value), "ZeroDivisionError") != NULL, "runtime error -> 1 + traceback");
    release(&r);

    run("def broken(:\n", &r);
    CHECK(r.exit_code == 1 && strstr(text_of(r.stderr_value), "SyntaxError") != NULL, "syntax error -> 1");
    release(&r);

    run("import sys\nsys.exit(3)", &r);
    CHECK(r.exit_code == 3 && !r.was_cancelled, "sys.exit(3) contained");
    release(&r);

    run("import sys\nsys.exit('bye')", &r);
    CHECK(r.exit_code == 1 && strstr(text_of(r.stderr_value), "bye") != NULL, "sys.exit(str) -> 1 + message");
    release(&r);

    run("shared_value = 41", &r);
    release(&r);
    run("print(shared_value + 1)", &r);
    CHECK(strcmp(text_of(r.stdout_value), "42\n") == 0, "__main__ state persists across runs");
    release(&r);

    run_as("print(__file__)", "/data/work/script.py", 0, &r);
    CHECK(strcmp(text_of(r.stdout_value), "/data/work/script.py\n") == 0, "__file__ set for real file names");
    release(&r);

    run_as("print('__file__' in globals() and __file__)", "<embedded>", 0, &r);
    CHECK(strcmp(text_of(r.stdout_value), "/data/work/script.py\n") == 0,
          "<embedded> leaves __file__ untouched");
    release(&r);

    run_as("print(__name__)", "<embedded>", 1, &r);
    CHECK(strcmp(text_of(r.stdout_value), "__main__\n") == 0, "isolated run has __name__ == __main__");
    release(&r);

    run_as("print('shared_value' in globals())", "<embedded>", 1, &r);
    CHECK(strcmp(text_of(r.stdout_value), "False\n") == 0, "isolated globals do not see shared state");
    release(&r);

    run_as("leaked_from_isolated = 1", "<embedded>", 1, &r);
    release(&r);
    run("print('leaked_from_isolated' in globals())", &r);
    CHECK(strcmp(text_of(r.stdout_value), "False\n") == 0, "isolated run does not pollute __main__");
    release(&r);

    run("input('? ')", &r);
    CHECK(r.exit_code == 1 && strstr(text_of(r.stderr_value), "EOFError") != NULL, "input() raises EOFError");
    release(&r);

    PyObject *stdin_before = PySys_GetObject("stdin");
    run("pass", &r);
    CHECK(PySys_GetObject("stdin") == stdin_before, "sys.stdin restored");
    release(&r);

    /* sys.stdin 原本不存在時，執行後也必須維持不存在。 */
    Py_INCREF(stdin_before);
    CHECK(PySys_SetObject("stdin", NULL) == 0, "remove sys.stdin for restoration test");
    run("pass", &r);
    CHECK(PySys_GetObject("stdin") == NULL, "missing sys.stdin remains missing after execution");
    release(&r);
    CHECK(PySys_SetObject("stdin", stdin_before) == 0, "restore host test stdin");
    Py_DECREF(stdin_before);

    CHECK(cpython_request_cancel() == 0, "cancel while idle is a no-op");

    pthread_t canceller;
    pthread_create(&canceller, NULL, cancel_after_start, NULL);
    run("while True:\n    pass\n", &r);
    void *delivered = NULL;
    Py_BEGIN_ALLOW_THREADS
    pthread_join(canceller, &delivered);
    Py_END_ALLOW_THREADS
    CHECK((long)delivered == 1, "cancel request delivered");
    CHECK(r.was_cancelled == 1 && r.exit_code == 130, "busy loop cancelled -> 130");
    release(&r);

    run("print('after cancel')", &r);
    CHECK(r.exit_code == 0 && !r.was_cancelled && strcmp(text_of(r.stdout_value), "after cancel\n") == 0,
          "next run unaffected by earlier cancel");
    release(&r);

    Py_Finalize();
    if (failures != 0) {
        printf("%d FAILED\n", failures);
        return 1;
    }
    printf("ALL PASSED\n");
    return 0;
}
