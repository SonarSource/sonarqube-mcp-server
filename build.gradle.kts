plugins {
	application
	jacoco
	`maven-publish`
	signing
	alias(libs.plugins.sonarqube)
	alias(libs.plugins.spotless)
	alias(libs.plugins.artifactory)
	alias(libs.plugins.cyclonedx)
}

group = "org.sonarsource.sonarqube.mcp.server"

val pluginName = "sonarqube-mcp-server"
val mainClassName = "org.sonarsource.sonarqube.mcp.SonarQubeMcpServer"

// CI sets ARTIFACTORY_RESOLVE_URL (Edge) or ARTIFACTORY_URL (SaaS) with ARTIFACTORY_USERNAME and ARTIFACTORY_ACCESS_TOKEN.
// On local box, please add artifactoryUrl, artifactoryUsername and artifactoryPassword to ~/.gradle/gradle.properties
val artifactoryUrl = (System.getenv("ARTIFACTORY_RESOLVE_URL")?.takeIf { it.isNotBlank() }
	?: System.getenv("ARTIFACTORY_URL")?.takeIf { it.isNotBlank() }
	?: (if (project.hasProperty("artifactoryUrl")) project.property("artifactoryUrl").toString() else ""))
	.removeSuffix("/")
val artifactoryUsername = System.getenv("ARTIFACTORY_USERNAME")?.takeIf { it.isNotBlank() }
	?: System.getenv("ARTIFACTORY_ACCESS_USERNAME")?.takeIf { it.isNotBlank() }
	?: (if (project.hasProperty("artifactoryUsername")) project.property("artifactoryUsername").toString() else "")
val artifactoryPassword = System.getenv("ARTIFACTORY_ACCESS_TOKEN")?.takeIf { it.isNotBlank() }
	?: System.getenv("ARTIFACTORY_PASSWORD")?.takeIf { it.isNotBlank() }
	?: (if (project.hasProperty("artifactoryPassword")) project.property("artifactoryPassword").toString() else "")
val hasArtifactoryCredentials = artifactoryUrl.isNotBlank() && artifactoryUsername.isNotBlank() && artifactoryPassword.isNotBlank()

java {
	toolchain {
		languageVersion = JavaLanguageVersion.of(21)
	}
}

if (System.getenv("CI") != null) {
	require(hasArtifactoryCredentials) {
		"CI builds must resolve dependencies through Repox (Artifactory). " +
			"Set ARTIFACTORY_RESOLVE_URL or ARTIFACTORY_URL, ARTIFACTORY_USERNAME, and ARTIFACTORY_ACCESS_TOKEN."
	}
}

// Locks resolved dependency versions to gradle.lockfile (required by S8569).
// To regenerate after adding or updating dependencies:
//   ./gradlew :dependencies --write-locks
//   ./gradlew :its:dependencies --write-locks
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

// CycloneDX registers SBOM artifacts only when cyclonedxDirectBom is realized.
// When CI requests both build and cyclonedxBom, build can consume that variant first.
allprojects {
	tasks.named("cyclonedxDirectBom").get()
}

apply(from = "gradle/spotless.gradle")

val mockitoAgent = configurations.create("mockitoAgent")
val jettyVersion = libs.versions.jetty.get()

configurations {
	val sqplugins = create("sqplugins") { isTransitive = false }
	create("sqplugins_deps") {
		extendsFrom(sqplugins)
		isTransitive = true
	}
	all {
		resolutionStrategy.eachDependency {
			// Pulled in by wiremock-jetty12
			if (requested.group.startsWith("org.eclipse.jetty")) {
				useVersion(jettyVersion)
				because("Align transitive Jetty artifacts with the declared Jetty version")
			}
			// Pulled in by mcp-json-jackson3
			if (requested.group.startsWith("tools.jackson")) {
				useVersion("3.3.1")
				because("CVE-2026-29062 + GHSA-72hv-8253-57qq + CVE-2026-68494 + CVE-2026-77310 + CVE-2026-83557 + CVE-2026-89407 + CVE-2026-91776 + CVE-2026-91777 + CVE-2026-110729 + CVE-2026-142547")
			}
			// Pulled in transitively by sonarlint-core
			if (requested.group == "org.apache.commons" && requested.name == "commons-compress") {
				useVersion("1.28.0")
				because("CVE-2024-25710 + CVE-2024-26308")
			}
			// Pulled in transitively by sonarlint-core
			if (requested.group == "com.fasterxml.jackson.core" && requested.name in listOf("jackson-core", "jackson-databind")) {
				useVersion("2.23.1")
				because("CVE-2026-83557 + CVE-2026-89407 + CVE-2026-89425 + CVE-2026-142547")
			}
		}
	}
}

