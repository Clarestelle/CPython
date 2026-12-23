cmake_minimum_required(VERSION 3.22.1)
project(official_cpython_bridge C)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)

if(ANDROID_ABI STREQUAL "arm64-v8a")
    set(CPYTHON_TRIPLET "aarch64-linux-android")
elseif(ANDROID_ABI STREQUAL "x86_64")
    set(CPYTHON_TRIPLET "x86_64-linux-android")
else()
    message(FATAL_ERROR "Unsupported CPython Android ABI: ${ANDROID_ABI}")
endif()

set(PYTHON_PREFIX "${PYTHON_PREFIX_ROOT}/${ANDROID_ABI}/prefix")
set(PYTHON_INCLUDE_DIR "${PYTHON_PREFIX}/include/python3.15")
set(PYTHON_LIBRARY_DIR "${PYTHON_PREFIX}/lib")
set(PYTHON_LIBRARY "${PYTHON_LIBRARY_DIR}/libpython3.15.so")

foreach(required_path IN ITEMS
    "${PYTHON_INCLUDE_DIR}/Python.h"
    "${PYTHON_LIBRARY}"
)
    if(NOT EXISTS "${required_path}")
        message(FATAL_ERROR "Required official CPython file is missing: ${required_path}")
    endif()
endforeach()

include_directories("${PYTHON_INCLUDE_DIR}")
link_directories("${PYTHON_LIBRARY_DIR}")

add_library(cpython_bridge SHARED official_cpython_jni.c python_host_bridge.c)

find_library(android-log-lib log)
find_library(android-lib android)
find_library(dl-lib dl)
find_library(m-lib m)

target_link_libraries(
    cpython_bridge
    python3.15
    ${android-log-lib}
    ${android-lib}
    ${dl-lib}
    ${m-lib}
)
