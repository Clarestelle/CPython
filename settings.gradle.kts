pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "CPython"
include(":app", ":runtime-api", ":runtime-manager", ":official-cpython-runtime", ":ffmpeg-runtime", ":package-manager", ":terminal-core")
