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
        }
    }
}
