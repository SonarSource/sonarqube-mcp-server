import java.io.OutputStream
import java.net.URI
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.HexFormat

plugins {
    java
}

// This subproject contains only tests and should not contribute to the SBOM
tasks.named("cyclonedxDirectBom") { enabled = false }

tasks.named("check") {
    dependsOn(rootProject.tasks.named("spotlessCheck"))
}

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

val artifactoryUrl = (System.getenv("ARTIFACTORY_RESOLVE_URL")?.takeIf { it.isNotBlank() }
    ?: System.getenv("ARTIFACTORY_URL")?.takeIf { it.isNotBlank() }
    ?: project.findProperty("artifactoryUrl")?.toString().orEmpty())
    .removeSuffix("/")
val artifactoryUsername = System.getenv("ARTIFACTORY_USERNAME")?.takeIf { it.isNotBlank() }
    ?: System.getenv("ARTIFACTORY_ACCESS_USERNAME")?.takeIf { it.isNotBlank() }
    ?: project.findProperty("artifactoryUsername")?.toString().orEmpty()
val artifactoryPassword = System.getenv("ARTIFACTORY_ACCESS_TOKEN")?.takeIf { it.isNotBlank() }
    ?: System.getenv("ARTIFACTORY_PASSWORD")?.takeIf { it.isNotBlank() }
    ?: project.findProperty("artifactoryPassword")?.toString().orEmpty()
val hasArtifactoryCredentials = artifactoryUrl.isNotBlank() && artifactoryUsername.isNotBlank() && artifactoryPassword.isNotBlank()

if (System.getenv("CI") != null) {
    require(hasArtifactoryCredentials) {
        "CI builds must resolve dependencies through Repox (Artifactory). " +
            "Set ARTIFACTORY_RESOLVE_URL or ARTIFACTORY_URL, ARTIFACTORY_USERNAME, and ARTIFACTORY_ACCESS_TOKEN."
    }
}

if (gradle.startParameter.isWriteDependencyLocks) {
    require(hasArtifactoryCredentials) {
        "Dependency locks must be written using Repox (Artifactory) credentials to ensure consistent resolution.\n" +
            "Set artifactoryUrl, artifactoryUsername, and artifactoryPassword in ~/.gradle/gradle.properties or via environment variables."
    }
}

dependencyLocking {
    lockAllConfigurations()
}

repositories {
    if (hasArtifactoryCredentials) {
        maven("$artifactoryUrl/sonarsource") {
            credentials {
                username = artifactoryUsername
                password = artifactoryPassword
            }
        }
    } else {
        mavenCentral()
    }
}

configurations.all {
    resolutionStrategy.eachDependency {
        // Pulled in transitively by testcontainers:1.21.x
        if (requested.group == "org.apache.commons" && requested.name == "commons-compress") {
            useVersion("1.28.0")
            because("CVE-2024-25710 + CVE-2024-26308")
        }
        if (requested.group == "commons-codec" && requested.name == "commons-codec") {
            useVersion("1.23.0")
            because("CVE-2026-124077")
        }
        if (requested.group.startsWith("tools.jackson")) {
            useVersion("3.3.1")
            because("CVE-2026-29062 + GHSA-72hv-8253-57qq + CVE-2026-68494 + CVE-2026-77310 + CVE-2026-83557 + CVE-2026-89407 + CVE-2026-91776 + CVE-2026-91777 + CVE-2026-110729 + CVE-2026-142547")
        }
        // Pulled in transitively by sonarlint-core
        if (requested.group == "com.fasterxml.jackson.core" && requested.name in listOf("jackson-core", "jackson-databind")) {
            useVersion("2.23.1")
            because("CVE-2026-83557 + CVE-2026-89407 + CVE-2026-89425 + CVE-2026-142547")
        }
    }
}

dependencies {
    testImplementation(project(":"))
    testImplementation(libs.testcontainers)
    testImplementation(libs.testcontainers.jupiter)
    testImplementation(libs.assertj)
    testImplementation(libs.awaitility)
    testImplementation(libs.junit.jupiter)
    testImplementation(libs.orchestrator.junit5)
    testRuntimeOnly(libs.junit.launcher)
}

val serverVersion = "26.12.0.136340"
val serverDistribution = configurations.create("serverDistribution") {
    isCanBeConsumed = false
    isTransitive = false
}
dependencies.add(serverDistribution.name, "org.sonarsource.sonarqube:sonar-application:$serverVersion@zip")

val cagVersion = rootProject.property("sonarContextAugmentationVersion") as String
val cagArch = when (System.getProperty("os.arch")) {
    "aarch64", "arm64" -> "arm64"
    else -> "x64"
}

val downloadCagBinary = tasks.register("downloadCagBinary") {
    description = "Downloads the sonar-context-augmentation Alpine binary for tests"
    group = "verification"

    val outputDir = layout.buildDirectory.dir("cag-binary")
    outputs.dir(outputDir)
    inputs.property("version", cagVersion)
    inputs.property("arch", cagArch)

    doLast {
        val targetDir = outputDir.get().asFile
        val expectedMarker = "$cagVersion-$cagArch"
        val binary = File(targetDir, "sonar-context-augmentation")
        val marker = File(targetDir, ".version")
        if (binary.isFile && marker.isFile && marker.readText().trim() == expectedMarker) {
            binary.setExecutable(true)
            logger.lifecycle("Reusing cached CAG binary ($expectedMarker)")
            return@doLast
        }

        targetDir.deleteRecursively()
        targetDir.mkdirs()
        val tarGz = layout.buildDirectory.file("tmp/sonar-context-augmentation.tar.gz").get().asFile
        tarGz.parentFile.mkdirs()

        val url = "https://binaries.sonarsource.com/Distribution/" +
            "sonar-context-augmentation-linux-$cagArch/" +
            "sonar-context-augmentation-linux-$cagArch-$cagVersion.tar.gz"
        logger.lifecycle("Downloading CAG binary from: $url")

        URI(url).toURL().openStream().use { input ->
            tarGz.outputStream().use { output -> input.copyTo(output) }
        }

        val exitCode = ProcessBuilder("tar", "-xzf", tarGz.absolutePath, "-C", targetDir.absolutePath)
            .inheritIO()
            .start()
            .waitFor()
        check(exitCode == 0) { "tar extraction failed with exit code $exitCode" }
        tarGz.delete()

        binary.setExecutable(true)
        marker.writeText(expectedMarker)
        logger.lifecycle("CAG binary extracted to: ${targetDir.absolutePath}")
    }
}

