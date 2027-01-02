#include <jni.h>
#include <Python.h>
#include <limits.h>
#include <stdint.h>
#include <stdatomic.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include "python_execution.h"
#include "python_host_bridge.h"

static int g_python_initialized = 0;
static int g_python_finalized = 0;

static void throw_java(JNIEnv *env, const char *message) {
    jclass exception_class = (*env)->FindClass(env, "java/lang/IllegalStateException");
    if (exception_class != NULL) {
        (*env)->ThrowNew(env, exception_class, message != NULL ? message : "Unknown CPython error.");
    }
}

/* JNI Modified UTF-8 is not standard UTF-8; convert Java UTF-16 explicitly. */
static char *java_string_to_utf8(JNIEnv *env, jstring value, const char *label) {
    if (value == NULL) {
        char message[256];
        snprintf(message, sizeof(message), "Missing Java string: %s.", label);
        throw_java(env, message);
        return NULL;
    }
    jsize length = (*env)->GetStringLength(env, value);
    const jchar *characters = (*env)->GetStringChars(env, value, NULL);
    if (characters == NULL) return NULL;
    if ((size_t)length > (SIZE_MAX - 1) / 3) {
        (*env)->ReleaseStringChars(env, value, characters);
        throw_java(env, "Java string is too large to convert to UTF-8.");
        return NULL;
    }
    char *result = (char *)malloc((size_t)length * 3 + 1);
    if (result == NULL) {
        (*env)->ReleaseStringChars(env, value, characters);
        throw_java(env, "Unable to allocate UTF-8 buffer for Java string.");
        return NULL;
    }
    size_t output_length = 0;
    for (jsize index = 0; index < length; index++) {
        uint32_t codepoint = characters[index];
        if (codepoint == 0) {
            free(result);
            (*env)->ReleaseStringChars(env, value, characters);
            char message[256];
            snprintf(message, sizeof(message), "Java string contains a NUL character: %s.", label);
            throw_java(env, message);
            return NULL;
        }
        if (codepoint >= 0xD800 && codepoint <= 0xDBFF) {
            if (index + 1 >= length) {
                free(result);
                (*env)->ReleaseStringChars(env, value, characters);
                throw_java(env, "Java string ends with an unmatched UTF-16 high surrogate.");
                return NULL;
            }
            uint32_t low = characters[++index];
            if (low < 0xDC00 || low > 0xDFFF) {
                free(result);
                (*env)->ReleaseStringChars(env, value, characters);
                throw_java(env, "Java string contains an invalid UTF-16 surrogate pair.");
                return NULL;
            }
            codepoint = 0x10000 + (((codepoint - 0xD800) << 10) | (low - 0xDC00));
        } else if (codepoint >= 0xDC00 && codepoint <= 0xDFFF) {
            free(result);
            (*env)->ReleaseStringChars(env, value, characters);
            throw_java(env, "Java string contains an unmatched UTF-16 low surrogate.");
            return NULL;
        }
        if (codepoint <= 0x7F) result[output_length++] = (char)codepoint;
        else if (codepoint <= 0x7FF) {
            result[output_length++] = (char)(0xC0 | (codepoint >> 6));
            result[output_length++] = (char)(0x80 | (codepoint & 0x3F));
        } else if (codepoint <= 0xFFFF) {
            result[output_length++] = (char)(0xE0 | (codepoint >> 12));
            result[output_length++] = (char)(0x80 | ((codepoint >> 6) & 0x3F));
            result[output_length++] = (char)(0x80 | (codepoint & 0x3F));
        } else {
            result[output_length++] = (char)(0xF0 | (codepoint >> 18));
            result[output_length++] = (char)(0x80 | ((codepoint >> 12) & 0x3F));
            result[output_length++] = (char)(0x80 | ((codepoint >> 6) & 0x3F));
            result[output_length++] = (char)(0x80 | (codepoint & 0x3F));
        }
    }
    result[output_length] = '\0';
    (*env)->ReleaseStringChars(env, value, characters);
    return result;
}

