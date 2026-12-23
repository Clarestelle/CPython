#include "python_host_bridge.h"

#include <Python.h>
#include <limits.h>
#include <stdio.h>
#include <stdlib.h>

static JavaVM *g_java_vm = NULL;
static jobject g_host_callbacks = NULL;
static jmethodID g_host_callback_method = NULL;
static int g_android_module_registered = 0;

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM *vm, void *reserved) {
    (void)reserved;
    g_java_vm = vm;
    return JNI_VERSION_1_6;
}

static JNIEnv *get_current_jni_env(int *attached) {
    *attached = 0;
    if (g_java_vm == NULL) return NULL;

    JNIEnv *env = NULL;
    jint status = (*g_java_vm)->GetEnv(g_java_vm, (void **)&env, JNI_VERSION_1_6);
    if (status == JNI_OK) return env;
    if (status != JNI_EDETACHED) return NULL;

    if ((*g_java_vm)->AttachCurrentThread(g_java_vm, &env, NULL) != JNI_OK) return NULL;
    *attached = 1;
    return env;
}

static void detach_if_needed(int attached) {
    if (attached && g_java_vm != NULL) {
        (*g_java_vm)->DetachCurrentThread(g_java_vm);
    }
}

static jstring python_to_java_string(JNIEnv *env, PyObject *value) {
    PyObject *encoded = PyUnicode_AsUTF16String(value);
    if (encoded == NULL) return NULL;

    char *bytes = NULL;
    Py_ssize_t byte_length = 0;
    if (PyBytes_AsStringAndSize(encoded, &bytes, &byte_length) != 0 ||
        byte_length < 2 || ((byte_length - 2) % 2) != 0) {
        Py_DECREF(encoded);
        PyErr_Clear();
        return NULL;
    }

    const unsigned char *raw = (const unsigned char *)bytes;
    int little_endian;
    if (raw[0] == 0xFF && raw[1] == 0xFE) little_endian = 1;
    else if (raw[0] == 0xFE && raw[1] == 0xFF) little_endian = 0;
    else {
        Py_DECREF(encoded);
        return NULL;
    }

    Py_ssize_t length = (byte_length - 2) / 2;
    if (length > INT_MAX) {
        Py_DECREF(encoded);
        return NULL;
    }

    jchar empty_character = 0;
    jchar *characters = length > 0
        ? (jchar *)malloc((size_t)length * sizeof(jchar))
        : &empty_character;
    if (length > 0 && characters == NULL) {
        Py_DECREF(encoded);
        return NULL;
    }

    for (Py_ssize_t index = 0; index < length; index++) {
        unsigned char first = raw[2 + index * 2];
        unsigned char second = raw[3 + index * 2];
        characters[index] = little_endian
            ? (jchar)((unsigned int)first | ((unsigned int)second << 8))
            : (jchar)(((unsigned int)first << 8) | (unsigned int)second);
    }

    jstring result = (*env)->NewString(env, characters, (jsize)length);
    if (length > 0) free(characters);
    Py_DECREF(encoded);
    return result;
}

static PyObject *java_to_python_string(JNIEnv *env, jstring value) {
    if (value == NULL) return NULL;

    jsize length = (*env)->GetStringLength(env, value);
    const jchar *characters = (*env)->GetStringChars(env, value, NULL);
    if (characters == NULL) return NULL;
    if (length == 0) {
        (*env)->ReleaseStringChars(env, value, characters);
        return PyUnicode_New(0, 0);
    }

    Py_UCS4 *codepoints = (Py_UCS4 *)PyMem_Malloc((size_t)length * sizeof(Py_UCS4));
    if (codepoints == NULL) {
        (*env)->ReleaseStringChars(env, value, characters);
        PyErr_NoMemory();
        return NULL;
    }

    Py_ssize_t count = 0;
    for (jsize index = 0; index < length; index++) {
        Py_UCS4 codepoint = characters[index];
        if (codepoint >= 0xD800 && codepoint <= 0xDBFF &&
            index + 1 < length &&
            characters[index + 1] >= 0xDC00 &&
            characters[index + 1] <= 0xDFFF) {
            Py_UCS4 low = characters[++index];
            codepoint = 0x10000 + (((codepoint - 0xD800) << 10) | (low - 0xDC00));
        }
        codepoints[count++] = codepoint;
    }

    PyObject *result = PyUnicode_FromKindAndData(PyUnicode_4BYTE_KIND, codepoints, count);
    PyMem_Free(codepoints);
    (*env)->ReleaseStringChars(env, value, characters);
    return result;
}

