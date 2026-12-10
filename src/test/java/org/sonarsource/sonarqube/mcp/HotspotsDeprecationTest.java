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
package org.sonarsource.sonarqube.mcp;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.spi.ILoggingEvent;
import jakarta.annotation.Nullable;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.sonarsource.sonarqube.mcp.client.TransportMode;
import org.sonarsource.sonarqube.mcp.harness.SonarQubeMcpServerTestHarness;
import org.sonarsource.sonarqube.mcp.log.LogCapture;
import org.sonarsource.sonarqube.mcp.tools.hotspots.HotspotDeprecation;
import org.sonarsource.sonarqube.mcp.transport.StdioServerTransportProvider;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.arguments;
import static org.sonarsource.sonarqube.mcp.client.TransportMode.HTTP;
import static org.sonarsource.sonarqube.mcp.client.TransportMode.STDIO;

class HotspotsDeprecationTest {
  @RegisterExtension
  final SonarQubeMcpServerTestHarness harness = new SonarQubeMcpServerTestHarness();

  static Stream<Arguments> serverWiringMatrix() {
    return Stream.of(
      arguments(STDIO, Map.of("SONARQUBE_ORG", "org"), HotspotDeprecation.TOOLSET_INSTRUCTIONS),
      arguments(HTTP, Map.of("SONARQUBE_IS_CLOUD", "true"), HotspotDeprecation.TOOLSET_INSTRUCTIONS),
      arguments(STDIO, Map.of("SONARQUBE_VERSION", "2026.4"), null),
      arguments(STDIO, Map.of("SONARQUBE_VERSION", "2026.5"), HotspotDeprecation.TOOLSET_INSTRUCTIONS),
      arguments(HTTP, Map.of("SONARQUBE_VERSION", "2026.5"), HotspotDeprecation.TOOLSET_INSTRUCTIONS),
      arguments(STDIO, Map.of("SONARQUBE_VERSION", "26.7"), null),
      arguments(STDIO, Map.of("SONARQUBE_VERSION", "26.8"), HotspotDeprecation.TOOLSET_INSTRUCTIONS),
      arguments(STDIO, Map.of("SONARQUBE_TOOLSETS", "security-hotspots"), HotspotDeprecation.TOOLSET_INSTRUCTIONS_WITHOUT_ISSUES),
      arguments(STDIO, Map.of("SONARQUBE_TOOLSETS", "issues,security-hotspots"), HotspotDeprecation.TOOLSET_INSTRUCTIONS),
      arguments(STDIO, Map.of("SONARQUBE_TOOLSETS", "issues,projects"), null),
      arguments(HTTP, Map.of("SONARQUBE_TOOLSETS", "issues,projects"), null),
      arguments(STDIO, Map.of("SONARQUBE_READ_ONLY", "true"), HotspotDeprecation.TOOLSET_INSTRUCTIONS));
  }

  @ParameterizedTest(name = "{0} {1}")
  @MethodSource("serverWiringMatrix")
  void it_should_gate_toolset_deprecation_warning_and_instructions(TransportMode mode, Map<String, String> overrides, @Nullable String expectedInstructions) {
    try (var logs = new LogCapture(false)) {
      var server = createServer(mode, overrides);
      try {
        assertThat(warnEventsContaining(logs, HotspotDeprecation.TOOLSET_WARNING)).hasSize(expectedInstructions != null ? 1 : 0);
        if (expectedInstructions != null) {
          assertThat(server.getComposedInstructions()).containsOnlyOnce(expectedInstructions);
          if (expectedInstructions.equals(HotspotDeprecation.TOOLSET_INSTRUCTIONS_WITHOUT_ISSUES)) {
            assertThat(server.getComposedInstructions()).doesNotContain("search_sonar_issues_in_projects");
          }
        } else {
          assertThat(server.getComposedInstructions()).doesNotContain("the `security-hotspots` toolset is deprecated");
        }
      } finally {
        server.shutdown();
      }
    }
  }

  @Test
  void it_should_coexist_with_vortex_deprecated_toolset_warning_and_instructions() {
    harness.stubCagEntitlement(true);
    harness.stubA3sEnabled(true);
    try (var logs = new LogCapture(false)) {
      var server = createServer(STDIO, Map.of("SONARQUBE_ORG", "org", "SONARQUBE_TOOLSETS", "cag,security-hotspots"));
      try {
        assertThat(warnEventsContaining(logs, "deprecated 'cag'/'analysis' toolset name")).hasSize(1);
        assertThat(warnEventsContaining(logs, HotspotDeprecation.TOOLSET_WARNING)).hasSize(1);
        assertThat(server.getComposedInstructions())
          .contains("toolset names for Vortex tools are deprecated")
          .containsOnlyOnce(HotspotDeprecation.TOOLSET_INSTRUCTIONS_WITHOUT_ISSUES)
          .doesNotContain("search_sonar_issues_in_projects");
      } finally {
        server.shutdown();
      }
    }
  }

  private SonarQubeMcpServer createServer(TransportMode mode, Map<String, String> overrides) {
    var env = new HashMap<>(Map.of("STORAGE_PATH", System.getProperty("java.io.tmpdir"),
      "SONARQUBE_TOKEN", "test-token", "SONARQUBE_URL", harness.getMockSonarQubeServer().baseUrl()));
    if (mode == HTTP) {
      env.putAll(Map.of("SONARQUBE_TRANSPORT", "http", "SONARQUBE_HTTP_PORT", "0", "SONARQUBE_HTTP_HOST", "127.0.0.1"));
    }
    env.putAll(overrides);
    harness.prepareMockWebServer(env);
    return mode == HTTP ? new SonarQubeMcpServer(env) : new SonarQubeMcpServer(new StdioServerTransportProvider(null), null, env);
  }

  private static List<ILoggingEvent> warnEventsContaining(LogCapture logs, String text) {
    return logs.events().stream().filter(e -> e.getLevel() == Level.WARN && e.getFormattedMessage().contains(text)).toList();
  }
}
