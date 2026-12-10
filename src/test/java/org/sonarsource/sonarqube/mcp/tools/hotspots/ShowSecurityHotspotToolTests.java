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
package org.sonarsource.sonarqube.mcp.tools.hotspots;

import com.google.gson.JsonParser;
import io.modelcontextprotocol.spec.McpSchema;
import com.github.tomakehurst.wiremock.http.Body;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.junit.jupiter.api.Nested;
import org.sonarsource.sonarqube.mcp.harness.ReceivedRequest;
import org.sonarsource.sonarqube.mcp.harness.SonarQubeMcpServerTest;
import org.sonarsource.sonarqube.mcp.harness.SonarQubeMcpServerTestHarness;
import org.sonarsource.sonarqube.mcp.serverapi.hotspots.HotspotsApi;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static org.assertj.core.api.Assertions.assertThat;
import static org.sonarsource.sonarqube.mcp.harness.SonarQubeMcpTestClient.assertResultEquals;

class ShowSecurityHotspotToolTests {

  @SonarQubeMcpServerTest
  void it_should_validate_annotations(SonarQubeMcpServerTestHarness harness) {
    var mcpClient = harness.newClient();

    var tool = mcpClient.listTools().stream().filter(t -> t.name().equals(ShowSecurityHotspotTool.TOOL_NAME)).findFirst().orElseThrow();

    assertThat(tool.annotations()).isNotNull();
    assertThat(tool.annotations().readOnlyHint()).isTrue();
    assertThat(tool.annotations().openWorldHint()).isTrue();
    assertThat(tool.annotations().idempotentHint()).isFalse();
    assertThat(tool.annotations().destructiveHint()).isFalse();

    assertThat(tool.description()).isEqualTo(
      "Get detailed information about a specific Security Hotspot, including rule details, code context, flows, and comments. " + HotspotDeprecation.DEPRECATION_NOTICE);
    assertThat(tool.outputSchema()).isNull();
  }

  @Nested
  class WithSonarQubeCloud {

    @SonarQubeMcpServerTest
    void it_should_return_an_error_if_the_request_fails_due_to_token_permission(SonarQubeMcpServerTestHarness harness) {
      harness.getMockSonarQubeServer().stubFor(get(HotspotsApi.SHOW_PATH + "?hotspot=AXJMFm6ERa2AinNL_0fP").willReturn(aResponse().withStatus(403)));
      var mcpClient = harness.newClient(Map.of("SONARQUBE_ORG", "org"));

      var result = mcpClient.callTool(ShowSecurityHotspotTool.TOOL_NAME,
        Map.of(ShowSecurityHotspotTool.HOTSPOT_KEY_PROPERTY, "AXJMFm6ERa2AinNL_0fP"));

      assertThat(result).isEqualTo(McpSchema.CallToolResult.builder().isError(true).addTextContent("An error occurred during the tool execution: SonarQube answered with Forbidden. Please verify your token has the required permissions for this operation.").build());
    }

    @SonarQubeMcpServerTest
    void it_should_return_fallback_message_when_api_returns_not_found(SonarQubeMcpServerTestHarness harness) {
      assertFallbackWhenApiIsUnavailable(harness, 404, Map.of("SONARQUBE_ORG", "org"));
    }

    @SonarQubeMcpServerTest
    void it_should_return_fallback_message_when_api_returns_gone(SonarQubeMcpServerTestHarness harness) {
      assertFallbackWhenApiIsUnavailable(harness, 410, Map.of("SONARQUBE_ORG", "org"));
    }