static wchar_t *decode_path(const char *value) {
    return Py_DecodeLocale(value, NULL);
}

static int append_search_path(PyConfig *config, const char *path, char *error, size_t error_size) {
    wchar_t *wide_path = decode_path(path);
    if (wide_path == NULL) {
        snprintf(error, error_size, "Unable to decode Python path: %s", path);
        return -1;
    }
    PyStatus status = PyWideStringList_Append(&config->module_search_paths, wide_path);
    PyMem_RawFree(wide_path);
    if (PyStatus_Exception(status)) {
        snprintf(error, error_size, "%s", status.err_msg != NULL ? status.err_msg : "Unable to append Python search path.");
        return -1;
    }
    return 0;
}

JNIEXPORT void JNICALL
Java_org_clarestelle_cpython_official_OfficialCpythonNative_initialize(
    JNIEnv *env, jclass clazz, jstring home_value, jstring stdlib_value, jstring site_value,
    jobject host_callbacks, jboolean python_utf8_mode, jboolean write_bytecode
) {
    if (g_python_initialized || g_python_finalized) {
        throw_java(env, "Official CPython can only be initialized once per Android process.");
        return;
    }
    char *home = java_string_to_utf8(env, home_value, "runtime home");
    char *stdlib = home != NULL ? java_string_to_utf8(env, stdlib_value, "standard library path") : NULL;
    char *site = stdlib != NULL ? java_string_to_utf8(env, site_value, "site-packages path") : NULL;
    if (home == NULL || stdlib == NULL || site == NULL) {
        free(home); free(stdlib); free(site);
        return;
    }
    char bridge_error[512] = {0};
    if (cpython_host_bridge_register(env, host_callbacks, bridge_error, sizeof(bridge_error)) != 0) {
        free(home); free(stdlib); free(site);
        throw_java(env, bridge_error[0] != '\0' ? bridge_error : "Unable to register the Android host callback bridge.");
        return;
    }

    // CPython 3.15 將 UTF-8 模式移至 PyPreConfig，必須在 PyConfig 前預初始化。
    PyPreConfig preconfig;
    PyPreConfig_InitIsolatedConfig(&preconfig);
    preconfig.utf8_mode = python_utf8_mode ? 1 : 0;
    PyStatus preinit_status = Py_PreInitialize(&preconfig);
    if (PyStatus_Exception(preinit_status)) {
        const char *message = preinit_status.err_msg != NULL
            ? preinit_status.err_msg
            : "Py_PreInitialize failed.";
        char preinit_error[1024];
        snprintf(preinit_error, sizeof(preinit_error), "%s", message);
        free(home); free(stdlib); free(site);
        cpython_host_bridge_release(env);
        throw_java(env, preinit_error);
        return;
    }

    PyConfig config;
    PyConfig_InitIsolatedConfig(&config);
    config.use_environment = 0;
    config.site_import = 1;
    config.install_signal_handlers = 0;
    config.write_bytecode = write_bytecode ? 1 : 0;
    config.module_search_paths_set = 1;
    char error[1024] = {0};
    wchar_t *wide_home = decode_path(home);
    PyStatus status;
    if (wide_home == NULL) {
        snprintf(error, sizeof(error), "Unable to decode CPython home path.");
        goto initialization_failed;
    }
    status = PyConfig_SetString(&config, &config.home, wide_home);
    PyMem_RawFree(wide_home);
    if (PyStatus_Exception(status)) {
        snprintf(error, sizeof(error), "%s", status.err_msg != NULL ? status.err_msg : "Unable to set CPython home.");
        goto initialization_failed;
    }
    if (append_search_path(&config, stdlib, error, sizeof(error)) != 0 ||
        append_search_path(&config, site, error, sizeof(error)) != 0) goto initialization_failed;
    {
        char dynload[PATH_MAX];
        if (snprintf(dynload, sizeof(dynload), "%s/lib-dynload", stdlib) < (int)sizeof(dynload) &&
            access(dynload, R_OK) == 0 &&
            append_search_path(&config, dynload, error, sizeof(error)) != 0) goto initialization_failed;
    }
    status = Py_InitializeFromConfig(&config);
    if (PyStatus_Exception(status)) {
        snprintf(error, sizeof(error), "%s", status.err_msg != NULL ? status.err_msg : "Py_InitializeFromConfig failed.");
        goto initialization_failed;
    }
    PyConfig_Clear(&config);
    free(home); free(stdlib); free(site);
    g_python_initialized = 1;
    PyEval_SaveThread();
    return;
initialization_failed:
    PyConfig_Clear(&config);
    free(home); free(stdlib); free(site);
    cpython_host_bridge_release(env);
    throw_java(env, error[0] != '\0' ? error : "Official CPython initialization failed.");
}

