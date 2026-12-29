/*
 * SonarQube MCP Server
 * Copyright (C) SonarSource
 * mailto:info AT sonarsource DOT com
 *
 * This program is free software; you can redistribute it and/or
 * modify it under the terms of the Sonar Source-Available License Version 1, as published by SonarSource Sàrl.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.
 * See the Sonar Source-Available License for more details.
 *
 * You should have received a copy of the Sonar Source-Available License
 * along with this program; if not, see https://sonarsource.com/license/ssal/
 */
package org.sonarsource.sonarqube.mcp.its;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.AutoClose;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.Network;
import org.testcontainers.containers.wait.strategy.Wait;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.MountableFile;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration tests for proxied MCP server binary validation.
 * <p>
 * These tests validate that the proxied server binary:
 * - Can be deployed to a container
 * - Has correct permissions
 * - Can execute in the target environment (Alpine Linux)
 * - Is gracefully skipped when missing (no hang, clear error log)
 * - Discovers the expected tools with Vortex, Compass and SCA enabled in a local Cloud fixture
 * <p>
 * The sonar-context-augmentation binary is downloaded automatically by the
 * {@code downloadCagBinary} Gradle task before tests run.
 */
@Testcontainers
class ProxiedServerITest {

  private static final String BINARY_PATH = "binaries/sonar-context-augmentation";
  private static final List<String> PROXIED_TOOLS = List.of(
    "get_downstream_call_flow", "get_upstream_call_flow", "search_by_signature_patterns", "search_by_body_patterns",
    "get_source_code", "get_type_hierarchy", "get_references", "get_navigation_map", "get_architecture_constraints",
    "get_guidelines", "check_dependency", "get_decisions");

  @AutoClose
  private static final Network network = Network.newNetwork();

  // The native binary derives the API hostname by prepending "api." to SONARQUBE_URL's host.
  @Container
  private static final GenericContainer<?> cloud = new GenericContainer<>("ghcr.io/wiremock/wiremock:3.13.3-1")
    .withNetwork(network)
    .withNetworkAliases("cloud.test", "api.cloud.test")
    .withCopyFileToContainer(MountableFile.forClasspathResource("proxied-server-cloud.json"), "/home/wiremock/mappings/cloud.json")
    .waitingFor(Wait.forHealthcheck());

  @Container
  private static final GenericContainer<?> stdioServerContainer = createStdioServerContainer("DEFAULT-TOOLSETS-Container");

  @Container
  private static final GenericContainer<?> additionalToolsetsServerContainer = createStdioServerContainer("ADDITIONAL-TOOLSETS-Container")
    .withEnv("SONARQUBE_TOOLSETS", "analysis,ide,coverage,issues,projects,quality-gates,rules,duplications,measures,"
      + "dependency-risks,security-hotspots,cag,agentic-readiness,sources,languages,portfolios,webhooks,architecture");

  @Container
  private static final GenericContainer<?> missingBinaryContainer = createMissingBinaryContainer();

  @Test
  void should_load_default_toolsets_with_proxied_tools() {
    assertThat(stdioServerContainer.isRunning()).isTrue();
    assertThat(stdioServerContainer.getEnvMap())
      .withFailMessage("The proxy fixture must use a test token and disable telemetry")
      .containsEntry("SONARQUBE_TOKEN", "test-token")
      .containsEntry("TELEMETRY_DISABLED", "true");

    var logs = stdioServerContainer.getLogs();
    assertProxiedTools(logs);
    assertThat(logs)
      .contains("Loading proxied MCP servers configuration")
      .contains("Successfully loaded 1 proxied MCP server(s)")
      .contains("Initializing 1 proxied MCP server(s)")
      .contains("Connecting to 'caas'")
      .contains("MCP client manager initialization completed. 1/1 server(s) connected")
      .contains("Forwarded instructions from 1 proxied server(s)")
      .contains("Proxied instructions: ")
      .contains("## Context Augmentation")
      .contains("All tools loaded: 35 tools after category filtering");
  }

  @Test
  void should_load_additional_toolsets_with_proxied_tools() {
    assertThat(additionalToolsetsServerContainer.isRunning()).isTrue();

    var logs = additionalToolsetsServerContainer.getLogs();
    assertProxiedTools(logs);
    assertThat(logs).contains("All tools loaded: 44 tools after category filtering");
  }

  private static void assertProxiedTools(String logs) {
    assertThat(logs)
      .contains("Connected to 'caas' - discovered 12 tool(s)")
      .contains("Loaded 12 proxied tool(s) from 1/1 server(s)");
    var lines = logs.lines().toList();
    for (var tool : PROXIED_TOOLS) {
      assertThat(lines).as("Discovered proxied tool %s", tool).anyMatch(line -> line.endsWith(" - " + tool));
    }
  }

  @Test
  void should_start_server_and_skip_missing_binary_without_hanging() {
    assertThat(missingBinaryContainer.isRunning()).isTrue();

    assertThat(missingBinaryContainer.getLogs())
      .contains("Binary '/app/binaries/this-binary-does-not-exist' not found or not executable, skipping proxied server 'missing-server'")
      .contains("No proxied server binaries are reachable")
      .contains("SonarQube MCP Server Started");
  }

  private static McpServerTestContainers.ContainerBuilder cloudServerBuilder() {
    return McpServerTestContainers.cloudBuilder("http://cloud.test:8080", "http://api.cloud.test:8080", "proxy-test", "test-token")
      // The native proxy needs no Node.js installation from the Alpine repositories.
      .withAdditionalApkPackages()
      .withStartupTimeout(Duration.ofMinutes(3));
  }

  private static GenericContainer<?> createStdioServerContainer(String logPrefix) {
    return cloudServerBuilder()
      .withProxiedServersConfig("proxied-mcp-servers-its.json")
      .withCopyFileToContainer(BINARY_PATH, "/app/binaries/sonar-context-augmentation", 0755)
      .withWorkspaceMount()
      .withEnv("SONARQUBE_DEBUG_ENABLED", "true")
      .withLogPrefix(logPrefix)
      .build()
      .withNetwork(network)
      .dependsOn(cloud);
  }

  private static GenericContainer<?> createMissingBinaryContainer() {
    return cloudServerBuilder()
      .withProxiedServersConfig("proxied-mcp-servers-missing-binary-its.json")
      .withLogPrefix("MISSING-BINARY-Container")
      .build()
      .withNetwork(network)
      .dependsOn(cloud);
  }

}
