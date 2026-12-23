plugins { alias(libs.plugins.kotlin.jvm) }

kotlin { jvmToolchain(17) }

dependencies {
    // 使用成熟 JSON parser，避免以字串／Regex 解析 PyPI 的巢狀資料。
    implementation("com.google.code.gson:gson:2.13.2")
    testImplementation(kotlin("test"))
}

tasks.test {
    useJUnitPlatform()
    testLogging {
        // 失敗時保留完整例外與測試輸出，方便從 CI 日誌定位真正根因。
        events("failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        showStandardStreams = true
    }
}
