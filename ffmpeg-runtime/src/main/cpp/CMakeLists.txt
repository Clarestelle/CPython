cmake_minimum_required(VERSION 3.22.1)
project(ffmpeg_runtime_bridge C)

set(CMAKE_C_STANDARD 11)
set(CMAKE_C_STANDARD_REQUIRED ON)

if(NOT ANDROID_ABI STREQUAL "arm64-v8a")
    message(FATAL_ERROR "FFmpeg runtime supports arm64-v8a only; got ${ANDROID_ABI}")
endif()
if(NOT IS_DIRECTORY "${FFMPEG_INCLUDE_DIR}" OR NOT IS_DIRECTORY "${FFMPEG_LIBRARY_DIR}")
    message(FATAL_ERROR "FFmpeg include/library directories are missing.")
endif()

function(import_ffmpeg_library target_name library_name)
    file(GLOB matches "${FFMPEG_LIBRARY_DIR}/lib${library_name}.so.*")
    list(LENGTH matches match_count)
    if(NOT match_count EQUAL 1)
        message(FATAL_ERROR "Expected exactly one versioned FFmpeg library for ${library_name}; found ${match_count}.")
    endif()
    list(GET matches 0 library_path)
    if(NOT EXISTS "${library_path}" OR IS_DIRECTORY "${library_path}")
        message(FATAL_ERROR "FFmpeg shared library is missing: ${library_path}")
    endif()
    add_library(${target_name} SHARED IMPORTED GLOBAL)
    set_target_properties(${target_name} PROPERTIES IMPORTED_LOCATION "${library_path}")
endfunction()

import_ffmpeg_library(ffmpeg_avutil avutil)
import_ffmpeg_library(ffmpeg_avcodec avcodec)
import_ffmpeg_library(ffmpeg_avformat avformat)
import_ffmpeg_library(ffmpeg_avfilter avfilter)
import_ffmpeg_library(ffmpeg_swscale swscale)
import_ffmpeg_library(ffmpeg_swresample swresample)

add_library(ffmpeg_bridge SHARED ffmpeg_jni.c)
target_include_directories(ffmpeg_bridge PRIVATE "${FFMPEG_INCLUDE_DIR}")
find_library(android-log-lib log)
find_library(dl-lib dl)
find_library(m-lib m)

target_link_libraries(
    ffmpeg_bridge
    ffmpeg_avfilter
    ffmpeg_avformat
    ffmpeg_avcodec
    ffmpeg_swscale
    ffmpeg_swresample
    ffmpeg_avutil
    ${android-log-lib}
    ${dl-lib}
    ${m-lib}
)
