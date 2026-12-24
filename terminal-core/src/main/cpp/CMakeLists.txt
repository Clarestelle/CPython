cmake_minimum_required(VERSION 3.22.1)
project(cpython_terminal_core C)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)

add_library(terminal_core SHARED pty_jni.c)

find_library(log-lib log)

target_link_libraries(terminal_core ${log-lib})