static jstring create_java_string_from_python(JNIEnv *env, PyObject *value) {
    if (value == NULL || !PyUnicode_Check(value)) {
        throw_java(env, "CPython output is not a valid Unicode string.");
        return NULL;
    }

    // JNI NewStringUTF 僅接受 Modified UTF-8；Python UTF-8 必須先轉成 UTF-16。
    PyObject *encoded = PyUnicode_AsUTF16String(value);
    if (encoded == NULL) {
        PyErr_Clear();
        throw_java(env, "Unable to encode CPython output as UTF-16.");
        return NULL;
    }

    char *bytes = NULL;
    Py_ssize_t byte_length = 0;
    if (PyBytes_AsStringAndSize(encoded, &bytes, &byte_length) != 0 ||
        byte_length < 2 || ((byte_length - 2) % 2) != 0) {
        Py_DECREF(encoded);
        PyErr_Clear();
        throw_java(env, "CPython returned an invalid UTF-16 output buffer.");
        return NULL;
    }

    const unsigned char *raw = (const unsigned char *)bytes;
    int little_endian;
    if (raw[0] == 0xFF && raw[1] == 0xFE) {
        little_endian = 1;
    } else if (raw[0] == 0xFE && raw[1] == 0xFF) {
        little_endian = 0;
    } else {
        Py_DECREF(encoded);
        throw_java(env, "CPython UTF-16 output is missing its byte-order marker.");
        return NULL;
    }

    Py_ssize_t character_count = (byte_length - 2) / 2;
    if (character_count > INT_MAX) {
        Py_DECREF(encoded);
        throw_java(env, "CPython output exceeds the maximum Java string length.");
        return NULL;
    }

    jchar *characters = character_count > 0
        ? (jchar *)malloc((size_t)character_count * sizeof(jchar))
        : NULL;
    if (character_count > 0 && characters == NULL) {
        Py_DECREF(encoded);
        throw_java(env, "Unable to allocate Java string buffer for CPython output.");
        return NULL;
    }

    for (Py_ssize_t index = 0; index < character_count; index++) {
        unsigned char first = raw[2 + index * 2];
        unsigned char second = raw[3 + index * 2];
        characters[index] = little_endian
            ? (jchar)((unsigned int)first | ((unsigned int)second << 8))
            : (jchar)(((unsigned int)first << 8) | (unsigned int)second);
    }

    jstring result = (*env)->NewString(env, characters, (jsize)character_count);
    free(characters);
    Py_DECREF(encoded);
    return result;
}

