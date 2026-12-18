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
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration tests for proxied MCP server binary validation.
 * <p>
 * These tests validate that the proxied server binary:
 * - Can be deployed to a container
 * - Has correct permissions
 * - Can execute in the target environment (Alpine Linux)
 * - Is gracefully skipped when missing (no hang, clear error log)
 * - Discovers tools from staging org {@code sonarlint-it}, which must have
 *   Vortex (CAG and A3S) enabled
 * <p>
 * The sonar-context-augmentation binary is downloaded automatically by the
 * {@code downloadCagBinary} Gradle task before tests run.
 */
@Testcontainers
class ProxiedServerITest {

  private static final String BINARY_PATH = "binaries/sonar-context-augmentation";
  private static final Pattern CAG_DISCOVERED_TOOLS = Pattern.compile("Connected to 'caas' - discovered (\\d+) tool\\(s\\)");
  private static final int MIN_CAG_TOOL_COUNT = 11;
  private static final int DEFAULT_TOOLSETS_OWN_TOOL_COUNT = 23;
  private static final int ADDITIONAL_TOOLSETS_OWN_TOOL_COUNT = 32;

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

    var logs = stdioServerContainer.getLogs();
    var proxiedToolCount = discoveredProxiedToolCount(logs);
    assertThat(logs)
      .contains("Loading proxied MCP servers configuration")
      .contains("Successfully loaded 1 proxied MCP server(s)")
      .contains("Initializing 1 proxied MCP server(s)")
      .contains("Connecting to 'caas'")
      .contains(" - get_source_code", " - get_guidelines")
      .contains("MCP client manager initialization completed. 1/1 server(s) connected")
      .contains("Loaded " + proxiedToolCount + " proxied tool(s) from 1/1 server(s)")
      .contains("Forwarded instructions from 1 proxied server(s)")
      .contains("Proxied instructions: ")
      .contains("## Context Augmentation")
      .contains("All tools loaded: " + (DEFAULT_TOOLSETS_OWN_TOOL_COUNT + proxiedToolCount) + " tools after category filtering");
  }

  @Test
  void should_load_additional_toolsets_with_proxied_tools() {
    assertThat(additionalToolsetsServerContainer.isRunning()).isTrue();

    var logs = additionalToolsetsServerContainer.getLogs();
    var proxiedToolCount = discoveredProxiedToolCount(logs);
    assertThat(logs)
      .contains("Loaded " + proxiedToolCount + " proxied tool(s) from 1/1 server(s)")
      .contains("All tools loaded: " + (ADDITIONAL_TOOLSETS_OWN_TOOL_COUNT + proxiedToolCount) + " tools after category filtering");
  }

  // CAG adds Compass tools such as get_decisions only while Compass is enabled for the staging org
  private static int discoveredProxiedToolCount(String logs) {
    var matcher = CAG_DISCOVERED_TOOLS.matcher(logs);
    assertThat(matcher.find()).as("CAG tool discovery log line").isTrue();
    var count = Integer.parseInt(matcher.group(1));
    assertThat(count).isGreaterThanOrEqualTo(MIN_CAG_TOOL_COUNT);
    return count;
  }

  @Test
  void should_start_server_and_skip_missing_binary_without_hanging() {
    assertThat(missingBinaryContainer.isRunning()).isTrue();

    assertThat(missingBinaryContainer.getLogs())
      .contains("Binary '/app/binaries/this-binary-does-not-exist' not found or not executable, skipping proxied server 'missing-server'")
      .contains("No proxied server binaries are reachable")
      .contains("SonarQube MCP Server Started");
  }

  private static GenericContainer<?> createStdioServerContainer(String logPrefix) {
    return McpServerTestContainers.builder()
      .withProxiedServersConfig("proxied-mcp-servers-its.json")
      .withCopyFileToContainer(BINARY_PATH, "/app/binaries/sonar-context-augmentation", 0755)
      .withWorkspaceMount()
      .withEnv("SONARQUBE_DEBUG_ENABLED", "true")
      .withStartupTimeout(Duration.ofMinutes(3))
      .withLogPrefix(logPrefix)
      .build();
  }

  private static GenericContainer<?> createMissingBinaryContainer() {
    return McpServerTestContainers.builder()
      .withProxiedServersConfig("proxied-mcp-servers-missing-binary-its.json")
      .withStartupTimeout(Duration.ofMinutes(3))
      .withLogPrefix("MISSING-BINARY-Container")
      .build();
  }

}
