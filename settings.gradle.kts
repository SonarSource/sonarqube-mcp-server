pluginManagement {
    // This block is compiled earlier than the rest of the script, so keep it self-contained.
    // ARTIFACTORY_RESOLVE_URL is the CI Edge override. Local/off-VPN keeps ARTIFACTORY_URL
    // or the artifactoryUrl Gradle property (SaaS).
    val artifactoryUrl = (System.getenv("ARTIFACTORY_RESOLVE_URL")?.takeIf { it.isNotBlank() }
        ?: System.getenv("ARTIFACTORY_URL")?.takeIf { it.isNotBlank() }
        ?: providers.gradleProperty("artifactoryUrl").orNull?.takeIf { it.isNotBlank() })
        ?.removeSuffix("/")
    val artifactoryUsername = System.getenv("ARTIFACTORY_USERNAME")?.takeIf { it.isNotBlank() }
        ?: System.getenv("ARTIFACTORY_ACCESS_USERNAME")?.takeIf { it.isNotBlank() }
        ?: providers.gradleProperty("artifactoryUsername").orNull?.takeIf { it.isNotBlank() }
    val artifactoryPassword = System.getenv("ARTIFACTORY_ACCESS_TOKEN")?.takeIf { it.isNotBlank() }
        ?: System.getenv("ARTIFACTORY_PASSWORD")?.takeIf { it.isNotBlank() }
        ?: providers.gradleProperty("artifactoryPassword").orNull?.takeIf { it.isNotBlank() }
    val hasArtifactoryCredentials = artifactoryUrl != null && artifactoryUsername != null && artifactoryPassword != null
    if (System.getenv("CI") != null) {
        require(hasArtifactoryCredentials) {
            "CI builds must resolve Gradle plugins through Repox (Artifactory). " +
                "Set ARTIFACTORY_RESOLVE_URL or ARTIFACTORY_URL, ARTIFACTORY_USERNAME, and ARTIFACTORY_ACCESS_TOKEN."
        }
    }
    repositories {
        maven {
            if (hasArtifactoryCredentials) {
                url = java.net.URI("$artifactoryUrl/plugins.gradle.org/")
                credentials { username = artifactoryUsername; password = artifactoryPassword }
            } else {
                url = java.net.URI("https://plugins.gradle.org/m2/")
            }
        }
    }
}

rootProject.name = "sonarqube-mcp-server"

include("its")

plugins {
    id("com.gradle.develocity") version "4.6.1"
    id("com.gradle.common-custom-user-data-gradle-plugin") version "2.8.0"
    id("org.gradle.toolchains.foojay-resolver-convention") version "1.0.0"
}

val isCiServer = System.getenv("CI") != null

buildCache {
    local {
        isEnabled = !isCiServer
    }
    remote(develocity.buildCache) {
        isEnabled = true
        isPush = isCiServer
    }
}

develocity {
    server = "https://develocity.sonar.build"
    buildScan {
        publishing.onlyIf { isCiServer && it.isAuthenticated }
        capture {
            buildLogging.set(!startParameter.taskNames.contains("properties"))
        }
    }
}
