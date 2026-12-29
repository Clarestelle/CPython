#ifndef CPYTHON_EXECUTION_H
#define CPYTHON_EXECUTION_H

/*
 * 與 JNI 無關的腳本執行核心：捕捉 stdout/stderr、在 __main__ 執行、
 * 轉換例外（含 SystemExit）、並支援從其他執行緒取消。
 * 抽出成標頭檔，讓 host 端 C 測試能直接測真正的執行路徑，而不是測試用副本。
 * 本標頭只能被單一編譯單元 include（含 static 狀態）。
 */
#include <Python.h>
#include <stdatomic.h>
#include <stdint.h>
#include "python_exception_status.h"

static atomic_uint_fast64_t g_next_execution_id = 1;
static atomic_uint_fast64_t g_active_execution_id = 0;
static atomic_uint_fast64_t g_cancel_requested_id = 0;
static atomic_ulong g_active_execution_thread_id = 0;

typedef struct {
    PyObject *stdout_value; /* new reference 或 NULL */
    PyObject *stderr_value; /* new reference 或 NULL */
    int exit_code;
    int was_cancelled;
} cpython_run_result;

/*
 * 執行 source。呼叫時必須持有 GIL。
 * isolated_globals 為 0 時沿用共用的 __main__（REPL 式，狀態跨次保留）；
 * 非 0 時使用全新的 globals，不污染也不依賴先前的執行。
 * 兩種模式都會設定 __file__（來源名稱以 '<' 開頭時除外，例如 "<embedded>"）。
 * sys.stdin 在執行期間換成空的 StringIO，input() 會得到 EOFError。
 * 一定會還原 sys.stdout / sys.stderr / sys.stdin 並清除 error indicator；
 * 呼叫端負責 Py_XDECREF result 內的兩個字串。
 */