static PyObject *android_call_host(PyObject *self, PyObject *args) {
    (void)self;
    PyObject *method_value = NULL;
    PyObject *payload_value = NULL;
    if (!PyArg_ParseTuple(args, "UU:call", &method_value, &payload_value)) return NULL;
    if (g_host_callbacks == NULL || g_host_callback_method == NULL) {
        PyErr_SetString(PyExc_RuntimeError, "No Android host callback handler is registered.");
        return NULL;
    }

    int attached = 0;
    JNIEnv *env = get_current_jni_env(&attached);
    if (env == NULL) {
        PyErr_SetString(PyExc_RuntimeError, "Unable to attach the CPython thread to the Android JVM.");
        return NULL;
    }

    jstring java_method = python_to_java_string(env, method_value);
    jstring java_payload = java_method != NULL ? python_to_java_string(env, payload_value) : NULL;
    if (java_method == NULL || java_payload == NULL || (*env)->ExceptionCheck(env)) {
        if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
        if (java_method != NULL) (*env)->DeleteLocalRef(env, java_method);
        if (java_payload != NULL) (*env)->DeleteLocalRef(env, java_payload);
        detach_if_needed(attached);
        if (!PyErr_Occurred()) {
            PyErr_SetString(PyExc_RuntimeError, "Unable to convert Python callback arguments to Java strings.");
        }
        return NULL;
    }

    jstring response = (jstring)(*env)->CallObjectMethod(
        env, g_host_callbacks, g_host_callback_method, java_method, java_payload
    );
    (*env)->DeleteLocalRef(env, java_method);
    (*env)->DeleteLocalRef(env, java_payload);

    if ((*env)->ExceptionCheck(env)) {
        jthrowable failure = (*env)->ExceptionOccurred(env);
        (*env)->ExceptionClear(env);
        jclass failure_class = failure != NULL ? (*env)->GetObjectClass(env, failure) : NULL;
        jmethodID to_string = failure_class != NULL
            ? (*env)->GetMethodID(env, failure_class, "toString", "()Ljava/lang/String;")
            : NULL;
        jstring detail = to_string != NULL
            ? (jstring)(*env)->CallObjectMethod(env, failure, to_string)
            : NULL;
        if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);

        PyObject *python_detail = detail != NULL ? java_to_python_string(env, detail) : NULL;
        const char *detail_utf8 = python_detail != NULL ? PyUnicode_AsUTF8(python_detail) : NULL;
        if (detail_utf8 != NULL) PyErr_Format(PyExc_RuntimeError, "Android host callback failed: %s", detail_utf8);
        else {
            PyErr_Clear();
            PyErr_SetString(PyExc_RuntimeError, "Android host callback threw a Java exception.");
        }

        Py_XDECREF(python_detail);
        if (detail != NULL) (*env)->DeleteLocalRef(env, detail);
        if (failure_class != NULL) (*env)->DeleteLocalRef(env, failure_class);
        if (failure != NULL) (*env)->DeleteLocalRef(env, failure);
        detach_if_needed(attached);
        return NULL;
    }

    if (response == NULL) {
        detach_if_needed(attached);
        PyErr_SetString(PyExc_RuntimeError, "Android host callback returned a null response.");
        return NULL;
    }

    PyObject *result = java_to_python_string(env, response);
    (*env)->DeleteLocalRef(env, response);
    detach_if_needed(attached);
    if (result == NULL && !PyErr_Occurred()) {
        PyErr_SetString(PyExc_RuntimeError, "Unable to convert the Android host response to Python Unicode.");
    }
    return result;
}

static PyMethodDef android_methods[] = {
    {"call", android_call_host, METH_VARARGS, "call(method, payload) -> str"},
    {NULL, NULL, 0, NULL}
};

static struct PyModuleDef android_module = {
    PyModuleDef_HEAD_INIT,
    "_android",
    "Project-owned bridge from Official CPython to the Android host.",
    -1,
    android_methods
};

PyMODINIT_FUNC PyInit__android(void) {
    return PyModule_Create(&android_module);
}

int cpython_host_bridge_register(JNIEnv *env, jobject callbacks, char *error, size_t error_size) {
    if (!g_android_module_registered) {
        if (PyImport_AppendInittab("_android", PyInit__android) == -1) {
            snprintf(error, error_size, "Unable to register the built-in _android Python module.");
            return -1;
        }
        g_android_module_registered = 1;
    }

    if (callbacks == NULL) return 0;
    if (g_host_callbacks != NULL) {
        snprintf(error, error_size, "An Android host callback handler is already registered.");
        return -1;
    }

    g_host_callbacks = (*env)->NewGlobalRef(env, callbacks);
    if (g_host_callbacks == NULL) {
        snprintf(error, error_size, "Unable to retain the Android host callback handler.");
        return -1;
    }

    jclass callback_class = (*env)->GetObjectClass(env, callbacks);
    if (callback_class == NULL) {
        cpython_host_bridge_release(env);
        snprintf(error, error_size, "Unable to inspect the Android host callback handler.");
        return -1;
    }

    g_host_callback_method = (*env)->GetMethodID(
        env, callback_class, "invoke",
        "(Ljava/lang/String;Ljava/lang/String;)Ljava/lang/String;"
    );
    (*env)->DeleteLocalRef(env, callback_class);
    if (g_host_callback_method == NULL || (*env)->ExceptionCheck(env)) {
        if ((*env)->ExceptionCheck(env)) (*env)->ExceptionClear(env);
        cpython_host_bridge_release(env);
        snprintf(error, error_size, "Android host callback must implement invoke(String, String): String.");
        return -1;
    }
    return 0;
}

void cpython_host_bridge_release(JNIEnv *env) {
    if (g_host_callbacks != NULL) {
        (*env)->DeleteGlobalRef(env, g_host_callbacks);
        g_host_callbacks = NULL;
    }
    g_host_callback_method = NULL;
}