static jobjectArray create_execution_result(JNIEnv *env, PyObject *stdout_value, PyObject *stderr_value, int exit_code, int was_cancelled) {
    jclass string_class = (*env)->FindClass(env, "java/lang/String");
    if (string_class == NULL) return NULL;
    jobjectArray result = (*env)->NewObjectArray(env, 4, string_class, NULL);
    if (result == NULL) return NULL;

    jstring output = create_java_string_from_python(env, stdout_value);
    if (output == NULL) {
        (*env)->DeleteLocalRef(env, result);
        return NULL;
    }
    jstring errors = create_java_string_from_python(env, stderr_value);
    if (errors == NULL) {
        (*env)->DeleteLocalRef(env, output);
        (*env)->DeleteLocalRef(env, result);
        return NULL;
    }

    char code[16];
    snprintf(code, sizeof(code), "%d", exit_code);
    jstring status = (*env)->NewStringUTF(env, code);
    jstring cancelled = (*env)->NewStringUTF(env, was_cancelled ? "true" : "false");
    if (status == NULL || cancelled == NULL) {
        if (status != NULL) (*env)->DeleteLocalRef(env, status);
        if (cancelled != NULL) (*env)->DeleteLocalRef(env, cancelled);
        (*env)->DeleteLocalRef(env, output);
        (*env)->DeleteLocalRef(env, errors);
        (*env)->DeleteLocalRef(env, result);
        return NULL;
    }

    (*env)->SetObjectArrayElement(env, result, 0, output);
    (*env)->SetObjectArrayElement(env, result, 1, errors);
    (*env)->SetObjectArrayElement(env, result, 2, status);
    (*env)->SetObjectArrayElement(env, result, 3, cancelled);
    (*env)->DeleteLocalRef(env, output);
    (*env)->DeleteLocalRef(env, errors);
    (*env)->DeleteLocalRef(env, status);
    (*env)->DeleteLocalRef(env, cancelled);
    return result;
}

JNIEXPORT jobjectArray JNICALL
Java_org_clarestelle_cpython_official_OfficialCpythonNative_execute(
    JNIEnv *env, jclass clazz, jstring code_value, jstring filename_value, jstring cwd_value
) {
    if (!g_python_initialized || g_python_finalized) {
        throw_java(env, "Official CPython is not initialized.");
        return NULL;
    }

    char *code = java_string_to_utf8(env, code_value, "Python source");
    char *filename = code != NULL ? java_string_to_utf8(env, filename_value, "Python source name") : NULL;
    char *cwd = filename != NULL && cwd_value != NULL
        ? java_string_to_utf8(env, cwd_value, "Python working directory")
        : NULL;
    if (code == NULL || filename == NULL || (cwd_value != NULL && cwd == NULL)) {
        free(code); free(filename); free(cwd);
        return NULL;
    }

    PyGILState_STATE gil = PyGILState_Ensure();
    char previous_cwd[PATH_MAX] = {0};
    int restore_cwd = 0;
    if (cwd != NULL) {
        if (getcwd(previous_cwd, sizeof(previous_cwd)) == NULL || chdir(cwd) != 0) {
            PyGILState_Release(gil);
            free(code);
            free(filename);
            free(cwd);
            throw_java(env, "Unable to change to the requested Python working directory.");
            return NULL;
        }
        restore_cwd = 1;
    }
    cpython_run_result run;
    cpython_run_source(code, filename, /* isolated_globals */ 0, &run);

    jobjectArray result = create_execution_result(env, run.stdout_value, run.stderr_value, run.exit_code, run.was_cancelled);

    Py_XDECREF(run.stdout_value);
    Py_XDECREF(run.stderr_value);
    int restore_failed = restore_cwd && chdir(previous_cwd) != 0;
    PyGILState_Release(gil);
    free(code);
    free(filename);
    free(cwd);
    if (restore_failed) {
        throw_java(env, "Python execution completed but the process working directory could not be restored.");
        return NULL;
    }
    return result;
}

JNIEXPORT jboolean JNICALL
Java_org_clarestelle_cpython_official_OfficialCpythonNative_cancelExecution(
    JNIEnv *env, jclass clazz
) {
    (void)env;
    (void)clazz;
    if (!g_python_initialized || g_python_finalized) return JNI_FALSE;
    return cpython_request_cancel() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_org_clarestelle_cpython_official_OfficialCpythonNative_shutdown(
    JNIEnv *env, jclass clazz
) {
    if (!g_python_initialized || g_python_finalized) return;
    PyGILState_STATE gil = PyGILState_Ensure();
    int result = Py_FinalizeEx();
    g_python_initialized = 0;
    g_python_finalized = 1;
    cpython_host_bridge_release(env);
    (void)gil; /* Py_FinalizeEx releases interpreter state; do not call GILState_Release afterwards. */
    if (result < 0) {
        throw_java(env, "Py_FinalizeEx reported an error while shutting down CPython.");
    }
}