static void cpython_run_source(
    const char *code, const char *filename, int isolated_globals, cpython_run_result *result
) {
    result->stdout_value = NULL;
    result->stderr_value = NULL;
    result->exit_code = 0;
    result->was_cancelled = 0;

    PyObject *io_module = PyImport_ImportModule("io");
    PyObject *string_io = io_module != NULL ? PyObject_GetAttrString(io_module, "StringIO") : NULL;
    PyObject *stdout_capture = string_io != NULL ? PyObject_CallNoArgs(string_io) : NULL;
    PyObject *stderr_capture = string_io != NULL ? PyObject_CallNoArgs(string_io) : NULL;
    PyObject *original_stdout = PySys_GetObject("stdout");
    PyObject *original_stderr = PySys_GetObject("stderr");
    PyObject *original_stdin = PySys_GetObject("stdin");
    PyObject *stdin_empty = string_io != NULL ? PyObject_CallNoArgs(string_io) : NULL;
    Py_XINCREF(original_stdout);
    Py_XINCREF(original_stderr);
    Py_XINCREF(original_stdin);

    if (stdout_capture == NULL || stderr_capture == NULL ||
        PySys_SetObject("stdout", stdout_capture) != 0 ||
        PySys_SetObject("stderr", stderr_capture) != 0 ||
        stdin_empty == NULL || PySys_SetObject("stdin", stdin_empty) != 0) {
        PyErr_Print();
        result->exit_code = 1;
    } else {
        PyObject *owned_globals = NULL;
        PyObject *globals = NULL;
        if (isolated_globals) {
            owned_globals = PyDict_New();
            PyObject *name_value = PyUnicode_FromString("__main__");
            if (owned_globals != NULL &&
                (name_value == NULL ||
                 PyDict_SetItemString(owned_globals, "__builtins__", PyEval_GetBuiltins()) != 0 ||
                 PyDict_SetItemString(owned_globals, "__name__", name_value) != 0)) {
                Py_CLEAR(owned_globals);
            }
            Py_XDECREF(name_value);
            globals = owned_globals;
        } else {
            PyObject *main_module = PyImport_AddModule("__main__");
            globals = main_module != NULL ? PyModule_GetDict(main_module) : NULL;
        }
        if (globals != NULL && filename[0] != '<') {
            PyObject *file_value = PyUnicode_FromString(filename);
            if (file_value == NULL || PyDict_SetItemString(globals, "__file__", file_value) != 0) {
                PyErr_Clear();
            }
            Py_XDECREF(file_value);
        }
        PyObject *compiled = globals != NULL ? Py_CompileString(code, filename, Py_file_input) : NULL;
        PyObject *execution = NULL;
        uint_fast64_t execution_id = 0;
        if (compiled != NULL) {
            execution_id = atomic_fetch_add(&g_next_execution_id, 1);
            /* 記錄真正執行位元碼的執行緒，取消時才能精確投遞到該執行緒。 */
            atomic_store(&g_active_execution_thread_id, PyThread_get_thread_ident());
            atomic_store(&g_active_execution_id, execution_id);
            execution = PyEval_EvalCode(compiled, globals, globals);
            atomic_store(&g_active_execution_id, 0);
            atomic_store(&g_active_execution_thread_id, 0);
            result->was_cancelled = execution == NULL && execution_id != 0 &&
                atomic_load(&g_cancel_requested_id) == execution_id &&
                PyErr_ExceptionMatches(PyExc_KeyboardInterrupt);
            uint_fast64_t pending_id = execution_id;
            atomic_compare_exchange_strong(&g_cancel_requested_id, &pending_id, 0);
        }
        if (execution == NULL) {
            /* SystemExit must not reach PyErr_Print(): it would call exit() and kill the app. */
            result->exit_code = cpython_consume_exception(result->was_cancelled);
        }
        Py_XDECREF(execution);
        Py_XDECREF(compiled);
        Py_XDECREF(owned_globals);
    }

    result->stdout_value = stdout_capture != NULL ? PyObject_CallMethod(stdout_capture, "getvalue", NULL) : NULL;
    result->stderr_value = stderr_capture != NULL ? PyObject_CallMethod(stderr_capture, "getvalue", NULL) : NULL;
    if (PyErr_Occurred()) PyErr_Clear();

    if (original_stdout != NULL) PySys_SetObject("stdout", original_stdout);
    if (original_stderr != NULL) PySys_SetObject("stderr", original_stderr);
    /* NULL 代表原本沒有 stdin；PySys_SetObject(..., NULL) 會移除該屬性。 */
    if (PySys_SetObject("stdin", original_stdin) != 0) PyErr_Clear();

    Py_XDECREF(stdin_empty);
    Py_XDECREF(original_stdin);
    Py_XDECREF(stdout_capture);
    Py_XDECREF(stderr_capture);
    Py_XDECREF(string_io);
    Py_XDECREF(io_module);
    Py_XDECREF(original_stdout);
    Py_XDECREF(original_stderr);
}

/* 可從任何執行緒呼叫（內部取得 GIL）。回傳 1 表示已投遞取消。 */
static int cpython_request_cancel(void) {
    uint_fast64_t active_id = atomic_load(&g_active_execution_id);
    unsigned long active_thread_id = atomic_load(&g_active_execution_thread_id);
    if (active_id == 0 || active_thread_id == 0) return 0;

    /* 取得 GIL 後重查，避免執行已結束卻把取消送到過期執行緒 ID。 */
    PyGILState_STATE gil = PyGILState_Ensure();
    if (atomic_load(&g_active_execution_id) != active_id ||
        atomic_load(&g_active_execution_thread_id) != active_thread_id) {
        PyGILState_Release(gil);
        return 0;
    }

    int affected = PyThreadState_SetAsyncExc(active_thread_id, PyExc_KeyboardInterrupt);
    if (affected == 1) {
        /* 目標執行緒仍持有 GIL 前，不會先處理非同步例外。 */
        atomic_store(&g_cancel_requested_id, active_id);
        PyGILState_Release(gil);
        return 1;
    }

    /* 多個執行緒狀態命中時依 CPython API 慣例回滾，避免誤傷其他執行緒。 */
    if (affected > 1) {
        (void)PyThreadState_SetAsyncExc(active_thread_id, NULL);
    }
    PyGILState_Release(gil);
    return 0;
}

#endif