dependencies {
	implementation(libs.guava)
	implementation(libs.auth0.sdk)
	implementation(libs.auth0.jwt)
	implementation(libs.auth0.jwks)
	implementation(libs.mcp.server)
	implementation(libs.sonarlint.java.client.utils)
	implementation(libs.sonarlint.rpc.java.client)
	implementation(libs.sonarlint.rpc.impl)
	implementation(libs.commons.langs3)
	implementation(libs.commons.text)
	implementation(libs.ayza)
	implementation(libs.jetty.server)
	implementation(libs.jetty.ee10.servlet)
	compileOnly(libs.jsr305)
	runtimeOnly(libs.logback.classic)
	testImplementation(libs.logback.classic)
	testImplementation(platform(libs.junit.bom))
	testImplementation(libs.junit.jupiter)
	testImplementation(libs.mockito.core)
	testImplementation(libs.assertj)
	testImplementation(libs.awaitility)
	testImplementation(libs.wiremock.jetty12)
	testRuntimeOnly(libs.junit.launcher)
	"sqplugins"(libs.bundles.sonar.analyzers)
	mockitoAgent(libs.mockito.core) { isTransitive = false }

	constraints {
		implementation(libs.json.smart) {
			because("CVE-2026-113602")
		}
	}
}

tasks {
	test {
		useJUnitPlatform()
		if (providers.environmentVariable("GITHUB_ACTIONS").orNull == "true") {
			maxParallelForks = 2
		}
		systemProperty("TELEMETRY_DISABLED", "true")
		// Tests that opt in to telemetry must supply their own local collector.
		systemProperty("sonarqube.mcp.analytics.endpoint", "http://127.0.0.1:1/mcp")
		systemProperty("sonarqube.mcp.analytics.api.key", "test-api-key")
		systemProperty("sonarqube.mcp.server.version", project.version)
		// Reduce MCP client timeout for tests to speed up failure scenarios
		systemProperty("mcp.client.timeout.seconds", "2")
		doNotTrackState("Tests should always run")
		maxHeapSize = "2g"
		jvmArgs("-javaagent:${mockitoAgent.asPath}", "-XX:MaxMetaspaceSize=512m")
		dependsOn("prepareTestPlugins")
	}

	jar {
		manifest {
			attributes["Main-Class"] = mainClassName
			attributes["Implementation-Version"] = project.version
		}

		from({
			configurations.runtimeClasspath.get().map { if (it.isDirectory) it else zipTree(it) }
		}) {
			exclude("META-INF/*.SF", "META-INF/*.DSA", "META-INF/*.RSA", "META-INF/maven/**",
				// module-info comes from sslcontext-kickstart and is looking for slf4j
				"META-INF/versions/**/module-info.class", "module-info.class")
		}

		duplicatesStrategy = DuplicatesStrategy.EXCLUDE
	}

	jacocoTestReport {
		reports {
			xml.required.set(true)
		}
		classDirectories.setFrom(
			files(classDirectories.files.map {
				fileTree(it) {
					exclude(
						"**/ManagedStdioClientTransport.class",
						"**/StdioServerTransportProvider.class"
					)
				}
			})
		)
	}

	register("prepareTestPlugins") {
		val destinationDir = file(layout.buildDirectory)
		description = "Prepare SonarQube test plugins"
		group = "build"
		
		// Incremental build support
		inputs.files(configurations["sqplugins"])
		outputs.dir("$destinationDir/$pluginName/plugins")

		doLast {
			copyTestPlugins(destinationDir, pluginName)
		}
	}
}

