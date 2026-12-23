pluginManagement {
    repositories { google(); mavenCentral(); gradlePluginPortal() }
}
dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenLocal()
        google()
        mavenCentral()
        maven {
            name = "GitHubPackages"
            url = uri("https://maven.pkg.github.com/FaserF/repo-template")
            credentials {
                username = providers.gradleProperty("gpr.user")
                    .orElse(providers.environmentVariable("GITHUB_ACTOR"))
                    .getOrElse("")
                password = providers.gradleProperty("gpr.key")
                    .orElse(providers.environmentVariable("PACKAGES_READ_TOKEN"))
                    .orElse(providers.environmentVariable("GITHUB_TOKEN"))
                    .getOrElse("")
            }
        }
    }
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

val localPackagesDir = file("../repo-template/android-packages")
if (localPackagesDir.resolve("settings.gradle.kts").exists()) {
    includeBuild(localPackagesDir) {
        dependencySubstitution {
            substitute(module("de.faserf:compose-designsystem")).using(project(":compose-designsystem"))
            substitute(module("de.faserf:media-core")).using(project(":media-core"))
            substitute(module("de.faserf:ecosystem-core")).using(project(":ecosystem-core"))
            substitute(module("de.faserf:updater-core")).using(project(":updater-core"))
            substitute(module("de.faserf:updater-ui")).using(project(":updater-ui"))
            substitute(module("de.faserf:updater-shizuku")).using(project(":updater-shizuku"))
            substitute(module("de.faserf:updater-root")).using(project(":updater-root"))
            substitute(module("de.faserf:virtual-apps-core")).using(project(":virtual-apps-core"))
            substitute(module("de.faserf:settings-ui")).using(project(":settings-ui"))
            substitute(module("de.faserf:tv-remote-core")).using(project(":tv-remote-core"))
            substitute(module("de.faserf:hermes-virtual-apps")).using(project(":hermes-virtual-apps"))
            substitute(module("de.faserf:automation-core")).using(project(":automation-core"))
        }
    }
}