tasks.named<ProcessResources>("processTestResources") {
    from(downloadCagBinary) {
        exclude(".version")
        into("binaries")
    }
}

tasks.test {
    enabled = false
}

fun Test.configurePackagedMcpTests() {
    doNotTrackState("These tests depend on external services")

    testClassesDirs = sourceSets["test"].output.classesDirs
    classpath = sourceSets["test"].runtimeClasspath
    useJUnitPlatform()
    systemProperty("TELEMETRY_DISABLED", "true")
    systemProperty("sonarqube.mcp.analytics.endpoint", "http://127.0.0.1:1/mcp")
    systemProperty("sonarqube.mcp.analytics.api.key", "test-api-key")

    val downloadedJarPath = System.getenv("DOWNLOADED_JAR_PATH")
    if (downloadedJarPath.isNullOrEmpty()) {
        dependsOn(":jar")
    }

    doFirst {
        val jarPath = downloadedJarPath?.takeIf { it.isNotEmpty() } ?: run {
            project(":").tasks.named<Jar>("jar").get().archiveFile.get().asFile.absolutePath
        }
        logger.lifecycle("Using JAR: $jarPath")
        systemProperty("sonarqube.mcp.jar.path", jarPath)
    }

    testLogging {
        events("passed", "skipped", "failed")
        showStandardStreams = true
    }
}

tasks.register<Test>("cloudE2ETests") {
    description = "Runs E2E tests against SonarQube Cloud staging"
    group = "verification"
    configurePackagedMcpTests()
    include("**/Staging*ITest.class")
}

tasks.register<Test>("transportTests") {
    description = "Runs the transport and proxy container tests"
    group = "verification"
    configurePackagedMcpTests()
    include("**/*ITest.class")
    exclude("**/Staging*ITest.class", "**/Server*ITest.class")
}

tasks.register<Test>("serverE2ETests") {
    description = "Runs E2E tests against a disposable SonarQube Server instance"
    group = "verification"
    configurePackagedMcpTests()
    include("**/Server*ITest.class")
    val selectedServer = providers.gradleProperty("serverItVersion").orNull
    if (selectedServer == null) {
        inputs.files(serverDistribution)
    }
    setEnvironment(System.getenv().filterKeys { it in setOf("PATH", "LANG", "LC_ALL", "SystemRoot", "WINDIR") })
    if (System.getenv("CI") == null) {
        val cleanupProperty = "junit.jupiter.tempdir.cleanup.mode.default"
        providers.systemProperty(cleanupProperty).orNull?.let { systemProperty(cleanupProperty, it) }
    }
    System.getenv("MCP_SERVER_IT_MAVEN_REPOSITORY")?.takeIf { it.isNotEmpty() }?.let {
        systemProperty("sonarqube.it.mavenRepository", it)
    }
    System.getenv("TMPDIR")?.takeIf { it.isNotEmpty() }?.let {
        systemProperty("java.io.tmpdir", it)
    }
    System.getenv("ORCHESTRATOR_HOME")?.takeIf { it.isNotEmpty() }?.let {
        systemProperty("sonarqube.it.orchestratorHome", it)
    }
    doFirst {
        if (selectedServer != null) {
            check(selectedServer == "2025.1.0.102418" || selectedServer == "DEV") {
                "Server E2E tests support 2025.1.0.102418 and DEV"
            }
            systemProperty("sonarqube.it.serverVersion", selectedServer)
            systemProperty("sonarqube.it.orchestratorConfig", providers.environmentVariable("MCP_SERVER_IT_ORCHESTRATOR_CONFIG").get())
        }
        if (selectedServer == "DEV") {
            val devDistribution = System.getenv("MCP_SERVER_IT_DEV_DISTRIBUTION")?.takeIf { it.isNotEmpty() }
            if (devDistribution != null) {
                val zip = file(devDistribution)
                check(zip.isFile) { "SonarQube DEV distribution not found at ${zip.absolutePath}" }
                systemProperty("sonarqube.it.distribution", zip.absolutePath)
            }
        } else {
            val zip = if (selectedServer == null) serverDistribution.singleFile else
                file(providers.environmentVariable("MCP_SERVER_IT_DISTRIBUTION").get())
            val expectedSha256 = if (selectedServer == null)
                "a434efb0be39926f8a50d0c06180e9746eb532f48a3e1077434ed0564b8a92ce" else
                "e597ce20e967158b7df5714a9139de53f301884a9072d1b71b69a362623626cd"
            val sha256 = MessageDigest.getInstance("SHA-256")
            DigestInputStream(zip.inputStream().buffered(), sha256).use { it.transferTo(OutputStream.nullOutputStream()) }
            check(HexFormat.of().formatHex(sha256.digest()) == expectedSha256) {
                "Unexpected SHA-256 for SonarQube ${selectedServer ?: serverVersion}"
            }
            systemProperty("sonarqube.it.distribution", zip.absolutePath)
        }
    }
}