    @SonarQubeMcpServerTest
    void it_should_show_hotspot_details(SonarQubeMcpServerTestHarness harness) {
      var hotspotKey = "AXJMFm6ERa2AinNL_0fP";
      harness.getMockSonarQubeServer().stubFor(get(HotspotsApi.SHOW_PATH + "?hotspot=" + hotspotKey)
        .willReturn(aResponse().withResponseBody(
          Body.fromJsonBytes(generateHotspotDetails(hotspotKey).getBytes(StandardCharsets.UTF_8)))));
      var mcpClient = harness.newClient(Map.of("SONARQUBE_ORG", "org"));

      var result = mcpClient.callTool(
        ShowSecurityHotspotTool.TOOL_NAME,
        Map.of(ShowSecurityHotspotTool.HOTSPOT_KEY_PROPERTY, hotspotKey));

      assertResultEquals(result, """
        {
          "key" : "AXJMFm6ERa2AinNL_0fP",
          "component" : "com.example:project:src/main/java/com/example/Service.java",
          "project" : "com.example:project",
          "securityCategory" : "sql-injection",
          "vulnerabilityProbability" : "HIGH",
          "status" : "TO_REVIEW",
          "line" : 42,
          "message" : "Make sure using this hardcoded IP address is safe here.",
          "assignee" : "john.doe",
          "author" : "jane.smith",
          "creationDate" : "2023-05-13T17:55:39+0200",
          "updateDate" : "2023-05-14T10:20:15+0200",
          "textRange" : {
            "startLine" : 42,
            "endLine" : 42,
            "startOffset" : 15,
            "endOffset" : 30
          },
          "flows" : [ ],
          "comments" : [ ],
          "rule" : {
            "key" : "java:S1313",
            "name" : "IP addresses should not be hardcoded",
            "securityCategory" : "sql-injection",
            "vulnerabilityProbability" : "HIGH",
            "riskDescription" : "Hardcoded IP addresses can lead to security vulnerabilities.",
            "vulnerabilityDescription" : "Using hardcoded IP addresses makes the code less portable.",
            "fixRecommendations" : "Use configuration files or environment variables instead."
          },
          "canChangeStatus" : true,
          "deprecationNotice" : %s
        }""".formatted(HotspotTestSupport.DEPRECATION_NOTICE_JSON));
      assertThat(harness.getMockSonarQubeServer().getReceivedRequests())
        .contains(new ReceivedRequest("Bearer token", ""));
    }
  }

  @Nested
  class WithSonarQubeServer {

    @SonarQubeMcpServerTest
    void it_should_return_fallback_message_when_api_returns_not_found(SonarQubeMcpServerTestHarness harness) {
      assertFallbackWhenApiIsUnavailable(harness, 404, Map.of());
    }

    @SonarQubeMcpServerTest
    void it_should_return_fallback_message_when_api_returns_gone(SonarQubeMcpServerTestHarness harness) {
      assertFallbackWhenApiIsUnavailable(harness, 410, Map.of());
    }

    @SonarQubeMcpServerTest
    void it_should_propagate_entity_not_found_without_deprecation_fallback(SonarQubeMcpServerTestHarness harness) {
      harness.getMockSonarQubeServer().stubFor(get(HotspotsApi.SHOW_PATH + "?hotspot=AXJMFm6ERa2AinNL_0fP")
        .willReturn(aResponse().withStatus(404).withBody("{\"errors\":[{\"msg\":\"Hotspot 'AXJMFm6ERa2AinNL_0fP' does not exist\"}]}")));
      var result = harness.newClient().callTool(ShowSecurityHotspotTool.TOOL_NAME, Map.of(ShowSecurityHotspotTool.HOTSPOT_KEY_PROPERTY, "AXJMFm6ERa2AinNL_0fP"));
      assertThat(result).isEqualTo(McpSchema.CallToolResult.builder().isError(true).addTextContent(
        "An error occurred during the tool execution: SonarQube answered with Error 404 on " + harness.getMockSonarQubeServer().baseUrl()
          + HotspotsApi.SHOW_PATH + "?hotspot=AXJMFm6ERa2AinNL_0fP. Please verify your token is valid and the requested resource exists.").build());
    }

    @SonarQubeMcpServerTest
    void it_should_propagate_internal_server_error_unchanged(SonarQubeMcpServerTestHarness harness) {
      harness.getMockSonarQubeServer().stubFor(get(HotspotsApi.SHOW_PATH + "?hotspot=AXJMFm6ERa2AinNL_0fP").willReturn(aResponse().withStatus(500)));
      var result = harness.newClient().callTool(ShowSecurityHotspotTool.TOOL_NAME, Map.of(ShowSecurityHotspotTool.HOTSPOT_KEY_PROPERTY, "AXJMFm6ERa2AinNL_0fP"));
      assertThat(result.isError()).isTrue();
      assertThat(result.content()).singleElement().isInstanceOfSatisfying(McpSchema.TextContent.class,
        content -> assertThat(content.text()).contains("An error occurred during the tool execution: SonarQube answered with Error 500"));
    }

    @SonarQubeMcpServerTest
    void it_should_return_the_server_review_comment_field(SonarQubeMcpServerTestHarness harness) {
      var hotspotKey = "server-hotspot";
      var details = JsonParser.parseString(generateHotspotDetails(hotspotKey)).getAsJsonObject();
      details.remove("comments");
      details.add("comment", JsonParser.parseString("""
        [{"key": "review-note", "login": "reviewer", "markdown": "Reviewed the fixture"}]
        """));
      harness.getMockSonarQubeServer().stubFor(get(HotspotsApi.SHOW_PATH + "?hotspot=" + hotspotKey)
        .willReturn(aResponse().withResponseBody(Body.fromJsonBytes(details.toString().getBytes(StandardCharsets.UTF_8)))));

      var result = harness.newClient().callTool(ShowSecurityHotspotTool.TOOL_NAME,
        Map.of(ShowSecurityHotspotTool.HOTSPOT_KEY_PROPERTY, hotspotKey));

      assertThat(result.isError()).isFalse();
      var text = ((McpSchema.TextContent) result.content().getFirst()).text();
      var comments = JsonParser.parseString(text).getAsJsonObject().getAsJsonArray("comments");
      assertThat(comments).singleElement().satisfies(entry ->
        assertThat(entry.getAsJsonObject().get("markdown").getAsString()).isEqualTo("Reviewed the fixture"));
    }

