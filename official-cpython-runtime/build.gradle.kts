plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.android)
}

val extractedRoot = rootProject.layout.buildDirectory.dir("official-cpython/extracted").get().asFile
val supportedCpythonAbis = setOf("arm64-v8a", "x86_64")
val targetCpythonAbi = providers.gradleProperty("cpythonTargetAbi")
    .orElse("arm64-v8a")
    .get()
if (targetCpythonAbi !in supportedCpythonAbis) {
    throw GradleException(
        "Unsupported cpythonTargetAbi '$targetCpythonAbi'. " +
            "Supported values: ${supportedCpythonAbis.joinToString()}."
    )
}
// 每個 APK 只攜帶一種 ABI 的 CPython 標準庫擴充模組與 JNI 原生函式庫。
val prefixes = mapOf(
    targetCpythonAbi to File(extractedRoot, "$targetCpythonAbi/prefix")
)
val missingPrefixes = prefixes.filterValues { !it.isDirectory }
if (missingPrefixes.isNotEmpty()) {
    throw GradleException(
        "Official CPython 3.15.3 Android prefixes are missing: " +
            missingPrefixes.entries.joinToString { "${it.key}=${it.value}" } +
            ". Run the verified distribution preparation step before building."
    )
}

val generatedAssets = layout.buildDirectory.dir("generated/cpythonAssets/main")
val generatedJniLibs = layout.buildDirectory.dir("generated/cpythonJniLibs/main")

val generateCpythonAssets = tasks.register<Sync>("generateCpythonAssets") {
    into(generatedAssets)
    for (prefix in prefixes.values) {
        from(File(prefix, "lib/python3.15")) {
            into("python/lib/python3.15")
            eachFile {
                // 避免 Android 資產打包器自動解壓 .gz；執行時會還原原檔名。
                if (name.endsWith(".gz") || name.endsWith("-")) {
                    name = "$name-"
                }
            }
        }
    }
    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    exclude("**/__pycache__/**")
}

val generateCpythonJniLibs = tasks.register<Sync>("generateCpythonJniLibs") {
    into(generatedJniLibs)
    for ((abi, prefix) in prefixes) {
        from(File(prefix, "lib")) {
            into(abi)
            include("libpython*.*.so", "lib*_python.so")
        }
    }
}

android {
    namespace = "org.clarestelle.cpython.official"
    compileSdk = 36
    ndkVersion = "27.3.13750724"

    defaultConfig {
        minSdk = 24
        // 將 JNI 與 Runtime Adapter 的必要保留規則傳遞給使用此 Library 的 App。
        consumerProguardFiles("consumer-rules.pro")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            abiFilters += setOf(targetCpythonAbi)
        }
        externalNativeBuild {
            cmake {
                arguments += listOf(
                    "-DPYTHON_PREFIX_ROOT=${extractedRoot.absolutePath}",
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
            assets.srcDir(generatedAssets)
            jniLibs.srcDir(generatedJniLibs)
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    api(project(":runtime-api"))
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
}

tasks.named("preBuild").configure {
    dependsOn(generateCpythonAssets, generateCpythonJniLibs)
}
