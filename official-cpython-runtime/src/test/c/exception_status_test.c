/*
 * Host-side regression test for python_exception_status.h.
 * Compiled against CPython >= 3.12 with development headers.
 * The harness mirrors the JNI execution path: compile, evaluate, consume errors.
 */
#include <Python.h>
#include <limits.h>
#include <stdio.h>
#include <string.h>
#include "../../main/cpp/python_exception_status.h"

static int failures = 0;

static int run(const char *source, int cancelled, char *stderr_text, size_t stderr_size) {
    PyObject *io = PyImport_ImportModule("io");
    if (io == NULL) {
        PyErr_Print();
        return 1;
    }
    PyObject *string_io = PyObject_GetAttrString(io, "StringIO");
    PyObject *capture = string_io != NULL ? PyObject_CallNoArgs(string_io) : NULL;
    PyObject *original = PySys_GetObject("stderr");
    Py_XINCREF(original);
    if (capture == NULL || PySys_SetObject("stderr", capture) != 0) {
        PyErr_Print();
        Py_XDECREF(capture);
        Py_XDECREF(string_io);
        Py_DECREF(io);
        Py_XDECREF(original);
        return 1;
    }

    PyObject *globals = PyDict_New();
    if (globals == NULL || PyDict_SetItemString(globals, "__builtins__", PyEval_GetBuiltins()) != 0) {
        PyErr_Print();
        Py_XDECREF(globals);
        PySys_SetObject("stderr", original);
        Py_XDECREF(original);
        Py_DECREF(capture);
        Py_XDECREF(string_io);
        Py_DECREF(io);
        return 1;
    }
    int exit_code = 0;
    PyObject *compiled = Py_CompileString(source, "<test>", Py_file_input);
    PyObject *result = compiled != NULL ? PyEval_EvalCode(compiled, globals, globals) : NULL;
    if (result == NULL) {
        exit_code = cpython_consume_exception(cancelled);
    }
    Py_XDECREF(result);
    Py_XDECREF(compiled);
    Py_DECREF(globals);

    PyObject *text = PyObject_CallMethod(capture, "getvalue", NULL);
    const char *utf8 = text != NULL ? PyUnicode_AsUTF8(text) : "";
    snprintf(stderr_text, stderr_size, "%s", utf8 != NULL ? utf8 : "");
    Py_XDECREF(text);
    PySys_SetObject("stderr", original);
    Py_XDECREF(original);
    Py_DECREF(capture);
    Py_DECREF(string_io);
    Py_DECREF(io);
    if (PyErr_Occurred()) {
        fprintf(stderr, "FAIL: error indicator left set after %s\\n", source);
        PyErr_Clear();
        failures++;
    }
    return exit_code;
}

static void expect(const char *source, int cancelled, int want_code, const char *want_stderr_contains) {
    char text[4096];
    int code = run(source, cancelled, text, sizeof(text));
    int ok = code == want_code &&
             (want_stderr_contains == NULL || strstr(text, want_stderr_contains) != NULL);
    printf("%s  %-46s exit=%d (want %d)\\n", ok ? "ok  " : "FAIL", source, code, want_code);
    if (!ok) {
        failures++;
        printf("      stderr was: %s\\n", text);
    }
}

int main(void) {
    Py_Initialize();

    expect("pass", 0, 0, NULL);
    expect("import sys; sys.exit(3)", 0, 3, NULL);
    expect("import sys; sys.exit()", 0, 0, NULL);
    expect("import sys; sys.exit(None)", 0, 0, NULL);
    expect("raise SystemExit(0)", 0, 0, NULL);
    expect("raise SystemExit(-1)", 0, -1, NULL);
    expect("raise SystemExit(True)", 0, 1, NULL);
    expect("raise SystemExit(2**70)", 0, 1, NULL);
    expect("raise SystemExit(2147483647)", 0, 2147483647, NULL);
    expect("raise SystemExit(2147483648)", 0, (int)2147483648L, NULL);
    expect("raise SystemExit(-2147483649)", 0, (int)-2147483649L, NULL);
    expect("raise SystemExit('bye')", 0, 1, "bye\\n");
    expect("raise SystemExit(('a', 2))", 0, 1, "('a', 2)");
    expect("exit(4)", 0, 4, NULL);
    expect("import os\\ntry:\\n    raise SystemExit(7)\\nfinally:\\n    pass", 0, 7, NULL);
    expect("1/0", 0, 1, "ZeroDivisionError");
    expect("def f(:", 0, 1, "SyntaxError");
    expect("raise KeyboardInterrupt", 1, 130, "KeyboardInterrupt");
    expect("raise KeyboardInterrupt", 0, 1, "KeyboardInterrupt");
    expect("raise SystemExit(9)", 1, 9, NULL);

    char text[256];
    int code = run("x = 40 + 2", 0, text, sizeof(text));
    if (code != 0) {
        printf("FAIL interpreter unusable after SystemExit cases\\n");
        failures++;
    }

    if (Py_FinalizeEx() < 0) failures++;
    if (failures != 0) {
        printf("%d FAILED\\n", failures);
        return 1;
    }
    printf("ALL PASSED\\n");
    return 0;
}
