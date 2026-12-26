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
    ":core:ambilight-core",
    ":core:faserf-common",
    ":core:cinema-engine",
    ":core:video-engine",
    ":feature:ha-mqtt-bridge",
    ":feature:hermes-jarvis",
    ":feature:media-hub-ecosystem",
    ":feature:cinema",
    ":feature:video-hub",
    ":feature:shorts-hub",
    ":feature:plugin-store",
    ":feature:antigravity",
    ":feature:launcher-ux",
    ":feature:privatedns",
    ":feature:pixel-ai",
    ":feature:integrations",
    ":feature:streaming-hub",
    ":feature:messaging-hub",
    ":feature:app-store",
    ":feature:google-home",
    ":feature:nexscore",
    ":feature:tv-remote",
)

if (file("desktop/app/build.gradle.kts").exists()) {
    include(":app-desktop")
    project(":app-desktop").projectDir = file("desktop/app")
}

val localPackagesDir = providers.environmentVariable("REPO_TEMPLATE_PACKAGES_DIR")
    .orNull
    ?.takeIf { it.isNotBlank() }
    ?.let { file(it) }
    ?: file("../repo-template/android-packages")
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
            substitute(module("de.faserf:cast-core")).using(project(":cast-core"))
            substitute(module("de.faserf:cinema-protocol-core")).using(project(":cinema-protocol-core"))
            substitute(module("de.faserf:app-control-core")).using(project(":app-control-core"))
            substitute(module("de.faserf:video-bridge-core")).using(project(":video-bridge-core"))
            substitute(module("de.faserf:plugin-core")).using(project(":plugin-core"))
            substitute(module("de.faserf:mini-os-kernel")).using(project(":mini-os-kernel"))
            substitute(module("de.faserf:agy-core")).using(project(":agy-core"))
            substitute(module("de.faserf:integration-core")).using(project(":integration-core"))
            substitute(module("de.faserf:privatedns-core")).using(project(":privatedns-core"))
            substitute(module("de.faserf:pixel-ai-core")).using(project(":pixel-ai-core"))
            substitute(module("de.faserf:universal-search-core")).using(project(":universal-search-core"))
            substitute(module("de.faserf:streaming-hub-core")).using(project(":streaming-hub-core"))
            substitute(module("de.faserf:messaging-hub-core")).using(project(":messaging-hub-core"))
            substitute(module("de.faserf:app-store-core")).using(project(":app-store-core"))
            substitute(module("de.faserf:google-home-core")).using(project(":google-home-core"))
            substitute(module("de.faserf:recommendation-core")).using(project(":recommendation-core"))
            substitute(module("de.faserf:wallpaper-style-core")).using(project(":wallpaper-style-core"))
            substitute(module("de.faserf:notify-core")).using(project(":notify-core"))
            substitute(module("de.faserf:notify-android")).using(project(":notify-android"))
            substitute(module("de.faserf:issue-reporter-core")).using(project(":issue-reporter-core"))
            substitute(module("de.faserf:pwa-engine-core")).using(project(":pwa-engine-core"))
            substitute(module("de.faserf:design-tokens")).using(project(":design-tokens"))
            substitute(module("de.faserf:network-core")).using(project(":network-core"))
            substitute(module("de.faserf:ai-transport-core")).using(project(":ai-transport-core"))
            substitute(module("de.faserf:wellbeing-core")).using(project(":wellbeing-core"))
            substitute(module("de.faserf:shorts-core")).using(project(":shorts-core"))
            substitute(module("de.faserf:nexscore-core")).using(project(":nexscore-core"))
            substitute(module("de.faserf:remote-control-core")).using(project(":remote-control-core"))
            substitute(module("de.faserf:remote-settings-core")).using(project(":remote-settings-core"))
            substitute(module("de.faserf:device-mesh-core")).using(project(":device-mesh-core"))
            substitute(module("de.faserf:config-backup-core")).using(project(":config-backup-core"))
        }
    }
}

val localDesktopPackagesDir = providers.environmentVariable("REPO_TEMPLATE_DESKTOP_PACKAGES_DIR")
    .orNull
    ?.takeIf { it.isNotBlank() }
    ?.let { file(it) }
    ?: file("../repo-template/desktop-packages")
if (localDesktopPackagesDir.resolve("settings.gradle.kts").exists()) {
    includeBuild(localDesktopPackagesDir) {
        dependencySubstitution {
            substitute(module("de.faserf:desktop-shell-core")).using(project(":desktop-shell-core"))
            substitute(module("de.faserf:desktop-windows-core")).using(project(":desktop-windows-core"))
            substitute(module("de.faserf:desktop-remote-agent")).using(project(":desktop-remote-agent"))
        }
    }
}
