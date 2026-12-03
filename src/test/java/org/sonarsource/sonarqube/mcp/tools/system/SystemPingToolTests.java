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
package org.sonarsource.sonarqube.mcp.tools.system;

import io.modelcontextprotocol.spec.McpError;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.Map;
import org.apache.hc.core5.http.HttpStatus;
import org.junit.jupiter.api.Nested;
import org.sonarsource.sonarqube.mcp.harness.SonarQubeMcpServerTest;
import org.sonarsource.sonarqube.mcp.harness.SonarQubeMcpServerTestHarness;
import org.sonarsource.sonarqube.mcp.serverapi.system.SystemApi;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.absent;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.sonarsource.sonarqube.mcp.harness.SonarQubeMcpTestClient.assertResultEquals;

class SystemPingToolTests {

  @SonarQubeMcpServerTest
  void it_should_validate_annotations(SonarQubeMcpServerTestHarness harness) {
    var mcpClient = harness.newClient();

    var tool = mcpClient.listTools().stream().filter(t -> t.name().equals(SystemPingTool.TOOL_NAME)).findFirst().orElseThrow();

    assertThat(tool.annotations()).isNotNull();
    assertThat(tool.annotations().readOnlyHint()).isTrue();
    assertThat(tool.annotations().openWorldHint()).isTrue();
    assertThat(tool.annotations().idempotentHint()).isFalse();
    assertThat(tool.annotations().destructiveHint()).isFalse();

    assertThat(tool.outputSchema()).isNull();
  }

  @Nested
  class WithSonarCloudServer {

    @SonarQubeMcpServerTest
    void it_should_not_be_available_for_sonarcloud(SonarQubeMcpServerTestHarness harness) {
      var mcpClient = harness.newClient(Map.of(
        "SONARQUBE_URL", harness.getMockSonarQubeServer().baseUrl(),
        "SONARQUBE_ORG", "org"));

      var exception = assertThrows(McpError.class, () -> mcpClient.callTool(SystemPingTool.TOOL_NAME));

      assertThat(exception.getMessage()).isEqualTo("Unknown tool: invalid_tool_name");
    }
  }

  @Nested
  class WithSonarQubeServer {

    @SonarQubeMcpServerTest
    void it_should_return_pong_without_authentication(SonarQubeMcpServerTestHarness harness) {
      var server = harness.getMockSonarQubeServer();
      server.stubFor(get(SystemApi.PING_PATH).withHeader("Authorization", absent())
        .willReturn(aResponse().withBody("pong")));
      var mcpClient = harness.newClient();

      var result = mcpClient.callTool(SystemPingTool.TOOL_NAME);

      assertResultEquals(result, """
        {
          "response" : "pong"
        }""");
      assertThat(server.countRequestsContaining(SystemApi.PING_PATH)).isEqualTo(1);
    }

    @SonarQubeMcpServerTest
    void it_should_show_error_when_request_fails(SonarQubeMcpServerTestHarness harness) {
      harness.getMockSonarQubeServer().stubFor(get(SystemApi.PING_PATH).willReturn(aResponse().withStatus(HttpStatus.SC_INTERNAL_SERVER_ERROR)));
      var mcpClient = harness.newClient();

      var result = mcpClient.callTool(SystemPingTool.TOOL_NAME);

      assertThat(result).isEqualTo(McpSchema.CallToolResult.builder()
        .isError(true)
        .addTextContent("An error occurred during the tool execution: SonarQube answered with Error 500 on " + harness.getMockSonarQubeServer().baseUrl() + "/api/system/ping")
        .build());
      assertThat(harness.getMockSonarQubeServer().countRequestsContaining(SystemApi.PING_PATH)).isEqualTo(1);
    }

    @SonarQubeMcpServerTest
    void it_should_not_retry_a_forbidden_ping(SonarQubeMcpServerTestHarness harness) {
      var server = harness.getMockSonarQubeServer();
      server.stubFor(get(SystemApi.PING_PATH).willReturn(aResponse().withStatus(HttpStatus.SC_FORBIDDEN)));
      var mcpClient = harness.newClient();

      var result = mcpClient.callTool(SystemPingTool.TOOL_NAME);

      assertThat(result.isError()).isTrue();
      assertThat(server.countRequestsContaining(SystemApi.PING_PATH)).isEqualTo(1);
    }

    @SonarQubeMcpServerTest
    void it_should_retry_an_unauthorized_ping_with_authentication(SonarQubeMcpServerTestHarness harness) {
      var server = harness.getMockSonarQubeServer();
      server.stubFor(get(SystemApi.PING_PATH).withHeader("Authorization", absent())
        .willReturn(aResponse().withStatus(HttpStatus.SC_UNAUTHORIZED)));
      server.stubFor(get(SystemApi.PING_PATH).withHeader("Authorization", equalTo("Bearer token"))
        .willReturn(aResponse().withBody("pong")));
      var mcpClient = harness.newClient();

      var result = mcpClient.callTool(SystemPingTool.TOOL_NAME);

      assertResultEquals(result, """
        {
          "response" : "pong"
        }""");
      assertThat(server.countRequestsContaining(SystemApi.PING_PATH)).isEqualTo(2);
    }

    @SonarQubeMcpServerTest
    void it_should_report_unauthorized_when_the_authenticated_ping_is_also_rejected(SonarQubeMcpServerTestHarness harness) {
      var server = harness.getMockSonarQubeServer();
      server.stubFor(get(SystemApi.PING_PATH).willReturn(aResponse().withStatus(HttpStatus.SC_UNAUTHORIZED)));
      var mcpClient = harness.newClient();

      var result = mcpClient.callTool(SystemPingTool.TOOL_NAME);

      assertThat(result.isError()).isTrue();
      assertThat(result.content()).singleElement().isInstanceOfSatisfying(McpSchema.TextContent.class,
        content -> assertThat(content.text()).contains("Not authorized. Please check server credentials."));
      assertThat(server.countRequestsContaining(SystemApi.PING_PATH)).isEqualTo(2);
      server.verify(1, getRequestedFor(urlEqualTo(SystemApi.PING_PATH)).withHeader("Authorization", absent()));
      server.verify(1, getRequestedFor(urlEqualTo(SystemApi.PING_PATH)).withHeader("Authorization", equalTo("Bearer token")));
    }
  }

}
