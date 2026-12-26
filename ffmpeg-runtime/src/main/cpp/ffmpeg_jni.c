#include <jni.h>
#include <stdint.h>
#include <stdio.h>
#include <libavcodec/avcodec.h>
#include <libavfilter/avfilter.h>
#include <libavformat/avformat.h>
#include <libavutil/avutil.h>
#include <libswresample/swresample.h>
#include <libswscale/swscale.h>

JNIEXPORT jstring JNICALL
Java_org_clarestelle_cpython_ffmpeg_FfmpegRuntime_nativeVersionInfo(JNIEnv *env, jclass clazz) {
    char result[512];
    int written = snprintf(
        result,
        sizeof(result),
        "FFmpeg %s\nlibavcodec=%u\nlibavformat=%u\nlibavutil=%u\nlibavfilter=%u\nlibswscale=%u\nlibswresample=%u",
        av_version_info(),
        avcodec_version(),
        avformat_version(),
        avutil_version(),
        avfilter_version(),
        swscale_version(),
        swresample_version()
    );
    if (written < 0 || (size_t)written >= sizeof(result)) {
        jclass exception_class = (*env)->FindClass(env, "java/lang/IllegalStateException");
        if (exception_class != NULL) {
            (*env)->ThrowNew(env, exception_class, "FFmpeg version information exceeded its output buffer.");
        }
        return NULL;
    }
    return (*env)->NewStringUTF(env, result);
}
