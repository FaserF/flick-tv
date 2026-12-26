// SPDX-License-Identifier: GPL-3.0-only
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

plugins {
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        mavenLocal()
        exclusiveContent {
            forRepository { maven("https://maven.edde746.dev/") }
            filter { includeGroup("dev.edde746") }
        }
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

rootProject.name = "SmartHomeLauncherDesktop"

include(":app")
include(":core:ambilight-core")
project(":core").projectDir = file("../core")
project(":core:ambilight-core").projectDir = file("../core/ambilight-core")

val localPackagesDir = providers.environmentVariable("REPO_TEMPLATE_PACKAGES_DIR")
    .orNull
    ?.takeIf { it.isNotBlank() }
    ?.let { file(it) }
    ?: file("../../repo-template/android-packages")
if (localPackagesDir.resolve("settings.gradle.kts").exists()) {
    includeBuild(localPackagesDir) {
        dependencySubstitution {
            substitute(module("de.faserf:cinema-protocol-core")).using(project(":cinema-protocol-core"))
            substitute(module("de.faserf:cast-core")).using(project(":cast-core"))
            substitute(module("de.faserf:plugin-core")).using(project(":plugin-core"))
            substitute(module("de.faserf:mini-os-kernel")).using(project(":mini-os-kernel"))
            substitute(module("de.faserf:agy-core")).using(project(":agy-core"))
            substitute(module("de.faserf:streaming-hub-core")).using(project(":streaming-hub-core"))
            substitute(module("de.faserf:messaging-hub-core")).using(project(":messaging-hub-core"))
            substitute(module("de.faserf:app-store-core")).using(project(":app-store-core"))
            substitute(module("de.faserf:google-home-core")).using(project(":google-home-core"))
            substitute(module("de.faserf:recommendation-core")).using(project(":recommendation-core"))
            substitute(module("de.faserf:wallpaper-style-core")).using(project(":wallpaper-style-core"))
            substitute(module("de.faserf:design-tokens")).using(project(":design-tokens"))
            substitute(module("de.faserf:ecosystem-core")).using(project(":ecosystem-core"))
            substitute(module("de.faserf:media-core")).using(project(":media-core"))
            substitute(module("de.faserf:updater-core")).using(project(":updater-core"))
            substitute(module("de.faserf:virtual-apps-core")).using(project(":virtual-apps-core"))
            substitute(module("de.faserf:tv-remote-core")).using(project(":tv-remote-core"))
            substitute(module("de.faserf:automation-core")).using(project(":automation-core"))
            substitute(module("de.faserf:app-control-core")).using(project(":app-control-core"))
            substitute(module("de.faserf:video-bridge-core")).using(project(":video-bridge-core"))
            substitute(module("de.faserf:integration-core")).using(project(":integration-core"))
            substitute(module("de.faserf:privatedns-core")).using(project(":privatedns-core"))
            substitute(module("de.faserf:pixel-ai-core")).using(project(":pixel-ai-core"))
            substitute(module("de.faserf:notify-core")).using(project(":notify-core"))
            substitute(module("de.faserf:issue-reporter-core")).using(project(":issue-reporter-core"))
            substitute(module("de.faserf:pwa-engine-core")).using(project(":pwa-engine-core"))
            substitute(module("de.faserf:network-core")).using(project(":network-core"))
            substitute(module("de.faserf:ai-transport-core")).using(project(":ai-transport-core"))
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
    ?: file("../../repo-template/desktop-packages")
if (localDesktopPackagesDir.resolve("settings.gradle.kts").exists()) {
    includeBuild(localDesktopPackagesDir) {
        dependencySubstitution {
            substitute(module("de.faserf:desktop-shell-core")).using(project(":desktop-shell-core"))
            substitute(module("de.faserf:desktop-windows-core")).using(project(":desktop-windows-core"))
            substitute(module("de.faserf:desktop-remote-agent")).using(project(":desktop-remote-agent"))
        }
    }
}
