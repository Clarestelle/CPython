plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

val internalVersionCode = providers.gradleProperty("versionCode").orNull?.toIntOrNull() ?: 1
require(internalVersionCode in 1..2100000000) {
    "Android versionCode must be between 1 and 2100000000."
}
val cpythonTargetAbi = providers.gradleProperty("cpythonTargetAbi")
    .orElse("arm64-v8a")
    .get()
require(cpythonTargetAbi in setOf("arm64-v8a", "x86_64")) {
    "Unsupported cpythonTargetAbi '$cpythonTargetAbi'; expected arm64-v8a or x86_64."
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

android {
    namespace = "org.clarestelle.cpython"
    compileSdk = 36

    // AGP 8+ 預設不產生 BuildConfig；App 啟動日誌需要讀取實際 versionCode。
    buildFeatures {
        buildConfig = true
    }

    sourceSets {
        getByName("main") {
            // 將上游完整授權文本封裝為 APK assets，避免只留在原始碼倉庫。
            assets.srcDir(rootProject.file("third_party"))
        }
    }

    defaultConfig {
        applicationId = "org.clarestelle.cpython"
        minSdk = 24
        targetSdk = 36
        versionCode = internalVersionCode
        versionName = "0.1.0-alpha"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // 最終 APK 只封裝指定 ABI；Runtime library 仍保留 ARM64 與 x86-64 支援。
        ndk {
            abiFilters += cpythonTargetAbi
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
            // Release 使用 R8 縮減程式碼與 Android resources。
            // Release 不允許回退到 Debug key；正式簽章缺失時由驗證任務阻止建置。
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
    // App 模組的 JVM 單元測試使用 JUnit 4；Instrumentation 測試仍獨立使用 AndroidX Test。
    testImplementation("junit:junit:4.13.2")
    implementation(project(":runtime-manager"))
    implementation(project(":official-cpython-runtime"))
    implementation(project(":ffmpeg-runtime"))
    implementation(project(":package-manager"))
    implementation(project(":terminal-core"))
    androidTestImplementation("androidx.test:core:1.6.1")
    androidTestImplementation("androidx.test:runner:1.6.2")
    androidTestImplementation("androidx.test.ext:junit:1.2.1")
    androidTestImplementation("androidx.test.uiautomator:uiautomator:2.3.0")
}

// Release 必須使用既有正式 Keystore；不允許無 Secrets 時產生 Debug-signed Release APK。
tasks.matching { it.name == "assembleRelease" || it.name == "validateSigningRelease" }.configureEach {
    doFirst {
        check(hasReleaseSigning) {
            "Official CPython Release requires CPYTHON_RELEASE_STORE_FILE, KEYSTORE_PASSWORD, KEY_ALIAS, and KEY_PASSWORD."
        }
        val keystore = releaseStoreFile?.let(::File)
        check(keystore?.isFile == true && keystore.length() > 0L) {
            "Official CPython release Keystore is missing or empty: " + (releaseStoreFile ?: "<unset>")
        }
    }
}
