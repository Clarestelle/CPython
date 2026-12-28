#ifndef CPYTHON_EXCEPTION_STATUS_H
#define CPYTHON_EXCEPTION_STATUS_H

#include <Python.h>
#include <limits.h>

/*
 * 將失敗執行留下的例外轉成腳本退出碼。
 *
 * 呼叫時必須持有 GIL，且 Python error indicator 已設定；返回前會清除例外。
 * SystemExit 不可交給 PyErr_Print()，因為 embedded 模式下它會呼叫 exit()
 * 並終止整個 Android App 行程。
 *
 * 對齊 CPython 的退出碼規則：
 *   code 為 None -> 0
 *   code 為 int  -> 轉成 C long，再轉成 C int；long 溢位 -> 1
 *   其他型別     -> 將 str(code) 寫入 sys.stderr，退出碼為 1
 *
 * 其他例外照常輸出 traceback。取消執行回傳 130，否則一般錯誤回傳 1。
 */
static int cpython_consume_exception(int was_cancelled) {
    if (!PyErr_ExceptionMatches(PyExc_SystemExit)) {
        PyErr_Print();
        return was_cancelled ? 130 : 1;
    }

    PyObject *exception = PyErr_GetRaisedException();
    int exit_code = 1;
    PyObject *code = exception != NULL ? PyObject_GetAttrString(exception, "code") : NULL;
    if (code == NULL) {
        PyErr_Clear();
    } else if (code == Py_None) {
        exit_code = 0;
    } else if (PyLong_Check(code)) {
        int overflow = 0;
        long value = PyLong_AsLongAndOverflow(code, &overflow);
        if (PyErr_Occurred()) {
            PyErr_Clear();
        } else if (!overflow) {
            /* CPython 以 C int 作為 exit() 參數；保留平台上的轉換語義。 */
            exit_code = (int)value;
        }
    } else {
        PyObject *err = PySys_GetObject("stderr"); /* borrowed */
        if (err != NULL && err != Py_None) {
            if (PyFile_WriteObject(code, err, Py_PRINT_RAW) != 0 ||
                PyFile_WriteString("\\n", err) != 0) {
                PyErr_Clear();
            }
        }
    }
    Py_XDECREF(code);
    Py_XDECREF(exception);
    return exit_code;
}

#endif /* CPYTHON_EXCEPTION_STATUS_H */
