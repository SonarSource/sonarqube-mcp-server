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
import java.util.concurrent.Executors;
import org.junit.jupiter.api.Test;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.containers.output.OutputFrame;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import static org.assertj.core.api.Assertions.assertThat;
import static org.testcontainers.shaded.org.awaitility.Awaitility.await;

@Testcontainers
class StdioTransportITest {

  @Container
  private static final GenericContainer<?> stdioServerContainer = createStdioServerContainer();

  @Test
  void should_start_server_with_stdio_transport() {
    assertThat(stdioServerContainer.isRunning()).isTrue();

    assertThat(stdioServerContainer.getLogs()).contains("Transport: stdio", "SonarQube MCP Server Started:");
  }

  @Test
  void should_skip_downloading_analyzers_when_advanced_analysis_is_enabled() {
    assertThat(stdioServerContainer.isRunning()).isTrue();

    await().atMost(Duration.ofSeconds(30)).untilAsserted(() -> assertThat(stdioServerContainer.getLogs())
      .contains("Transport: stdio", "SonarQube MCP Server Started:")
      .contains("Advanced analysis tool registered: true")
      .contains("Local analysis tool is not enabled - skipping analyzers download")
      .doesNotContain("Downloading analyzers in background"));
  }

  @Test
  void should_exit_when_the_connected_client_closes_stdin() throws Exception {
    // A FIFO lets the test close the JVM's stdin independently of Docker's attach and stop behavior.
    try (var executor = Executors.newVirtualThreadPerTaskExecutor();
      var container = McpServerTestContainers.builder()
        .withEnv("SONARQUBE_TOOLSETS", "projects")
        .withLogPrefix("STDIO-EOF")
        .withWaitLogMessage(".*Waiting for the stdio client.*")
        .build()
        .withCommand("sh", "-c", """
          mkfifo /tmp/mcp-stdin || exit 1
          echo 'Waiting for the stdio client' >&2
          exec java -Dproxied.mcp.servers.config.path=/app/proxied-mcp-servers.json -jar /app/server.jar </tmp/mcp-stdin
          """)) {
      container.start();
      executor.submit(() -> container.execInContainer("sh", "-c", """
        exec 3>/tmp/mcp-stdin
        printf '%s\\n' "$1" >&3
        while [ ! -f /tmp/close-mcp-stdin ]; do sleep 0.1; done
        """, "mcp-client", """
        {"jsonrpc":"2.0","id":1,"method":"initialize","params":{"protocolVersion":"2025-11-25","capabilities":{},"clientInfo":{"name":"docker-test","version":"1"}}}
        """.strip()));
      await().atMost(Duration.ofSeconds(20)).untilAsserted(() -> assertThat(container.getLogs(OutputFrame.OutputType.STDOUT))
        .contains("\"protocolVersion\":\"2025-11-25\""));

      assertThat(container.execInContainer("touch", "/tmp/close-mcp-stdin").getExitCode()).isZero();
      await().atMost(Duration.ofSeconds(45)).untilAsserted(() -> {
        var state = container.getCurrentContainerInfo().getState();
        assertThat(state.getRunning()).isFalse();
        assertThat(state.getExitCodeLong()).isZero();
      });
      assertThat(container.getLogs()).containsOnlyOnce("Stdio reader stopped, initiating graceful shutdown");
    }
  }

  private static GenericContainer<?> createStdioServerContainer() {
    return McpServerTestContainers.builder()
      .withWorkspaceMount()
      .withEnv("SONARQUBE_DEBUG_ENABLED", "true")
      .withLogPrefix("STDIO-Container")
      .build();
  }

}
