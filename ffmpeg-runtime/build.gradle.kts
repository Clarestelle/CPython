plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

val ffmpegRoot = rootProject.layout.buildDirectory.dir("ffmpeg").get().asFile
val ffmpegLibraries = File(ffmpegRoot, "android/arm64-v8a/lib")
val generatedJniLibs = layout.buildDirectory.dir("generated/ffmpegJniLibs/main")

if (!ffmpegLibraries.isDirectory) {
    throw GradleException(
        "Verified FFmpeg ARM64 libraries are missing: $ffmpegLibraries. " +
            "Run scripts/build-ffmpeg-android.sh before building."
    )
}
val requiredLibraryPrefixes = setOf(
    "libavcodec.so.",
    "libavformat.so.",
    "libavutil.so.",
    "libavfilter.so.",
    "libswscale.so.",
    "libswresample.so."
)
val actualLibraries = ffmpegLibraries.listFiles()
    ?.filter { it.isFile && it.length() > 0L && it.name.endsWith(".so.") .not() }
    .orEmpty()
val versionedLibraries = ffmpegLibraries.listFiles()
    ?.filter { it.isFile && it.length() > 0L && requiredLibraryPrefixes.any(it.name::startsWith) }
    .orEmpty()
if (versionedLibraries.size != requiredLibraryPrefixes.size) {
    throw GradleException(
        "Expected exactly ${requiredLibraryPrefixes.size} non-empty versioned FFmpeg libraries, " +
            "found ${versionedLibraries.size} in $ffmpegLibraries."
    )
}

val packageFfmpegLibraries = tasks.register<Sync>("packageFfmpegLibraries") {
    into(generatedJniLibs)
    from(ffmpegLibraries) {
        include("libavcodec.so.*", "libavformat.so.*", "libavutil.so.*", "libavfilter.so.*", "libswscale.so.*", "libswresample.so.*")
        into("arm64-v8a")
    }
}

android {
    namespace = "org.clarestelle.cpython.ffmpeg"
    compileSdk = 36
    ndkVersion = "27.3.13750724"

    defaultConfig {
        minSdk = 24
        ndk { abiFilters += "arm64-v8a" }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DFFMPEG_INCLUDE_DIR=${File(ffmpegRoot, "install/include").absolutePath}",
                    "-DFFMPEG_LIBRARY_DIR=${ffmpegLibraries.absolutePath}",
                    "-DANDROID_SUPPORT_FLEXIBLE_PAGE_SIZES=ON"
                )
            }
        }
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    sourceSets {
        getByName("main") {
            jniLibs.srcDir(generatedJniLibs)
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}

tasks.named("preBuild").configure { dependsOn(packageFfmpegLibraries) }
