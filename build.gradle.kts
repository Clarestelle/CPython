plugins {
    alias(libs.plugins.android.application) apply false
    alias(libs.plugins.android.library) apply false
    alias(libs.plugins.kotlin.android) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.chaquopy) apply false
}
allprojects {
    group = "org.clarestelle.cpython"
    version = "0.1.0-SNAPSHOT"
}
