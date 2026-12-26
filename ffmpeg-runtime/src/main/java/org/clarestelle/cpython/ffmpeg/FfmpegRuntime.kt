package org.clarestelle.cpython.ffmpeg

/**
 * Android ARM64 FFmpeg shared-library entry point.
 *
 * FFmpeg version comes from the linked upstream libraries; no version is embedded in this API.
 */
object FfmpegRuntime {
    init {
        System.loadLibrary("ffmpeg_bridge")
    }

    /** Returns the upstream runtime and linked library version numbers. */
    @JvmStatic
    external fun nativeVersionInfo(): String
}