    @SonarQubeMcpServerTest
    void it_should_return_no_comments_when_the_server_omits_comments(SonarQubeMcpServerTestHarness harness) {
      var hotspotKey = "server-hotspot";
      var details = JsonParser.parseString(generateHotspotDetails(hotspotKey)).getAsJsonObject();
      details.remove("comments");
      harness.getMockSonarQubeServer().stubFor(get(HotspotsApi.SHOW_PATH + "?hotspot=" + hotspotKey)
        .willReturn(aResponse().withResponseBody(Body.fromJsonBytes(details.toString().getBytes(StandardCharsets.UTF_8)))));

      var result = harness.newClient().callTool(ShowSecurityHotspotTool.TOOL_NAME,
        Map.of(ShowSecurityHotspotTool.HOTSPOT_KEY_PROPERTY, hotspotKey));

      assertThat(result.isError()).isFalse();
      var text = ((McpSchema.TextContent) result.content().getFirst()).text();
      assertThat(JsonParser.parseString(text).getAsJsonObject().getAsJsonArray("comments")).isEmpty();
    }

    @SonarQubeMcpServerTest
    void it_should_show_hotspot_details(SonarQubeMcpServerTestHarness harness) {
      var hotspotKey = "AXJMFm6ERa2AinNL_0fP";
      harness.getMockSonarQubeServer().stubFor(get(HotspotsApi.SHOW_PATH + "?hotspot=" + hotspotKey)
        .willReturn(aResponse().withResponseBody(
          Body.fromJsonBytes(generateHotspotDetails(hotspotKey).getBytes(StandardCharsets.UTF_8)))));
      var mcpClient = harness.newClient();

      var result = mcpClient.callTool(
        ShowSecurityHotspotTool.TOOL_NAME,
        Map.of(ShowSecurityHotspotTool.HOTSPOT_KEY_PROPERTY, hotspotKey));

      assertResultEquals(result, """
        {
          "key" : "AXJMFm6ERa2AinNL_0fP",
          "component" : "com.example:project:src/main/java/com/example/Service.java",
          "project" : "com.example:project",
          "securityCategory" : "sql-injection",
          "vulnerabilityProbability" : "HIGH",
          "status" : "TO_REVIEW",
          "line" : 42,
          "message" : "Make sure using this hardcoded IP address is safe here.",
          "assignee" : "john.doe",
          "author" : "jane.smith",
          "creationDate" : "2023-05-13T17:55:39+0200",
          "updateDate" : "2023-05-14T10:20:15+0200",
          "textRange" : {
            "startLine" : 42,
            "endLine" : 42,
            "startOffset" : 15,
            "endOffset" : 30
          },
          "flows" : [ ],
          "comments" : [ ],
          "rule" : {
            "key" : "java:S1313",
            "name" : "IP addresses should not be hardcoded",
            "securityCategory" : "sql-injection",
            "vulnerabilityProbability" : "HIGH",
            "riskDescription" : "Hardcoded IP addresses can lead to security vulnerabilities.",
            "vulnerabilityDescription" : "Using hardcoded IP addresses makes the code less portable.",
            "fixRecommendations" : "Use configuration files or environment variables instead."
          },
          "canChangeStatus" : true,
          "deprecationNotice" : %s
        }""".formatted(HotspotTestSupport.DEPRECATION_NOTICE_JSON));
      assertThat(harness.getMockSonarQubeServer().getReceivedRequests())
        .contains(new ReceivedRequest("Bearer token", ""));
    }