fun copyTestPlugins(destinationDir: File, pluginName: String) {
	copy {
		from(project.configurations["sqplugins"])
		into(file("$destinationDir/$pluginName/plugins"))
	}
}

application {
	mainClass = mainClassName
}

artifactory {
	clientConfig.info.buildName = "sonarqube-mcp-server"
	clientConfig.info.buildNumber = System.getenv("BUILD_NUMBER")
	clientConfig.isIncludeEnvVars = true
	clientConfig.envVarsExcludePatterns = "*password*,*PASSWORD*,*secret*,*MAVEN_CMD_LINE_ARGS*,sun.java.command,*token*,*TOKEN*,*LOGIN*,*login*,*key*,*KEY*,*PASSPHRASE*,*signing*"
	clientConfig.info.addEnvironmentProperty("PROJECT_VERSION", version.toString())
	clientConfig.info.addEnvironmentProperty("ARTIFACTS_TO_PUBLISH", "org.sonarsource.sonarqube.mcp.server:sonarqube-mcp-server:jar")
	clientConfig.info.addEnvironmentProperty("ARTIFACTS_TO_DOWNLOAD", "")
	setContextUrl(System.getenv("ARTIFACTORY_URL"))
	publish {
		repository {
			repoKey = System.getenv("ARTIFACTORY_DEPLOY_REPO")
			username = System.getenv("ARTIFACTORY_DEPLOY_USERNAME")
			password = System.getenv("ARTIFACTORY_DEPLOY_PASSWORD")
		}
		defaults {
			publications("mavenJava")
			setProperties(
				mapOf(
					"vcs.revision" to System.getenv("GITHUB_SHA"),
					"vcs.branch" to (System.getenv("GITHUB_BASE_REF")
						?: System.getenv("GITHUB_HEAD_REF") ?: System.getenv("GITHUB_REF_NAME")),
					"build.name" to "sonarqube-mcp-server",
					"build.number" to System.getenv("BUILD_NUMBER")
				)
			)
			setPublishPom(true)
			setPublishIvy(false)
		}
	}
}

publishing {
	publications {
		create<MavenPublication>("mavenJava") {
			from(components["java"])
			pom {
				name.set("sonarqube-mcp-server")
				description.set(project.description)
				url.set("https://www.sonarqube.org/")
				organization {
					name.set("SonarSource")
					url.set("https://www.sonarqube.org/")
				}
				licenses {
					license {
						name.set("SSALv1")
						url.set("https://sonarsource.com/license/ssal/")
						distribution.set("repo")
					}
				}
				scm {
					url.set("https://github.com/SonarSource/sonarqube-mcp-server")
				}
				developers {
					developer {
						id.set("sonarsource-team")
						name.set("SonarSource Team")
					}
				}
			}
		}
	}
}

sonar {
	properties {
		property("sonar.organization", "sonarsource")
		property("sonar.projectKey", "SonarSource_sonarqube-mcp-server")
		property("sonar.projectName", "SonarQube MCP Server")
		property("sonar.links.ci", "https://github.com/SonarSource/sonarqube-mcp-server/actions")
		property("sonar.links.scm", "https://github.com/SonarSource/sonarqube-mcp-server")
		property("sonar.links.issue", "https://jira.sonarsource.com/browse/MCP")
		property("sonar.exclusions", "**/build/**/*")
		property("sonar.sca.exclusions", "its/projects/**")
		property("sonar.coverage.exclusions", "**/ManagedStdioClientTransport.java,**/StdioServerTransportProvider.java,.github/scripts/generate-release-notes.py")
	}
}

signing {
    setRequired {
        val branch = System.getenv("GITHUB_REF_NAME") ?: ""
        val pr = System.getenv("GITHUB_HEAD_REF") ?: ""
        (branch == "master" || branch.matches("branch-[\\d.]+".toRegex())) &&
            pr == "" &&
            gradle.taskGraph.hasTask(":artifactoryPublish")
    }
    val signingKeyId: String? by project
    val signingKey: String? by project
    val signingPassword: String? by project
    useInMemoryPgpKeys(signingKeyId, signingKey, signingPassword)
    sign(publishing.publications["mavenJava"])
}
