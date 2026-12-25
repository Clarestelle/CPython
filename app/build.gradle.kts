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

val releaseStoreFile = providers.environmentVariable("CPYTHON_RELEASE_STORE_FILE").orNull
val releaseStorePassword = providers.environmentVariable("KEYSTORE_PASSWORD").orNull
val releaseKeyAlias = providers.environmentVariable("KEY_ALIAS").orNull
val releaseKeyPassword = providers.environmentVariable("KEY_PASSWORD").orNull
val hasReleaseSigning = listOf(
    releaseStoreFile,
    releaseStorePassword,
    releaseKeyAlias,
    releaseKeyPassword
).all { !it.isNullOrBlank() }

// 正式 Release 不得靜默退回 Debug 憑證，避免產物被誤認為使用使用者的正式簽章。
val requestsReleaseApk = gradle.startParameter.taskNames.any { taskName ->
    taskName == "assembleRelease" || taskName.endsWith(":assembleRelease")
}
if (requestsReleaseApk && !hasReleaseSigning) {
    throw GradleException(
        "Release APK signing is not configured. Provide CPYTHON_RELEASE_STORE_FILE, " +
            "KEYSTORE_PASSWORD, KEY_ALIAS, and KEY_PASSWORD; Debug signing is never used as a fallback."
    )
}

android {
    namespace = "org.clarestelle.cpython"
    compileSdk = 36

    defaultConfig {
        applicationId = "org.clarestelle.cpython"
        minSdk = 24
        targetSdk = 36
        versionCode = buildNumberProvider.get()
        versionName = "0.1.0-alpha"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // 最終 APK 的 ABI 篩選必須設在 application module，不能只限制 runtime library。
        ndk {
            abiFilters += setOf(targetCpythonAbi)
        }
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(releaseStoreFile!!)
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        getByName("release") {
            // Release 使用 R8 縮減程式碼與 Android resources；只接受明確配置的正式 Keystore。
            signingConfig = if (hasReleaseSigning) {
                signingConfigs.getByName("release")
            } else {
                null
            }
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
    implementation(project(":official-cpython-runtime"))
    implementation(project(":package-manager"))
    implementation(project(":terminal-core"))
    // Test-only dependency; EPL-1.0 and transitive Hamcrest BSD-3 texts are retained under /licenses.
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
}

// 只有 APK 建置任務成功後才更新本機計數；CI 由 Workflow Run Number + Attempt 傳入 buildNumber。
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
