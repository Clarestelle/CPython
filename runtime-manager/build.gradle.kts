plugins { alias(libs.plugins.kotlin.jvm) }
kotlin { jvmToolchain(17) }
dependencies {
    api(project(":runtime-api"))
    testImplementation(kotlin("test"))
}
tasks.test { useJUnitPlatform() }
