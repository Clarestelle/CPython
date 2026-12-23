#ifndef CPYTHON_PYTHON_HOST_BRIDGE_H
#define CPYTHON_PYTHON_HOST_BRIDGE_H

#include <jni.h>
#include <stddef.h>

int cpython_host_bridge_register(JNIEnv *env, jobject callbacks, char *error, size_t error_size);
void cpython_host_bridge_release(JNIEnv *env);

#endif