    @SonarQubeMcpServerTest
    void it_should_not_deprecate_before_migration_version(SonarQubeMcpServerTestHarness harness) {
      var hotspotKey = "AXJMFm6ERa2AinNL_0fP";
      harness.getMockSonarQubeServer().stubFor(get(HotspotsApi.SHOW_PATH + "?hotspot=" + hotspotKey)
        .willReturn(aResponse().withResponseBody(Body.fromJsonBytes(generateHotspotDetails(hotspotKey).getBytes(StandardCharsets.UTF_8)))));
      var mcpClient = harness.newClient(Map.of("SONARQUBE_VERSION", "2026.4"));
      var tool = mcpClient.listTools().stream().filter(t -> t.name().equals(ShowSecurityHotspotTool.TOOL_NAME)).findFirst().orElseThrow();
      assertThat(tool.description()).isEqualTo("Get detailed information about a specific Security Hotspot, including rule details, code context, flows, and comments.");
      var result = mcpClient.callTool(ShowSecurityHotspotTool.TOOL_NAME, Map.of(ShowSecurityHotspotTool.HOTSPOT_KEY_PROPERTY, hotspotKey));
      assertResultEquals(result,
        "{\"key\":\"AXJMFm6ERa2AinNL_0fP\",\"component\":\"com.example:project:src/main/java/com/example/Service.java\",\"project\":\"com.example:project\",\"securityCategory\":\"sql-injection\","
        + "\"vulnerabilityProbability\":\"HIGH\",\"status\":\"TO_REVIEW\",\"line\":42,\"message\":\"Make sure using this hardcoded IP address is safe here.\",\"assignee\":\"john.doe\","
        + "\"author\":\"jane.smith\",\"creationDate\":\"2023-05-13T17:55:39+0200\",\"updateDate\":\"2023-05-14T10:20:15+0200\",\"textRange\":{\"startLine\":42,\"endLine\":42,\"startOffset\":15,\"endOffset\":30},"
        + "\"flows\":[],\"comments\":[],\"rule\":{\"key\":\"java:S1313\",\"name\":\"IP addresses should not be hardcoded\",\"securityCategory\":\"sql-injection\",\"vulnerabilityProbability\":\"HIGH\","
        + "\"riskDescription\":\"Hardcoded IP addresses can lead to security vulnerabilities.\",\"vulnerabilityDescription\":\"Using hardcoded IP addresses makes the code less portable.\","
        + "\"fixRecommendations\":\"Use configuration files or environment variables instead.\"},\"canChangeStatus\":true}");
    }
  }

  private static void assertFallbackWhenApiIsUnavailable(SonarQubeMcpServerTestHarness harness, int statusCode, Map<String, String> env) {
    harness.getMockSonarQubeServer().stubFor(get(HotspotsApi.SHOW_PATH + "?hotspot=AXJMFm6ERa2AinNL_0fP").willReturn(aResponse().withStatus(statusCode)));
    var result = harness.newClient(env).callTool(ShowSecurityHotspotTool.TOOL_NAME, Map.of(ShowSecurityHotspotTool.HOTSPOT_KEY_PROPERTY, "AXJMFm6ERa2AinNL_0fP"));
    assertThat(result).isEqualTo(McpSchema.CallToolResult.builder().isError(true).addTextContent("Security Hotspots are no longer available on this server, use the issue tools").build());
    assertThat(harness.getMockSonarQubeServer().countRequestsContaining(HotspotsApi.SHOW_PATH)).isEqualTo(1);
  }

  private static String generateHotspotDetails(String hotspotKey) {
    return """
      {
        "key": "%s",
        "component": {
          "organization": "org",
          "key": "com.example:project:src/main/java/com/example/Service.java",
          "qualifier": "FIL",
          "name": "Service.java",
          "longName": "src/main/java/com/example/Service.java",
          "path": "src/main/java/com/example/Service.java"
        },
        "project": {
          "organization": "org",
          "key": "com.example:project",
          "qualifier": "TRK",
          "name": "project",
          "longName": "project"
        },
        "securityCategory": "sql-injection",
        "vulnerabilityProbability": "HIGH",
        "status": "TO_REVIEW",
        "line": 42,
        "message": "Make sure using this hardcoded IP address is safe here.",
        "assignee": "john.doe",
        "author": "jane.smith",
        "creationDate": "2023-05-13T17:55:39+0200",
        "updateDate": "2023-05-14T10:20:15+0200",
        "textRange": {
          "startLine": 42,
          "endLine": 42,
          "startOffset": 15,
          "endOffset": 30
        },
        "flows": [],
        "comments": [],
        "changelog": [],
        "users": [],
        "rule": {
          "key": "java:S1313",
          "name": "IP addresses should not be hardcoded",
          "securityCategory": "sql-injection",
          "vulnerabilityProbability": "HIGH",
          "riskDescription": "Hardcoded IP addresses can lead to security vulnerabilities.",
          "vulnerabilityDescription": "Using hardcoded IP addresses makes the code less portable.",
          "fixRecommendations": "Use configuration files or environment variables instead."
        },
        "canChangeStatus": true
      }""".formatted(hotspotKey);
  }

}
