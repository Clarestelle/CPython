plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

val localBuildCounterFile = rootProject.file(".local-build-number")
val buildNumberProvider = providers.gradleProperty("buildNumber")
    .map { rawValue ->
        rawValue.toIntOrNull()
            ?.takeIf { it in 1..2_100_000_000 }
            ?: throw GradleException("buildNumber must be an integer between 1 and 2100000000.")
    }
    .orElse(providers.provider {
        // 本機建置使用忽略追蹤的計數檔；首次從既有 Build 2 接續。
        val previousBuildNumber = if (localBuildCounterFile.isFile) {
            localBuildCounterFile.readText().trim().toIntOrNull()
                ?: throw GradleException("Invalid local build counter: ${localBuildCounterFile.absolutePath}")
        } else {
            2
        }
        if (previousBuildNumber !in 0 until 2_100_000_000) {
            throw GradleException("Local build counter is outside the supported Android versionCode range.")
        }
        previousBuildNumber + 1
    })

android {
    namespace = "org.clarestelle.cpython"
    compileSdk = 36

    defaultConfig {
        applicationId = "org.clarestelle.cpython"
        minSdk = 24
        targetSdk = 36
        versionCode = buildNumberProvider.get()
        versionName = "0.1.0-alpha"
    }

    // 兩套 Runtime 使用獨立 APK，避免不同 OpenSSL 原生函式庫在同一 APK 中撞名。
    flavorDimensions += "pythonRuntime"
    productFlavors {
        create("official") {
            dimension = "pythonRuntime"
            applicationIdSuffix = ".official"
        }
        create("chaquopy") {
            dimension = "pythonRuntime"
            applicationIdSuffix = ".chaquopy"
        }
    }

    buildTypes {
        getByName("release") {
            // Release 使用 R8 縮減程式碼與 Android resources。
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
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
    implementation(project(":runtime-manager"))
    // Kotlin DSL 對動態 flavor configuration 不一定產生型別安全 accessor，使用 add 明確指定。
    add("officialImplementation", project(":official-cpython-runtime"))
    add("chaquopyImplementation", project(":chaquopy-runtime"))
}

// 只有 APK 建置任務成功後才更新本機計數，CI 由成功發布的 build tag 管理全域序號。
val recordLocalBuildNumber = tasks.register("recordLocalBuildNumber") {
    onlyIf {
        val successfulApkAssembly = listOf("assembleDebug", "assembleRelease").any { taskName ->
            tasks.findByName(taskName)?.let { it.state.executed && it.state.failure == null } == true
        }
        !providers.gradleProperty("buildNumber").isPresent && successfulApkAssembly
    }
    doLast {
        localBuildCounterFile.writeText("${buildNumberProvider.get()}\n")
    }
}

// Android Gradle Plugin 會延後註冊 Variant 任務，因此使用 matching/configureEach。
tasks.matching { it.name == "assembleDebug" || it.name == "assembleRelease" }.configureEach {
    finalizedBy(recordLocalBuildNumber)
}
