pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories { google(); mavenCentral() }
}
rootProject.name = "Smart Home Launcher"
include(
    ":app",
    ":core:faserf-common",
    ":feature:ha-mqtt-bridge",
    ":feature:hermes-jarvis",
    ":feature:media-hub-ecosystem",
    ":feature:launcher-ux",
)
